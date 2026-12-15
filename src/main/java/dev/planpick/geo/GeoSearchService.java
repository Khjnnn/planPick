package dev.planpick.geo;

import dev.planpick.config.Offline;

import com.fasterxml.jackson.databind.JsonNode;
import dev.planpick.domain.GeoPoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class GeoSearchService {
    private static final Pattern ROAD = Pattern.compile("(?:^|\\s)(\\S+[로길])\\s+(\\d+(?:-\\d+)?)(?=\\s|$|[,()])");
    private static final Map<String, String> PROVINCES = Map.of(
            "경남", "경상남도", "경북", "경상북도", "전남", "전라남도", "전북", "전북특별자치도",
            "충남", "충청남도", "충북", "충청북도", "강원", "강원특별자치도", "경기", "경기도");
    private static final Set<String> CITY_TYPES = Set.of("city", "state", "county", "district", "locality");
    private final GeoClient client;
    private final String kakaoKey;
    private final String photonBase;
    private final GooglePlaceSearch google;
    private final JapaneseAddressLookup japan;
    private final MapConfig maps;

    /** 브라우저 SDK에 쓰는 공개 키만 반환한다. 인증용 서버 키는 직렬화하지 않는다. */
    public record MapConfig(String kakaoJsKey, String googleJsKey, boolean kakaoSearch, boolean googleSearch,
                            boolean offline) {}

    MapConfig mapConfig() {
        return maps;
    }

    GeoSearchService(GeoClient client, @Value("${KAKAO_REST_API_KEY:}") String kakaoKey,
                     @Value("${PHOTON_BASE_URL:https://photon.komoot.io}") String photonBase,
                     GooglePlaceSearch google, JapaneseAddressLookup japan,
                     @Value("${KAKAO_JS_KEY:}") String kakaoJsKey,
                     @Value("${GOOGLE_MAPS_JS_KEY:}") String googleJsKey) {
        this.client = client;
        this.kakaoKey = kakaoKey.strip();
        this.google = google;
        this.japan = japan;
        String kakaoBrowser = browserKey(kakaoJsKey);
        String googleBrowser = browserKey(googleJsKey);
        // Places 결과는 Google 지도에서만 표시할 수 있다. 브라우저 키가 없으면 기존 검색을 쓴다.
        boolean offline = Offline.on();
        // 오프라인이면 브라우저에 지도 키를 주지 않아 SDK와 타일도 요청하지 않게 한다.
        this.maps = offline ? new MapConfig("", "", false, false, true)
                : new MapConfig(kakaoBrowser, googleBrowser, !this.kakaoKey.isEmpty(),
                !googleBrowser.isEmpty() && google.configured(), false);
        this.photonBase = photonBase.replaceFirst("/+$", "");
    }

    private String browserKey(String raw) {
        String key = raw.strip();
        return key.isEmpty() || key.equals(kakaoKey) || google.matchesKey(key) ? "" : key;
    }

    boolean usesProvider(String country) {
        return "KR".equals(country) ? maps.kakaoSearch() : country.matches("[A-Z]{2}") && maps.googleSearch();
    }

    public record Location(String name, String address, double lat, double lon, String countryCode,
                           String source, String timezone, boolean approximate, String url) {
        Location(String name, String address, double lat, double lon, String countryCode,
                 String source, String timezone, boolean approximate) {
            this(name, address, lat, lon, countryCode, source, timezone, approximate, "");
        }

        public Location forReview() {
            return approximate ? this : new Location(name, address, lat, lon, countryCode, source, timezone, true, url);
        }
    }

    public List<Location> nearby(double lat, double lon, String country) {
        country = country.strip().toUpperCase(Locale.ROOT);
        if (country.equals("WORLD")) country = "";
        if (!valid(lat, lon) || !country.isEmpty() && !country.matches("[A-Z]{2}"))
            throw new IllegalArgumentException("숙소 위치와 국가를 확인해 주세요.");
        if (usesProvider(country)) {
            try {
                lat = Math.round(lat * 1000) / 1000.0;
                lon = Math.round(lon * 1000) / 1000.0;
                var items = country.equals("KR")
                        ? kakaoResults("https://dapi.kakao.com/v2/local/search/category.json?category_group_code=AT4"
                                + "&x=" + lon + "&y=" + lat + "&radius=5000&size=8&sort=distance", false)
                        : google.nearby(lat, lon, country);
                if (!items.isEmpty()) return items;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Unavailable();
            } catch (IOException ignored) {
                // 검색 할당량 소진 시에도 주변 명소를 표시할 수 있도록 공개 자료로 이어간다.
            }
        }
        return WikipediaNearby.search(client, new GeoPoint(lat, lon), country);
    }

    // 링크의 상호·주소와 직접 검색 모두 같은 공급자를 사용한다. 공개 자료 조회는 호출자가 결정한다.
    List<Location> preferred(String q, String country, String kind, Double lat, Double lon) {
        if (!usesProvider(country) || q.isBlank() || q.length() > 180) return List.of();
        try {
            if (country.equals("KR")) return kakao(q, kind.equals("address") || ROAD.matcher(q).find(), lat, lon);
            var items = google.search(q, country, kind, lat, lon);
            if (!country.equals("JP") || !kind.equals("address")) return items;
            return JapaneseAddressLookup.lot(q)
                    .map(lot -> items.stream().map(p -> lot.matches(p) ? p : p.forReview()).toList())
                    .orElse(items);
        } catch (IOException ignored) {
            return List.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable();
        }
    }

    public List<Location> search(String q, String country, String kind, Double lat, Double lon) {
        q = q.strip().replaceAll("\\s+", " ");
        country = country.strip().toUpperCase(Locale.ROOT);
        if (q.isBlank() || q.length() > 180) throw new IllegalArgumentException("검색어를 1~180자로 입력해 주세요.");
        if (!country.matches("(?:|WORLD|[A-Z]{2})") || !Set.of("place", "city", "address").contains(kind))
            throw new IllegalArgumentException("여행 지역과 위치 검색 유형을 확인해 주세요.");
        if ((lat == null) != (lon == null) || (lat != null && !valid(lat, lon)))
            throw new IllegalArgumentException("위도와 경도를 함께 확인해 주세요.");

        // 층·호수와 투숙 정보는 건물 좌표를 찾는 데 필요하지 않다.
        Matcher address = ROAD.matcher(q);
        if (country.equals("KR") && address.find()) q = q.substring(0, address.end(2));
        if (country.equals("JP") && !kind.equals("city")) {
            q = JapaneseAddressLookup.withoutAccess(q);
            if (JapaneseAddressLookup.lot(q).filter(lot -> lot.house() != null).isPresent()) kind = "address";
        }
        try {
            try {
                if (kind.equals("city")) {
                    var cities = cities(q, country);
                    // 두 글자 검색은 정확히 일치하는 지명만 반환한다. '교토 시' 같은 표기도 확인한다.
                    if (cities.isEmpty() && !country.equals("KR") && q.matches("[가-힣]{2}")) {
                        cities = cities(q + " 시", country);
                    }
                    if (!cities.isEmpty()) return cities;
                } else {
                    var places = preferred(q, country, kind, lat, lon);
                    if (!places.isEmpty()) return LocationRanking.search(places, q, lat, lon);
                    if (country.equals("JP")) {
                        var point = japan.locate(q);
                        if (point.isPresent()) return List.of(point.get());
                    }
                }
            } catch (IOException ignored) {
                // 키 미승인, 할당량 초과, 일시 장애 시에도 공개 지도에서 다시 찾을 수 있다.
            }
            var places = photon(q, country, kind, lat, lon);
            return kind.equals("city") ? places : LocationRanking.search(places, q, lat, lon);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable();
        } catch (IOException e) {
            throw new Unavailable();
        }
    }

    List<Location> fallbackName(String name, String country) {
        try {
            return photon(name, country, "place", null, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable();
        } catch (IOException e) {
            throw new Unavailable();
        }
    }

    private List<Location> cities(String q, String country) throws IOException, InterruptedException {
        String url = "https://geocoding-api.open-meteo.com/v1/search?language=ko&count=10&name=" + encode(q)
                + (country.length() == 2 ? "&countryCode=" + country : "");
        List<Location> cities = new ArrayList<>();
        for (JsonNode item : client.get(url, "").path("results")) {
            String feature = text(item, "feature_code");
            if (!feature.startsWith("PPL") && !feature.startsWith("ADM")) continue;
            String code = text(item, "country_code");
            double lat = item.path("latitude").asDouble(Double.NaN);
            double lon = item.path("longitude").asDouble(Double.NaN);
            String name = text(item, "name");
            if (!matches(country, code) || !valid(lat, lon) || name.isBlank()) continue;
            String address = join(text(item, "country"), text(item, "admin1"), text(item, "admin2"), name);
            cities.add(new Location(name, address, lat, lon, code, "Open-Meteo", text(item, "timezone"), false));
        }
        return cities;
    }

    private List<Location> kakao(String q, boolean address, Double lat, Double lon)
            throws IOException, InterruptedException {
        String url = "https://dapi.kakao.com/v2/local/search/" + (address ? "address" : "keyword")
                + ".json?size=10&query=" + encode(q);
        if (!address && lat != null) url += "&x=" + lon + "&y=" + lat;
        return kakaoResults(url, address);
    }

    private List<Location> kakaoResults(String url, boolean address) throws IOException, InterruptedException {
        List<Location> places = new ArrayList<>();
        for (JsonNode doc : client.get(url, kakaoKey).path("documents")) {
            double x = doc.path("x").asDouble(Double.NaN);
            double y = doc.path("y").asDouble(Double.NaN);
            if (!valid(y, x)) continue;
            String label = address ? text(doc.path("road_address"), "address_name") : text(doc, "road_address_name");
            if (label.isBlank()) label = text(doc, "address_name");
            String name = address ? text(doc.path("road_address"), "building_name") : text(doc, "place_name");
            if (name.isBlank() && label.isBlank()) continue;
            String id = text(doc, "id");
            String link = id.matches("\\d+") ? "https://place.map.kakao.com/" + id : "";
            places.add(new Location(name.isBlank() ? label : name, label, y, x, "KR", "Kakao", "Asia/Seoul", false, link));
        }
        return places;
    }

    private List<Location> photon(String q, String country, String kind, Double lat, Double lon)
            throws IOException, InterruptedException {
        boolean kr = country.equals("KR");
        if (kr) {
            String province = q.split(" ", 2)[0];
            q = PROVINCES.getOrDefault(province, province) + q.substring(province.length());
        }
        String params = "&limit=10";
        if (country.length() == 2) params += "&countrycode=" + country;
        if (!kr && !country.isEmpty()) params += "&lang=en";
        if (lat != null) params += "&lat=" + lat + "&lon=" + lon;
        Matcher road = ROAD.matcher(q);
        if (!kr || !road.find()) road = null;
        String base = photonBase + "/api/?q=";
        var places = parsePhoton(client.photon(base + encode(q) + params), country, kind, road, null);
        if (!places.isEmpty() || road == null) return places;

        // 건물 번호가 색인되지 않은 도로는 동일 시군구의 도로명으로 한 번만 재시도한다.
        String street = q.substring(0, road.end(1));
        return parsePhoton(client.photon(base + encode(street) + params), country, kind, road, null);
    }

    private List<Location> parsePhoton(JsonNode data, String country, String kind, Matcher road, String hint) {
        boolean numbered = road != null;
        List<Location> places = new ArrayList<>();
        List<Location> streets = new ArrayList<>();
        for (JsonNode feature : data.path("features")) {
            JsonNode p = feature.path("properties");
            String code = text(p, "countrycode").toUpperCase(Locale.ROOT);
            JsonNode coords = feature.path("geometry").path("coordinates");
            double lonValue = coords.path(0).asDouble(Double.NaN);
            double latValue = coords.path(1).asDouble(Double.NaN);
            if (!matches(country, code) || !valid(latValue, lonValue)) continue;
            String type = text(p, "type");
            if (kind.equals("city") && !CITY_TYPES.contains(type)) continue;

            String name = text(p, "name");
            boolean streetOnly = type.equals("street");
            String street = streetOnly ? name : text(p, "street");
            String number = text(p, "housenumber");
            if (hint != null && (streetOnly || !matchesStreet(hint, street, number))) continue;
            // 주소가 일부만 맞는 다른 건물이나 동네를 정확한 숙소 위치로 보여주지 않는다.
            if (numbered && (!road.group(1).equals(street) || !streetOnly && !road.group(2).equals(number))) continue;
            String address = join(text(p, "country"), text(p, "state"), text(p, "city"),
                    text(p, "district"), text(p, "locality"), street, number);
            if (name.isBlank()) name = join(street, number);
            if (name.isBlank()) continue;
            boolean approximate = streetOnly && (numbered || kind.equals("address"));
            if (approximate) name += " (도로 위치)";
            (approximate ? streets : places).add(new Location(name, address, latValue, lonValue, code, "Photon",
                    code.equals("KR") ? "Asia/Seoul" : "", approximate));
        }
        return places.isEmpty() ? streets : places;
    }

    /** 도로명과 번지가 모두 원문과 일치하는 항목만 해외 링크의 상호 대신 사용한다. */
    List<Location> streetAddress(String address, String country) {
        if (address.length() > 180 || !address.matches("(?s).*\\d.*") || !country.matches("[A-Z]{2}")) return List.of();
        String query = address.replaceFirst("(?iu)(?:[, ]+(?:suite|apt|room|floor|unit|#)\\s*[\\p{L}\\d-]+).*$", "");
        try {
            String url = photonBase + "/api/?q=" + encode(query) + "&limit=10&countrycode=" + country + "&lang=en";
            return parsePhoton(client.photon(url), country, "address", null, query);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static boolean matchesStreet(String hint, String street, String number) {
        if (street.isBlank() || number.isBlank()) return false;
        String padded = " " + streetKey(hint) + " ";
        String road = streetKey(street), house = streetKey(number);
        return padded.contains(" " + house + " " + road + " ") || padded.contains(" " + road + " " + house + " ");
    }

    private static String streetKey(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\d-]+", " ").strip()
                .replaceAll("\\bst\\b", "street").replaceAll("\\brd\\b", "road").replaceAll("\\bave\\b", "avenue")
                .replaceAll("\\bblvd\\b", "boulevard").replaceAll("\\bln\\b", "lane")
                .replaceAll("\\bdr\\b", "drive").replaceAll("\\bpl\\b", "place");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String text(JsonNode node, String key) {
        return node.path(key).asText("").strip();
    }

    private static String join(String... parts) {
        return Stream.of(parts).filter(s -> !s.isBlank()).distinct().collect(Collectors.joining(" "));
    }

    private static boolean matches(String country, String code) {
        return !code.isBlank() && switch (country) {
            case "" -> true;
            case "WORLD" -> !code.equals("KR");
            default -> country.equals(code);
        };
    }

    static boolean valid(double lat, double lon) {
        return Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    static class Unavailable extends RuntimeException {}
}
