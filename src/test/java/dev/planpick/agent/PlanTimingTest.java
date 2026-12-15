package dev.planpick.agent;

import dev.planpick.Fixtures;
import dev.planpick.booking.TransportType;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Pace;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.TripRequest;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceQuery;
import dev.planpick.route.MoveScenario;
import dev.planpick.route.RouteOptimizer;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 야경·식사 시간대와 기다리는 시간 안내가 화면의 출발 시각과 같은 데이터를 쓰는지 본다. */
class PlanTimingTest {

    static final LocalDate DAY = LocalDate.of(2026, 12, 17);
    static final GeoPoint HAKATA = new GeoPoint(33.5897, 130.4207);
    static final GeoPoint STATION = new GeoPoint(35.1151, 129.0403);

    final BaselinePlanner planner = new BaselinePlanner(new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);
    final Place tower = new Place("tower", "후쿠오카타워", "후쿠오카", PlaceCategory.NIGHTVIEW, 33.5933, 130.3515, true, 60,
            LocalTime.of(9, 30), LocalTime.of(22, 0), Set.of(), List.of(), "manual");
    final Place ramen = new Place("ramen", "라멘집", "후쿠오카", PlaceCategory.FOOD, 33.5903, 130.4150, true, 45,
            LocalTime.of(11, 0), LocalTime.of(22, 0), Set.of(), List.of(), "manual");

    @Test
    void nightViewThatCannotFitAnEveningSaysSoAndOffersChoices() {
        AgentRunResult run = planner.plan(fukuoka(1));
        ItineraryDraft.Stop stop = stop(run, "tower");
        assertThat(LocalTime.parse(stop.startTime())).isBefore(LocalTime.of(17, 30));
        assertThat(run.report().warnings()).anySatisfy(w -> {
            assertThat(w.code()).isEqualTo("NIGHTVIEW_DAYTIME");
            assertThat(w.message()).contains("야경은 볼 수 없어요", "낮 방문으로 두거나", "선택을 해제", "귀가 교통편을 늦춰");
        });
    }

    @Test
    void nightViewGoesToTheEveningOfAnotherDayWhenThereIsOne() {
        AgentRunResult run = planner.plan(fukuoka(2));
        ItineraryDraft.Stop stop = stop(run, "tower");
        assertThat(LocalTime.parse(stop.startTime())).isAfterOrEqualTo(LocalTime.of(17, 30));
        assertThat(stop.note()).isEqualTo("저녁 전망");
        assertThat(run.report().warnings()).noneMatch(w -> w.code().equals("NIGHTVIEW_DAYTIME"));
        // 식당도 가능한 식사 시간대에 둔다.
        LocalTime meal = LocalTime.parse(stop(run, "ramen").startTime());
        assertThat(meal.isBefore(LocalTime.of(14, 0)) && !meal.isBefore(LocalTime.of(11, 0))
                || !meal.isBefore(LocalTime.of(17, 30)) && meal.isBefore(LocalTime.of(20, 30))).isTrue();
    }

    @Test
    void waitBeforeLeavingTheBaseMatchesTheShownDepartureTime() {
        Place late = new Place("late", "늦게여는식당", "부산", PlaceCategory.FOOD, 35.1251, 129.0403, true, 60,
                LocalTime.of(15, 0), LocalTime.of(23, 0), Set.of(), List.of(), "manual");
        PlanningContext ctx = busan(List.of(late));
        AgentRunResult run = planner.plan(ctx);
        ItineraryDraft.Stop stop = stop(run, "late");
        int travel = Fixtures.ESTIMATOR.estimate("lodging", STATION, "late", late.point(), MoveScenario.BALANCED)
                .recommended().minutes();
        // 화면은 첫 장소 시작에서 이동 시간을 뺀 시각을 출발로 보여 준다.
        String shownDeparture = LocalTime.parse(stop.startTime()).minusMinutes(travel).toString();
        ValidationReport.Issue wait = run.report().warnings().stream().filter(w -> w.code().equals("LONG_WAIT"))
                .findFirst().orElseThrow();
        assertThat(wait.message()).startsWith(ctx.windowStart(DAY) + "~" + shownDeparture)
                .contains("출발 전 여유", shownDeparture + " 출발")
                // 문 여는 시각 때문에 생긴 공백을 식사 시간 탓으로만 설명하지 않는다.
                .contains("15:00에 문을 열고");
    }

    @Test
    void dinnerPrefersSixButAcceptsHalfPastFiveWhenThatIsAllThatFits() {
        Place diner = new Place("diner", "저녁식당", "부산", PlaceCategory.FOOD, 35.1161, 129.0403, true, 30,
                LocalTime.of(11, 0), LocalTime.of(22, 0), Set.of(), List.of(), "manual");
        Place museum = new Place("museum", "박물관", "부산", PlaceCategory.CULTURE, 35.1171, 129.0403, true, 60,
                LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(), List.of(), "manual");
        TripRequest trip = new TripRequest("부산", DAY, 1, LocalTime.of(15, 0), LocalTime.of(18, 20), Pace.NORMAL,
                List.of(), "");
        TravelConstraints constraints = new TravelConstraints(DAY.atTime(8, 0), DAY.atTime(23, 0), STATION, "부산역",
                TransportType.TRAIN, TransportType.TRAIN, STATION, "부산역");
        PlanningContext ctx = new PlanningContext(trip, provider(List.of(diner, museum)), Map.of(),
                new LinkedHashSet<>(List.of("diner", "museum")), constraints, MoveScenario.BALANCED);
        AgentRunResult run = planner.plan(ctx);
        ItineraryDraft.Stop stop = stop(run, "diner");
        // 18:00에 시작하면 18:30에 끝나 귀가 시각을 넘으므로 허용 범위의 이른 시각에 넣는다.
        assertThat(LocalTime.parse(stop.startTime())).isBetween(LocalTime.of(17, 30), LocalTime.of(17, 59));
        assertThat(stop.note()).isEqualTo("저녁");
        assertThat(run.report().warnings()).noneMatch(w -> w.code().equals("NO_DINNER"));
    }

    private static ItineraryDraft.Stop stop(AgentRunResult run, String id) {
        return run.draft().days().stream().flatMap(d -> d.stops().stream()).filter(s -> s.placeId().equals(id))
                .findFirst().orElseThrow();
    }

    private PlanningContext fukuoka(int days) {
        TripRequest trip = new TripRequest("후쿠오카", DAY, days, LocalTime.of(9, 0), LocalTime.of(22, 0), Pace.NORMAL,
                List.of(), "");
        TravelConstraints constraints = days == 1
                ? new TravelConstraints(DAY.atTime(14, 0), DAY.atTime(18, 20), HAKATA, "하카타역", TransportType.TRAIN,
                TransportType.TRAIN, HAKATA, "하카타역")
                : new TravelConstraints(DAY.atTime(14, 0), DAY.plusDays(1).atTime(18, 20), HAKATA, "하카타 숙소",
                TransportType.TRAIN, TransportType.TRAIN);
        return new PlanningContext(trip, provider(List.of(tower, ramen)), Map.of(),
                new LinkedHashSet<>(List.of("tower", "ramen")), constraints, MoveScenario.BALANCED);
    }

    private PlanningContext busan(List<Place> places) {
        TripRequest trip = new TripRequest("부산", DAY, 1, LocalTime.of(9, 0), LocalTime.of(21, 0), Pace.NORMAL,
                List.of(), "");
        TravelConstraints constraints = new TravelConstraints(DAY.atTime(8, 0), DAY.atTime(22, 0), STATION, "부산역",
                TransportType.TRAIN, TransportType.TRAIN, STATION, "부산역");
        return new PlanningContext(trip, provider(places), Map.of(),
                new LinkedHashSet<>(places.stream().map(Place::id).toList()), constraints, MoveScenario.BALANCED);
    }

    private static PlaceProvider provider(List<Place> places) {
        return new PlaceProvider() {
            @Override
            public List<Place> search(PlaceQuery query) {
                return List.of();
            }

            @Override
            public Optional<Place> findById(String id) {
                return places.stream().filter(p -> p.id().equals(id)).findFirst();
            }

            @Override
            public Optional<GeoPoint> cityCenter(String city) {
                return Optional.of(places.getFirst().point());
            }
        };
    }
}
