package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import dev.planpick.domain.GeoPoint;
import dev.planpick.route.Distance;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static dev.planpick.geo.GeoSearchService.Location;

/** 문서에 좌표가 있는 관광지 후보만 제안한다. 현재 영업 여부는 알 수 없다. */
final class WikipediaNearby {
    private static final Pattern LANDMARK = Pattern.compile(
            "박물관|미술관|갤러리|기념관|전시관|문화원|공원|정원|수목원|식물원|동물원|수족관|아쿠아리움"
            + "|해변|해수욕장|폭포|전망대|광장|해안|사찰|신궁|신사|사원|성당|궁전|궁궐|유적|유산|성곽"
            + "|기념비|대교|번화가|전통시장|관광지|랜드마크|조각상|놀이공원|테마파크|예술의전당|영화의전당"
            + "|(?:교엔|공연장|개선문|호수|거리|시장|다리|해안길|탑|섬|궁|숲|성지)$"
            + "|\\b(?:museum|gallery|garden|park|castle|palace|cathedral|temple|shrine|bridge|square|monument"
            + "|sculpture|historic site|landmark|beach|waterfall|zoo|aquarium|tourist attraction)s?\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SKIP = Pattern.compile(
            "화재|사건|사고|폭발|전투|학교|철도역|폐지|철거|없어진|아파트|동음이의|역(?:$| \\()"
            + "|\\b(?:station|former|closed|demolished|school|fire|attack|massacre|battle|disaster)\\b",
            Pattern.CASE_INSENSITIVE);

    private WikipediaNearby() {}

    static List<Location> search(GeoClient client, GeoPoint origin, String country) {
        List<Candidate> candidates = new ArrayList<>();
        boolean available = false;
        for (String lang : List.of("ko", "en")) {
            try {
                // 숙소명과 정확한 좌표는 외부 사이트로 보내지 않는다.
                String site = "https://" + lang + ".wikipedia.org/";
                String coords = String.format(Locale.ROOT, "%.3f%%7C%.3f", origin.lat(), origin.lon());
                String url = site + "w/api.php?action=query&format=json&formatversion=2&generator=geosearch"
                        + "&ggsnamespace=0&ggsradius=5000&ggslimit=100&prop=coordinates%7Cdescription&colimit=max"
                        + "&ggscoord=" + coords;
                JsonNode data = client.get(url, "");
                if (data.has("error")) continue;
                available = true;
                for (JsonNode page : data.path("query").path("pages")) {
                    String title = page.path("title").asText("");
                    String description = page.path("description").asText("");
                    long id = page.path("pageid").asLong();
                    if (title.isBlank() || id <= 0 || SKIP.matcher(title).find() || SKIP.matcher(description).find()
                            || !(LANDMARK.matcher(title).find() || LANDMARK.matcher(description).find())) continue;
                    JsonNode point = page.path("coordinates").path(0);
                    double lat = point.path("lat").asDouble(Double.NaN);
                    double lon = point.path("lon").asDouble(Double.NaN);
                    if (!GeoSearchService.valid(lat, lon)) continue;
                    GeoPoint location = new GeoPoint(lat, lon);
                    double distance = Distance.km(origin, location);
                    if (distance > 5 || candidates.stream().anyMatch(c -> Distance.km(location, c.point()) < 0.05))
                        continue;
                    candidates.add(new Candidate(title, location, distance, site + "?curid=" + id));
                }
                if (candidates.size() >= 4) break;
            } catch (IOException ignored) {
                // 한국어판에 결과가 부족하거나 장애가 발생하면 영어판을 확인한다.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GeoSearchService.Unavailable();
            }
        }
        if (!available) throw new GeoSearchService.Unavailable();
        return candidates.stream().sorted(Comparator.comparingDouble(Candidate::distance))
                .limit(8).map(c -> c.asLocation(country)).toList();
    }

    private record Candidate(String name, GeoPoint point, double distance, String url) {
        Location asLocation(String country) {
            String address = String.format(Locale.ROOT, "숙소에서 직선 %.1f km", distance);
            return new Location(name, address, point.lat(), point.lon(), country, "Wikipedia",
                    country.equals("KR") ? "Asia/Seoul" : "", false, url);
        }
    }
}
