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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 수정 전후 비교표를 만드는 보고용 테스트. 이전 버전에도 있는 생성자와 메서드만 써서 두 버전에서 같은 코드로 돌린다.
 * 결과는 build/reports/planner-comparison.md 에 쓴다. 모든 장소와 좌표는 가상 데이터다.
 */
class PlannerComparisonReport {

    private static final LocalDate THURSDAY = LocalDate.of(2026, 12, 17);
    private static final GeoPoint BUSAN_STATION = new GeoPoint(35.1151, 129.0403);
    private static final GeoPoint HOTEL = new GeoPoint(35.1590, 129.1600);

    private final BaselinePlanner planner = new BaselinePlanner(new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);

    private static Place place(String id, PlaceCategory c, double lat, double lon, int minutes) {
        return new Place(id, id, "부산", c, lat, lon, false, minutes, null, null, Set.of(), List.of(), "manual");
    }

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

    private record Case(String name, List<Place> places, int days, GeoPoint base, String baseName,
                        LocalDateTime arrival, LocalDateTime departure, TransportType mode) {
    }

    private String row(Case c) {
        var trip = new TripRequest("부산", THURSDAY, c.days(), null, null, Pace.PACKED, List.of(), "");
        var constraints = new TravelConstraints(c.arrival(), c.departure(), c.base(), c.baseName(), c.mode(), c.mode());
        var ctx = new PlanningContext(trip, provider(c.places()), Map.of(),
                new LinkedHashSet<>(c.places().stream().map(Place::id).toList()), constraints, MoveScenario.BALANCED);
        var result = planner.plan(ctx);
        List<String> visited = new ArrayList<>();
        List<String> timed = new ArrayList<>();
        int travel = 0;
        String back = "-";
        for (var day : result.draft().days()) {
            String prevId = "lodging";
            GeoPoint prev = c.base();
            for (var stop : day.stops()) {
                Place p = ctx.place(stop.placeId()).orElseThrow();
                visited.add(p.id());
                if (p.category() == PlaceCategory.NIGHTVIEW || p.category() == PlaceCategory.FOOD) {
                    timed.add(p.id() + " " + stop.startTime());
                }
                travel += Fixtures.ESTIMATOR.estimate(prevId, prev, p.id(), p.point(), MoveScenario.BALANCED).recommended().minutes();
                prevId = p.id();
                prev = p.point();
            }
            if (!day.stops().isEmpty()) {
                var last = day.stops().get(day.stops().size() - 1);
                int home = Fixtures.ESTIMATOR.estimate(prevId, prev, "lodging", c.base(), MoveScenario.BALANCED).recommended().minutes();
                travel += home;
                back = day.date() + " " + LocalTime.parse(last.startTime()).plusMinutes(last.durationMinutes() + home);
            }
        }
        List<String> missing = c.places().stream().map(Place::id).filter(id -> !visited.contains(id)).toList();
        return "| " + c.name() + " | " + visited.size() + "곳: " + String.join(", ", visited) + " | "
                + (missing.isEmpty() ? "없음" : String.join(", ", missing)) + " | " + travel + "분 | " + back + " | "
                + (timed.isEmpty() ? "-" : String.join(", ", timed)) + " | " + result.status() + " |";
    }

    @Test
    void writeComparisonTable() throws IOException {
        var night = place("광안가상야경", PlaceCategory.NIGHTVIEW, 35.1532, 129.1187, 60);
        var lunch = place("가상국밥", PlaceCategory.FOOD, 35.1601, 129.1634, 60);
        var far = place("먼곳", PlaceCategory.NATURE, 35.0532, 129.0870, 180);
        var near = place("가까운곳", PlaceCategory.CULTURE, 35.1577, 129.0596, 180);
        List<Case> cases = List.of(
                new Case("KTX 당일 8곳 (08:00–20:00, 부산역)", EIGHT, 1, BUSAN_STATION, "부산역",
                        THURSDAY.atTime(8, 0), THURSDAY.atTime(20, 0), TransportType.TRAIN),
                new Case("당일 2곳 중 1곳만 가능 (10:40–17:00)", List.of(far, near), 1, BUSAN_STATION, "부산역",
                        THURSDAY.atTime(10, 40), THURSDAY.atTime(17, 0), TransportType.TRAIN),
                new Case("1박 2일 8곳 (숙소, 야경·식사 포함)", EIGHT, 2, HOTEL, "해운대 예시 호텔",
                        THURSDAY.atTime(10, 0), THURSDAY.plusDays(1).atTime(18, 0), TransportType.TRAIN),
                new Case("자정 도착 1박 (00:30 도착)", List.of(lunch, night), 2, HOTEL, "해운대 예시 호텔",
                        THURSDAY.atTime(0, 30), THURSDAY.plusDays(1).atTime(21, 0), TransportType.FLIGHT));
        StringBuilder out = new StringBuilder("| 시나리오 | 방문 | 빠진 장소 | 총 이동 | 마지막 귀가 | 야경·식사 시작 | 상태 |\n|---|---|---|---|---|---|---|\n");
        for (Case c : cases) {
            out.append(row(c)).append('\n');
        }
        Path file = Path.of("build/reports/planner-comparison.md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, out.toString());
        System.out.println(out);
        assertThat(out.toString()).contains("KTX");
    }
}
