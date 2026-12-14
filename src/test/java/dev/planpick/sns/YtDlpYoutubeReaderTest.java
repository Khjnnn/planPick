package dev.planpick.sns;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.config.PlanPickProperties;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class YtDlpYoutubeReaderTest {
    private static final String VIDEO_ID = "abcdefghijk";
    private final AtomicReference<Path> directory = new AtomicReference<>();
    private final AtomicReference<List<String>> command = new AtomicReference<>();
    private final AtomicReference<Process> process = new AtomicReference<>();

    private YtDlpYoutubeReader reader(String mode, int timeout) {
        return new YtDlpYoutubeReader(new ObjectMapper(), new PlanPickProperties.Youtube("yt-dlp", timeout),
                (args, workdir) -> {
                    directory.set(workdir);
                    command.set(args);
                    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
                    String classes;
                    try {
                        classes = Path.of(FakeYtDlp.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
                    } catch (Exception e) {
                        throw new IOException(e);
                    }
                    List<String> child = new ArrayList<>(List.of(java, "-cp", classes, FakeYtDlp.class.getName(), mode));
                    Process started = new ProcessBuilder(child).directory(workdir.toFile()).start();
                    process.set(started);
                    return started;
                });
    }

    @Test
    void readsMetadataAndKoreanJson3CaptionsAndCleansFiles() {
        SourceText source = reader("captions", 10).read(VIDEO_ID);
        assertThat(source.title()).isEqualTo("광장시장 여행");
        assertThat(source.text()).contains("광장시장 여행", "설명에 있는 통인시장", "남산서울타워에 갔어요")
                .doesNotContain("English fallback");
        assertThat(source.text().split("남산서울타워에 갔어요", -1)).hasSize(2);
        assertThat(source.note()).contains("한국어 자막");
        assertThat(command.get()).contains("--ignore-config", "--no-plugin-dirs", "--skip-download", "--no-simulate",
                "--write-subs", "--write-auto-subs", "--sub-format", "json3", "--encoding", "UTF-8",
                "%(.{id,title,description})j");
        assertThat(command.get().getLast()).isEqualTo("https://www.youtube.com/watch?v=" + VIDEO_ID);
        assertThat(directory.get()).doesNotExist();
    }

    @Test
    void missingCaptionsAndPartialFailuresKeepTitleAndDescription() {
        for (String mode : List.of("metadata", "partial", "bad-caption")) {
            SourceText source = reader(mode, 10).read(VIDEO_ID);
            assertThat(source.text()).contains("광장시장 여행", "설명에 있는 통인시장");
            assertThat(source.note()).contains("자막을 읽지 못해");
            assertThat(directory.get()).doesNotExist();
        }
    }

    @Test
    void fallsBackToEnglishWhenKoreanIsUnavailable() {
        assertThat(reader("english", 10).read(VIDEO_ID).text()).contains("English fallback");
    }

    @Test
    void timeoutStopsChildAndRemovesTemporaryDirectory() throws Exception {
        assertThatThrownBy(() -> reader("timeout", 1).read(VIDEO_ID))
                .isInstanceOf(SafeFetcher.FetchException.class).hasMessageContaining("초과");
        assertThat(process.get().waitFor(3, TimeUnit.SECONDS)).isTrue();
        assertThat(directory.get()).doesNotExist();
    }

    @Test
    void oversizedOutputAndInvalidMetadataFailWithoutLeakingRawOutput() {
        assertThatThrownBy(() -> reader("large", 10).read(VIDEO_ID))
                .isInstanceOf(SafeFetcher.FetchException.class).hasMessageContaining("너무 큽니다");
        assertThatThrownBy(() -> reader("bad", 10).read(VIDEO_ID))
                .isInstanceOf(SafeFetcher.FetchException.class).hasMessageNotContaining("private diagnostic");
        assertThat(directory.get()).doesNotExist();
    }

    @Test
    void missingExecutableAndInvalidIdsHaveUsefulErrors() {
        var unavailable = new YtDlpYoutubeReader(new ObjectMapper(), new PlanPickProperties.Youtube(null, 0),
                (args, dir) -> { throw new IOException("not installed"); });
        assertThatThrownBy(() -> unavailable.read(VIDEO_ID)).isInstanceOf(SafeFetcher.FetchException.class)
                .hasMessageContaining("설치");
        assertThatThrownBy(() -> reader("metadata", 10).read("--exec malicious"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(command.get()).isNull();
    }

    /** 네트워크 없이 stdout/stderr, 파일 생성, 종료코드를 실제 자식 프로세스로 검증한다. */
    public static class FakeYtDlp {
        public static void main(String[] args) throws Exception {
            String mode = args[0];
            if (mode.equals("timeout")) {
                Thread.sleep(20_000);
                return;
            }
            if (mode.equals("large")) {
                System.out.print("x".repeat(YtDlpYoutubeReader.MAX_METADATA_BYTES + 1));
                return;
            }
            if (mode.equals("bad")) {
                System.out.print("private diagnostic");
                System.exit(1);
            }
            if (mode.equals("captions")) {
                System.err.print("warning ".repeat(16_384));
                Files.writeString(Path.of("video.ko.json3"), """
                        {"events":[{"segs":[{"utf8":"남산서울타워에 "},{"utf8":"갔어요"}]},
                        {"segs":[{"utf8":"남산서울타워에 갔어요"}]},{"segs":[{"utf8":"\\n"}]}]}
                        """, StandardCharsets.UTF_8);
            }
            if (mode.equals("captions") || mode.equals("english")) {
                Files.writeString(Path.of("video.en.json3"),
                        "{\"events\":[{\"segs\":[{\"utf8\":\"English fallback\"}]}]}");
            }
            if (mode.equals("bad-caption")) {
                Files.writeString(Path.of("video.ko.json3"), "not JSON");
            }
            System.out.write(("{\"id\":\"abcdefghijk\",\"title\":\"광장시장 여행\","
                    + "\"description\":\"설명에 있는 통인시장\"}").getBytes(StandardCharsets.UTF_8));
            if (mode.equals("partial")) {
                System.exit(1);
            }
        }
    }
}
