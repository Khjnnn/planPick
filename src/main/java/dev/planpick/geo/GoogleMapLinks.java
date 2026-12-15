package dev.planpick.geo;

import dev.planpick.config.Offline;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.sns.UrlGuard;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 공유 지도 URL에 실제로 들어 있는 장소 핀을 읽는다. 지도 화면 중심(@...)은 방문지로 쓰지 않는다. */
@Component
public class GoogleMapLinks {
    private static final Set<String> MAPS = Set.of("google.com", "www.google.com", "maps.google.com",
            "google.co.jp", "www.google.co.jp", "maps.google.co.jp", "google.co.kr", "www.google.co.kr", "maps.google.co.kr");
    private static final Pattern NAME = Pattern.compile("^/maps/place/([^/]+)");
    private static final String NUMBER = "(-?\\d{1,3}(?:\\.\\d{1,15})?)";
    private static final Pattern POI = Pattern.compile("!3d" + NUMBER + "!4d" + NUMBER + "(?=!|/|$)");
    private static final Pattern PAIR = Pattern.compile("(?:loc:)?\\s*" + NUMBER + "\\s*,\\s*" + NUMBER + "\\s*");
    private static final URI MUNICIPALITIES = URI.create("https://maps.gsi.go.jp/js/muni.js");
    private static final Pattern MUNICIPALITY = Pattern.compile(
            "GSI\\.MUNI_ARRAY\\[\"(\\d{4,5})\"]\\s*=\\s*'\\d+,([^,'\\r\\n]+),\\d+,([^'\\r\\n]+)'");
    private static final String REVERSE = "https://mreversegeocoder.gsi.go.jp/reverse-geocoder/LonLatToAddress?";
    private final ObjectMapper mapper = new ObjectMapper();
    private final UrlGuard guard;
    private final Fetch fetch;
    private Map<String, String> cities;

    @FunctionalInterface
    interface Fetch {
        String get(URI uri, int maxBytes) throws IOException;
    }

    public GoogleMapLinks() {
        this(new UrlGuard(), GoogleMapLinks::request);
    }

    GoogleMapLinks(UrlGuard guard, Fetch fetch) {
        this.guard = guard;
        this.fetch = fetch;
    }

    public Optional<Location> resolve(String url, String countryCode) {
        if (url == null || url.isBlank() || url.length() > 4096 || countryCode == null
                || !countryCode.matches("[A-Z]{2}")) return Optional.empty();
        try {
            URI uri = URI.create(url.strip());
            for (int hop = 0; hop <= 3; hop++) {
                if (!validUri(uri)) return Optional.empty();
                String host = uri.getHost().toLowerCase(Locale.ROOT);
                String path = uri.getRawPath();
                if (MAPS.contains(host) && (path.equals("/maps") || path.startsWith("/maps/")
                        || host.startsWith("maps.") && (path.isEmpty() || path.equals("/")))) {
                    return pin(uri, url.strip(), countryCode);
                }
                boolean shortLink = host.equals("goo.gl") && path.matches("/maps/[a-zA-Z0-9_-]{4,100}/?")
                        || host.equals("maps.app.goo.gl") && path.matches("/[a-zA-Z0-9_-]{4,100}/?");
                if (!shortLink || hop == 3) return Optional.empty();
                // 단축 주소에서 Location 헤더만 읽고 다음 주소의 호스트·경로를 다시 검사한다.
                String next = fetch.get(guard.check(uri.toString()), 0);
                if (next == null || next.isBlank()) return Optional.empty();
                uri = uri.resolve(next);
            }
        } catch (IOException | IllegalArgumentException | UrlGuard.BlockedUrlException ignored) {
            // 호출자는 상호와 주소를 사용한 일반 지명 검색으로 이어갈 수 있다.
        }
        return Optional.empty();
    }

    private static boolean validUri(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == 443) && uri.toString().length() <= 4096;
    }

    private Optional<Location> pin(URI uri, String sourceUrl, String country) {
        String path = URLDecoder.decode(uri.getRawPath(), StandardCharsets.UTF_8);
        if (path.startsWith("/maps/dir")) return Optional.empty();
        Matcher heading = NAME.matcher(path);
        String name = heading.find() ? heading.group(1).strip() : "";
        Matcher marker = POI.matcher(path);
        double lat;
        double lon;
        if (marker.find()) {
            lat = Double.parseDouble(marker.group(1));
            lon = Double.parseDouble(marker.group(2));
            if (marker.find()) return Optional.empty();
        } else {
            String coords = name;
            if (uri.getRawQuery() != null) {
                for (String arg : uri.getRawQuery().split("&")) {
                    if (arg.startsWith("query=") || arg.startsWith("q=")) {
                        coords = URLDecoder.decode(arg.substring(arg.indexOf('=') + 1), StandardCharsets.UTF_8);
                        break;
                    }
                }
            }
            Matcher pair = PAIR.matcher(coords);
            if (!pair.matches()) return Optional.empty();
            lat = Double.parseDouble(pair.group(1));
            lon = Double.parseDouble(pair.group(2));
        }
        if (!GeoSearchService.valid(lat, lon)) return Optional.empty();
        if (name.length() > 160 || PAIR.matcher(name).matches() || name.chars().anyMatch(Character::isISOControl)) {
            name = "";
        }
        String area = country.equals("JP") ? japaneseArea(lat, lon) : "";
        return Optional.of(new Location(name, area, lat, lon, country,
                area.isEmpty() ? "Google 지도" : "Google 지도 · 일본 국토지리원",
                country.equals("JP") ? "Asia/Tokyo" : "", false, sourceUrl));
    }

    /** 지역명만 보완한다. 상호나 원문 URL은 외부 주소 변환 요청에 포함하지 않는다. */
    private String japaneseArea(double lat, double lon) {
        if (lat < 20 || lat > 46 || lon < 122 || lon > 154) return "";
        try {
            String body = fetch.get(guard.check(REVERSE + "lat=" + lat + "&lon=" + lon), 4096);
            var result = mapper.readTree(body).path("results");
            String code = result.path("muniCd").asText("");
            String town = result.path("lv01Nm").asText("").strip();
            if (!code.matches("\\d{4,5}") || town.length() > 80) return "";
            String city = municipality(code);
            String area = (city + " " + town).strip();
            return area.isBlank() ? "" : area + " 일대";
        } catch (IOException | IllegalArgumentException | UrlGuard.BlockedUrlException ignored) {
            return "";
        }
    }

    private synchronized String municipality(String code) {
        if (cities == null) {
            try {
                // 코드표는 문자열만 추출한다. 내려받은 스크립트는 실행하지 않는다.
                Matcher row = MUNICIPALITY.matcher(fetch.get(guard.check(MUNICIPALITIES.toString()), 512 * 1024));
                Map<String, String> result = new HashMap<>();
                while (row.find()) {
                    result.put(row.group(1), row.group(2) + " " + row.group(3).replace('　', ' '));
                }
                cities = Map.copyOf(result);
            } catch (IOException | UrlGuard.BlockedUrlException ignored) {
                return "";
            }
        }
        return cities.getOrDefault(code, "");
    }

    private static String request(URI uri, int maxBytes) throws IOException {
        Offline.check("지도 링크 확인");
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(3500);
        connection.setRequestProperty("User-Agent", "PlanPick/1.0 (https://github.com/Khjnnn/planPick)");
        try {
            int status = connection.getResponseCode();
            if (maxBytes == 0) return status >= 300 && status < 400 ? connection.getHeaderField("Location") : null;
            if (status != 200) throw new IOException();
            try (var in = connection.getInputStream()) {
                byte[] bytes = in.readNBytes(maxBytes + 1);
                if (bytes.length > maxBytes) throw new IOException();
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
