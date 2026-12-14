package dev.planpick.agent;

import dev.planpick.Fixtures;
import dev.planpick.agent.ManualPlanner.Entry;
import dev.planpick.booking.TransportType;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.TripRequest;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceQuery;
import dev.planpick.route.MoveScenario;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static dev.planpick.Fixtures.ESTIMATOR;
import static dev.planpick.Fixtures.MONDAY;
import static dev.planpick.Fixtures.PLACES;
import static dev.planpick.Fixtures.TUESDAY;
import static dev.planpick.Fixtures.VALIDATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ManualPlannerTest {
    private static final String PALACE = "seoul-gyeongbokgung";
    private static final String VILLAGE = "seoul-bukchon";
    private static final String STREAM = "seoul-cheonggyecheon";
    private static final GeoPoint HOTEL = new GeoPoint(37.563, 126.978);
    private final ManualPlanner planner = new ManualPlanner(ESTIMATOR, VALIDATOR);

    @Test
    void preservesDayAndVisitOrderWithoutFillingFreeDays() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 3), Set.of(PALACE, VILLAGE, STREAM), Map.of());
        var result = planner.plan(ctx, List.of(
                new Entry(3, STREAM, null, 25),
                new Entry(1, VILLAGE, null, 30),
                new Entry(1, PALACE, LocalTime.NOON, 75)));
        assertThat(result.status()).isEqualTo(AgentRunResult.Status.SUCCEEDED);
        assertThat(result.engine()).isEqualTo("manual");
        var days = result.draft().days();
        assertThat(days).hasSize(3);
        assertThat(days.getFirst().stops()).extracting(ItineraryDraft.Stop::placeId).containsExactly(VILLAGE, PALACE);
        assertThat(days.getFirst().stops()).extracting(ItineraryDraft.Stop::startTime).containsExactly("10:00", "12:00");
        assertThat(days.getFirst().stops()).extracting(ItineraryDraft.Stop::durationMinutes).containsExactly(30, 75);
        assertThat(days.get(1).stops()).isEmpty();
        assertThat(days.getLast().stops()).extracting(ItineraryDraft.Stop::placeId).containsExactly(STREAM);
    }

    @Test
    void computesRainyLegsFromLodgingAndThePreviousPlaceAfterTrainArrival() {
        var bounds = new TravelConstraints(MONDAY.atTime(10, 0, 15), MONDAY.atTime(20, 0), HOTEL, "숙소",
                TransportType.TRAIN, TransportType.TRAIN);
        var ctx = new PlanningContext(Fixtures.seoul(MONDAY, 1), PLACES, Map.of(MONDAY, Fixtures.rain(MONDAY)),
                Set.of(STREAM, PALACE), bounds, MoveScenario.BALANCED);
        var result = planner.plan(ctx, List.of(new Entry(1, STREAM, null, 20), new Entry(1, PALACE, null, 60)));
        GeoPoint stream = ctx.point(STREAM).orElseThrow();
        int out = ESTIMATOR.estimate("lodging", HOTEL, STREAM, stream, MoveScenario.RAINY).recommended().minutes();
        int next = ESTIMATOR.estimate(STREAM, stream, PALACE, ctx.point(PALACE).orElseThrow(), MoveScenario.RAINY)
                .recommended().minutes();
        LocalTime first = LocalTime.of(10, 31).plusMinutes(out);
        assertThat(result.report().errors()).isEmpty();
        assertThat(result.draft().days().getFirst().stops()).extracting(ItineraryDraft.Stop::startTime)
                .containsExactly(first.toString(), first.plusMinutes(20 + next).toString());
    }

    @Test
    void preservesFixedTimesAndReportsInsufficientTravelAndReturnTime() {
        var bounds = new TravelConstraints(MONDAY.atTime(8, 0), MONDAY.atTime(19, 0), HOTEL, "숙소");
        var ctx = new PlanningContext(Fixtures.seoul(MONDAY, 1), PLACES, Map.of(),
                Set.of(PALACE, STREAM), bounds, MoveScenario.BALANCED);
        var result = planner.plan(ctx, List.of(
                new Entry(1, PALACE, LocalTime.of(15, 0), 60),
                new Entry(1, STREAM, LocalTime.of(16, 0), 30)));
        assertThat(result.status()).isEqualTo(AgentRunResult.Status.NEEDS_REVIEW);
        assertThat(result.report().errors()).extracting(ValidationReport.Issue::code)
                .contains("NOT_ENOUGH_TRAVEL_TIME", "NOT_ENOUGH_RETURN_TIME");
        assertThat(result.draft().days().getFirst().stops().getLast().startTime()).isEqualTo("16:00");
    }

    @Test
    void refusesToConfirmOverlapsClosureAndOutOfHours() {
        var ctx = Fixtures.ctx(Fixtures.seoul(TUESDAY, 1), Set.of(PALACE, VILLAGE), Map.of());
        var result = planner.plan(ctx, List.of(
                new Entry(1, PALACE, LocalTime.of(17, 45), 50),
                new Entry(1, VILLAGE, LocalTime.of(18, 0), 60)));
        assertThat(result.status()).isEqualTo(AgentRunResult.Status.NEEDS_REVIEW);
        assertThat(result.report().errors()).extracting(ValidationReport.Issue::code)
                .contains("OVERLAP", "CLOSED_DAY", "OUTSIDE_OPENING_HOURS");
    }

    @Test
    void travelOnlyDaysKeepOriginalNumbers() {
        var bounds = new TravelConstraints(MONDAY.atTime(23, 40), TUESDAY.atTime(19, 0), HOTEL, "숙소");
        var ctx = new PlanningContext(Fixtures.seoul(MONDAY, 2), PLACES, Map.of(), Set.of(STREAM),
                bounds, MoveScenario.BALANCED);
        assertThatIllegalArgumentException().isThrownBy(() -> planner.plan(ctx, List.of(new Entry(1, STREAM, null, 40))))
                .withMessageContaining("이동만");
        var result = planner.plan(ctx, List.of(new Entry(2, STREAM, null, 40)));
        assertThat(result.draft().days()).extracting(ItineraryDraft.DayPlan::date).containsExactly(TUESDAY.toString());
        assertThat(result.report().ok()).isTrue();
    }

    @Test
    void rejectsDuplicateUnknownWrongCityAndMalformedEntries() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 2), Set.of(), Map.of());
        assertThatIllegalArgumentException().isThrownBy(() -> planner.plan(ctx, List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> planner.plan(ctx, List.of(
                new Entry(1, PALACE, null, 60), new Entry(2, PALACE, null, 60)))).withMessageContaining("두 번");
        for (Entry bad : List.of(
                new Entry(0, PALACE, null, 60), new Entry(3, PALACE, null, 60),
                new Entry(1, null, null, 60), new Entry(1, "missing", null, 60),
                new Entry(1, "busan-haeundae", null, 60), new Entry(1, "lodging", null, 60),
                new Entry(1, PALACE, null, 14), new Entry(1, PALACE, null, 481),
                new Entry(1, PALACE, LocalTime.of(14, 15, 1), 60))) {
            assertThatIllegalArgumentException().isThrownBy(() -> planner.plan(ctx, List.of(bad)));
        }
    }

    @Test
    void rejectsExactMidnightAndNextDayTravelBeforeConvertingToClockTime() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 1), Set.of(), Map.of());
        assertThatIllegalArgumentException().isThrownBy(() -> planner.plan(ctx,
                List.of(new Entry(1, STREAM, LocalTime.of(23, 45), 15)))).withMessageContaining("자정");
        assertThatIllegalArgumentException().isThrownBy(() -> planner.plan(ctx,
                List.of(new Entry(1, STREAM, LocalTime.of(23, 40), 19),
                        new Entry(1, PALACE, null, 15)))).withMessageContaining("자정");
    }

    @Test
    void overnightHoursAndManualStayOverridesRemainLocalToTheDraft() {
        Place pin = new Place("pin-1", "심야 식당", "서울", PlaceCategory.FOOD, 37.56, 126.98,
                true, 90, LocalTime.of(18, 0), LocalTime.of(2, 0), Set.of(), List.of(), "manual");
        PlaceProvider provider = new PlaceProvider() {
            @Override public List<Place> search(PlaceQuery q) { throw new AssertionError("수동 일정은 자동 추천을 호출하지 않아요."); }
            @Override public Optional<Place> findById(String id) { return Optional.of(pin).filter(p -> p.id().equals(id)); }
            @Override public Optional<GeoPoint> cityCenter(String city) { return Optional.empty(); }
        };
        var trip = new TripRequest("서울", MONDAY, 1, LocalTime.of(1, 30), LocalTime.of(23, 0),
                null, List.of(), "");
        var ctx = new PlanningContext(trip, provider, Map.of(), Set.of(pin.id()),
                TravelConstraints.none(), MoveScenario.BALANCED);
        var early = planner.plan(ctx, List.of(new Entry(1, pin.id(), null, 30)));
        var evening = planner.plan(ctx, List.of(new Entry(1, pin.id(), null, 31)));
        assertThat(early.draft().days().getFirst().stops().getFirst().startTime()).isEqualTo("01:30");
        assertThat(evening.draft().days().getFirst().stops().getFirst().startTime()).isEqualTo("18:00");
        assertThat(early.report().ok()).isTrue();
        assertThat(evening.report().ok()).isTrue();
        assertThat(VALIDATOR.validate(early.draft(), ctx).errors()).extracting(ValidationReport.Issue::code)
                .containsExactly("STAY_MISMATCH");
        assertThat(pin.stayMinutes()).isEqualTo(90);
    }
}
