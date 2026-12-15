package dev.planpick.geo;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.config.Offline;
import dev.planpick.weather.OpenMeteoWeatherProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * E02: planpick.offline=true 에서는 각 외부 호출 지점이 전송 계층을 부르기 전에 멈춘다.
 * 전송 계층을 가짜로 바꿀 수 있는 곳은 호출 횟수가 0인지 센다. 실제 소켓 시도 0건은
 * qa/reliability/offline/check.py 가 집계용 프록시로 따로 관측한다.
 */
class OfflineGuardTest {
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
    void locationSearchSendsNothingAndTellsTheBrowserToSkipMaps() {
        AtomicInteger sent = new AtomicInteger();
        var google = new GooglePlaceSearch("server-key", mapper, request -> {
            sent.incrementAndGet();
            throw new IOException("sent");
        });
        var client = new GeoClient(mapper);
        var service = new GeoSearchService(client, "kakao-rest", "https://photon.example", google,
                new JapaneseAddressLookup(client), "kakao-js", "google-js");

        assertThrows(GeoSearchService.Unavailable.class, () -> service.search("해운대", "KR", "place", null, null));
        assertThrows(GeoSearchService.Unavailable.class, () -> service.search("博多駅", "JP", "place", null, null));
        assertThrows(Offline.OfflineException.class, () -> google.nearby(33.59, 130.42, "JP"));
        assertThrows(Offline.OfflineException.class, () -> client.get("https://photon.example/api?q=x", ""));
        assertEquals(0, sent.get());
        var config = service.mapConfig();
        assertTrue(config.offline());
        assertEquals("", config.kakaoJsKey());
        assertEquals("", config.googleJsKey());
        assertFalse(config.kakaoSearch() || config.googleSearch());
    }

    @Test
    void shortMapLinksAreNotFollowedOrEvenLookedUp() {
        AtomicInteger lookups = new AtomicInteger(), fetches = new AtomicInteger();
        var links = new GoogleMapLinks(new dev.planpick.sns.UrlGuard(host -> {
            lookups.incrementAndGet();
            throw new java.net.UnknownHostException(host);
        }), (uri, max) -> {
            fetches.incrementAndGet();
            throw new IOException("fetched");
        });
        assertTrue(links.resolve("https://maps.app.goo.gl/AbCdEf123", "JP").isEmpty());
        assertEquals(0, lookups.get());
        assertEquals(0, fetches.get());
    }

    @Test
    void weatherIsSkipped() {
        var weather = new OpenMeteoWeatherProvider(mapper, "https://api.open-meteo.com/v1/forecast");
        var today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        assertTrue(weather.forecast(new dev.planpick.domain.GeoPoint(35.16, 129.16), today, today.plusDays(1)).isEmpty());
    }

    @Test
    void claudeIsOffEvenWithACredential() {
        // 자격 증명 유무와 관계없이 오프라인이면 Claude를 부르지 않는다.
        assertFalse(new dev.planpick.config.ClaudeGateway(null).available());
    }
}
