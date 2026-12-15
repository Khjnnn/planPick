package dev.planpick.place;

import dev.planpick.config.Offline;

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
 * 2026-12-14 확인한 국문 활용매뉴얼 v4.4 기준으로 법정동 시도 코드를 사용한다.
 */
public class TourApiPlaceProvider implements PlaceProvider {

    /** 법정동 시도 코드. 폐기 예정인 areaCode와 다른 코드 체계다. */
    private static final Map<String, String> LDONG_REGION_CODES = Map.ofEntries(
            Map.entry("서울", "11"), Map.entry("인천", "28"), Map.entry("대전", "30"), Map.entry("대구", "27"),
            Map.entry("광주", "29"), Map.entry("부산", "26"), Map.entry("울산", "31"), Map.entry("세종", "36"),
            Map.entry("경기", "41"), Map.entry("강원", "51"), Map.entry("제주", "50"));
    private static final int SEARCH_PAGE_SIZE = 20;
    private static final int MAX_SEARCH_PAGES = 5;

    private static final Map<String, GeoPoint> CITY_CENTERS = Map.of(
            "서울", new GeoPoint(37.5665, 126.9780), "부산", new GeoPoint(35.1796, 129.0756),
            "제주", new GeoPoint(33.4996, 126.5312), "인천", new GeoPoint(37.4563, 126.7052),
            "대구", new GeoPoint(35.8714, 128.6014), "광주", new GeoPoint(35.1595, 126.8526),
            "대전", new GeoPoint(36.3504, 127.3845), "울산", new GeoPoint(35.5384, 129.3114));

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String serviceKey;
    private final Map<String, CachedPlace> cache = new ConcurrentHashMap<>();

    public TourApiPlaceProvider(ObjectMapper mapper, String baseUrl, String serviceKey) {
        this.mapper = mapper;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.serviceKey = serviceKey;
    }

    @Override
    public List<Place> search(PlaceQuery q) {
        Map<String, String> params = new LinkedHashMap<>();
        String city = q.city() == null ? "" : q.city().trim();
        String region = LDONG_REGION_CODES.get(city);
        if (!city.isEmpty() && region == null) {
            throw new IllegalArgumentException("지원하지 않는 TourAPI 지역입니다: " + city);
        }
        if (region != null) {
            params.put("lDongRegnCd", region);
        }
        String typeId = contentTypeId(q.category());
        String operation;
        if (q.keyword().isEmpty()) {
            operation = "areaBasedList2";
            params.put("arrange", "Q");
            if (typeId != null) {
                params.put("contentTypeId", typeId);
            }
        } else {
            operation = "searchKeyword2";
            params.put("keyword", q.keyword());
            // 현행 searchKeyword2 명세에 contentTypeId는 없다. 반환된 유형으로 필터링한다.
        }
        boolean filtered = typeId != null || q.indoorOnly();
        int pageSize = filtered ? SEARCH_PAGE_SIZE : q.limit();
        params.put("numOfRows", String.valueOf(pageSize));
        List<Place> result = new ArrayList<>();
        for (int pageNo = 1; pageNo <= (filtered ? MAX_SEARCH_PAGES : 1); pageNo++) {
            params.put("pageNo", String.valueOf(pageNo));
            ApiPage page = call(operation, params);
            for (JsonNode item : page.items()) {
                String actualType = item.path("contenttypeid").asText();
                if (typeId != null && !typeId.equals(actualType)) {
                    continue;
                }
                Place p = toPlace(item, city);
                if (p != null && (!q.indoorOnly() || p.indoor())) {
                    cache.put(p.id(), new CachedPlace(p, actualType));
                    if (result.stream().noneMatch(existing -> existing.id().equals(p.id()))) {
                        result.add(p);
                    }
                    if (result.size() == q.limit()) {
                        return result;
                    }
                }
            }
            if (page.items().size() < pageSize
                    || (page.totalCount() >= 0 && pageNo * pageSize >= page.totalCount())) {
                break;
            }
        }
        return result;
    }

    @Override
    public Optional<Place> findById(String id) {
        return Optional.ofNullable(cache.get(id)).map(CachedPlace::place);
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
        CachedPlace cached = cache.get(place.id());
        String typeId = cached == null ? contentTypeId(place.category()) : cached.contentTypeId();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("contentId", contentId);
        params.put("contentTypeId", typeId == null ? "12" : typeId);
        JsonNode items = call("detailIntro2", params).items();
        if (!items.elements().hasNext()) {
            return Optional.empty();
        }
        JsonNode item = items.elements().next();
        String[] fields = switch (typeId == null ? "" : typeId) {
            case "12" -> new String[]{"usetime", "restdate"};
            case "14" -> new String[]{"usetimeculture", "restdateculture"};
            case "28" -> new String[]{"usetimeleports", "restdateleports"};
            case "38" -> new String[]{"opentime", "restdateshopping"};
            case "39" -> new String[]{"opentimefood", "restdatefood"};
            case "15" -> new String[]{"playtime", ""}; // usetimefestival은 이용요금이다.
            default -> new String[]{"", ""}; // 체크인·코스 소요시간은 영업시간이 아니다.
        };
        String hours = firstNonBlank(item, fields[0]);
        String rest = firstNonBlank(item, fields[1]);
        return Optional.of(new PlaceDetail(place.id(), hours, rest, "TourAPI detailIntro2"));
    }

    private ApiPage call(String operation, Map<String, String> params) {
        StringBuilder url = new StringBuilder(baseUrl).append('/').append(operation)
                .append("?serviceKey=").append(enc(serviceKey))
                .append("&MobileOS=ETC&MobileApp=PlanPick&_type=json");
        params.forEach((k, v) -> url.append('&').append(k).append('=').append(enc(v)));
        try {
            Offline.check("TourAPI");
            HttpResponse<String> res = http.send(
                    HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(10)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                throw new PlaceSourceException("TourAPI 응답 코드 " + res.statusCode());
            }
            JsonNode response = mapper.readTree(res.body()).path("response");
            String code = response.path("header").path("resultCode").asText();
            if (!"0000".equals(code) && !"00".equals(code)) {
                throw new PlaceSourceException("TourAPI 조회 실패 (결과코드 " + (code.isBlank() ? "없음" : code) + ")");
            }
            JsonNode body = response.path("body");
            if (!body.isObject()) {
                throw new PlaceSourceException("TourAPI 응답에 본문이 없습니다.");
            }
            JsonNode items = body.path("items").path("item");
            // 문서의 배열 형식을 기본으로, 단일 객체와 빈 값도 방어적으로 처리한다.
            if (items.isObject()) {
                items = mapper.createArrayNode().add(items);
            }
            return new ApiPage(items.isArray() ? items : mapper.createArrayNode(), body.path("totalCount").asInt(-1));
        } catch (IOException e) {
            throw new PlaceSourceException("TourAPI 응답을 읽지 못했습니다.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PlaceSourceException("TourAPI 호출이 중단되었습니다", e);
        }
    }

    private static Place toPlace(JsonNode item, String city) {
        String contentId = item.path("contentid").asText("");
        double lat = item.path("mapy").asDouble(Double.NaN);
        double lon = item.path("mapx").asDouble(Double.NaN);
        if (contentId.isEmpty() || !Double.isFinite(lat) || !Double.isFinite(lon)
                || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
            return null;
        }
        PlaceCategory category = category(item.path("contenttypeid").asText(""));
        boolean indoor = category == PlaceCategory.CULTURE || category == PlaceCategory.FOOD
                || category == PlaceCategory.SHOPPING || category == PlaceCategory.CAFE || category == PlaceCategory.HOTEL;
        return new Place(
                "tour-" + contentId,
                item.path("title").asText(),
                city,
                category,
                lat,
                lon,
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
            case "32" -> PlaceCategory.HOTEL;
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
            case HOTEL -> "32";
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

    private record ApiPage(JsonNode items, int totalCount) {
    }

    private record CachedPlace(Place place, String contentTypeId) {
    }
}
