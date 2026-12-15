package dev.planpick.geo;

import dev.planpick.domain.GeoPoint;
import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.place.NameMatcher;
import dev.planpick.route.Distance;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** 공급자의 기본 순서 대신 사용자가 입력한 지점과 주소 단서를 먼저 비교한다. */
final class LocationRanking {
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:-\\d+)?");

    private LocationRanking() {}

    static List<Location> search(List<Location> items, String query, Double lat, Double lon) {
        if (items.size() < 2) return items;
        GeoPoint origin = lat == null ? null : new GeoPoint(lat, lon);
        var order = order(query, "", origin);
        if ("JP".equals(items.getFirst().countryCode())) order = lotFirst(query, order);
        return items.stream().sorted(order).toList();
    }

    static Comparator<Location> lotFirst(String address, Comparator<Location> then) {
        return JapaneseAddressLookup.lot(address)
                .map(lot -> Comparator.comparing(lot::matches).reversed().thenComparing(then)).orElse(then);
    }

    static Comparator<Location> order(String query, String area, GeoPoint origin) {
        String target = NameMatcher.normalize(query);
        List<String> words = tokens(query);
        List<String> hints = tokens(area);
        // 링크에 적힌 동네가 있으면 같은 상호의 가까운 다른 지점보다 우선한다.
        return Comparator.<Location>comparingInt(p -> matches(hints, p))
                .thenComparingInt(p -> exact(target, p) ? 1 : 0)
                .thenComparingInt(p -> matches(words, p)).reversed()
                .thenComparing(Location::approximate)
                .thenComparingDouble(p -> origin == null ? 0 : Distance.km(origin, new GeoPoint(p.lat(), p.lon())));
    }

    private static List<String> tokens(String text) {
        return Arrays.stream(text.split("[\\s,()]+"))
                .map(t -> NUMBER.matcher(t).matches() ? t : NameMatcher.normalize(t))
                .filter(t -> !t.isBlank()).distinct().toList();
    }

    private static boolean exact(String target, Location p) {
        return !target.isBlank() && (target.equals(NameMatcher.normalize(p.name()))
                || target.equals(NameMatcher.normalize(p.address())));
    }

    private static int matches(List<String> terms, Location p) {
        if (terms.isEmpty()) return 0;
        String name = NameMatcher.normalize(p.name());
        String address = NameMatcher.normalize(p.address());
        int count = 0;
        for (String term : terms) {
            if (NUMBER.matcher(term).matches()) {
                // 번지 5와 5-6, 50을 같은 근거로 취급하지 않는다.
                if (NUMBER.matcher(p.address()).results().anyMatch(m -> m.group().equals(term))) count++;
            } else if (name.contains(term) || address.contains(term)) {
                count++;
            }
        }
        return count;
    }
}
