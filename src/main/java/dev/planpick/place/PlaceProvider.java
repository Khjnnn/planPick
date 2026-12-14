package dev.planpick.place;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;

import java.util.List;
import java.util.Optional;

/** 장소 데이터 출처. 샘플 JSON, 한국관광공사 TourAPI 등으로 갈아 끼울 수 있다. */
public interface PlaceProvider {

    List<Place> search(PlaceQuery query);

    Optional<Place> findById(String id);

    Optional<GeoPoint> cityCenter(String city);
}
