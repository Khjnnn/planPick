package dev.planpick.agent;

import dev.planpick.Fixtures;
import dev.planpick.booking.TransportType;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Pace;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.TripRequest;
import dev.planpick.route.MoveScenario;
import dev.planpick.route.RouteOptimizer;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 당일치기 설명 문구와 고르지 않은 장소를 넣지 않는 규칙. 예시 장소 목록만 쓴다(실제 API 아님). */
class PlanExplanationTest {

    static final LocalDate DAY = LocalDate.of(2026, 12, 17);
    static final GeoPoint STATION = new GeoPoint(35.1151, 129.0403);
    static final GeoPoint NOPO = new GeoPoint(35.2835, 129.0953);

    final BaselinePlanner planner = new BaselinePlanner(new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);

    private static PlanningContext dayTrip(List<String> selected, LocalTime from, LocalTime to, GeoPoint finish) {
        TripRequest trip = new TripRequest("부산", DAY, 1, LocalTime.of(9, 0), LocalTime.of(22, 0), Pace.PACKED,
                List.of(), "");
        TravelConstraints tc = finish == null
                ? new TravelConstraints(DAY.atTime(from), DAY.atTime(to), STATION, "부산역", TransportType.TRAIN,
                        TransportType.TRAIN)
                : new TravelConstraints(DAY.atTime(from), DAY.atTime(to), STATION, "부산역", TransportType.TRAIN,
                        TransportType.TRAIN, finish, "노포역");
        return new PlanningContext(trip, Fixtures.PLACES, Map.of(), new LinkedHashSet<>(selected), tc,
                MoveScenario.BALANCED);
    }

    @Test
    void selectedPlacesOnlyNoUnselectedAdditions() {
        PlanningContext ctx = dayTrip(List.of("busan-gamcheon", "busan-gwangalli"), LocalTime.of(9, 0),
                LocalTime.of(21, 0), null);
        AgentRunResult run = planner.plan(ctx);
        Set<String> stops = new java.util.HashSet<>();
        run.draft().days().forEach(d -> d.stops().forEach(s -> stops.add(s.placeId())));
        assertThat(stops).isSubsetOf(ctx.mustInclude());
        assertThat(stops).isNotEmpty();
    }

    @Test
    void longIdleTimeIsExplainedNotFilled() {
        PlanningContext ctx = dayTrip(List.of("busan-gamcheon"), LocalTime.of(9, 0), LocalTime.of(21, 0), null);
        AgentRunResult run = planner.plan(ctx);
        assertThat(run.report().warnings()).extracting(ValidationReport.Issue::code).contains("FREE_TIME");
        assertThat(run.report().warnings()).filteredOn(i -> i.code().equals("FREE_TIME"))
                .allSatisfy(i -> assertThat(i.message()).contains("부산역").contains("직접 넣거나"));
    }

    @Test
    void lateOpeningGivesTheCause() {
        Place late = new Place("late-bar", "늦게 여는 곳", "부산", PlaceCategory.ATTRACTION, 35.1160, 129.0410, false, 60,
                LocalTime.of(14, 0), LocalTime.of(22, 0), Set.of(), List.of(), "manual");
        PlanningContext base = dayTrip(List.of("late-bar"), LocalTime.of(9, 0), LocalTime.of(18, 0), null);
        dev.planpick.place.PlaceProvider only = new dev.planpick.place.PlaceProvider() {
            @Override
            public List<Place> search(dev.planpick.place.PlaceQuery query) {
                return List.of();
            }

            @Override
            public java.util.Optional<Place> findById(String id) {
                return id.equals(late.id()) ? java.util.Optional.of(late) : java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<GeoPoint> cityCenter(String city) {
                return java.util.Optional.of(STATION);
            }
        };
        PlanningContext ctx = new PlanningContext(base.trip(), only, Map.of(), base.mustInclude(), base.constraints(),
                MoveScenario.BALANCED);
        AgentRunResult run = planner.plan(ctx);
        assertThat(run.report().warnings()).filteredOn(i -> i.code().equals("LONG_WAIT"))
                .singleElement().satisfies(i -> assertThat(i.message()).contains("14:00에 문을 열어서"));
    }

    @Test
    void farReturnPointShowsTheNeededMinutesWithoutAddingADay() {
        // 노포역으로 귀가하면 마지막 이동이 길다. 하루짜리 일정에 '하루 늘리기'를 권하지 않는다.
        PlanningContext ctx = dayTrip(List.of("busan-gamcheon", "busan-haeundae-market", "busan-dongbaek",
                "busan-gwangalli", "busan-huinnyeoul"), LocalTime.of(10, 0), LocalTime.of(15, 0), NOPO);
        AgentRunResult run = planner.plan(ctx);
        List<ValidationReport.Issue> missing = run.report().errors().stream()
                .filter(i -> i.code().equals("MISSING_SELECTED")).toList();
        assertThat(missing).isNotEmpty();
        assertThat(missing).allSatisfy(i -> assertThat(i.message()).doesNotContain("하루 늘리"));
        assertThat(missing).anySatisfy(i -> assertThat(i.message()).contains("노포역"));
    }
}
