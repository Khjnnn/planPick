package dev.planpick.geo;

import dev.planpick.domain.GeoPoint;
import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.place.NameMatcher;
import dev.planpick.route.Distance;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 링크 후보의 위치 제안. 새 장소를 저장하거나 일정에 넣는 동작과 분리한다. */
@Service
public class CandidateLocator {
    private static final Pattern ROAD = Pattern.compile(
            "(?:(?:[가-힣0-9·]+[도시군구읍면]|[가-힣]{2})\\s+){0,4}([가-힣0-9·-]+[로길])\\s+(\\d+(?:-\\d+)?)\\b");
    private static final Pattern MUNICIPALITY = Pattern.compile("(?:^|\\s)([가-힣]{2,7}(?:시|군))\\s");
    private static final Pattern DISTRICT = Pattern.compile("(?:^|\\s)(?!대구\\s)([가-힣]{1,8}구)\\s");
    private static final Pattern LOCALITY = Pattern.compile("(?:^|\\s)([가-힣]{2,5})(?:시|군|구|읍|면|동)(?=\\s|$)");
    private static final Pattern PRIVATE = Pattern.compile("(?:https?://|@|\\d{3}[- .]?\\d{3,4}[- .]?\\d{4})");
    private final GeoSearchService geo;
    private final KoreanStores stores;

    CandidateLocator(GeoSearchService geo, KoreanStores stores) {
        this.geo = geo;
        this.stores = stores;
    }

    public void warm(List<String> names, String city, String countryCode) {
        if ("KR".equals(countryCode) && !geo.usesProvider("KR")) stores.warm(names, city);
    }

    /** 원문 핀이 근처에 있는 경우에만 지도 검색 결과로 상호와 주소를 보완한다. */
    public Location refine(Location point, String name, String country) {
        if (name == null || name.isBlank() || !geo.usesProvider(country) || PRIVATE.matcher(name).find()) return point;
        String localName = point.name();
        boolean hasLabel = !localName.isBlank() && !localName.equals(point.address());
        String query = hasLabel && !PRIVATE.matcher(localName).find() ? localName : name;
        var center = new GeoPoint(point.lat(), point.lon());
        var matches = geo.preferred(query, country, "place", point.lat(), point.lon()).stream()
                .filter(p -> !p.approximate() && !p.address().isBlank())
                .filter(p -> distance(center, p) <= (point.approximate() ? 0.35 : 0.12))
                .filter(p -> sameName(query, p.name()) || sameName(name, p.name())
                        || !point.approximate() && distance(center, p) < 0.035)
                .sorted(LocationRanking.order(query, "", center)).toList();
        if (matches.size() != 1) return point;
        Location found = matches.getFirst();
        // 신뢰할 수 있는 장소 핀의 좌표와 현지 상호는 검색 결과로 바꾸지 않는다.
        if (!point.approximate() && hasLabel) {
            if (point.address().matches(".*[0-9０-９].*") && !found.address().matches(".*[0-9０-９].*")) return point;
            return new Location(point.name(), found.address(), point.lat(), point.lon(), country, found.source(),
                    point.timezone(), false, found.url());
        }
        // 같은 건물에 여러 매장이 있는 경우, 좌표만 일치한 다른 상호를 확정하지 않는다.
        if (!sameName(name, found.name())) return point;
        // 상호가 없는 좌표 링크도 검색 결과의 좌표로 옮기지 않는다.
        if (!point.approximate() && localName.isBlank()) {
            return new Location(found.name(), found.address(), point.lat(), point.lon(), country, found.source(),
                    point.timezone(), false, point.url());
        }
        return point.approximate() ? found.forReview() : found;
    }

    public List<Location> locate(String name, String areaHint, String city, String countryCode, double lat, double lon) {
        return locate(name, areaHint, "", city, countryCode, lat, lon);
    }

    /**
     * clues 는 원문의 역·동네 단서다. 같은 이름의 여러 지점 중 단서와 맞는 곳을 먼저 보여 주고,
     * 단서가 있는데 어떤 결과와도 맞지 않으면 하나뿐이어도 확인을 요청한다.
     */
    public List<Location> locate(String name, String areaHint, String clueText, String city, String countryCode, double lat, double lon) {
        List<String> clues = dev.planpick.sns.AreaNames.clues(clueText);
        boolean japan = "JP".equals(countryCode) && areaHint != null;
        String hint = japan ? JapaneseAddressLookup.withoutAccess(areaHint) : areaHint;
        List<Location> found = locateByHint(name, hint, city, countryCode, lat, lon);
        if (clues.isEmpty() || found.isEmpty()) return found.stream().limit(3).toList();
        java.util.function.ToIntFunction<Location> score = p -> {
            String address = NameMatcher.normalize(p.address() + " " + p.name());
            return (int) clues.stream().filter(c -> address.contains(NameMatcher.normalize(c.replaceFirst("역$", "")))).count();
        };
        // 명시된 번지가 있으면 근처 역 이름이 번지보다 우선할 수 없다.
        var order = java.util.Comparator.comparingInt(score).reversed();
        if (japan) order = LocationRanking.lotFirst(hint, order);
        List<Location> ordered = found.stream().sorted(order).toList();
        if (score.applyAsInt(ordered.getFirst()) == 0) return ordered.stream().limit(3).map(Location::forReview).toList();
        return ordered.stream().limit(3).toList();
    }

    private List<Location> locateByHint(String name, String areaHint, String city, String countryCode, double lat, double lon) {
        if (name == null || name.isBlank() || name.length() > 80 || PRIVATE.matcher(name).find()
                || city == null || countryCode == null || !countryCode.matches("[A-Z]{2}")
                || !GeoSearchService.valid(lat, lon)) return List.of();
        GeoPoint origin = new GeoPoint(lat, lon);
        boolean domestic = "KR".equals(countryCode);
        String hint = areaHint == null ? "" : areaHint.strip();
        Matcher road = ROAD.matcher(hint);
        if (domestic && road.find()) {
            // 명시된 도로명과 번지를 우선한다. 다른 지점의 주소로 자동 교체하지 않는다.
            Matcher town = MUNICIPALITY.matcher(road.group());
            String region = town.find() ? town.group(1) : "";
            Matcher district = DISTRICT.matcher(road.group());
            String districtName = district.find() ? district.group(1) : "";
            List<Location> locations = geo.search(road.group(), countryCode, "address", null, null).stream()
                    .filter(p -> p.address().contains(road.group(1)))
                    .filter(p -> region.isEmpty() || matchesRegion(region, p.address()))
                    .filter(p -> !contradictsDistrict(districtName, p.address()))
                    .filter(p -> p.approximate() || sameBuilding(road, p.address()))
                    .map(p -> conflictingName(name, p) ? p.forReview() : p).toList();
            return ranked(locations, origin, name, hint);
        }
        boolean hasNumber = !domestic && hint.matches(".*[0-9０-９].*");
        if (geo.usesProvider(countryCode)) {
            if (hasNumber && !PRIVATE.matcher(hint).find()) {
                var points = geo.preferred(hint, countryCode, "address", null, null);
                var geocoded = ranked(points, origin, name, hint);
                if (!geocoded.isEmpty()) return geocoded;
            }
            // 링크 검색은 숙소 이름·정확한 좌표·본문을 보내지 않는다. 가까운 지점은 로컬에서 다시 비교한다.
            var candidates = geo.preferred(name, countryCode, "place", Math.round(lat * 100) / 100.0,
                    Math.round(lon * 100) / 100.0).stream()
                    .filter(p -> !domestic || matchesRegion(city, p.address()))
                    .filter(p -> distance(origin, p) <= 100).toList();
            var places = candidates.stream()
                    .filter(p -> plausible(name, p.name(), domestic))
                    .map(p -> hasNumber || !sameName(name, p.name()) ? p.forReview() : p)
                    .toList();
            if (domestic && places.isEmpty()) {
                // '지역+상호+음식 접미사' 형태는 주소의 행정구역과 상호가 함께 맞을 때만 제안한다.
                places = candidates.stream().filter(p -> localAlias(name, p))
                        .map(Location::forReview).toList();
            }
            var recommended = ranked(places, origin, name, hint);
            if (!recommended.isEmpty()) return recommended;
        }
        if (domestic) {
            List<Location> items = new ArrayList<>();
            for (var store : stores.find(name, city)) {
                if (!matchesRegion(city, store.address())) continue;
                String label = store.name() + (store.branch().isBlank() ? "" : " " + store.branch());
                boolean exact = sameName(name, label);
                if (!exact && !branchMatch(name, store, city)) continue;
                items.add(new Location(label, store.address(), store.lat(), store.lon(), "KR", KoreanStores.SOURCE,
                        "Asia/Seoul", !exact, KoreanStores.DATASET));
            }
            List<Location> matches = ranked(items, origin, name, hint);
            if (!matches.isEmpty()) return matches;
        }
        if (hasNumber && !PRIVATE.matcher(hint).find()) {
            List<Location> addresses = ranked(geo.streetAddress(hint, countryCode), origin, name, hint);
            if (!addresses.isEmpty()) return addresses;
        }
        // 숙소 좌표는 외부에 전달하지 않고 거리 정렬 때만 사용한다.
        List<Location> hits = geo.fallbackName(name, countryCode).stream()
                .filter(p -> !domestic || matchesRegion(city, p.address()))
                .filter(p -> sameName(name, p.name())).toList();
        // 원문에 번지가 있는데 이름만 맞은 경우에는 다른 지점일 수 있다.
        return ranked(hits, origin, name, hint).stream()
                .map(p -> hasNumber ? p.forReview() : p).toList();
    }

    private static boolean plausible(String name, String result, boolean domestic) {
        String a = NameMatcher.normalize(name), b = NameMatcher.normalize(result);
        if (a.isBlank() || b.isBlank()) return false;
        if (a.equals(b) || a.length() >= 2 && b.contains(a) || NameMatcher.similarity(a, b) >= 0.60) return true;
        // 해외 상호의 한글 음차와 현지어는 문자 비교가 어렵다. 반드시 확인할 후보로만 제안한다.
        return !domestic && a.matches(".*[가-힣].*") != b.matches(".*[가-힣].*");
    }

    public static boolean conflictingName(String name, Location result) {
        if (result.name().isBlank() || result.name().equals(result.address())) return false;
        String expected = NameMatcher.normalize(name);
        String building = NameMatcher.normalize(result.name());
        // 카카오 주소 검색은 가게 대신 입점 건물명을 돌려주기도 한다.
        return !building.equals(expected) && !(building.length() >= 3 && expected.contains(building));
    }

    private static boolean localAlias(String name, Location result) {
        String core = NameMatcher.normalize(result.name()).replaceFirst("(?:본점|직영점)$", "");
        if (core.length() < 4) return false;
        String input = NameMatcher.normalize(name);
        var district = LOCALITY.matcher(result.address());
        while (district.find()) {
            String prefix = district.group(1) + core;
            if (input.startsWith(prefix) && input.length() - prefix.length() <= 1) return true;
        }
        return false;
    }

    private static boolean contradictsDistrict(String district, String address) {
        if (district.isEmpty()) return false;
        Matcher found = DISTRICT.matcher(address);
        return found.find() && !district.equals(found.group(1));
    }

    private static boolean sameBuilding(Matcher original, String found) {
        Matcher road = ROAD.matcher(found);
        return road.find() && original.group(1).equals(road.group(1)) && original.group(2).equals(road.group(2));
    }

    private static boolean matchesRegion(String city, String address) {
        String region = city.strip().replaceFirst("(특별자치시|특별시|광역시|[시군])$", "");
        if (region.isEmpty()) return false;
        return Pattern.compile("(?:^|\\s)" + Pattern.quote(region) + "(?:특별자치시|특별시|광역시|[시군])?(?:\\s|$)")
                .matcher(address).find();
    }

    private static boolean sameName(String first, String second) {
        String a = NameMatcher.normalize(first);
        return !a.isBlank() && a.equals(NameMatcher.normalize(second));
    }

    private static boolean branchMatch(String raw, KoreanStores.Store store, String city) {
        String target = NameMatcher.normalize(raw).replaceFirst("(본점|직영점)$", "");
        String district = NameMatcher.normalize(city);
        if (!district.isBlank() && target.endsWith(district))
            target = target.substring(0, target.length() - district.length());
        String name = NameMatcher.normalize(store.name());
        // "상호 미포본점"처럼 지점명 전체가 공공데이터의 지점명 칸과 같으면 같은 지점이다.
        String fullBranch = NameMatcher.normalize(store.branch());
        if (!fullBranch.isBlank() && (name + fullBranch).equals(NameMatcher.normalize(raw))) return true;
        String branch = fullBranch.replaceFirst("점$", "");
        if (name.equals(target)) {
            if (raw.endsWith("본점")) return branch.isBlank() || branch.equals("본");
            return !raw.endsWith("직영점") || branch.isBlank() || branch.equals("직영");
        }
        if (target.length() < 5 || name.length() < 4) return false;
        if (!branch.isBlank() && (name + branch).endsWith(target)) return true;
        // 자막에서 지점명이 상호 뒤에 붙거나 앞에 붙는 경우. 일치해도 사용자가 확인한다.
        for (int size = 2; size <= Math.min(4, target.length() - 4); size++) {
            int split = target.length() - size;
            if (name.equals(target.substring(split) + target.substring(0, split))) return true;
        }
        return false;
    }

    private static List<Location> ranked(List<Location> items, GeoPoint origin, String name, String hint) {
        List<Location> unique = new ArrayList<>();
        var order = LocationRanking.order(name, hint, origin);
        if (!items.isEmpty() && "JP".equals(items.getFirst().countryCode())) order = LocationRanking.lotFirst(hint, order);
        items.stream().filter(p -> distance(origin, p) <= 100)
                .sorted(order)
                .forEach(p -> {
                    // 주소가 시·군까지밖에 없는 검색 결과는 서로 다른 지점일 수 있다.
                    GeoPoint here = new GeoPoint(p.lat(), p.lon());
                    if (unique.stream().noneMatch(other -> distance(here, other) < 0.02)) unique.add(p);
                });
        boolean ambiguous = unique.size() > 1;
        return unique.stream().limit(8).map(p -> ambiguous ? p.forReview() : p).toList();
    }

    private static double distance(GeoPoint origin, Location p) {
        return Distance.km(origin, new GeoPoint(p.lat(), p.lon()));
    }
}
