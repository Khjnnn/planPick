package dev.planpick.geo;

import dev.planpick.config.Offline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.planpick.geo.GeoSearchService.Location;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 해외 상호·주변 명소는 Places API (New), 도로명 주소는 Geocoding API v4를 사용한다. */
@Component
public class GooglePlaceSearch {
    private static final String PLACES = "https://places.googleapis.com/v1/places:";
    private static final String ADDRESS = "https://geocode.googleapis.com/v4/geocode/address/";
    private static final String PLACE_FIELDS = "places.id,places.displayName,places.location,places.formattedAddress,"
            + "places.postalAddress.regionCode,places.types,places.businessStatus";
    private static final String ADDRESS_FIELDS = "results.placeId,results.location,results.formattedAddress,"
            + "results.postalAddress.regionCode,results.granularity";
    private static final Set<String> AREA_TYPES = Set.of("route", "intersection", "political", "postal_code",
            "locality", "country", "sublocality", "neighborhood", "administrative_area_level_1");
    private final String key;
    private final ObjectMapper mapper;
    private final Transport transport;

    @FunctionalInterface
    interface Transport {
        HttpResponse<byte[]> send(HttpRequest request) throws IOException, InterruptedException;
    }

    @Autowired
    GooglePlaceSearch(@Value("${GOOGLE_MAPS_SERVER_KEY:}") String key, ObjectMapper mapper) {
        this(key, mapper, httpTransport());
    }

    GooglePlaceSearch(String key, ObjectMapper mapper, Transport transport) {
        this.key = key.strip();
        this.mapper = mapper;
        this.transport = transport;
    }

    private static Transport httpTransport() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        return request -> client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    public boolean configured() {
        return !key.isEmpty() && key.matches("[A-Za-z0-9_-]+");
    }

    boolean matchesKey(String browserKey) {
        return key.equals(browserKey);
    }

    public List<Location> search(String q, String country, String kind, Double lat, Double lon)
            throws IOException, InterruptedException {
        if (!configured() || !overseas(country) || q == null || q.isBlank() || q.length() > 180) return List.of();
        if ("address".equals(kind)) {
            String address = q.replaceFirst("(?iu)[, ]+(?:suite|apt|room|floor|unit|#)\\s*[\\p{L}\\d-]+.*$", "");
            if (address.isBlank()) return List.of();
            var request = HttpRequest.newBuilder(URI.create(ADDRESS + encode(address) + "?regionCode=" + country));
            return fetch(request, country, true, "address|" + country + "|" + address);
        }
        if (!"place".equals(kind)) return List.of();
        ObjectNode body = mapper.createObjectNode().put("textQuery", q).put("regionCode", country)
                .put("languageCode", "ko").put("pageSize", 10);
        if (lat != null && lon != null && GeoSearchService.valid(lat, lon)) {
            circle(body, "locationBias", lat, lon, 20_000);
        }
        return places("searchText", body, country);
    }

    public List<Location> nearby(double lat, double lon, String country) throws IOException, InterruptedException {
        if (!configured() || !overseas(country) || !GeoSearchService.valid(lat, lon)) return List.of();
        ObjectNode body = mapper.createObjectNode().put("regionCode", country).put("languageCode", "ko")
                .put("rankPreference", "DISTANCE").put("maxResultCount", 8);
        body.putArray("includedTypes").add("tourist_attraction").add("museum").add("park").add("art_gallery");
        circle(body, "locationRestriction", lat, lon, 5_000);
        return places("searchNearby", body, country);
    }

    private static boolean overseas(String country) {
        return country != null && country.matches("[A-Z]{2}") && !"KR".equals(country);
    }

    private static void circle(ObjectNode body, String field, double lat, double lon, int radius) {
        // 외부 검색에는 숙소의 정확한 위치 대신 약 100m 단위의 좌표를 사용한다.
        body.putObject(field).putObject("circle").put("radius", radius).putObject("center")
                .put("latitude", Math.round(lat * 1000) / 1000.0)
                .put("longitude", Math.round(lon * 1000) / 1000.0);
    }

    private List<Location> places(String method, ObjectNode body, String country) throws IOException, InterruptedException {
        byte[] json = mapper.writeValueAsBytes(body);
        var request = HttpRequest.newBuilder(URI.create(PLACES + method)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json));
        return fetch(request, country, false, method + "|" + new String(json, java.nio.charset.StandardCharsets.UTF_8));
    }

    // 같은 검색을 짧은 시간에 반복하면(후보 다시 찾기, 같은 이름 재검색) 유료 호출을 다시 하지 않는다.
    // 지도 제공자 약관을 고려해 결과는 메모리에만 10분 동안 둔다.
    private static final long CACHE_NANOS = java.util.concurrent.TimeUnit.MINUTES.toNanos(10);
    private final java.util.LinkedHashMap<String, Cached> recent = new java.util.LinkedHashMap<>();
    private record Cached(long at, List<Location> rows) {}
    private int calls;

    /** 실제로 Google에 보낸 요청 수(캐시 적중 제외). 비용 점검용. */
    public synchronized int calls() {
        return calls;
    }

    private synchronized List<Location> cached(String cacheKey) {
        Cached hit = recent.get(cacheKey);
        if (hit == null || System.nanoTime() - hit.at() > CACHE_NANOS) return null;
        return hit.rows();
    }

    private synchronized void remember(String cacheKey, List<Location> rows) {
        if (recent.size() >= 256) recent.pollFirstEntry();
        recent.put(cacheKey, new Cached(System.nanoTime(), List.copyOf(rows)));
    }

    private List<Location> fetch(HttpRequest.Builder request, String country, boolean geocoding, String cacheKey)
            throws IOException, InterruptedException {
        List<Location> hit = cached(cacheKey);
        if (hit != null) return hit;
        synchronized (this) {
            calls++;
        }
        List<Location> rows = fetchNow(request, country, geocoding);
        remember(cacheKey, rows);
        return rows;
    }

    private List<Location> fetchNow(HttpRequest.Builder request, String country, boolean geocoding)
            throws IOException, InterruptedException {
        Offline.check("Google 지도 검색");
        JsonNode json;
        try {
            var response = transport.send(request.timeout(Duration.ofSeconds(6)).header("X-Goog-Api-Key", key)
                    .header("X-Goog-FieldMask", geocoding ? ADDRESS_FIELDS : PLACE_FIELDS).build());
            if (response.statusCode() != 200) throw new IOException();
            json = mapper.readTree(response.body());
        } catch (IOException e) {
            // 인증 오류 본문과 검색한 주소가 들어간 URI는 전달하지 않는다.
            throw new IOException("Google Maps 검색을 완료하지 못했습니다.");
        }
        if (json == null || !json.isObject() || json.has("error")) throw new IOException();
        JsonNode items = json.path(geocoding ? "results" : "places");
        if (items.isMissingNode()) return List.of();
        if (!items.isArray()) throw new IOException();

        List<Location> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode item : items) {
            // regionCode와 locationBias는 결과를 해당 지역으로 강제하지 않으므로 응답 국가를 재확인한다.
            String code = item.path("postalAddress").path("regionCode").asText("").toUpperCase(Locale.ROOT);
            if (!country.equals(code)) continue;
            JsonNode location = item.path("location");
            double lat = location.path("latitude").asDouble(Double.NaN);
            double lon = location.path("longitude").asDouble(Double.NaN);
            String address = item.path("formattedAddress").asText("").strip();
            String name = geocoding ? address : item.path("displayName").path("text").asText("").strip();
            if (name.isEmpty()) name = address;
            if (name.isEmpty() || !GeoSearchService.valid(lat, lon)) continue;
            String status = item.path("businessStatus").asText("");
            if (status.equals("CLOSED_PERMANENTLY")) continue;
            String id = item.path(geocoding ? "placeId" : "id").asText("");
            if (!id.isBlank() && !seen.add(id)) continue;
            boolean approximate = geocoding ? !"ROOFTOP".equals(item.path("granularity").asText())
                    : status.equals("CLOSED_TEMPORARILY") || areaOnly(item.path("types"));
            String url = "https://www.google.com/maps/search/?api=1&query=" + encode(lat + "," + lon)
                    + (id.isBlank() ? "" : "&query_place_id=" + encode(id));
            result.add(new Location(name, address, lat, lon, code, "Google Maps", "", approximate, url));
        }
        return result;
    }

    private static boolean areaOnly(JsonNode types) {
        for (JsonNode type : types) if (AREA_TYPES.contains(type.asText())) return true;
        return false;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
