package dev.planpick.geo;

import dev.planpick.sns.UrlGuard;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class GoogleMapLinksTest {
    private static final UrlGuard PUBLIC = new UrlGuard(host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")});
    private static final String SHORT = "https://goo.gl/maps/testLink123";
    private static final String PIN = "https://www.google.com/maps/place/%E5%8D%9A%E5%A4%9A+Cafe/@33.59,130.41,17z/"
            + "data=!3m2!1s0x123:0x456!8m2!3d33.5906298!4d130.4211349!16s%2Fg%2Fexample?entry=tts";

    @Test
    void followsOnlyMapRedirectsUsesThePinAndLabelsTheJapaneseArea() {
        List<String> requested = new ArrayList<>();
        GoogleMapLinks links = new GoogleMapLinks(PUBLIC, (uri, cap) -> {
            requested.add(uri.toString());
            if (uri.toString().equals(SHORT)) return "https://maps.app.goo.gl/example?g_st=ic";
            if (uri.getHost().equals("maps.app.goo.gl")) return PIN;
            if (uri.getHost().equals("mreversegeocoder.gsi.go.jp")) {
                return "{\"results\":{\"muniCd\":\"40132\",\"lv01Nm\":\"博多駅中央街\"}}";
            }
            if (uri.getHost().equals("maps.gsi.go.jp")) return "GSI.MUNI_ARRAY[\"40132\"] = '40,福岡県,40132,福岡市　博多区';";
            throw new AssertionError("Unexpected target " + uri);
        });
        var match = links.resolve(SHORT, "JP").orElseThrow();
        assertThat(match.lat()).isEqualTo(33.5906298);
        assertThat(match.lon()).isEqualTo(130.4211349);
        assertThat(match.name()).isEqualTo("博多 Cafe");
        assertThat(match.address()).isEqualTo("福岡県 福岡市 博多区 博多駅中央街 일대");
        assertThat(match.source()).contains("일본 국토지리원");
        assertThat(match.url()).isEqualTo(SHORT);
        assertThat(match.approximate()).isFalse();
        assertThat(requested).hasSize(4);
        assertThat(requested.get(2)).endsWith("?lat=33.5906298&lon=130.4211349");
        assertThat(links.resolve(PIN, "JP")).contains(new GeoSearchService.Location(
                match.name(), match.address(), match.lat(), match.lon(), "JP", match.source(), match.timezone(), false, PIN));
        assertThat(requested).hasSize(5);
    }

    @Test
    void failedReverseLookupPreservesTheExactPinAndOriginalLink() {
        GoogleMapLinks links = new GoogleMapLinks(PUBLIC, (uri, cap) -> {
            if (uri.toString().equals(SHORT)) return PIN;
            throw new IOException();
        });
        var match = links.resolve(SHORT, "JP").orElseThrow();
        assertThat(match.address()).isEmpty();
        assertThat(match.lon()).isEqualTo(130.4211349);
        assertThat(match.url()).isEqualTo(SHORT);
        assertThat(match.source()).isEqualTo("Google 지도");
    }

    @Test
    void acceptsExplicitSearchCoordinatesButRejectsCameraCenterAndAmbiguousRoutes() {
        GoogleMapLinks links = new GoogleMapLinks(PUBLIC, (uri, cap) -> { throw new AssertionError(); });
        assertThat(links.resolve("https://maps.google.com/?q=48.853%2C2.349", "FR").orElseThrow().lon())
                .isEqualTo(2.349);
        assertThat(links.resolve("https://www.google.com/maps/search/?api=1&query=-33.87,151.2", "AU")
                .orElseThrow().lat()).isEqualTo(-33.87);
        for (String path : List.of("/@35.0,139.0,17z", "/place/Museum/@35,139,17z", "/?center=35,139",
                "/dir/Paris/London/data=!3d40!4d3", "/place/test/data=!3d40!4d3!3d45!4d2", "/?q=-91,180")) {
            assertThat(links.resolve("https://www.google.com/maps" + path, "FR")).isEmpty();
        }
    }

    @Test
    void neverFetchesForeignRedirectsOrPrivateAddresses() {
        for (String bad : List.of("http://goo.gl/maps/example", "https://goo.gl:80/maps/example",
                "https://example.com/maps/place/test/data=!3d40!4d3", "https://maps.app.goo.gl.evil.example/aaaa",
                "https://user@goo.gl/maps/abcd", "https://goo.gl/other/abcd", "https://www.google.com/url?q=abc",
                "https://127.0.0.1/maps?q=1,2")) {
            List<String> seen = new ArrayList<>();
            var links = new GoogleMapLinks(PUBLIC, (uri, cap) -> { seen.add(uri.toString()); return bad; });
            assertThat(links.resolve(bad, "JP")).isEmpty();
            assertThat(links.resolve(SHORT, "JP")).isEmpty();
            assertThat(seen).containsExactly(SHORT);
        }
        var privateRedirect = new GoogleMapLinks(new UrlGuard(host ->
                new InetAddress[]{InetAddress.getByName(host.equals("goo.gl") ? "93.184.216.34" : "127.0.0.1")}),
                (uri, cap) -> {
                    assertThat(uri.toString()).isEqualTo(SHORT);
                    return "https://maps.app.goo.gl/example";
                });
        assertThat(privateRedirect.resolve(SHORT, "JP")).isEmpty();
        var calls = new AtomicInteger();
        var loop = new GoogleMapLinks(PUBLIC, (uri, cap) -> { calls.incrementAndGet(); return SHORT; });
        assertThat(loop.resolve(SHORT, "JP")).isEmpty();
        assertThat(calls.get()).isEqualTo(3);
    }
}
