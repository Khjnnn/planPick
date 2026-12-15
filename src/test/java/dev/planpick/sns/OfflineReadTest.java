package dev.planpick.sns;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.config.Offline;
import dev.planpick.config.PlanPickProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** E02: 오프라인이면 링크를 열지 않고 yt-dlp 프로세스도 띄우지 않으며, 붙여넣기로 이어가는 길을 알려 준다. */
class OfflineReadTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void on() {
        System.setProperty(Offline.PROPERTY, "true");
    }

    @AfterEach
    void off() {
        System.clearProperty(Offline.PROPERTY);
    }

    @Test
    void linksAndVideosAreNotReadAndYtDlpIsNotStarted() {
        AtomicInteger started = new AtomicInteger();
        var youtube = new YtDlpYoutubeReader(mapper, new PlanPickProperties.Youtube("yt-dlp", 10),
                (command, directory) -> {
                    started.incrementAndGet();
                    throw new IOException("started");
                });
        var video = assertThrows(SafeFetcher.FetchException.class, () -> youtube.read("dQw4w9WgXcQ"));
        assertTrue(video.getMessage().startsWith("오프라인 모드라 유튜브를 읽지 않았어요."), video.getMessage());
        assertTrue(video.getMessage().contains("붙여넣으면"));
        assertEquals(0, started.get());

        AtomicInteger lookups = new AtomicInteger();
        var guard = new UrlGuard(host -> {
            lookups.incrementAndGet();
            throw new java.net.UnknownHostException(host);
        });
        var page = assertThrows(SafeFetcher.FetchException.class,
                () -> new SafeFetcher(guard).fetch("https://blog.naver.com/someone/123"));
        assertThrows(UrlGuard.BlockedUrlException.class, () -> guard.check("https://example.com/"));
        assertEquals(0, lookups.get(), "오프라인에서 DNS 조회를 했어요");
        assertTrue(page.getMessage().startsWith("오프라인 모드라 링크를 열지 않았어요."), page.getMessage());
    }

    @Test
    void pastedTextStillWorksWithALink() {
        var reader = new SourceReader(new SafeFetcher(new UrlGuard()),
                new YtDlpYoutubeReader(mapper, new PlanPickProperties.Youtube("yt-dlp", 10), (c, d) -> {
                    throw new AssertionError("yt-dlp started");
                }));
        var text = reader.read("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "해운대 여름식당 고등어 정식");
        assertTrue(text.text().contains("여름식당"));
    }
}
