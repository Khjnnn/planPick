package dev.planpick.sns;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.config.PlanPickProperties;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class YtDlpYoutubeReaderTest {
    private static final String VIDEO_ID = "abcdefghijk";
    private final AtomicReference<Path> directory = new AtomicReference<>();
    private final AtomicReference<List<String>> command = new AtomicReference<>();
    private final AtomicReference<Process> process = new AtomicReference<>();
    private final List<String> requestedLanguages = new ArrayList<>();

    private YtDlpYoutubeReader reader(String mode, int timeout) {
        return new YtDlpYoutubeReader(new ObjectMapper(), new PlanPickProperties.Youtube("yt-dlp", timeout),
                (args, workdir) -> {
                    directory.set(workdir);
                    command.set(args);
                    String language = args.get(args.indexOf("--sub-langs") + 1);
                    requestedLanguages.add(language);
                    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
                    String classes;
                    try {
                        classes = Path.of(FakeYtDlp.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
                    } catch (Exception e) {
                        throw new IOException(e);
                    }
                    List<String> child = List.of(java, "-cp", classes, FakeYtDlp.class.getName(), mode, language);
                    ProcessBuilder builder = new ProcessBuilder(child).directory(workdir.toFile());
                    // 테스트 JVM 안내 문구가 가짜 yt-dlp의 오류 출력에 섞이지 않게 한다.
                    builder.environment().remove("JAVA_TOOL_OPTIONS");
                    builder.environment().remove("JDK_JAVA_OPTIONS");
                    Process started = builder.start();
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
        assertThat(source.captions()).containsExactly(new SourceText.Cue(210, "남산서울타워에 갔어요"));
        assertThat(command.get()).contains("--ignore-config", "--no-plugin-dirs", "--skip-download", "--no-simulate",
                "--write-subs", "--write-auto-subs", "--sub-format", "json3", "--encoding", "UTF-8",
                "%(.{id,title,description,chapters})j", "%(subtitles)l,%(automatic_captions)l");
        assertThat(requestedLanguages).containsExactly("ko");
        assertThat(source.text()).contains("[챕터]\n03:30 한강카페").containsOnlyOnce("통인시장");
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
        assertThat(requestedLanguages).containsExactly("ko", "en");
    }

    @Test
    void prefersOriginalKoreanAndDoesNotRetryFailedRequests() {
        assertThat(reader("original", 10).read(VIDEO_ID).note()).contains("한국어 자막");
        assertThat(requestedLanguages).containsExactly("ko", "ko-orig");
        requestedLanguages.clear();
        assertThat(reader("partial", 10).read(VIDEO_ID).text()).contains("통인시장");
        assertThat(requestedLanguages).containsExactly("ko");
    }

    @Test
    void failedFallbackStillReturnsMetadata() {
        SourceText source = reader("fallback-error", 10).read(VIDEO_ID);
        assertThat(source.text()).contains("통인시장", "한강카페");
        assertThat(source.note()).contains("자막을 읽지 못해");
        assertThat(requestedLanguages).containsExactly("ko", "en");
    }

    @Test
    void captionTimeIsKeptSeparateFromPlainText() throws Exception {
        var json = new ObjectMapper().readTree("""
                {"events":[{"tStartMs":75432, "segs":[{"utf8":"해변 산책"}]},
                           {"segs":[{"utf8":"카페 방문"}]}]}
                """);
        assertThat(YtDlpYoutubeReader.transcript(json)).isEqualTo("해변 산책\n카페 방문");
        assertThat(YtDlpYoutubeReader.captions(json)).containsExactly(
                new SourceText.Cue(75, "해변 산책"), new SourceText.Cue(-1, "카페 방문"));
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

    @Test
    void failuresAreExplainedByCauseWithoutRawErrorText() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("bot", "로봇 확인");
        expected.put("private", "로그인이 필요한 영상");
        expected.put("members", "로그인이 필요한 영상");
        expected.put("blocked", "연결하지 못했어요");
        expected.put("dns", "연결하지 못했어요");
        expected.put("gone", "삭제됐거나 지역 제한");
        expected.put("region", "삭제됐거나 지역 제한");
        expected.put("limited", "요청이 많아");
        expected.put("odd", "원인은 확인하지 못했어요");
        expected.forEach((mode, cause) -> assertThatThrownBy(() -> reader(mode, 10).read(VIDEO_ID))
                .as(mode)
                .isInstanceOf(SafeFetcher.FetchException.class)
                .hasMessageContaining(cause)
                .hasMessageContaining(YtDlpYoutubeReader.PASTE)
                .hasMessageNotContaining("ERROR")
                .hasMessageNotContaining("/home/")
                .hasMessageNotContaining("/tmp/")
                .hasMessageNotContaining("abcdefghijk"));
        // 다시 시도해도 소용없는 원인에는 재시도 안내를 붙이지 않는다.
        assertThatThrownBy(() -> reader("private", 10).read(VIDEO_ID)).hasMessageNotContaining(YtDlpYoutubeReader.RETRY);
        assertThatThrownBy(() -> reader("bot", 10).read(VIDEO_ID)).hasMessageContaining(YtDlpYoutubeReader.RETRY);
        assertThat(directory.get()).doesNotExist();
    }

    /** 네트워크 없이 stdout/stderr, 파일 생성, 종료코드를 실제 자식 프로세스로 검증한다. */
    public static class FakeYtDlp {
        public static void main(String[] args) throws Exception {
            String mode = args[0];
            String lang = args[1];
            if (mode.equals("timeout")) {
                Thread.sleep(20_000);
                return;
            }
            if (mode.equals("large")) {
                System.out.print("x".repeat(YtDlpYoutubeReader.MAX_METADATA_BYTES + 1));
                return;
            }
            String failure = switch (mode) {
                case "bot" -> "ERROR: [youtube] abcdefghijk: Sign in to confirm you’re not a bot. Use --cookies /home/someone/secret.txt";
                case "private" -> "ERROR: [youtube] abcdefghijk: Private video. Sign in if you've been granted access";
                case "members" -> "ERROR: [youtube] abcdefghijk: Join this channel to get access to members-only content";
                case "blocked" -> "ERROR: [youtube] abcdefghijk: Unable to download API page: HTTP Error 403: Forbidden";
                case "dns" -> "ERROR: Unable to download webpage: <urlopen error [Errno -3] Temporary failure in name resolution>";
                case "gone" -> "ERROR: [youtube] abcdefghijk: Video unavailable. This video has been removed by the uploader";
                case "region" -> "ERROR: [youtube] abcdefghijk: The uploader has not made this video available in your country";
                case "limited" -> "ERROR: [youtube] abcdefghijk: HTTP Error 429: Too Many Requests";
                case "odd" -> "ERROR: something nobody expected at /tmp/private-path";
                default -> null;
            };
            if (failure != null) {
                System.err.print(failure);
                System.exit(1);
            }
            if (mode.equals("bad")) {
                System.out.print("private diagnostic");
                System.exit(1);
            }
            if (mode.equals("captions") || (mode.equals("original") && lang.equals("ko-orig"))) {
                System.err.print("warning ".repeat(16_384));
                Files.writeString(Path.of("video." + lang + ".json3"), """
                        {"events":[{"tStartMs":210730,"segs":[{"utf8":"남산서울타워에 "},{"utf8":"갔어요"}]},
                        {"segs":[{"utf8":"남산서울타워에 갔어요"}]},{"segs":[{"utf8":"\\n"}]}]}
                        """, StandardCharsets.UTF_8);
            }
            if (mode.equals("english") && lang.equals("en")) {
                Files.writeString(Path.of("video.en.json3"),
                        "{\"events\":[{\"segs\":[{\"utf8\":\"English fallback\"}]}]}");
            }
            if (mode.equals("bad-caption")) {
                Files.writeString(Path.of("video.ko.json3"), "not JSON");
            }
            String languages = switch (mode) {
                case "captions", "original" -> "en, ko-orig, en-orig";
                case "english", "partial", "fallback-error" -> "NA,en, en-orig";
                default -> "NA,NA";
            };
            if (mode.equals("fallback-error") && lang.equals("en")) {
                System.exit(1);
            }
            System.out.write(("{\"id\":\"abcdefghijk\",\"title\":\"광장시장 여행\","
                    + "\"description\":\"설명에 있는 통인시장\",\"chapters\":["
                    + "{\"title\":\"통인시장\",\"start_time\":120},{\"title\":\"한강카페\",\"start_time\":210}]}\n"
                    + languages + "\n").getBytes(StandardCharsets.UTF_8));
            if (mode.equals("partial")) {
                System.exit(1);
            }
        }
    }
}
