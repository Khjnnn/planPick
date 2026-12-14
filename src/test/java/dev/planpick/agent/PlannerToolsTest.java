package dev.planpick.agent;

import com.fasterxml.jackson.databind.JsonNode;
import dev.planpick.Fixtures;
import dev.planpick.route.RouteOptimizer;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static dev.planpick.Fixtures.MAPPER;
import static dev.planpick.Fixtures.TUESDAY;
import static org.assertj.core.api.Assertions.assertThat;

class PlannerToolsTest {

    private final PlannerTools tools =
            new PlannerTools(MAPPER, new RouteOptimizer(), Fixtures.ESTIMATOR, Fixtures.VALIDATOR);
    private final PlanningContext ctx = Fixtures.ctx(Fixtures.seoul(TUESDAY, 1), Set.of(), Map.of());

    private JsonNode json(String s) throws Exception {
        return MAPPER.readTree(s);
    }

    @Test
    void definitionsAreStrict() {
        assertThat(tools.definitions()).hasSize(4)
                .allSatisfy(t -> assertThat(t.strict()).contains(true));
    }

    @Test
    void searchReturnsFoodPlaces() throws Exception {
        ToolOutcome out = tools.execute(PlannerTools.SEARCH_PLACES,
                json("{\"city\":\"서울\",\"category\":\"FOOD\",\"keyword\":\"\",\"indoor_only\":false,\"limit\":5}"), ctx);
        assertThat(out.error()).isFalse();
        JsonNode body = json(out.content());
        assertThat(body.path("count").asInt()).isBetween(1, 5);
        body.path("places").forEach(p -> assertThat(p.path("category").asText()).isEqualTo("FOOD"));
    }

    @Test
    void invalidSubmitComesBackAsToolError() throws Exception {
        String draft = """
                {"summary":"x","days":[{"date":"%s","theme":"","stops":[
                  {"place_id":"seoul-gyeongbokgung","start_time":"10:00","duration_minutes":90,"note":""}]}]}
                """.formatted(TUESDAY);
        ToolOutcome out = tools.execute(PlannerTools.SUBMIT_ITINERARY, json(draft), ctx);
        assertThat(out.error()).isTrue();
        assertThat(out.accepted()).isNull();
        assertThat(out.content()).contains("CLOSED_DAY");
    }

    @Test
    void foreignRoutesDoNotIncludeKoreanFareEstimates() throws Exception {
        var abroad = new PlanningContext(ctx.trip(), ctx.places(), ctx.weather(), ctx.mustInclude(),
                ctx.constraints(), ctx.scenario(), false);
        var points = json("""
                {"place_ids":["seoul-gyeongbokgung","seoul-bukchon"], "start_place_id":""}
                """);
        assertThat(tools.optimizeRoute(points, ctx).content()).contains("fare_won");
        assertThat(tools.optimizeRoute(points, abroad).content()).contains("minutes").doesNotContain("fare_won");
    }

    @Test
    void unknownToolIsAnError() throws Exception {
        assertThat(tools.execute("rm_rf", json("{}"), ctx).error()).isTrue();
    }
}
