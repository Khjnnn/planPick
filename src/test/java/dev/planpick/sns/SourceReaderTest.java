package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import java.net.URI;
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
            return new SourceText("", "youtube", "제목", "설명과 자막", "한국어 자막을 읽었습니다.");
        });
        SourceText source = reader.read("https://youtu.be/dQw4w9WgXcQ", "사용자 메모");
        assertThat(source.platform()).isEqualTo("youtube");
        assertThat(source.url()).isEqualTo("https://youtu.be/dQw4w9WgXcQ");
        assertThat(source.text()).contains("사용자 메모", "설명과 자막");
        assertThat(source.note()).contains("한국어 자막");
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
