package dev.planpick.route;

import dev.planpick.domain.GeoPoint;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** 실제 길찾기는 지도 앱에 맡긴다. 카카오맵과 구글 지도 길찾기 링크를 만든다. */
public final class DeepLinks {

    private DeepLinks() {
    }

    public static String kakao(String fromName, GeoPoint from, String toName, GeoPoint to) {
        String dest = enc(toName) + "," + to.lat() + "," + to.lon();
        if (from == null) {
            return "https://map.kakao.com/link/to/" + dest;
        }
        return "https://map.kakao.com/link/from/" + enc(fromName) + "," + from.lat() + "," + from.lon() + "/to/" + dest;
    }

    public static String google(GeoPoint from, GeoPoint to, TransportMode mode) {
        String travel = switch (mode) {
            case WALK -> "walking";
            case TRANSIT -> "transit";
            case TAXI -> "driving";
        };
        String origin = from == null ? "" : "&origin=" + from.lat() + "," + from.lon();
        return "https://www.google.com/maps/dir/?api=1" + origin + "&destination=" + to.lat() + "," + to.lon()
                + "&travelmode=" + travel.toLowerCase(Locale.ROOT);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null || s.isBlank() ? "출발지" : s.replace(",", " "), StandardCharsets.UTF_8)
                .replace("+", "%20");
    }
}
