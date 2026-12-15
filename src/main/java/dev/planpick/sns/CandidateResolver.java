package dev.planpick.sns;

import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.place.NameMatcher;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceQuery;
import dev.planpick.place.SamplePlaceProvider;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 뽑은 이름을 장소 데이터와 맞추고, 여러 링크에서 나온 같은 장소를 하나로 합친다.
 */
public class CandidateResolver {

    static final double MATCH_THRESHOLD = 0.6;

    private final PlaceProvider places;

    public CandidateResolver(PlaceProvider places) {
        this.places = places;
    }

    public Optional<Place> match(String name, String city) {
        Place best = null;
        double bestScore = 0;
        List<Place> pool = new ArrayList<>(places.search(new PlaceQuery(city, null, name, false, 20)));
        if (pool.isEmpty() && places instanceof SamplePlaceProvider) {
            for (PlaceCategory c : PlaceCategory.values()) {
                pool.addAll(places.search(new PlaceQuery(city, c, "", false, 20)));
            }
        }
        for (Place p : pool) {
            double s = NameMatcher.similarity(name, p.name());
            if (s > bestScore) {
                bestScore = s;
                best = p;
            }
        }
        return bestScore >= MATCH_THRESHOLD ? Optional.ofNullable(best) : Optional.empty();
    }

    /** 같은 장소는 출처를 합치고 이름이 같아도 번지가 다른 지점은 분리한다. */
    public List<Candidate> merge(Collection<Candidate> existing, ExtractedPlaces extracted, SourceText source,
                                 String city) {
        return merge(existing, extracted, source, city, true);
    }

    public List<Candidate> merge(Collection<Candidate> existing, ExtractedPlaces extracted, SourceText source,
                                 String city, boolean useCatalog) {
        Map<String, Candidate> byId = new LinkedHashMap<>();
        existing.forEach(c -> byId.put(c.id(), c));
        for (ExtractedPlaces.Item item : extracted.places) {
            if (item.name == null || item.name.isBlank()) {
                continue;
            }
            // 이름이 정확히 같은 지역 예시를 먼저 연결하고, 나머지는 별도 위치 검색에 맡긴다.
            String building = StructuredPlaces.building(item.areaHint);
            Optional<Place> place = building.isBlank() && useCatalog && places instanceof SamplePlaceProvider
                    ? match(item.name, city).filter(p -> NameMatcher.normalize(item.name).equals(NameMatcher.normalize(p.name())))
                    : Optional.empty();
            String name = place.map(Place::name).orElse(item.name.trim());
            String normalized = NameMatcher.normalize(name);
            Candidate old = byId.values().stream()
                    .filter(c -> normalized.equals(NameMatcher.normalize(c.name())))
                    .filter(c -> sameBranch(c, building, item.mapUrl))
                    .findFirst().orElse(null);
            Candidate.SourceRef ref = new Candidate.SourceRef(source.url(), source.platform(), source.title(), item.mapUrl);
            Candidate candidate = new Candidate(
                    "cand-" + UUID.randomUUID().toString().substring(0, 8),
                    name,
                    place.map(p -> p.category().name()).orElseGet(() -> {
                        if (item.reason != null && item.reason.contains("숙박시설")) return PlaceCategory.HOTEL.name();
                        // 한 곳만 소개한 글은 주소 앞에 적은 업종 힌트도 활용한다.
                        String block = extracted.places.size() == 1 ? source.text() : "";
                        return PlaceKinds.classify(item, block, source.title());
                    }),
                    place.map(Place::id).orElse(null),
                    place.map(Place::lat).orElse(null),
                    place.map(Place::lon).orElse(null),
                    withOutsideNote(item.reason == null ? "" : item.reason, city, item.areaHint),
                    item.quote == null ? "" : item.quote,
                    item.stance == null ? ExtractedPlaces.Stance.NEUTRAL : item.stance,
                    List.of(ref), 1, false, item.areaHint, item.feature, item.tip, place.map(Place::stayMinutes).orElse(60));
            if (old == null) {
                byId.put(candidate.id(), candidate);
            } else {
                byId.put(old.id(), old.withSourcesFrom(candidate));
            }
        }
        return new ArrayList<>(byId.values());
    }

    /** 게시물 주소가 목적지와 다른 시·군이면 근거에 적어 둔다. 후보에서 빼지는 않는다. */
    private static final java.util.regex.Pattern SEGMENT = java.util.regex.Pattern.compile("영상의 (\\S+) 구간에 나온 곳");

    static String withOutsideNote(String reason, String city, String address) {
        String outside = dev.planpick.sns.AreaNames.outsideDestination(city, address);
        var segment = SEGMENT.matcher(reason);
        if (outside.isEmpty() && address.isBlank() && segment.find()) {
            // 챕터 구간만으로는 단정하지 않는다. 목적지와 다른 지역 구간이면 여행지 밖일 수 있다고 알린다.
            outside = dev.planpick.sns.AreaNames.outsideDestination(city, segment.group(1) + "시");
            if (outside.isEmpty()) outside = dev.planpick.sns.AreaNames.outsideDestination(city, segment.group(1) + "군");
            if (!outside.isEmpty() && !reason.contains("목적지 밖")) {
                return reason + " · 목적지 밖(" + outside + ")일 수 있어 확인 필요";
            }
            return reason;
        }
        if (outside.isEmpty() || reason.contains("목적지 밖")) return reason;
        String note = "주소가 목적지 밖(" + outside + ")이에요";
        return reason.isBlank() ? note : reason + " · " + note;
    }

    private static boolean sameBranch(Candidate existing, String building, String mapUrl) {
        String previous = StructuredPlaces.building(existing.areaHint());
        List<String> maps = existing.sources().stream().map(Candidate.SourceRef::mapUrl)
                .filter(url -> url != null && !url.isBlank()).toList();
        if (maps.isEmpty()) return StructuredPlaces.sameBranch(building, mapUrl, previous, "");
        return maps.stream().anyMatch(url -> StructuredPlaces.sameBranch(building, mapUrl, previous, url));
    }
}
