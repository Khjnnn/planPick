package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceReaderTest {
    private final SafeFetcher failingFetcher = new SafeFetcher(new UrlGuard()) {
        @Override
        public Page fetch(String url) {
            throw new FetchException("HTTP 403");
        }
    };

    @Test
    void youtubeUsesVideoReaderAndPreservesNoteAndPastedInput() {
        SourceReader reader = new SourceReader(failingFetcher, id -> {
            assertThat(id).isEqualTo("dQw4w9WgXcQ");
            return new SourceText("", "youtube", "제목", "설명과 자막", "한국어 자막을 읽었습니다.",
                    List.of(new SourceText.Cue(100, "자막")));
        });
        SourceText source = reader.read("https://youtu.be/dQw4w9WgXcQ", "사용자 메모");
        assertThat(source.platform()).isEqualTo("youtube");
        assertThat(source.url()).isEqualTo("https://youtu.be/dQw4w9WgXcQ");
        assertThat(source.text()).contains("사용자 메모", "설명과 자막");
        assertThat(source.note()).contains("한국어 자막");
        assertThat(source.captions()).containsExactly(new SourceText.Cue(100, "자막"));
    }

    @Test
    void unavailableYoutubeStillUsesPastedText() {
        SourceReader reader = new SourceReader(failingFetcher, id -> { throw new SafeFetcher.FetchException("없음"); });
        SourceText source = reader.read("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "광장시장");
        assertThat(source.text()).isEqualTo("광장시장");
        assertThat(source.platform()).isEqualTo("youtube");
        assertThat(source.note()).contains("붙여넣은 내용");
        assertThatThrownBy(() -> reader.read("https://youtu.be/dQw4w9WgXcQ", ""))
                .isInstanceOf(SafeFetcher.FetchException.class);
    }

    @Test
    void failedWebFetchStillUsesPastedText() {
        SourceReader reader = new SourceReader(failingFetcher, id -> null);
        assertThat(reader.read("https://www.instagram.com/p/example/", "광장시장").text()).isEqualTo("광장시장");
    }

    @Test
    void stripsInstagramTrackingAndReadsQuotedMultilineMetadataWithoutExtraRequests() {
        List<String> calls = new ArrayList<>();
        String caption = "🚩은빛국수\n📍경남 양산시 달빛로14번길 1-2\n⏰11:00 - 22:00";
        SourceReader reader = instagramReader(calls, """
                <meta property="og:title" content="Instagram의 글쓴이님 : &quot;%s&quot;">
                <meta property="og:description" content="132 likes, 55 comments - foodie - May 7, 2026: &quot;%s&quot;. ">
                """.formatted(caption, caption), "");
        SourceText source = reader.read("https://www.instagram.com/reel/ABC-d_12/?utm_source=share&avpt=123==", "");
        assertThat(calls).containsExactly("https://www.instagram.com/reel/ABC-d_12/");
        assertThat(source.platform()).isEqualTo("instagram");
        assertThat(source.text()).isEqualTo(caption);
        assertThat(source.title()).isEqualTo("🚩은빛국수");
        assertThat(source.note()).contains("공개 캡션");
    }

    @Test
    void fallsBackToPublicCaptionedEmbedAndKeepsLineBreaksWithoutComments() {
        List<String> calls = new ArrayList<>();
        SourceReader reader = instagramReader(calls, "<meta name='description' content='여기…'>", """
                <div class="Caption"><a class="CaptionUsername">writer</a><br>🚩한강카페<br>📍서울 산책로 53<br>⏰09:00~17:00
                <div class="CaptionComments">🚩다른식당</div></div>
                """);
        SourceText source = reader.read("https://instagram.com/demo/p/ABC_123/?tracking=test", "");
        assertThat(calls).containsExactly("https://www.instagram.com/p/ABC_123/",
                "https://www.instagram.com/p/ABC_123/embed/captioned/");
        assertThat(source.text()).isEqualTo("🚩한강카페\n📍서울 산책로 53\n⏰09:00~17:00");
    }

    @Test
    void doesNotMistakeLoginMetadataForAPostAndCanUsePastedText() {
        SourceReader reader = instagramReader(new ArrayList<>(),
                "<meta name='description' content='Log in to see photos and videos from your friends'>", "");
        String link = "https://www.instagram.com/reel/ABC12/";
        assertThatThrownBy(() -> reader.read(link, "")).isInstanceOf(SafeFetcher.FetchException.class)
                .hasMessageContaining("붙여넣으면 이어서 진행");
        assertThat(reader.read(link, "🚩한강카페").text()).isEqualTo("🚩한강카페");
        assertThat(reader.read("잘못된 링크", "🚩한강카페").text()).isEqualTo("🚩한강카페");
    }

    @Test
    void rejectsUnsupportedInstagramPathsAndPortsBeforeRequestingAPage() {
        List<String> calls = new ArrayList<>();
        SourceReader reader = instagramReader(calls, "", "");
        for (String invalid : List.of("https://instagram.com/reel/ab12/hijack", "https://instagram.com:8080/p/test/",
                "ftp://instagram.com/p/ab12/", "https://user@instagram.com/reel/ABC12/")) {
            assertThatThrownBy(() -> reader.read(invalid, "")).isInstanceOf(SafeFetcher.FetchException.class);
        }
        assertThat(calls).isEmpty();
    }

    private static SourceReader instagramReader(List<String> calls, String page, String embed) {
        return new SourceReader(new SafeFetcher(new UrlGuard()) {
            @Override
            public Page fetch(String url) {
                calls.add(url);
                return new Page(url, "text/html", url.endsWith("embed/captioned/") ? embed : page);
            }
        }, id -> null);
    }

    @Test
    void pastedTextSurvivesLongAutomaticTranscript() {
        SourceReader reader = new SourceReader(failingFetcher,
                id -> new SourceText("", "youtube", "", "x".repeat(SourceText.MAX_CHARS), "안내"));
        assertThat(reader.read("https://youtu.be/dQw4w9WgXcQ", "광장시장").text())
                .contains("광장시장").hasSize(SourceText.MAX_CHARS);
    }

    @Test
    void spoofedHostsAndUnsupportedYoutubePathsNeverReachVideoReader() {
        AtomicBoolean called = new AtomicBoolean();
        SourceReader reader = new SourceReader(failingFetcher, id -> { called.set(true); return null; });
        assertThatThrownBy(() -> reader.read("https://notyoutube.com/watch?v=dQw4w9WgXcQ", ""))
                .isInstanceOf(SafeFetcher.FetchException.class);
        assertThat(called).isFalse();
        for (String url : new String[]{"https://www.youtube.com/shorts/", "https://www.youtube.com/watchmore?v=dQw4w9WgXcQ",
                "ftp://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://www.youtube.com:8443/watch?v=dQw4w9WgXcQ",
                "https://user@www.youtube.com/watch?v=dQw4w9WgXcQ"}) {
            assertThat(SourceReader.youtubeId(URI.create(url))).as(url).isEmpty();
        }
        assertThat(SourceReader.youtubeId(URI.create("https://m.youtube.com/live/dQw4w9WgXcQ")))
                .contains("dQw4w9WgXcQ");
    }
}
