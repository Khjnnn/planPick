package dev.planpick.trip;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceQuery;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 여행자가 직접 지정한 장소는 그 여행에만 노출하고 자동 추천 목록에서는 제외한다. */
public final class TripPlaces implements PlaceProvider {

    public record Input(@NotBlank @Size(max = 100) String name, @NotNull PlaceCategory category,
                        @NotNull Double lat, @NotNull Double lon, @Min(15) @Max(480) int minutes, boolean indoor,
                        @Size(max = 80) String candidateId, boolean confirmDistance, @Size(max = 300) String address,
                        boolean candidateOnly, @Min(1) @Max(7) Integer dayNo, boolean needsReview, boolean editLocation,
                        @Size(max = 10) List<@Valid @NotNull Alternative> alternatives) {}

    // 직접 검색에서 반환된 다른 지점도 새로고침 후 비교할 수 있게 여행에만 보관한다.
    public record Alternative(@NotBlank @Size(max = 100) String name, @NotNull @Size(max = 300) String address,
                              @NotNull Double lat, @NotNull Double lon, boolean approximate) {}

    private final PlaceProvider catalog;
    private final Map<String, Place> own = new ConcurrentHashMap<>();

    private final String city;
    private volatile Destination destination;
    private final boolean hasCatalog;

    TripPlaces(PlaceProvider catalog, String city, Destination destination) {
        this.catalog = catalog;
        this.city = city;
        this.destination = destination;
        this.hasCatalog = destination.domestic() && catalog.cityCenter(city).isPresent();
    }

    void setDestination(Destination destination) {
        this.destination = destination;
    }

    boolean hasCatalog() {
        return hasCatalog;
    }

    /** 시간 검증이 끝날 때까지 변경할 장소는 이 여행의 실제 목록에 쓰지 않는다. */
    Place prepare(GeoPoint lodging, Input input, String editId) {
        GeoPoint point = Destination.checkedPoint(lodging == null ? destination.center() : lodging,
                input.lat(), input.lon(), input.confirmDistance());
        if (editId != null && !own.containsKey(editId)) {
            throw new IllegalArgumentException("직접 추가한 장소의 위치만 수정할 수 있어요.");
        }
        for (Place p : own.values()) {
            if (p.name().equals(input.name().strip()) && p.point().equals(point)) {
                if (editId != null && !editId.equals(p.id())) {
                    throw new IllegalArgumentException("이미 같은 지점을 추가했어요. 기존 장소를 확인해 주세요.");
                }
                // 같은 검색 결과를 다시 눌러도 기존 분류와 체류 시간은 바꾸지 않는다.
                if (editId == null && input.dayNo() != null) return p;
                return manual(p.id(), city, input, point);
            }
        }
        return manual(editId == null ? "pin-" + UUID.randomUUID() : editId, city, input, point);
    }

    TripPlaces(TripPlaces original, Place proposed) {
        this.catalog = original.catalog;
        this.city = original.city;
        this.destination = original.destination;
        this.hasCatalog = original.hasCatalog;
        own.putAll(original.own);
        save(proposed);
    }

    List<Place> ownPlaces() {
        return List.copyOf(own.values());
    }

    void save(Place place) {
        own.put(place.id(), place);
    }

    private static Place manual(String id, String city, Input input, GeoPoint point) {
        return new Place(id, input.name().strip(), city, input.category(), point.lat(), point.lon(),
                input.indoor(), input.minutes(), null, null, null, List.of(), "manual");
    }

    @Override
    public Optional<Place> findById(String id) {
        return id != null && id.startsWith("pin-") ? Optional.ofNullable(own.get(id))
                : hasCatalog ? catalog.findById(id) : Optional.empty();
    }

    @Override
    public List<Place> search(PlaceQuery q) {
        return hasCatalog && city.equals(q.city()) ? catalog.search(q) : List.of();
    }

    @Override
    public Optional<GeoPoint> cityCenter(String city) {
        return this.city.equals(city) ? Optional.of(destination.center()) : Optional.empty();
    }
}
