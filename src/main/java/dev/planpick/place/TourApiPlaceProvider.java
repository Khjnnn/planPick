package dev.planpick.place;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 한국관광공사 국문 관광정보 서비스(TourAPI, 공공데이터포털) 기반 장소 출처.
 *
 * <p>공공데이터포털에서 받은 "Decoding" 서비스 키를 {@code TOUR_API_KEY} 로 넣으면 켜진다.
 * 오퍼레이션 이름과 응답 필드는 2025년 KorService2 문서 기준이며, 키를 받은 뒤 실제 응답으로 한 번 확인해야 한다.
 */
public class TourApiPlaceProvider implements PlaceProvider {

    /** 광역시·도 지역 코드. */
    private static final Map<String, String> AREA_CODES = Map.ofEntries(
            Map.entry("서울", "1"), Map.entry("인천", "2"), Map.entry("대전", "3"), Map.entry("대구", "4"),
            Map.entry("광주", "5"), Map.entry("부산", "6"), Map.entry("울산", "7"), Map.entry("세종", "8"),
            Map.entry("경기", "31"), Map.entry("강원", "32"), Map.entry("제주", "39"));

    private static final Map<String, GeoPoint> CITY_CENTERS = Map.of(
            "서울", new GeoPoint(37.5665, 126.9780), "부산", new GeoPoint(35.1796, 129.0756),
            "제주", new GeoPoint(33.4996, 126.5312), "인천", new GeoPoint(37.4563, 126.7052),
            "대구", new GeoPoint(35.8714, 128.6014), "광주", new GeoPoint(35.1595, 126.8526),
            "대전", new GeoPoint(36.3504, 127.3845), "울산", new GeoPoint(35.5384, 129.3114));

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String serviceKey;
    private final Map<String, Place> cache = new ConcurrentHashMap<>();

    public TourApiPlaceProvider(ObjectMapper mapper, String baseUrl, String serviceKey) {
        this.mapper = mapper;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.serviceKey = serviceKey;
    }

    @Override
    public List<Place> search(PlaceQuery q) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("numOfRows", String.valueOf(q.limit()));
        params.put("pageNo", "1");
        String area = AREA_CODES.get(q.city() == null ? "" : q.city().trim());
        if (area != null) {
            params.put("areaCode", area);
        }
        String typeId = contentTypeId(q.category());
        if (typeId != null) {
            params.put("contentTypeId", typeId);
        }
        String operation;
        if (q.keyword().isEmpty()) {
            operation = "areaBasedList2";
            params.put("arrange", "Q");
        } else {
            operation = "searchKeyword2";
            params.put("keyword", q.keyword());
        }
        JsonNode items = call(operation, params);
        List<Place> result = new ArrayList<>();
        for (JsonNode item : items) {
            Place p = toPlace(item, q.city());
            if (p != null && (!q.indoorOnly() || p.indoor())) {
                cache.put(p.id(), p);
                result.add(p);
            }
        }
        return result;
    }

    @Override
    public Optional<Place> findById(String id) {
        return Optional.ofNullable(cache.get(id));
    }

    @Override
    public Optional<GeoPoint> cityCenter(String city) {
        return Optional.ofNullable(city == null ? null : CITY_CENTERS.get(city.trim()));
    }

    /** 휴무일·이용 시간 원문(detailIntro2). 분류마다 필드 이름이 다르다. */
    public Optional<PlaceDetail> detail(Place place) {
        if (!place.id().startsWith("tour-")) {
            return Optional.empty();
        }
        String contentId = place.id().substring("tour-".length());
        String typeId = contentTypeId(place.category());
        Map<String, String> params = new LinkedHashMap<>();
        params.put("contentId", contentId);
        params.put("contentTypeId", typeId == null ? "12" : typeId);
        JsonNode items = call("detailIntro2", params);
        if (!items.elements().hasNext()) {
            return Optional.empty();
        }
        JsonNode item = items.elements().next();
        String hours = firstNonBlank(item, "opentimefood", "usetime", "usetimeculture", "opentime", "usetimeleports");
        String rest = firstNonBlank(item, "restdatefood", "restdate", "restdateculture", "restdateshopping", "restdateleports");
        return Optional.of(new PlaceDetail(place.id(), hours, rest, "TourAPI detailIntro2"));
    }

    private JsonNode call(String operation, Map<String, String> params) {
        StringBuilder url = new StringBuilder(baseUrl).append('/').append(operation)
                .append("?serviceKey=").append(enc(serviceKey))
                .append("&MobileOS=ETC&MobileApp=PlanPick&_type=json");
        params.forEach((k, v) -> url.append('&').append(k).append('=').append(enc(v)));
        try {
            HttpResponse<String> res = http.send(
                    HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(10)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                throw new PlaceSourceException("TourAPI 응답 코드 " + res.statusCode());
            }
            JsonNode items = mapper.readTree(res.body()).path("response").path("body").path("items").path("item");
            // 결과가 없으면 items 가 빈 문자열로 오고, 하나면 배열이 아닌 객체로 올 수 있다.
            if (items.isObject()) {
                return mapper.createArrayNode().add(items);
            }
            return items.isArray() ? items : mapper.createArrayNode();
        } catch (IOException e) {
            throw new PlaceSourceException("TourAPI 호출 실패: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PlaceSourceException("TourAPI 호출이 중단되었습니다", e);
        }
    }

    private static Place toPlace(JsonNode item, String city) {
        String contentId = item.path("contentid").asText("");
        if (contentId.isEmpty() || item.path("mapy").asText("").isEmpty()) {
            return null;
        }
        PlaceCategory category = category(item.path("contenttypeid").asText(""));
        boolean indoor = category == PlaceCategory.CULTURE || category == PlaceCategory.FOOD
                || category == PlaceCategory.SHOPPING || category == PlaceCategory.CAFE;
        return new Place(
                "tour-" + contentId,
                item.path("title").asText(),
                city,
                category,
                item.path("mapy").asDouble(),
                item.path("mapx").asDouble(),
                indoor,
                category == PlaceCategory.FOOD ? 60 : 75,
                null, null, null,
                List.of(item.path("addr1").asText("")),
                "tourapi");
    }

    private static PlaceCategory category(String contentTypeId) {
        return switch (contentTypeId) {
            case "14" -> PlaceCategory.CULTURE;
            case "28" -> PlaceCategory.NATURE;
            case "38" -> PlaceCategory.SHOPPING;
            case "39" -> PlaceCategory.FOOD;
            default -> PlaceCategory.ATTRACTION;
        };
    }

    private static String contentTypeId(PlaceCategory category) {
        if (category == null) {
            return null;
        }
        return switch (category) {
            case CULTURE -> "14";
            case FOOD, CAFE -> "39";
            case SHOPPING -> "38";
            case NATURE -> "28";
            case ATTRACTION, NIGHTVIEW -> "12";
        };
    }

    private static String firstNonBlank(JsonNode item, String... fields) {
        for (String f : fields) {
            String v = item.path(f).asText("").replaceAll("<br\\s*/?>", " ").trim();
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }
}
