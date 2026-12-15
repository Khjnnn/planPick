package dev.planpick.trip;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 여행을 폴더의 JSON 파일 하나씩으로 저장한다. 서버를 다시 켜도 남고, 파일을 복사하면 그대로 백업이 된다.
 * 덮어쓰기 전에 이전 내용을 backups 폴더에 남기고, 어떤 경우에도 여행 파일을 지우지 않는다.
 */
public class TripStore {
    private static final Logger log = LoggerFactory.getLogger(TripStore.class);
    private static final Pattern ID = Pattern.compile("[0-9a-f-]{36}");
    private static final int BACKUPS_PER_TRIP = 5;

    private final Path dir;
    private final ObjectMapper mapper;
    /** 내용 비교에서는 저장 시각을 빼고, 외부 변경 검사에서는 실제 파일 전체를 대조한다. */
    private record Written(byte[] content, byte[] file) {}
    private final Map<String, Written> lastWritten = new ConcurrentHashMap<>();

    public TripStore(Path dir, ObjectMapper mapper) {
        this.dir = dir;
        this.mapper = mapper.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    public Path dir() {
        return dir;
    }

    static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    /** 한 번 저장한 결과. 화면은 FAILED 를 저장 성공처럼 보여 주면 안 된다. */
    public enum SaveResult { WRITTEN, UNCHANGED, FAILED, CONFLICT }

    private static byte[] digest(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 내용이 바뀐 경우에만 쓴다. 실패하면 마지막 정상 파일을 그대로 두고 FAILED 를 돌려준다. */
    public synchronized boolean save(TripSnapshot snapshot) {
        return store(snapshot) == SaveResult.WRITTEN;
    }

    public synchronized SaveResult store(TripSnapshot snapshot) {
        if (!validId(snapshot.id())) return SaveResult.FAILED;
        Path temp = null;
        try {
            byte[] content = digest(write(snapshot.withoutSavedAt()));
            Files.createDirectories(dir);
            Path target = file(snapshot.id());
            // 원본이 이동됐다면 메모리의 저장 시각이 그대로여도 다시 쓴다.
            if (Files.exists(target)) {
                Written previous = lastWritten.get(snapshot.id());
                String disk = Files.readString(target);
                if (previous == null) {
                    // 새 저장소 객체에 이미 존재하는 파일을 저장할 때는 동일한 여행인 경우만 인정한다.
                    if (!MessageDigest.isEqual(content, digest(write(parse(disk).withoutSavedAt())))) return SaveResult.CONFLICT;
                    lastWritten.put(snapshot.id(), new Written(content, digest(disk)));
                    return SaveResult.UNCHANGED;
                }
                if (!MessageDigest.isEqual(previous.file(), digest(disk))) return SaveResult.CONFLICT;
                if (MessageDigest.isEqual(content, previous.content())) return SaveResult.UNCHANGED;
                backup(target, snapshot.id());
            }
            temp = Files.createTempFile(dir, snapshot.id(), ".tmp");
            restrict(temp);
            String json = write(snapshot);
            Files.writeString(temp, json);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
            lastWritten.put(snapshot.id(), new Written(content, digest(json)));
            return SaveResult.WRITTEN;
        } catch (IOException | RuntimeException e) {
            log.warn("여행 {} 저장 실패: {}", snapshot.id(), e.getClass().getSimpleName());
            return SaveResult.FAILED;
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // 남은 임시 파일은 다음 저장과 무관하다. 여행 파일은 그대로다.
                }
            }
        }
    }

    public List<TripSnapshot> loadAll() {
        List<TripSnapshot> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (var files = Files.list(dir)) {
            for (Path p : files.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().toList()) {
                read(p).ifPresent(out::add);
            }
        } catch (IOException e) {
            log.warn("여행 폴더를 읽지 못했어요: {}", e.toString());
        }
        return out;
    }

    Optional<TripSnapshot> read(Path p) {
        try {
            String json = Files.readString(p);
            TripSnapshot snap = parse(json);
            if (!validId(snap.id()) || snap.request() == null || snap.destination() == null) return Optional.empty();
            lastWritten.put(snap.id(), new Written(digest(write(snap.withoutSavedAt())), digest(json)));
            return Optional.of(snap);
        } catch (IOException | RuntimeException e) {
            // 읽을 수 없는 파일은 지우지 않고 남겨 둔다. 사용자가 직접 확인하거나 복구할 수 있다.
            log.warn("여행 파일 {} 을 읽지 못해 건너뛰었어요: {}", p.getFileName(), e.toString());
            return Optional.empty();
        }
    }

    public TripSnapshot parse(String json) throws IOException {
        return mapper.readValue(json, TripSnapshot.class);
    }

    public String write(TripSnapshot snapshot) throws IOException {
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(snapshot);
    }

    private Path file(String id) {
        return dir.resolve(id + ".json");
    }

    private void backup(Path current, String id) throws IOException {
        Path backups = dir.resolve("backups");
        Files.createDirectories(backups);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Files.copy(current, backups.resolve(id + "." + stamp + ".json"), StandardCopyOption.REPLACE_EXISTING);
        // 오래된 자동 백업만 정리한다. 여행 파일 자체는 건드리지 않는다.
        try (var old = Files.list(backups)) {
            List<Path> mine = old.filter(p -> p.getFileName().toString().startsWith(id + ".")).sorted().toList();
            for (int i = 0; i < mine.size() - BACKUPS_PER_TRIP; i++) Files.deleteIfExists(mine.get(i));
        }
    }

    private static void restrict(Path p) {
        try {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows 는 사용자 폴더 권한을 따른다.
        }
    }
}
