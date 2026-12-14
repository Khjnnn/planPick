package dev.planpick.factcheck;

import dev.planpick.Fixtures;
import dev.planpick.agent.UsageTally;
import dev.planpick.config.ClaudeGateway;
import dev.planpick.config.PlanPickProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static dev.planpick.Fixtures.MONDAY;
import static org.assertj.core.api.Assertions.assertThat;

class FactCheckServiceTest {

    private final FactCheckService service = new FactCheckService(Fixtures.PLACES,
            new WebFactChecker(new ClaudeGateway(null), new PlanPickProperties(null, null, null, null, null, null),
                    new UsageTally()));

    @Test
    void closedOnPlannedDayIsAProblem() {
        var tongin = Fixtures.PLACES.findById("seoul-tongin").orElseThrow();
        FactCheckResult r = service.check(tongin, List.of(MONDAY), Map.of());
        assertThat(r.level()).isEqualTo(FactCheckResult.Level.PROBLEM);
        assertThat(r.findings()).anyMatch(f -> f.kind().equals("CLOSED_DAY"));
    }

    @Test
    void openDayWithoutWebCheckIsNotAProblem() {
        var gwangjang = Fixtures.PLACES.findById("seoul-gwangjang").orElseThrow();
        FactCheckResult r = service.check(gwangjang, List.of(MONDAY), Map.of(MONDAY, Fixtures.rain(MONDAY)));
        assertThat(r.level()).isNotEqualTo(FactCheckResult.Level.PROBLEM);
    }

    @Test
    void webVerdictClosedBecomesProblem() {
        WebVerdict v = new WebVerdict();
        v.status = WebVerdict.Status.CLOSED;
        v.evidence = "폐업 안내 글";
        assertThat(FactCheckService.fromWeb(v).level()).isEqualTo(FactCheckResult.Level.PROBLEM);
    }
}
