package dev.planpick.sns;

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
import java.util.List;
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
    private static final List<String> LANGUAGES = List.of("ko", "ko-orig", "en", "en-orig");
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
        Path directory = null;
        try {
            directory = Files.createTempDirectory("planpick-youtube-");
            String url = "https://www.youtube.com/watch?v=" + videoId;
            List<String> command = List.of(config.executable(),
                    "--ignore-config", "--no-plugin-dirs", "--no-cache-dir", "--no-playlist",
                    "--skip-download", "--print", "%(.{id,title,description})j", "--no-simulate", "--no-progress",
                    "--ignore-no-formats-error", "--encoding", "UTF-8", "--js-runtimes", "node",
                    "--socket-timeout", "10", "--retries", "0", "--extractor-retries", "0",
                    "--write-subs", "--write-auto-subs", "--sub-langs", String.join(",", LANGUAGES),
                    "--sub-format", "json3", "--output", directory.resolve("video.%(ext)s").toString(),
                    "--", url);
            ProcessResult result = run(command, directory);
            JsonNode info = mapper.readTree(result.output());
            if (info == null || !info.isObject() || !videoId.equals(info.path("id").asText())
                    || info.path("title").asText().isBlank()) {
                throw unavailable();
            }

            String transcript = "";
            String language = "";
            for (String candidate : LANGUAGES) {
                Path subtitle = directory.resolve("video." + candidate + ".json3");
                if (!Files.isRegularFile(subtitle, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                try (InputStream in = Files.newInputStream(subtitle)) {
                    byte[] bytes = in.readNBytes(MAX_SUBTITLE_BYTES + 1);
                    if (bytes.length <= MAX_SUBTITLE_BYTES) {
                        transcript = transcript(mapper.readTree(bytes));
                        if (!transcript.isBlank()) {
                            language = candidate;
                            break;
                        }
                    }
                } catch (IOException ignored) {
                    // 자막 하나가 잘못되어도 다른 언어 또는 제목·설명은 사용할 수 있다.
                }
            }
            String note = transcript.isBlank()
                    ? "자막을 읽지 못해 제목과 설명을 사용합니다. 자막이나 메모를 붙여넣을 수 있어요."
                    : (language.startsWith("ko") ? "한국어" : "영어") + " 자막을 읽었습니다.";
            if (result.exitCode() != 0 && !transcript.isBlank()) {
                note += " 일부 자료를 읽지 못했지만 받은 내용으로 진행합니다.";
            }
            String text = "[영상 제목]\n" + info.path("title").asText()
                    + "\n\n[설명]\n" + info.path("description").asText("")
                    + (transcript.isBlank() ? "" : "\n\n[자막]\n" + transcript);
            return new SourceText(url, "youtube", info.path("title").asText(), text, note);
        } catch (IOException e) {
            throw unavailable();
        } finally {
            clean(directory);
        }
    }

    private ProcessResult run(List<String> command, Path directory) throws IOException {
        Process process = starter.start(command, directory);
        ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor();
        Future<Captured> output = readers.submit(() -> capture(process.getInputStream(), MAX_METADATA_BYTES));
        Future<Captured> errors = readers.submit(() -> capture(process.getErrorStream(), 64 * 1024));
        try {
            if (!process.waitFor(config.timeoutSeconds(), TimeUnit.SECONDS)) {
                throw new SafeFetcher.FetchException("유튜브 자료를 읽는 시간이 초과됐습니다. 자막이나 메모를 붙여넣어 주세요.");
            }
            Captured captured = output.get(2, TimeUnit.SECONDS);
            errors.get(2, TimeUnit.SECONDS);
            if (captured.truncated()) {
                throw new SafeFetcher.FetchException("유튜브 자료가 너무 큽니다. 필요한 부분을 붙여넣어 주세요.");
            }
            return new ProcessResult(process.exitValue(), captured.text());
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

    /** JSON3의 줄바꿈·연속 중복을 정리하고 모델 입력 길이를 제한한다. */
    static String transcript(JsonNode json) {
        if (json == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        String previous = "";
        for (JsonNode event : json.path("events")) {
            StringBuilder line = new StringBuilder();
            for (JsonNode segment : event.path("segs")) {
                line.append(segment.path("utf8").asText(""));
            }
            String value = line.toString().replaceAll("\\s+", " ").trim();
            if (!value.isBlank() && !value.equals(previous)) {
                if (!text.isEmpty()) {
                    text.append('\n');
                }
                int remaining = SourceText.MAX_CHARS - text.length();
                text.append(value, 0, Math.min(value.length(), remaining));
                previous = value;
            }
            if (text.length() >= SourceText.MAX_CHARS) {
                break;
            }
        }
        return text.toString();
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

    private static SafeFetcher.FetchException unavailable() {
        return new SafeFetcher.FetchException("유튜브 자료를 자동으로 읽지 못했습니다. 수집 도구 설치를 확인하거나 자막·메모를 붙여넣어 주세요.");
    }

    @FunctionalInterface
    interface ProcessStarter {
        Process start(List<String> command, Path directory) throws IOException;
    }

    private record Captured(String text, boolean truncated) {
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
