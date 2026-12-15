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

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 하루 일정의 장소 선택을 독립 정답과 비교한다. 정답은 장소의 모든 부분집합과 모든 방문 순서를 시간표 계산에
 * 넣어 보고 (담은 수, 먼저 고른 장소, 이동 시간) 순서로 가장 좋은 것을 고른다. 서비스의 배치·탐색 함수는 쓰지
 * 않고, 운영 시간과 이동 시간을 계산하는 시간표 함수만 공유한다.
 */
class SelectionOracleTest {

    static final LocalDate DAY = LocalDate.of(2026, 12, 17); // 목요일
    static final GeoPoint STATION = new GeoPoint(35.1151, 129.0403);
    static final GeoPoint NOPO = new GeoPoint(35.2835, 129.0953);

    final BaselinePlanner planner = new BaselinePlanner(new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);
    final Method scheduleMethod;
    final Method travelMethod;
    final Constructor<?> visitConstructor;
    final Object anySlot;

    SelectionOracleTest() throws Exception {
        Class<?> visit = Class.forName("dev.planpick.agent.BaselinePlanner$Visit");
        Class<?> slot = Class.forName("dev.planpick.agent.BaselinePlanner$Slot");
        Class<?> schedule = Class.forName("dev.planpick.agent.BaselinePlanner$Schedule");
        visitConstructor = visit.getDeclaredConstructor(Place.class, slot);
        visitConstructor.setAccessible(true);
        Object any = null;
        for (Object o : slot.getEnumConstants()) {
            if (o.toString().equals("ANY")) {
                any = o;
            }
        }
        anySlot = any;
        scheduleMethod = BaselinePlanner.class.getDeclaredMethod("schedule", PlanningContext.class, LocalDate.class, List.class);
        scheduleMethod.setAccessible(true);
        travelMethod = schedule.getDeclaredMethod("travelMinutes");
        travelMethod.setAccessible(true);
    }

    record Result(Set<String> ids, int travel) {
    }

    @Test
    void randomDayTripsMatchTheExhaustiveAnswer() throws Exception {
        int gaps = 0;
        List<String> report = new ArrayList<>();
        for (int seed = 1; seed <= 400; seed++) {
            Random r = new Random(seed);
            int n = 4 + r.nextInt(4);
            List<Place> places = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                double angle = r.nextDouble() * 2 * Math.PI;
                double km = 0.3 + r.nextDouble() * (r.nextBoolean() ? 4 : 14);
                double lat = STATION.lat() + km / 111.0 * Math.sin(angle);
                double lon = STATION.lon() + km / 91.0 * Math.cos(angle);
                LocalTime opens = null;
                LocalTime closes = null;
                if (r.nextDouble() < 0.6) {
                    opens = LocalTime.of(9 + r.nextInt(6), r.nextBoolean() ? 0 : 30);
                    closes = opens.plusHours(2 + r.nextInt(9));
                    if (closes.isBefore(opens)) {
                        closes = LocalTime.of(23, 0);
                    }
                }
                Set<DayOfWeek> closed = r.nextDouble() < 0.1 ? Set.of(DayOfWeek.THURSDAY) : Set.of();
                places.add(place("P" + i, lat, lon, 30 + 15 * r.nextInt(7), opens, closes, closed));
            }
            int startHour = 8 + r.nextInt(4);
            int endHour = Math.min(startHour + 4 + r.nextInt(8), 23);
            GeoPoint finish = r.nextBoolean() ? NOPO : null;
            List<String> selected = new ArrayList<>(places.stream().map(Place::id).toList());
            Collections.shuffle(selected, r);
            PlanningContext ctx = ctx(provider(places), selected, DAY.atTime(startHour, 0), DAY.atTime(endHour, 30), finish);
            Result oracle = oracle(ctx, selected);
            Result service = service(ctx);
            if (worse(service, oracle, selected)) {
                gaps++;
                report.add("seed " + seed + " service " + service + " oracle " + oracle);
            }
        }
        assertThat(report).as("차이 %d건", gaps).isEmpty();
    }

    @Test
    void sameCountSwapsInTheEarlierSelectedPlace() throws Exception {
        List<Place> places = List.of(
                place("P0", 35.05869, 128.99574, 60, null, null, Set.of()),
                place("P1", 35.14386, 129.07098, 60, null, null, Set.of()),
                place("P2", 35.16706, 129.15372, 30, null, null, Set.of()),
                place("P3", 35.11620, 129.04519, 120, null, null, Set.of()),
                place("P4", 35.12889, 129.00296, 75, null, null, Set.of()),
                place("P5", 35.11455, 129.03543, 120, null, null, Set.of()));
        List<String> selected = List.of("P3", "P2", "P5", "P0", "P4", "P1");
        PlanningContext ctx = ctx(provider(places), selected, DAY.atTime(9, 0), DAY.atTime(18, 30), NOPO);
        Result oracle = oracle(ctx, selected);
        Result service = service(ctx);
        assertThat(service.ids()).isEqualTo(oracle.ids());
        assertThat(service.ids()).contains("P3", "P2");
    }

    @Test
    void catalogDayTripFitsTheFifthPlace() throws Exception {
        List<String> selected = List.of("busan-bupyeong", "busan-gwangalli", "busan-nampo", "busan-jeonpo",
                "busan-gukje", "busan-haeundae-market");
        PlanningContext ctx = ctx(Fixtures.PLACES, selected, DAY.atTime(9, 0), DAY.atTime(17, 30), null);
        Result oracle = oracle(ctx, selected);
        Result service = service(ctx);
        assertThat(oracle.ids()).hasSize(5);
        assertThat(service.ids()).isEqualTo(oracle.ids());
    }

    @Test
    void elevenPlacesStayQuick() throws Exception {
        Random r = new Random(7);
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            places.add(place("Q" + i, STATION.lat() + (r.nextDouble() - 0.5) * 0.08,
                    STATION.lon() + (r.nextDouble() - 0.5) * 0.08, 30 + 15 * r.nextInt(4), null, null, Set.of()));
        }
        List<String> selected = places.stream().map(Place::id).toList();
        PlanningContext ctx = ctx(provider(places), selected, DAY.atTime(9, 0), DAY.atTime(21, 0), NOPO);
        long started = System.nanoTime();
        Result service = service(ctx);
        long millis = (System.nanoTime() - started) / 1_000_000;
        assertThat(service.ids()).isNotEmpty();
        assertThat(millis).isLessThan(5_000);
    }

    @Test
    void twoDayTripSplitsPlacesSoAllFiveFit() {
        // 첫날을 먼저 채우면 둘째 날에 150분 장소와 120분 장소가 함께 남아 한 곳이 빠진다.
        int[] stays = {30, 150, 45, 120, 90};
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < stays.length; i++) {
            places.add(place("P" + i, STATION.lat() + 0.00015 * (i + 1), STATION.lon(), stays[i], null, null, Set.of()));
        }
        List<String> selected = places.stream().map(Place::id).toList();
        TripRequest trip = new TripRequest("부산", DAY, 2, LocalTime.of(9, 0), LocalTime.of(13, 0), Pace.PACKED,
                List.of(), "");
        TravelConstraints constraints = new TravelConstraints(DAY.atTime(8, 0), DAY.plusDays(1).atTime(15, 0), STATION,
                "숙소", TransportType.TRAIN, TransportType.TRAIN);
        PlanningContext ctx = new PlanningContext(trip, provider(places), Map.of(), new LinkedHashSet<>(selected),
                constraints, MoveScenario.BALANCED);
        AgentRunResult run = planner.plan(ctx);
        assertThat(run.status()).isEqualTo(AgentRunResult.Status.SUCCEEDED);
        assertThat(service(ctx).ids()).containsExactlyInAnyOrderElementsOf(selected);
        assertThat(run.report().errors()).isEmpty();
    }

    @Test
    void thirteenPlacesStillGetTheBestCount() {
        // 13곳부터 빠른 방식으로 넘어가 3곳이 가능한 날에 2곳만 담던 입력(시드 203013).
        Random r = new Random(203013);
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            double lat = 35.1 + r.nextDouble() * 0.09;
            double lon = 129.03 + r.nextDouble() * 0.08;
            places.add(place(String.valueOf(i), lat, lon, 45 + r.nextInt(3) * 15, LocalTime.of(9, 0),
                    LocalTime.of(13, 30), Set.of()));
        }
        List<String> selected = places.stream().map(Place::id).toList();
        TripRequest trip = new TripRequest("부산", DAY, 1, LocalTime.of(9, 0), LocalTime.of(13, 30), Pace.PACKED,
                List.of(), "");
        TravelConstraints constraints = new TravelConstraints(DAY.atTime(8, 0), DAY.atTime(15, 0), STATION, "부산역",
                TransportType.TRAIN, TransportType.TRAIN, STATION, "도착역");
        PlanningContext ctx = new PlanningContext(trip, provider(places), Map.of(), new LinkedHashSet<>(selected),
                constraints, MoveScenario.BALANCED);
        assertThat(ctx.windowStart(DAY)).isEqualTo(LocalTime.of(9, 0));
        assertThat(ctx.windowEnd(DAY)).isEqualTo(LocalTime.of(13, 30));
        AgentRunResult run = planner.plan(ctx);
        assertThat(service(ctx).ids()).containsExactlyInAnyOrder("1", "5", "6");
        assertThat(run.report().errors()).noneMatch(e -> e.message().contains(BaselinePlanner.LIMITED));
    }

    @Test
    void searchLimitIsToldOnlyWhenTheSearchStoppedEarly() {
        for (int size : new int[]{14, 18}) {
            Random r = new Random(880000 + size);
            List<Place> places = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                places.add(place("T" + i, STATION.lat() + r.nextDouble() * 0.01, STATION.lon() + r.nextDouble() * 0.01,
                        30, null, null, Set.of()));
            }
            List<String> selected = places.stream().map(Place::id).toList();
            TripRequest trip = new TripRequest("부산", DAY, 1, LocalTime.of(9, 0), LocalTime.of(15, 0), Pace.PACKED,
                    List.of(), "");
            TravelConstraints constraints = new TravelConstraints(DAY.atTime(8, 0), DAY.atTime(16, 0), STATION,
                    "부산역", TransportType.TRAIN, TransportType.TRAIN, STATION, "도착역");
            PlanningContext ctx = new PlanningContext(trip, provider(places), Map.of(), new LinkedHashSet<>(selected),
                    constraints, MoveScenario.BALANCED);
            AgentRunResult run = planner.plan(ctx);
            assertThat(run.report().errors()).as("%d곳", size).isNotEmpty();
            // 고르지 않은 장소로 채우거나 조건을 풀어 수를 맞추지 않는다.
            run.draft().days().forEach(d -> d.stops().forEach(st -> assertThat(selected).contains(st.placeId())));
            boolean limited = run.report().errors().stream().allMatch(e -> e.message().contains(BaselinePlanner.LIMITED));
            assertThat(limited).as("%d곳 탐색 한도 안내", size).isEqualTo(size == 18);
        }
    }

    private static boolean worse(Result service, Result oracle, List<String> priority) {
        if (service.ids().size() != oracle.ids().size()) {
            return service.ids().size() < oracle.ids().size();
        }
        for (String id : priority) {
            if (service.ids().contains(id) != oracle.ids().contains(id)) {
                return oracle.ids().contains(id);
            }
        }
        return false;
    }

    private Result service(PlanningContext ctx) {
        AgentRunResult run = planner.plan(ctx);
        Set<String> ids = new LinkedHashSet<>();
        run.draft().days().forEach(d -> d.stops().forEach(s -> {
            if (ctx.mustInclude().contains(s.placeId())) {
                ids.add(s.placeId());
            }
        }));
        return new Result(ids, -1);
    }

    private Result oracle(PlanningContext ctx, List<String> priority) throws Exception {
        List<Place> places = priority.stream().map(id -> ctx.place(id).orElseThrow()).toList();
        Result best = null;
        int n = places.size();
        for (int mask = 1; mask < 1 << n; mask++) {
            List<Place> subset = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if ((mask >> i & 1) == 1) {
                    subset.add(places.get(i));
                }
            }
            int bestTravel = -1;
            for (List<Place> order : permutations(subset)) {
                int travel = feasible(ctx, order);
                if (travel >= 0 && (bestTravel < 0 || travel < bestTravel)) {
                    bestTravel = travel;
                }
            }
            if (bestTravel < 0) {
                continue;
            }
            Result candidate = new Result(new HashSet<>(subset.stream().map(Place::id).toList()), bestTravel);
            if (best == null || better(candidate, best, priority)) {
                best = candidate;
            }
        }
        return best == null ? new Result(Set.of(), 0) : best;
    }

    private static boolean better(Result a, Result b, List<String> priority) {
        if (a.ids().size() != b.ids().size()) {
            return a.ids().size() > b.ids().size();
        }
        for (String id : priority) {
            if (a.ids().contains(id) != b.ids().contains(id)) {
                return a.ids().contains(id);
            }
        }
        return a.travel() < b.travel();
    }

    private int feasible(PlanningContext ctx, List<Place> order) throws Exception {
        List<Object> visits = new ArrayList<>();
        for (Place p : order) {
            visits.add(visitConstructor.newInstance(p, anySlot));
        }
        Object schedule = scheduleMethod.invoke(planner, ctx, DAY, visits);
        return schedule == null ? -1 : (int) travelMethod.invoke(schedule);
    }

    private static <T> List<List<T>> permutations(List<T> items) {
        if (items.size() <= 1) {
            return List.of(new ArrayList<>(items));
        }
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            List<T> rest = new ArrayList<>(items);
            T head = rest.remove(i);
            for (List<T> tail : permutations(rest)) {
                tail.addFirst(head);
                out.add(tail);
            }
        }
        return out;
    }

    private static Place place(String id, double lat, double lon, int stay, LocalTime opens, LocalTime closes,
                               Set<DayOfWeek> closed) {
        return new Place(id, id, "부산", PlaceCategory.ATTRACTION, lat, lon, false, stay, opens, closes, closed,
                List.of(), "manual");
    }

    @Test
    void sameWindowsWithDifferentClosedDaysAreNotInterchangeable() {
        Random random = new Random(333109);
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            double lat = STATION.lat() + random.nextDouble() * 0.026;
            double lon = STATION.lon() + random.nextDouble() * 0.026;
            int stay = 15 + random.nextInt(5) * 15;
            int start = 540 + random.nextInt(6) * 15;
            int end = Math.min(780, start + 75 + random.nextInt(10) * 15);
            places.add(new Place("p" + i, "명소" + i, "부산", PlaceCategory.ATTRACTION, lat, lon, true, stay,
                    LocalTime.MIDNIGHT.plusMinutes(start), LocalTime.MIDNIGHT.plusMinutes(end),
                    Set.of(DAY.plusDays((i * 2 + 1) % 3).getDayOfWeek()), List.of(), "manual"));
        }
        var result = plan(places, 3, 9, 13);
        assertThat(result.report().errors()).isEmpty();
        assertThat(result.draft().days()).flatExtracting(d -> d.stops()).extracting(s -> s.placeId())
                .containsExactlyInAnyOrder("p0", "p1", "p2", "p3", "p4", "p5");
    }

    @Test
    void largeFastPlanDisclosesSearchLimitEvenIfEverythingFits() {
        List<Place> places = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            places.add(new Place("p" + i, "명소" + i, "부산", PlaceCategory.ATTRACTION,
                    STATION.lat(), STATION.lon(), true, 15, null, null, Set.of(), List.of(), "manual"));
        }
        var result = plan(places, 1, 9, 21);
        assertThat(result.draft().days().getFirst().stops()).hasSize(21);
        assertThat(result.report().warnings()).anyMatch(w -> w.code().equals("LIMITED_SEARCH"));
    }

    @Test
    void lastOrderInTheEarlyMorningDoesNotCancelThisEveningsOpening() {
        Place restaurant = new Place("a", "야식당", "부산", PlaceCategory.FOOD, STATION.lat(), STATION.lon(),
                true, 30, LocalTime.of(20, 0), LocalTime.of(2, 0), Set.of(), List.of(), "manual",
                null, null, LocalTime.of(1, 0), "게시물");
        assertThat(BaselinePlanner.earliestStart(DAY, restaurant, 60, 1320)).isEqualTo(60);
        assertThat(BaselinePlanner.earliestStart(DAY, restaurant, 61, 1320)).isEqualTo(1200);
        assertThat(BaselinePlanner.earliestStart(DAY, restaurant, 61, 1200)).isNegative();
    }

    @Test
    void nightViewSuggestionMustRespectBreakAndReturnWindow() {
        Place tower = new Place("b", "야경 타워", "부산", PlaceCategory.NIGHTVIEW, STATION.lat(), STATION.lon(),
                false, 60, LocalTime.of(10, 0), LocalTime.of(23, 0), Set.of(), List.of(), "manual",
                LocalTime.of(17, 0), LocalTime.of(22, 0), null, "게시물");
        var result = plan(List.of(tower), 1, 14, 21);
        assertThat(result.report().warnings()).anyMatch(w -> w.code().equals("NIGHTVIEW_DAYTIME")
                && w.message().contains("야경은 볼 수 없어요") && !w.message().contains("옮겨 보세요"));
    }

    private AgentRunResult plan(List<Place> places, int days, int start, int end) {
        var request = new TripRequest("부산", DAY, days, LocalTime.of(start, 0), LocalTime.of(end, 0),
                Pace.PACKED, List.of(), "");
        var tc = new TravelConstraints(DAY.atTime(8, 0), DAY.plusDays(days - 1).atTime(end + 2, 0),
                STATION, "숙소", TransportType.TRAIN, TransportType.TRAIN);
        return planner.plan(new PlanningContext(request, provider(places), Map.of(),
                new LinkedHashSet<>(places.stream().map(Place::id).toList()), tc, MoveScenario.BALANCED));
    }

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

    private static PlanningContext ctx(PlaceProvider provider, List<String> selected, LocalDateTime arrival,
                                       LocalDateTime departure, GeoPoint finish) {
        TripRequest trip = new TripRequest("부산", arrival.toLocalDate(), 1, LocalTime.of(9, 0), LocalTime.of(22, 0),
                Pace.PACKED, List.of(), "");
        TravelConstraints constraints = finish == null
                ? new TravelConstraints(arrival, departure, STATION, "부산역", TransportType.TRAIN, TransportType.TRAIN)
                : new TravelConstraints(arrival, departure, STATION, "부산역", TransportType.TRAIN, TransportType.TRAIN,
                        finish, "노포역");
        return new PlanningContext(trip, provider, Map.of(), new LinkedHashSet<>(selected), constraints,
                MoveScenario.BALANCED);
    }
}
