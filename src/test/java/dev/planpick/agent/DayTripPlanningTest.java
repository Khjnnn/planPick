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
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 숙소 없이 역에서 시작하는 당일치기와, 고른 장소를 더 많이 담는 배치를 고정 데이터로 확인한다. */
class DayTripPlanningTest {

    private static final LocalDate THURSDAY = LocalDate.of(2026, 12, 17);
    private static final GeoPoint BUSAN_STATION = new GeoPoint(35.1151, 129.0403);
    private static final GeoPoint CENTUM_STATION = new GeoPoint(35.1690, 129.1300);

    private final BaselinePlanner planner = new BaselinePlanner(new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);

    private static Place place(String id, PlaceCategory c, double lat, double lon, int minutes) {
        return new Place(id, id, "부산", c, lat, lon, false, minutes, null, null, Set.of(), List.of(), "manual");
    }

    /** 가상의 부산 장소 8곳. 서쪽 끝 한 곳이 하루를 많이 차지해 가까운 두 곳이 빠지는 배치다. */
    private static final List<Place> EIGHT = List.of(
            place("가상국밥", PlaceCategory.FOOD, 35.1601, 129.1634, 60),
            place("가상미술관", PlaceCategory.CULTURE, 35.1582, 129.1551, 90),
            place("가상카페", PlaceCategory.CAFE, 35.1557, 129.1497, 45),
            place("태종대가상", PlaceCategory.NATURE, 35.0532, 129.0870, 120),
            place("기장가상시장", PlaceCategory.FOOD, 35.2446, 129.2222, 60),
            place("감천가상마을", PlaceCategory.ATTRACTION, 35.0975, 129.0106, 90),
            place("광안가상야경", PlaceCategory.NIGHTVIEW, 35.1532, 129.1187, 60),
            place("서면가상쇼핑", PlaceCategory.SHOPPING, 35.1577, 129.0596, 90));

    private static PlaceProvider provider(List<Place> places) {
        Map<String, Place> byId = new LinkedHashMap<>();
        places.forEach(p -> byId.put(p.id(), p));
        return new PlaceProvider() {
            @Override
            public List<Place> search(PlaceQuery query) {
                return List.of();
            }

            @Override
            public Optional<Place> findById(String id) {
                return Optional.ofNullable(byId.get(id));
            }

            @Override
            public Optional<GeoPoint> cityCenter(String city) {
                return Optional.of(new GeoPoint(35.1796, 129.0756));
            }
        };
    }

    private static PlanningContext ktxDayTrip(List<Place> places, List<String> selected, GeoPoint finish,
                                              LocalTime arrival, LocalTime departure) {
        var trip = new TripRequest("부산", THURSDAY, 1, null, null, Pace.PACKED, List.of(), "");
        var constraints = new TravelConstraints(THURSDAY.atTime(arrival), THURSDAY.atTime(departure), BUSAN_STATION,
                "부산역", TransportType.TRAIN, TransportType.TRAIN, finish, finish == null ? null : "센텀역");
        return new PlanningContext(trip, provider(places), Map.of(), new LinkedHashSet<>(selected), constraints,
                MoveScenario.BALANCED);
    }

    private static List<String> ids(AgentRunResult result) {
        return result.draft().days().stream().flatMap(d -> d.stops().stream()).map(ItineraryDraft.Stop::placeId).toList();
    }

    @Test
    void ktxDayTripDropsOneFarPlaceToFitTwoNearOnes() {
        var ctx = ktxDayTrip(EIGHT, EIGHT.stream().map(Place::id).toList(), null, LocalTime.of(8, 0), LocalTime.of(20, 0));
        var result = planner.plan(ctx);
        // 처음 배치는 감천가상마을을 넣느라 4곳에 그쳤다. 이 고정 데이터로 넣을 수 있는 최대는 5곳이다.
        assertThat(ids(result)).hasSize(5).contains("가상카페", "광안가상야경").doesNotContain("감천가상마을");
        assertThat(result.status()).isEqualTo(AgentRunResult.Status.NEEDS_REVIEW);
        var missing = result.report().errors().stream().filter(i -> "MISSING_SELECTED".equals(i.code())).toList();
        assertThat(missing).extracting(ValidationReport.Issue::placeId)
                .containsExactlyInAnyOrder("기장가상시장", "감천가상마을", "서면가상쇼핑");
        // 빠진 장소마다 이름, 이유, 대신 할 수 있는 일을 알려 준다.
        assertThat(missing).allSatisfy(i -> assertThat(i.message())
                .startsWith(i.placeId()).contains("넣지 못했어요").containsAnyOf("대신", "빼면", "늦추거나"));
    }

    @Test
    void whenOnlyOneFitsTheEarlierSelectedPlaceWins() {
        var far = place("먼곳", PlaceCategory.NATURE, 35.0532, 129.0870, 180);
        var near = place("가까운곳", PlaceCategory.CULTURE, 35.1577, 129.0596, 180);
        // 11:10 시작, 16:20 귀가 마감이라 세 시간짜리 두 곳 중 한 곳만 들어간다.
        var ctx = ktxDayTrip(List.of(far, near), List.of("먼곳", "가까운곳"), null, LocalTime.of(10, 40), LocalTime.of(17, 0));
        assertThat(ids(planner.plan(ctx))).containsExactly("먼곳");
        var reversed = ktxDayTrip(List.of(far, near), List.of("가까운곳", "먼곳"), null, LocalTime.of(10, 40), LocalTime.of(17, 0));
        assertThat(ids(planner.plan(reversed))).containsExactly("가까운곳");
    }

    @Test
    void sameCountKeepsTheShortestOrder() {
        List<Place> three = List.of(EIGHT.get(7), EIGHT.get(1), EIGHT.get(6));
        var ctx = ktxDayTrip(three, three.stream().map(Place::id).toList(), null, LocalTime.of(8, 0), LocalTime.of(20, 0));
        var result = planner.plan(ctx);
        List<String> chosen = ids(result);
        assertThat(chosen).hasSize(3);
        int best = Integer.MAX_VALUE;
        for (List<Place> order : permutations(new ArrayList<>(three))) {
            best = Math.min(best, travel(ctx, order));
        }
        List<Place> planned = chosen.stream().map(id -> ctx.place(id).orElseThrow()).toList();
        assertThat(travel(ctx, planned)).isEqualTo(best);
    }

    @Test
    void differentReturnStationIsTheEndOfTheDay() {
        // 15:00에 여는 해운대 근처 장소에 네 시간 머문 뒤 19:20까지 부산역으로는 못 가지만 센텀역으로는 갈 수 있다.
        var late = new Place("해운대가상전망", "해운대가상전망", "부산", PlaceCategory.ATTRACTION, 35.1630, 129.1350, false,
                240, LocalTime.of(15, 0), LocalTime.of(23, 0), Set.of(), List.of(), "manual");
        var sameStation = ktxDayTrip(List.of(late), List.of(late.id()), null, LocalTime.of(8, 0), LocalTime.of(20, 0));
        assertThat(ids(planner.plan(sameStation))).isEmpty();

        var otherStation = ktxDayTrip(List.of(late), List.of(late.id()), CENTUM_STATION, LocalTime.of(8, 0), LocalTime.of(20, 0));
        var result = planner.plan(otherStation);
        assertThat(ids(result)).containsExactly(late.id());
        assertThat(result.report().errors()).isEmpty();
        assertThat(otherStation.constraints().returnName(THURSDAY)).isEqualTo("센텀역");
    }

    @Test
    void returnTimeErrorNamesTheStation() {
        var late = new Place("해운대가상전망", "해운대가상전망", "부산", PlaceCategory.ATTRACTION, 35.1630, 129.1350, false,
                240, LocalTime.of(15, 0), LocalTime.of(23, 0), Set.of(), List.of(), "manual");
        var ctx = ktxDayTrip(List.of(late), List.of(late.id()), null, LocalTime.of(8, 0), LocalTime.of(20, 0));
        var draft = new ItineraryDraft("", List.of(new ItineraryDraft.DayPlan(THURSDAY.toString(), "",
                List.of(new ItineraryDraft.Stop(late.id(), "15:00", 240, "")))));
        var report = Fixtures.VALIDATOR.validate(draft, ctx);
        assertThat(report.errors()).extracting(ValidationReport.Issue::message)
                .anySatisfy(m -> assertThat(m).contains("부산역까지").doesNotContain("숙소"));
    }

    private static int travel(PlanningContext ctx, List<Place> order) {
        GeoPoint previous = ctx.constraints().lodging();
        int total = 0;
        for (Place p : order) {
            total += Fixtures.ESTIMATOR.estimate("a", previous, p.id(), p.point(), ctx.scenario()).recommended().minutes();
            previous = p.point();
        }
        return total + Fixtures.ESTIMATOR.estimate("a", previous, "b", ctx.constraints().returnPoint(THURSDAY),
                ctx.scenario()).recommended().minutes();
    }

    private static List<List<Place>> permutations(List<Place> items) {
        if (items.size() <= 1) {
            return List.of(List.copyOf(items));
        }
        List<List<Place>> result = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            List<Place> rest = new ArrayList<>(items);
            Place head = rest.remove(i);
            for (List<Place> tail : permutations(rest)) {
                List<Place> order = new ArrayList<>();
                order.add(head);
                order.addAll(tail);
                result.add(order);
            }
        }
        Collections.shuffle(result, new java.util.Random(1));
        return result;
    }
}
