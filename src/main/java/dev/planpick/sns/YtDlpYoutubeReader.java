package dev.planpick.sns;

import dev.planpick.config.Offline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.config.PlanPickProperties;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** yt-dlp CLI로 영상 다운로드 없이 메타데이터와 한국어/영어 JSON3 자막을 읽는다. */
public class YtDlpYoutubeReader implements YoutubeReader {

    static final int MAX_METADATA_BYTES = 4 * 1024 * 1024;
    static final int MAX_SUBTITLE_BYTES = 2 * 1024 * 1024;
    private static final List<String> FALLBACK_LANGUAGES = List.of("ko-orig", "en", "en-orig");
    private final ObjectMapper mapper;
    private final PlanPickProperties.Youtube config;
    private final ProcessStarter starter;

    public YtDlpYoutubeReader(ObjectMapper mapper, PlanPickProperties.Youtube config) {
        this(mapper, config, (command, directory) -> new ProcessBuilder(command).directory(directory.toFile()).start());
    }

    YtDlpYoutubeReader(ObjectMapper mapper, PlanPickProperties.Youtube config, ProcessStarter starter) {
        this.mapper = mapper;
        this.config = config;
        this.starter = starter;
    }

    @Override
    public SourceText read(String videoId) {
        if (videoId == null || !videoId.matches("[A-Za-z0-9_-]{11}")) {
            throw new IllegalArgumentException("유튜브 영상 ID가 올바르지 않습니다.");
        }
        if (Offline.on()) {
            // yt-dlp 프로세스도 띄우지 않는다.
            throw new SafeFetcher.FetchException("오프라인 모드라 유튜브를 읽지 않았어요. " + PASTE);
        }
        Path directory = null;
        try {
            directory = Files.createTempDirectory("planpick-youtube-");
            String url = "https://www.youtube.com/watch?v=" + videoId;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(config.timeoutSeconds());
            String language = "ko";
            ProcessResult result = run(url, language, directory, deadline);
            String[] lines = result.output().split("\\r?\\n", 2);
            JsonNode info;
            try {
                info = mapper.readTree(lines[0]);
            } catch (IOException e) {
                info = null;
            }
            if (info == null || !info.isObject() || !videoId.equals(info.path("id").asText())
                    || info.path("title").asText().isBlank()) {
                throw failure(result.errors());
            }

            // 여러 언어를 한꺼번에 내려받으면 불필요한 요청이 생기며 호출 제한에 걸릴 수 있다.
            List<SourceText.Cue> cues = readCaption(directory, language);
            if (cues.isEmpty() && result.exitCode() == 0 && lines.length == 2 && System.nanoTime() < deadline) {
                List<String> available = List.of(lines[1].strip().split("\\s*,\\s*"));
                for (String fallback : FALLBACK_LANGUAGES) {
                    if (!available.contains(fallback)) {
                        continue;
                    }
                    try {
                        run(url, fallback, directory, deadline);
                        cues = readCaption(directory, fallback);
                        language = fallback;
                    } catch (IOException | SafeFetcher.FetchException ignored) {
                        // 추가 요청 실패 시에도 첫 요청으로 얻은 제목, 설명과 챕터를 보존한다.
                    }
                    break;
                }
            }
            String note = cues.isEmpty()
                    ? "자막을 읽지 못해 제목과 설명을 사용합니다. 자막이나 메모를 붙여넣을 수 있어요."
                    : (language.startsWith("ko") ? "한국어" : "영어") + " 자막을 읽었습니다.";
            if (result.exitCode() != 0 && !cues.isEmpty()) {
                note += " 일부 자료를 읽지 못했지만 받은 내용으로 진행합니다.";
            }
            String description = info.path("description").asText("");
            String text = "[영상 제목]\n" + info.path("title").asText()
                    + "\n\n[설명]\n" + description + chapters(info.path("chapters"), description)
                    + (cues.isEmpty() ? "" : "\n\n[자막]\n" + captionText(cues));
            return new SourceText(url, "youtube", info.path("title").asText(), text, note, cues);
        } catch (IOException e) {
            throw unavailable();
        } finally {
            clean(directory);
        }
    }

    private List<SourceText.Cue> readCaption(Path directory, String language) {
        Path subtitle = directory.resolve("video." + language + ".json3");
        if (!Files.isRegularFile(subtitle, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (InputStream in = Files.newInputStream(subtitle)) {
            byte[] bytes = in.readNBytes(MAX_SUBTITLE_BYTES + 1);
            return bytes.length <= MAX_SUBTITLE_BYTES ? captions(mapper.readTree(bytes)) : List.of();
        } catch (IOException ignored) {
            return List.of();
        }
    }

    private static String chapters(JsonNode chapters, String description) {
        StringBuilder text = new StringBuilder();
        for (JsonNode chapter : chapters) {
            String title = chapter.path("title").asText("").strip();
            int start = chapter.path("start_time").asInt(-1);
            if (title.isEmpty() || start < 0 || description.contains(title)) {
                continue;
            }
            if (text.isEmpty()) {
                text.append("\n\n[챕터]");
            }
            text.append(String.format(Locale.ROOT, "\n%02d:%02d %s", start / 60, start % 60, title));
            if (text.length() >= SourceText.MAX_CHARS) {
                break;
            }
        }
        return text.toString();
    }

    private ProcessResult run(String url, String language, Path directory, long deadline) throws IOException {
        List<String> command = List.of(config.executable(),
                "--ignore-config", "--no-plugin-dirs", "--no-cache-dir", "--no-playlist",
                "--skip-download", "--print", "%(.{id,title,description,chapters})j",
                "--print", "%(subtitles)l,%(automatic_captions)l", "--no-simulate", "--no-progress",
                "--ignore-no-formats-error", "--encoding", "UTF-8", "--js-runtimes", "node",
                "--socket-timeout", "10", "--retries", "0", "--extractor-retries", "0",
                "--write-subs", "--write-auto-subs", "--sub-langs", language,
                "--sub-format", "json3", "--output", directory.resolve("video.%(ext)s").toString(),
                "--", url);
        Process process;
        try {
            process = starter.start(command, directory);
        } catch (IOException e) {
            throw new SafeFetcher.FetchException("유튜브 수집 도구(yt-dlp)를 찾지 못했어요. 서버에 설치돼 있는지 확인이 필요해요. " + PASTE);
        }
        ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor();
        Future<Captured> output = readers.submit(() -> capture(process.getInputStream(), MAX_METADATA_BYTES));
        Future<Captured> errors = readers.submit(() -> capture(process.getErrorStream(), 64 * 1024));
        try {
            if (!process.waitFor(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                throw new SafeFetcher.FetchException("유튜브 자료를 읽는 시간이 초과됐어요. " + PASTE + " " + RETRY);
            }
            Captured captured = output.get(2, TimeUnit.SECONDS);
            Captured stderr = errors.get(2, TimeUnit.SECONDS);
            if (captured.truncated()) {
                throw new SafeFetcher.FetchException("유튜브 자료가 너무 큽니다. 필요한 부분을 붙여넣어 주세요.");
            }
            return new ProcessResult(process.exitValue(), captured.text(), stderr.text());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SafeFetcher.FetchException("유튜브 자료 읽기가 중단됐습니다.");
        } catch (ExecutionException | TimeoutException e) {
            throw unavailable();
        } finally {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            if (process.isAlive()) {
                process.destroyForcibly();
            }
            close(process.getInputStream());
            close(process.getErrorStream());
            close(process.getOutputStream());
            output.cancel(true);
            errors.cancel(true);
            readers.shutdownNow();
        }
    }

    static String transcript(JsonNode json) {
        return captionText(captions(json));
    }

    private static String captionText(List<SourceText.Cue> cues) {
        return String.join("\n", cues.stream().map(SourceText.Cue::text).toList());
    }

    /** JSON3의 줄바꿈·연속 중복을 정리하고 모델 입력 길이를 제한한다. */
    static List<SourceText.Cue> captions(JsonNode json) {
        if (json == null) {
            return List.of();
        }
        List<SourceText.Cue> cues = new ArrayList<>();
        int length = 0;
        String previous = "";
        for (JsonNode event : json.path("events")) {
            StringBuilder line = new StringBuilder();
            for (JsonNode segment : event.path("segs")) {
                line.append(segment.path("utf8").asText(""));
            }
            String value = line.toString().replaceAll("\\s+", " ").trim();
            if (value.isEmpty() || value.equals(previous)) {
                continue;
            }
            if (length + value.length() > SourceText.MAX_CHARS) {
                break;
            }
            long start = event.path("tStartMs").asLong(-1);
            int second = start >= 0 && start / 1000 <= Integer.MAX_VALUE ? (int) (start / 1000) : -1;
            cues.add(new SourceText.Cue(second, value));
            previous = value;
            length += value.length() + 1;
        }
        return List.copyOf(cues);
    }

    private static Captured capture(InputStream in, int limit) throws IOException {
        try (in; ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            boolean truncated = false;
            while ((count = in.read(buffer)) != -1) {
                int keep = Math.min(count, limit - bytes.size());
                bytes.write(buffer, 0, keep);
                truncated |= keep < count;
            }
            return new Captured(bytes.toString(StandardCharsets.UTF_8), truncated);
        }
    }

    private static void close(java.io.Closeable stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }

    private static void clean(Path directory) {
        if (directory == null) {
            return;
        }
        // 전용 임시 디렉터리의 직접 자식만 정리하며 재귀 삭제하지 않는다.
        try {
            List<Path> children;
            try (var files = Files.list(directory)) {
                children = files.toList();
            }
            for (Path file : children) {
                Files.deleteIfExists(file);
            }
            Files.deleteIfExists(directory);
        } catch (IOException ignored) {
        }
    }

    static final String PASTE = "제목·설명·자막을 붙여넣으면 이어서 진행할 수 있어요.";
    static final String RETRY = "잠시 뒤 다시 시도해도 돼요.";

    private static SafeFetcher.FetchException unavailable() {
        return failure("");
    }

    /**
     * yt-dlp 오류 출력을 사용자가 할 수 있는 일로 바꾼다. 원문 오류는 주소·쿠키 경로 등을 담을 수 있어 그대로 보여주지 않는다.
     */
    static SafeFetcher.FetchException failure(String stderr) {
        String e = stderr == null ? "" : stderr.toLowerCase(Locale.ROOT);
        String reason;
        boolean retry = true;
        if (e.contains("not a bot") || e.contains("captcha") || e.contains("unusual traffic")) {
            reason = "유튜브가 자동 수집을 막았어요(로봇 확인 요청).";
        } else if (e.contains("http error 429") || e.contains("too many requests")) {
            reason = "요청이 많아 유튜브가 잠시 수집을 막았어요.";
        } else if (e.contains("private video") || e.contains("video is private") || e.contains("members-only")
                || e.contains("members only") || e.contains("join this channel") || e.contains("confirm your age")
                || e.contains("age-restricted") || e.contains("sign in") || e.contains("login required")) {
            reason = "비공개, 멤버십 전용, 연령 확인처럼 로그인이 필요한 영상이라 읽을 수 없어요.";
            retry = false;
        } else if (e.contains("http error 403") || e.contains("forbidden") || e.contains("resolve")
                || e.contains("name resolution") || e.contains("name or service not known")
                || e.contains("urlopen error") || e.contains("connection refused")
                || e.contains("network is unreachable") || e.contains("timed out") || e.contains("proxy")
                || e.contains("ssl") || e.contains("unable to connect") || e.contains("connection reset")) {
            reason = "유튜브에 연결하지 못했어요. 네트워크가 막혔거나 접근이 거부됐어요.";
        } else if (e.contains("video unavailable") || e.contains("has been removed") || e.contains("not available")
                || e.contains("geo") || e.contains("country") || e.contains("http error 404")
                || e.contains("does not exist")) {
            reason = "영상을 볼 수 없어요. 삭제됐거나 지역 제한이 걸린 영상일 수 있어요.";
            retry = false;
        } else {
            reason = "유튜브 자료를 자동으로 읽지 못했어요. 원인은 확인하지 못했어요.";
        }
        return new SafeFetcher.FetchException(reason + " " + PASTE + (retry ? " " + RETRY : ""));
    }

    @FunctionalInterface
    interface ProcessStarter {
        Process start(List<String> command, Path directory) throws IOException;
    }

    private record Captured(String text, boolean truncated) {
    }

    private record ProcessResult(int exitCode, String output, String errors) {
    }
}
