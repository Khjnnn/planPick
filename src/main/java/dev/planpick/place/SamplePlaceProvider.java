package dev.planpick.place;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** classpath:data/places.json 의 예시 데이터를 쓰는 장소 출처. API 키 없이 데모와 테스트가 돌아가게 한다. */
public class SamplePlaceProvider implements PlaceProvider {

    private final Map<String, Place> places = new LinkedHashMap<>();
    private final Map<String, GeoPoint> cities = new HashMap<>();

    public SamplePlaceProvider(ObjectMapper mapper) {
        this(mapper, "data/places.json");
    }

    public SamplePlaceProvider(ObjectMapper mapper, String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            JsonNode root = mapper.readTree(in);
            root.path("cities").fields().forEachRemaining(e ->
                    cities.put(e.getKey(), new GeoPoint(e.getValue().path("lat").asDouble(), e.getValue().path("lon").asDouble())));
            for (JsonNode n : root.path("places")) {
                Place p = toPlace(n);
                places.put(p.id(), p);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("샘플 장소 데이터를 읽지 못했습니다: " + resource, e);
        }
    }

    private static Place toPlace(JsonNode n) {
        Set<DayOfWeek> closed = EnumSet.noneOf(DayOfWeek.class);
        n.path("closedDays").forEach(d -> closed.add(DayOfWeek.valueOf(d.asText())));
        List<String> tags = new ArrayList<>();
        n.path("tags").forEach(t -> tags.add(t.asText()));
        return new Place(
                n.path("id").asText(),
                n.path("name").asText(),
                n.path("city").asText(),
                PlaceCategory.valueOf(n.path("category").asText()),
                n.path("lat").asDouble(),
                n.path("lon").asDouble(),
                n.path("indoor").asBoolean(),
                n.path("stayMinutes").asInt(60),
                time(n.path("opens")),
                time(n.path("closes")),
                closed,
                tags,
                n.path("source").asText("sample"));
    }

    private static LocalTime time(JsonNode node) {
        return node.isNull() || node.isMissingNode() ? null : LocalTime.parse(node.asText());
    }

    @Override
    public List<Place> search(PlaceQuery q) {
        return places.values().stream()
                .filter(p -> q.city() == null || q.city().isBlank() || p.city().equals(q.city().trim()))
                .filter(p -> q.category() == null || p.category() == q.category())
                .filter(p -> !q.indoorOnly() || p.indoor())
                .filter(p -> q.keyword().isEmpty() || matchesKeyword(p, q.keyword()))
                .sorted(Comparator.comparingDouble((Place p) -> -score(p, q.keyword())))
                .limit(q.limit())
                .toList();
    }

    private static boolean matchesKeyword(Place p, String keyword) {
        return score(p, keyword) >= 0.5;
    }

    private static double score(Place p, String keyword) {
        if (keyword.isEmpty()) {
            return 0;
        }
        double best = NameMatcher.similarity(p.name(), keyword);
        for (String tag : p.tags()) {
            best = Math.max(best, NameMatcher.similarity(tag, keyword) * 0.9);
        }
        return best;
    }

    @Override
    public Optional<Place> findById(String id) {
        return Optional.ofNullable(places.get(id));
    }

    @Override
    public Optional<GeoPoint> cityCenter(String city) {
        return Optional.ofNullable(city == null ? null : cities.get(city.trim()));
    }
}
