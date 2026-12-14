package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import dev.planpick.place.NameMatcher;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 소상공인시장진흥공단 상가정보(공공데이터포털 15083033)의 2025년 6월 공개 사본.
 * 지역과 상호를 묶어 검색한다. 영상·캡션·숙소 좌표는 보내지 않는다.
 * 현행 영업 여부를 보장하지 않으며 서로 다른 지점은 구분해서 돌려준다.
 */
@Component
class KoreanStores {
    static final String SOURCE = "소상공인시장진흥공단 · 2025.06";
    static final String DATASET = "https://huggingface.co/datasets/ginipick/market";
    private static final String FILTER = "https://datasets-server.huggingface.co/filter"
            + "?dataset=ginipick%2Fmarket&config=default&split=train&length=100&where=";
    private static final Set<String> METRO = Set.of("서울", "세종", "인천", "부산", "대구", "울산", "광주", "대전");
    private static final long TTL = Duration.ofMinutes(15).toNanos();
    private final LinkedHashMap<Key, Hit> cache = new LinkedHashMap<>();
    private final GeoClient client;

    KoreanStores(GeoClient client) {
        this.client = client;
    }

    record Store(String name, String branch, String address, double lat, double lon) {}
    private record Key(String region, String term) {}
    private record Hit(long time, List<Store> rows) {}

    // 쿼리에는 한글·숫자 상호 조각과 행정구역명만 허용한다.
    private static String term(String name) {
        if (name == null || !name.matches("[가-힣0-9 ·ㆍ-]{2,32}") || name.matches(".*\\d{5}.*")) return "";
        // 상가 정보에는 "별빛국수 해운대점"이 상호명과 지점명으로 나뉘어 있다.
        String base = name.strip().replaceFirst("\\s+[가-힣0-9]{1,10}점$", "");
        String simple = NameMatcher.normalize(base).replaceFirst("(?:본점|직영점)$", "");
        if (!simple.matches("[가-힣][가-힣0-9]{1,31}") || simple.matches(".*\\d{5}.*")) return "";
        return simple.substring(0, Math.min(5, simple.length()));
    }

    private static String region(String city) {
        if (city == null || !city.matches("[가-힣]{2,10}")) return "";
        String shortName = city.replaceFirst("(특별자치시|특별시|광역시)$", "");
        if (METRO.contains(shortName)) return "\"시도명\" LIKE '" + shortName + "%'";
        if (shortName.length() > 2 && shortName.matches(".*[시군]")) {
            shortName = shortName.substring(0, shortName.length() - 1);
        }
        return "\"시군구명\" LIKE '" + shortName + "%'";
    }

    void warm(List<String> names, String city) {
        String region = region(city);
        if (region.isEmpty()) return;
        var terms = names.stream().map(KoreanStores::term).filter(t -> !t.isBlank()).distinct().limit(40)
                .filter(t -> cached(new Key(region, t)) == null).toList();
        for (int start = 0; start < terms.size(); start += 16) {
            List<String> batch = terms.subList(start, Math.min(start + 16, terms.size()));
            String where = region + " AND (" + batch.stream()
                    .map(t -> t.length() <= 3 ? "\"상호명\"='" + t + "'" : "\"상호명\" LIKE '%" + t + "%'")
                    .collect(Collectors.joining(" OR ")) + ")";
            List<Store> stores = new ArrayList<>();
            try {
                JsonNode data = client.get(FILTER + URLEncoder.encode(where, StandardCharsets.UTF_8).replace("+", "%20"), "");
                if (data.path("partial").asBoolean(false) || data.path("num_rows_total").asInt() > 100) continue;
                for (JsonNode result : data.path("rows")) {
                    JsonNode row = result.path("row");
                    String name = row.path("상호명").asText("").strip();
                    String address = row.path("도로명주소").asText("").strip();
                    double lat = row.path("위도").asDouble(Double.NaN);
                    double lon = row.path("경도").asDouble(Double.NaN);
                    if (name.isBlank() || address.isBlank() || !(lat >= 33 && lat <= 39 && lon >= 124 && lon <= 132))
                        continue;
                    stores.add(new Store(name, row.path("지점명").asText("").strip(), address, lat, lon));
                }
            } catch (IOException ignored) {
                // 공개 사본이 일시 중단되어도 지도 검색은 계속한다.
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            } finally {
                for (String term : batch) {
                    var matches = stores.stream().filter(s -> NameMatcher.normalize(s.name()).contains(term)).toList();
                    cache(new Key(region, term), matches);
                }
            }
        }
    }

    List<Store> find(String name, String city) {
        Key key = new Key(region(city), term(name));
        if (key.region().isEmpty() || key.term().isEmpty()) return List.of();
        List<Store> rows = cached(key);
        if (rows == null) {
            warm(List.of(name), city);
            rows = cached(key);
        }
        return rows == null ? List.of() : rows;
    }

    private synchronized List<Store> cached(Key key) {
        Hit hit = cache.get(key);
        return hit != null && System.nanoTime() - hit.time() < TTL ? hit.rows() : null;
    }

    private synchronized void cache(Key key, List<Store> rows) {
        if (cache.size() >= 256) cache.pollFirstEntry();
        cache.put(key, new Hit(System.nanoTime(), rows));
    }
}
