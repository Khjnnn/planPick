package dev.planpick.sns;

import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.place.NameMatcher;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceQuery;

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
        if (pool.isEmpty()) {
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

    /** 기존 후보에 새로 뽑은 것을 합친다. 같은 장소 id 또는 같은 정규화 이름이면 언급 수만 늘린다. */
    public List<Candidate> merge(Collection<Candidate> existing, ExtractedPlaces extracted, SourceText source,
                                 String city) {
        Map<String, Candidate> byKey = new LinkedHashMap<>();
        existing.forEach(c -> byKey.put(key(c.placeId(), c.name()), c));
        Candidate.SourceRef ref = new Candidate.SourceRef(source.url(), source.platform(), source.title());
        for (ExtractedPlaces.Item item : extracted.places) {
            if (item.name == null || item.name.isBlank()) {
                continue;
            }
            Optional<Place> place = match(item.name, city);
            String k = key(place.map(Place::id).orElse(null), item.name);
            Candidate old = byKey.get(k);
            if (old != null) {
                List<Candidate.SourceRef> refs = new ArrayList<>(old.sources());
                if (refs.stream().noneMatch(r -> r.url().equals(ref.url()))) {
                    refs.add(ref);
                }
                byKey.put(k, new Candidate(old.id(), old.name(), old.category(), old.placeId(), old.lat(), old.lon(),
                        old.reason(), old.quote(), old.stance(), refs, refs.size(), old.selected()));
                continue;
            }
            byKey.put(k, new Candidate(
                    "cand-" + UUID.randomUUID().toString().substring(0, 8),
                    place.map(Place::name).orElse(item.name.trim()),
                    place.map(p -> p.category().name()).orElse(item.category == null ? "" : item.category),
                    place.map(Place::id).orElse(null),
                    place.map(Place::lat).orElse(null),
                    place.map(Place::lon).orElse(null),
                    item.reason == null ? "" : item.reason,
                    item.quote == null ? "" : item.quote,
                    item.stance == null ? ExtractedPlaces.Stance.NEUTRAL : item.stance,
                    List.of(ref), 1, false));
        }
        return new ArrayList<>(byKey.values());
    }

    private static String key(String placeId, String name) {
        return placeId != null ? "id:" + placeId : "name:" + NameMatcher.normalize(name);
    }
}
