package dev.planpick.agent;

import dev.planpick.Fixtures;
import dev.planpick.route.RouteOptimizer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.planpick.Fixtures.MONDAY;
import static dev.planpick.Fixtures.TUESDAY;
import static org.assertj.core.api.Assertions.assertThat;

class ValidatorAndPlannerTest {

    private final BaselinePlanner planner =
            new BaselinePlanner(new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);

    private static List<String> codes(List<ValidationReport.Issue> issues) {
        return issues.stream().map(ValidationReport.Issue::code).toList();
    }

    private static ItineraryDraft oneDay(String date, ItineraryDraft.Stop... stops) {
        return new ItineraryDraft("", List.of(new ItineraryDraft.DayPlan(date, "", List.of(stops))));
    }

    @Test
    void closedDayIsAnError() {
        var ctx = Fixtures.ctx(Fixtures.seoul(TUESDAY, 1), Set.of(), Map.of());
        var report = Fixtures.VALIDATOR.validate(
                oneDay(TUESDAY.toString(), new ItineraryDraft.Stop("seoul-gyeongbokgung", "10:00", 90, "")), ctx);
        assertThat(codes(report.errors())).contains("CLOSED_DAY");
    }

    @Test
    void overlapAndUnknownPlaceAreErrors() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 1), Set.of(), Map.of());
        var report = Fixtures.VALIDATOR.validate(oneDay(MONDAY.toString(),
                new ItineraryDraft.Stop("seoul-gyeongbokgung", "10:00", 90, ""),
                new ItineraryDraft.Stop("seoul-gwangjang", "10:30", 60, ""),
                new ItineraryDraft.Stop("no-such-place", "15:00", 60, "")), ctx);
        assertThat(codes(report.errors())).contains("OVERLAP", "UNKNOWN_PLACE");
    }

    @Test
    void notEnoughTravelTimeIsCaught() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 1), Set.of(), Map.of());
        var report = Fixtures.VALIDATOR.validate(oneDay(MONDAY.toString(),
                new ItineraryDraft.Stop("seoul-gyeongbokgung", "10:00", 90, ""),
                new ItineraryDraft.Stop("seoul-lotteworldtower", "11:30", 60, "")), ctx);
        assertThat(codes(report.errors())).contains("NOT_ENOUGH_TRAVEL_TIME");
    }

    @Test
    void missingSelectedPlaceAndRainAreReported() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 1), Set.of("seoul-namsan"),
                Map.of(MONDAY, Fixtures.rain(MONDAY)));
        var report = Fixtures.VALIDATOR.validate(
                oneDay(MONDAY.toString(), new ItineraryDraft.Stop("seoul-gyeongbokgung", "10:00", 90, "")), ctx);
        assertThat(codes(report.errors())).contains("MISSING_SELECTED");
        assertThat(codes(report.warnings())).contains("RAIN_OUTDOOR");
    }

    @Test
    void baselinePlanPassesValidationAndKeepsSelectedPlaces() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 2), Set.of("seoul-namsan", "seoul-tongin"), Map.of());
        AgentRunResult result = planner.plan(ctx);
        assertThat(result.report().errors()).isEmpty();
        assertThat(result.status()).isEqualTo(AgentRunResult.Status.SUCCEEDED);
        assertThat(result.draft().days()).hasSize(2);
        List<String> ids = result.draft().days().stream()
                .flatMap(d -> d.stops().stream()).map(ItineraryDraft.Stop::placeId).toList();
        assertThat(ids).contains("seoul-namsan", "seoul-tongin").doesNotHaveDuplicates();
        // 통인시장은 월요일 휴무라 둘째 날(화)로 가야 한다.
        var tuesdayIds = result.draft().days().get(1).stops().stream().map(ItineraryDraft.Stop::placeId).toList();
        assertThat(tuesdayIds).contains("seoul-tongin");
    }

    @Test
    void baselineOnRainyDayAvoidsOutdoorSights() {
        var ctx = Fixtures.ctx(Fixtures.seoul(MONDAY, 1), Set.of(), Map.of(MONDAY, Fixtures.rain(MONDAY)));
        AgentRunResult result = planner.plan(ctx);
        assertThat(result.report().errors()).isEmpty();
        assertThat(codes(result.report().warnings())).doesNotContain("RAIN_OUTDOOR");
    }
}
