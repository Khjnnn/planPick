package dev.planpick.agent;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.place.PlaceProvider;
import dev.planpick.route.MoveScenario;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 한 번의 일정 생성에 필요한 입력 묶음. 도구 실행과 검증이 같은 값을 보도록 한곳에 모은다.
 *
 * @param mustInclude 사용자가 후보 목록에서 고른 장소 id. 일정에 반드시 들어가야 한다
 */
public record PlanningContext(
        TripRequest trip,
        PlaceProvider places,
        Map<LocalDate, WeatherDay> weather,
        Set<String> mustInclude,
        TravelConstraints constraints,
        MoveScenario scenario,
        boolean domestic) {

    public PlanningContext(TripRequest trip, PlaceProvider places, Map<LocalDate, WeatherDay> weather,
                           Set<String> mustInclude, TravelConstraints constraints, MoveScenario scenario) {
        this(trip, places, weather, mustInclude, constraints, scenario, true);
    }

    public PlanningContext {
        weather = weather == null ? Map.of() : Map.copyOf(weather);
        mustInclude = mustInclude == null ? Set.of() : new LinkedHashSet<>(mustInclude);
        constraints = constraints == null ? TravelConstraints.none() : constraints;
        scenario = scenario == null ? MoveScenario.BALANCED : scenario;
    }

    public List<LocalDate> dates() {
        return trip.startDate().datesUntil(trip.endDate().plusDays(1)).toList();
    }

    /** 일정을 짤 수 있는 날(도착 전, 출발 뒤 날짜는 빠진다). */
    public boolean usable(LocalDate date) {
        LocalTime s = windowStart(date);
        LocalTime e = windowEnd(date);
        return s != null && e != null && s.isBefore(e);
    }

    public LocalTime windowStart(LocalDate date) {
        return constraints.earliestStart(date, trip.dayStart());
    }

    public LocalTime windowEnd(LocalDate date) {
        return constraints.latestEnd(date, trip.dayEnd());
    }

    public Optional<Place> place(String id) {
        if (TravelConstraints.LODGING_ID.equals(id) || TravelConstraints.FINISH_ID.equals(id)) {
            return Optional.empty();
        }
        return places.findById(id);
    }

    /** 장소 또는 숙소의 좌표. */
    public Optional<GeoPoint> point(String id) {
        if (TravelConstraints.LODGING_ID.equals(id)) {
            return Optional.ofNullable(constraints.lodging());
        }
        if (TravelConstraints.FINISH_ID.equals(id)) {
            return Optional.ofNullable(constraints.finish());
        }
        return places.findById(id).map(Place::point);
    }
}
