package dev.planpick.sns;

import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.place.NameMatcher;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceQuery;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Claude 없이 쓰는 오프라인 추출기. 장소 데이터에 있는 이름이 글에 나오는지만 본다.
 * 새 가게는 못 찾지만 키 없이 데모를 돌릴 수 있고, 평가에서 비교 기준이 된다.
 */
public class DictionaryPlaceExtractor implements PlaceExtractor {

    private final PlaceProvider places;

    public DictionaryPlaceExtractor(PlaceProvider places) {
        this.places = places;
    }

    @Override
    public String name() {
        return "dictionary";
    }

    @Override
    public ExtractedPlaces extract(SourceText source, String city) {
        if (!(places instanceof dev.planpick.place.SamplePlaceProvider) || places.cityCenter(city).isEmpty()) {
            return new ExtractedPlaces();
        }
        String text = NameMatcher.normalize(source.text() + " " + source.title());
        Map<String, Place> found = new LinkedHashMap<>();
        for (PlaceCategory c : PlaceCategory.values()) {
            for (Place p : places.search(new PlaceQuery(city, c, "", false, 20))) {
                String n = NameMatcher.normalize(p.name());
                if (n.length() >= 2 && text.contains(n)) {
                    found.putIfAbsent(p.id(), p);
                }
            }
        }
        ExtractedPlaces out = new ExtractedPlaces();
        found.values().forEach(p -> out.places.add(new ExtractedPlaces.Item(p.name(), p.category().name(), "",
                "글에 이름이 나옵니다.", "", ExtractedPlaces.Stance.NEUTRAL)));
        return out;
    }
}
