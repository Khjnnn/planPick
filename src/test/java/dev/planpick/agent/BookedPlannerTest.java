package dev.planpick.agent;

import dev.planpick.Fixtures;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.TripRequest;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceSourceException;
import dev.planpick.route.MoveScenario;
import dev.planpick.route.RouteOptimizer;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.planpick.Fixtures.MONDAY;
import static dev.planpick.Fixtures.TUESDAY;
import static org.assertj.core.api.Assertions.assertThat;

class BookedPlannerTest {

    private static final GeoPoint HOTEL = new GeoPoint(37.565, 126.985);
    private final BaselinePlanner planner = new BaselinePlanner(new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);

    private PlanningContext booked(int days, int arrivalHour, int departureHour, Set<String> selected) {
        var trip = Fixtures.seoul(MONDAY, days);
        var constraints = new TravelConstraints(MONDAY.atTime(arrivalHour, 0),
                trip.endDate().atTime(departureHour, 0), HOTEL, "명동 숙소");
        return new PlanningContext(trip, Fixtures.PLACES, Map.of(), selected, constraints, MoveScenario.BALANCED);
    }

    private List<String> ids(ItineraryDraft.DayPlan day) {
        return day.stops().stream().map(ItineraryDraft.Stop::placeId).toList();
    }

    @Test
    void selectedPlacesSurviveCatalogOutage() {
        var original = booked(1, 10, 19, Set.of("seoul-bukchon"));
        var unavailable = org.mockito.Mockito.mock(PlaceProvider.class);
        org.mockito.Mockito.when(unavailable.search(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new PlaceSourceException("timeout"));
        org.mockito.Mockito.when(unavailable.findById("seoul-bukchon")).thenReturn(original.place("seoul-bukchon"));
        var ctx = new PlanningContext(original.trip(), unavailable, Map.of(), original.mustInclude(),
                original.constraints(), original.scenario());
        var result = planner.plan(ctx);
        assertThat(result.report().errors()).isEmpty();
        assertThat(ids(result.draft().days().getFirst())).containsExactly("seoul-bukchon");
    }

    @Test
    void lateArrivalAndEarlyReturnLeaveOneDayForSelectedStops() {
        var ctx = booked(3, 19, 12, Set.of("seoul-leeum", "seoul-tongin", "seoul-bukchon"));
        var result = planner.plan(ctx);
        assertThat(result.report().errors()).isEmpty();
        var days = result.draft().days();
        assertThat(days).extracting(ItineraryDraft.DayPlan::date).containsExactly(MONDAY.toString(), TUESDAY.toString());
        assertThat(ids(days.getFirst())).isEmpty();
        assertThat(ids(days.get(1))).containsAll(ctx.mustInclude());
        assertThat(result.report().warnings()).extracting(ValidationReport.Issue::code).contains("FREE_DAY");
    }

    @Test
    void oneDayRoundTripReservesTimeToReturnToTheHotel() {
        var ctx = booked(1, 10, 19, Set.of("seoul-bukchon"));
        var result = planner.plan(ctx);
        assertThat(result.report().errors()).isEmpty();
        var stops = result.draft().days().getFirst().stops();
        assertThat(stops).extracting(ItineraryDraft.Stop::placeId).contains("seoul-bukchon");
        var previous = HOTEL;
        var time = LocalTime.of(11, 30);
        for (var stop : stops) {
            var place = ctx.place(stop.placeId()).orElseThrow();
            int travel = Fixtures.ESTIMATOR.estimate("from", previous, place.id(), place.point(),
                    ctx.scenario()).recommended().minutes();
            LocalTime start = LocalTime.parse(stop.startTime());
            assertThat(start).isAfterOrEqualTo(time.plusMinutes(travel));
            previous = place.point();
            time = start.plusMinutes(stop.durationMinutes());
        }
        int back = Fixtures.ESTIMATOR.estimate("last", previous, "lodging", HOTEL, ctx.scenario()).recommended().minutes();
        assertThat(time.plusMinutes(back)).isBeforeOrEqualTo(LocalTime.of(16, 30));
    }

    @Test
    void validatorRejectsPlanThatEndsAtTheFlightCutoffAwayFromTheHotel() {
        var ctx = booked(1, 8, 19, Set.of());
        var stop = new ItineraryDraft.Stop("seoul-namsan", "15:30", 60, "");
        var day = new ItineraryDraft.DayPlan(MONDAY.toString(), "", List.of(stop));
        var report = Fixtures.VALIDATOR.validate(new ItineraryDraft("", List.of(day)), ctx);
        assertThat(report.errors()).extracting(ValidationReport.Issue::code).containsExactly("NOT_ENOUGH_RETURN_TIME");
    }

    @Test
    void noVisitFitsWhenArrivalAndDepartureBuffersOverlap() {
        var result = planner.plan(booked(1, 12, 15, Set.of()));
        assertThat(result.status()).isEqualTo(AgentRunResult.Status.NEEDS_REVIEW);
        assertThat(result.report().errors()).extracting(ValidationReport.Issue::code).contains("EMPTY_ITINERARY");
    }

    @Test
    void aRequiredPlaceClosedThroughoutTheTripIsNotShownAsAStop() {
        var ctx = Fixtures.ctx(Fixtures.seoul(TUESDAY, 1), Set.of("seoul-gyeongbokgung"), Map.of());
        var result = planner.plan(ctx);
        assertThat(result.report().errors()).extracting(ValidationReport.Issue::code)
                .contains("CLOSED_DAY", "MISSING_SELECTED");
        assertThat(ids(result.draft().days().getFirst())).doesNotContain("seoul-gyeongbokgung");
    }

    @Test
    void reservesRequiredStopsBeforeChoosingExtraPlacesOrMeals() {
        var ctx = booked(3, 10, 18, Set.of("seoul-lotteworldtower", "seoul-hongdae", "seoul-leeum",
                "seoul-mangwon", "seoul-tongin", "seoul-gwangjang", "seoul-gyeongbokgung"));
        var result = planner.plan(ctx);
        assertThat(result.report().errors()).isEmpty();
        assertThat(result.draft().days().stream().flatMap(day -> ids(day).stream()))
                .containsAll(ctx.mustInclude()).doesNotHaveDuplicates();
    }

    @Test
    void optionalStopsDoNotForceACrossTownDetourButSelectedOnesAreKept() {
        LocalDate date = LocalDate.of(2026, 12, 17);
        var trip = new TripRequest("부산", date, 3, null, null, null, List.of(), "");
        var constraints = new TravelConstraints(date.atTime(10, 0), trip.endDate().atTime(19, 30),
                new GeoPoint(35.16, 129.16), "해운대 숙소");
        var weather = Map.of(date, Fixtures.rain(date));
        var result = planner.plan(new PlanningContext(trip, Fixtures.PLACES, weather, Set.of(), constraints,
                MoveScenario.BALANCED));
        assertThat(result.report().errors()).isEmpty();
        var firstDay = ids(result.draft().days().getFirst());
        assertThat(firstDay).contains("busan-haeundae-market", "busan-haeridan")
                .doesNotContain("busan-songdo-cable", "busan-seomyeon", "busan-jeonpo");

        var selected = planner.plan(new PlanningContext(trip, Fixtures.PLACES, weather, Set.of("busan-songdo-cable"),
                constraints, MoveScenario.BALANCED));
        assertThat(selected.report().errors()).isEmpty();
        assertThat(selected.draft().days().stream().flatMap(day -> ids(day).stream())).contains("busan-songdo-cable");
    }

    @Test
    void smallSampleCatalogIsSpreadAcrossTheWholeTrip() {
        var trip = new TripRequest("부산", MONDAY, 7, null, null, null, List.of(), "");
        var constraints = new TravelConstraints(MONDAY.atTime(11, 0), trip.endDate().atTime(19, 0),
                Fixtures.PLACES.cityCenter("부산").orElseThrow(), "부산 숙소");
        var result = planner.plan(new PlanningContext(trip, Fixtures.PLACES, Map.of(), Set.of(), constraints,
                MoveScenario.BALANCED));
        assertThat(result.report().errors()).isEmpty();
        assertThat(result.draft().days()).hasSize(7).allSatisfy(day -> assertThat(day.stops()).isNotEmpty());
        assertThat(result.draft().days().stream().flatMap(day -> ids(day).stream())).doesNotHaveDuplicates();
    }

    @Test
    void aVisitLastingMoreThanOneDayCannotWrapAroundToTheSameTime() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 1), Set.of(), Map.of());
        var stop = new ItineraryDraft.Stop("seoul-namsan", "12:00", 24 * 60 + 20, "");
        var day = new ItineraryDraft.DayPlan(MONDAY.toString(), "", List.of(stop));
        var report = Fixtures.VALIDATOR.validate(new ItineraryDraft("", List.of(day)), ctx);
        assertThat(report.errors()).extracting(ValidationReport.Issue::code).contains("PAST_MIDNIGHT");
    }

    @Test
    void routeToolIncludesTheReturnLegFromTheLastStop() throws Exception {
        var tools = new PlannerTools(Fixtures.MAPPER, new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);
        var input = Fixtures.MAPPER.readTree("""
                {"place_ids":["seoul-namsan"],"start_place_id":"lodging"}
                """);
        ToolOutcome response = tools.execute(PlannerTools.OPTIMIZE_ROUTE, input, booked(1, 8, 19, Set.of()));
        var legs = Fixtures.MAPPER.readTree(response.content()).path("legs");
        assertThat(legs.size()).isEqualTo(2);
        assertThat(legs.get(0).path("from").asText()).isEqualTo("lodging");
        assertThat(legs.get(1).path("to").asText()).isEqualTo("lodging");
    }

    @Test
    void selectedNightViewGoesToADayThatStillHasAnEvening() {
        // QA 재현: 출발일은 공항 이동 때문에 17시에 끝난다. 앞날에 저녁이 남아 있는데 야경을 출발일 오전에 넣었다.
        LocalDate thursday = LocalDate.of(2026, 12, 17);
        var trip = new TripRequest("부산", thursday, 3, null, null, dev.planpick.domain.Pace.NORMAL, List.of(), "");
        var constraints = new TravelConstraints(thursday.atTime(10, 0), thursday.plusDays(2).atTime(19, 30),
                new GeoPoint(35.1631, 129.1635), "해운대 숙소");
        var selected = Set.of("busan-gwangalli", "busan-haeundae", "busan-dongbaek", "busan-museum",
                "busan-yonggungsa", "busan-gamcheon", "busan-jagalchi");
        var ctx = new PlanningContext(trip, Fixtures.PLACES, Map.of(), selected, constraints, MoveScenario.BALANCED);
        var result = planner.plan(ctx);
        var night = result.draft().days().stream().flatMap(d -> d.stops().stream())
                .filter(s -> s.placeId().equals("busan-gwangalli")).findFirst().orElseThrow();
        assertThat(LocalTime.parse(night.startTime())).isAfterOrEqualTo(LocalTime.of(17, 30));
        assertThat(result.draft().days().stream().flatMap(d -> d.stops().stream()).map(ItineraryDraft.Stop::placeId))
                .containsAll(selected);
    }
}
