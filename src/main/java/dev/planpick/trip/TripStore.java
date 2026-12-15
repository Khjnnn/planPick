package dev.planpick.trip;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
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
    private final Map<String, String> lastWritten = new ConcurrentHashMap<>();

    public TripStore(Path dir, ObjectMapper mapper) {
        this.dir = dir;
        this.mapper = mapper.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    public Path dir() {
        return dir;
    }

    static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    /** 한 번 저장한 결과. 화면은 FAILED 를 저장 성공처럼 보여 주면 안 된다. */
    public enum SaveResult { WRITTEN, UNCHANGED, FAILED }

    /** 내용이 바뀐 경우에만 쓴다. 실패하면 마지막 정상 파일을 그대로 두고 FAILED 를 돌려준다. */
    public synchronized boolean save(TripSnapshot snapshot) {
        return store(snapshot) == SaveResult.WRITTEN;
    }

    public synchronized SaveResult store(TripSnapshot snapshot) {
        if (!validId(snapshot.id())) return SaveResult.FAILED;
        Path temp = null;
        try {
            String body = mapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(snapshot.withoutSavedAt());
            if (body.equals(lastWritten.get(snapshot.id()))) return SaveResult.UNCHANGED;
            Files.createDirectories(dir);
            Path target = file(snapshot.id());
            // 이전 내용을 백업하지 못하면 덮어쓰지 않는다. 마지막 정상 파일이 그대로 남는다.
            if (Files.exists(target)) backup(target, snapshot.id());
            temp = Files.createTempFile(dir, snapshot.id(), ".tmp");
            restrict(temp);
            Files.writeString(temp, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(snapshot));
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
            lastWritten.put(snapshot.id(), body);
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
            TripSnapshot snap = mapper.readValue(Files.readString(p), TripSnapshot.class);
            if (!validId(snap.id()) || snap.request() == null || snap.destination() == null) return Optional.empty();
            lastWritten.put(snap.id(), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(snap.withoutSavedAt()));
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
