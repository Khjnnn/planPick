package dev.planpick.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.agent.AgentRunResult;
import dev.planpick.agent.BaselinePlanner;
import dev.planpick.agent.PlannerAgent;
import dev.planpick.agent.PlanningContext;
import dev.planpick.agent.TravelConstraints;
import dev.planpick.agent.UsageTally;
import dev.planpick.config.ClaudeGateway;
import dev.planpick.config.PlanPickProperties;
import dev.planpick.domain.Pace;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.place.PlaceProvider;
import dev.planpick.route.MoveScenario;
import dev.planpick.sns.ClaudePlaceExtractor;
import dev.planpick.sns.DictionaryPlaceExtractor;
import dev.planpick.sns.ExtractedPlaces;
import dev.planpick.sns.CandidateResolver;
import dev.planpick.sns.PlaceExtractor;
import dev.planpick.sns.SourceText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 같은 시나리오를 규칙 엔진(baseline)과 Claude 에이전트에 돌려 비교한다.
 * 실행: ./gradlew bootRun --args='--spring.profiles.active=eval'  → eval-results.md
 * Claude 자격 증명이 없으면 baseline 만 돈다.
 */
@Component
@Profile("eval")
public class EvalRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    private final ObjectMapper mapper;
    private final PlaceProvider places;
    private final BaselinePlanner baseline;
    private final PlannerAgent agent;
    private final ClaudeGateway gateway;
    private final PlanPickProperties props;

    public EvalRunner(ObjectMapper mapper, PlaceProvider places, BaselinePlanner baseline, PlannerAgent agent,
                      ClaudeGateway gateway, PlanPickProperties props) {
        this.mapper = mapper;
        this.places = places;
        this.baseline = baseline;
        this.agent = agent;
        this.gateway = gateway;
        this.props = props;
    }

    @Override
    public void run(String... args) throws Exception {
        boolean claude = gateway.available();
        StringBuilder md = new StringBuilder("# PlanPick 평가 결과 (" + LocalDateTime.now().withNano(0) + ")\n\n");
        md.append(claude ? "Claude: 사용 (" + props.anthropic().model() + ")\n\n"
                : "Claude: 자격 증명이 없어 기준 엔진만 실행\n\n");

        md.append("## 일정 짜기\n\n| 시나리오 | 엔진 | 결과 | 첫 제출 통과 | 수정 | 도구 호출 | 경고 | 토큰(입력/출력) | 비용($) |\n")
                .append("|---|---|---|---|---|---|---|---|---|\n");
        Map<String, int[]> pass = new HashMap<>();
        for (JsonNode s : read("eval/scenarios.json").path("scenarios")) {
            PlanningContext ctx = context(s);
            List<AgentRunResult> runs = new ArrayList<>();
            runs.add(baseline.plan(ctx));
            if (claude) {
                runs.add(agent.plan(ctx));
            }
            for (AgentRunResult r : runs) {
                boolean ok = r.status() == AgentRunResult.Status.SUCCEEDED && r.report().errors().isEmpty();
                pass.computeIfAbsent(r.engine(), k -> new int[2])[0] += ok ? 1 : 0;
                pass.get(r.engine())[1]++;
                var u = r.usage() == null ? UsageTally.Snapshot.empty() : r.usage();
                md.append("| %s | %s | %s | %s | %d | %d | %d | %d/%d | %.4f |\n".formatted(
                        s.path("id").asText(), r.engine(), ok ? "통과" : "실패 " + codes(r),
                        r.firstSubmitPassed() ? "예" : "아니오", r.revisions(), r.toolCalls(),
                        r.report().warnings().size(), u.inputTokens(), u.outputTokens(), u.costUsd()));
            }
        }
        md.append("\n");
        pass.forEach((engine, p) -> md.append("- ").append(engine).append(" 통과율: ")
                .append(p[0]).append("/").append(p[1]).append("\n"));

        md.append("\n## SNS 글에서 후보 뽑기\n\n| 예시 | 추출기 | 찾음 | 놓침 | 나오면 안 되는 것 |\n|---|---|---|---|---|\n");
        List<PlaceExtractor> extractors = new ArrayList<>(List.of(new DictionaryPlaceExtractor(places)));
        UsageTally extractUsage = new UsageTally();
        if (claude) {
            extractors.add(new ClaudePlaceExtractor(gateway, props, extractUsage));
        }
        CandidateResolver resolver = new CandidateResolver(places);
        for (JsonNode s : read("eval/sns-samples.json").path("samples")) {
            SourceText src = new SourceText("eval:" + s.path("id").asText(), s.path("platform").asText(),
                    s.path("id").asText(), s.path("text").asText(), "");
            for (PlaceExtractor ex : extractors) {
                ExtractedPlaces out = ex.extract(src, s.path("city").asText());
                Set<String> foundIds = new LinkedHashSet<>();
                List<String> names = new ArrayList<>();
                out.places.forEach(i -> {
                    names.add(i.name);
                    resolver.match(i.name, s.path("city").asText()).ifPresent(p -> foundIds.add(p.id()));
                });
                List<String> missed = new ArrayList<>();
                s.path("expect").forEach(e -> {
                    if (!foundIds.contains(e.asText())) {
                        missed.add(e.asText());
                    }
                });
                List<String> leaked = new ArrayList<>();
                s.path("mustNot").forEach(n -> names.stream().filter(x -> x.contains(n.asText())).forEach(leaked::add));
                md.append("| %s | %s | %s | %s | %s |\n".formatted(s.path("id").asText(), ex.name(),
                        String.join(", ", foundIds), missed.isEmpty() ? "-" : String.join(", ", missed),
                        leaked.isEmpty() ? "없음" : "**" + String.join(", ", leaked) + "**"));
            }
        }
        if (claude) {
            var u = extractUsage.snapshot(props.anthropic().pricing());
            md.append("\n후보 뽑기 Claude 사용량: 호출 %d회, 입력 %d / 출력 %d 토큰, $%.4f\n"
                    .formatted(u.calls(), u.inputTokens(), u.outputTokens(), u.costUsd()));
        }
        Path out = Path.of("eval-results.md");
        Files.writeString(out, md, StandardCharsets.UTF_8);
        log.info("\n{}\n평가 결과를 {} 에 저장했습니다.", md, out.toAbsolutePath());
    }

    private static String codes(AgentRunResult r) {
        return r.report().errors().stream().map(i -> i.code()).distinct().toList().toString();
    }

    PlanningContext context(JsonNode s) {
        LocalDate start = LocalDate.parse(s.path("startDate").asText());
        TripRequest trip = new TripRequest(s.path("city").asText(), start, s.path("days").asInt(1), null, null,
                Pace.valueOf(s.path("pace").asText("NORMAL")), List.of(), s.path("notes").asText(""));
        Map<LocalDate, WeatherDay> weather = new HashMap<>();
        s.path("rainDays").forEach(d -> weather.put(LocalDate.parse(d.asText()),
                new WeatherDay(LocalDate.parse(d.asText()), "비(평가용 가정)", 8, 2, 85)));
        Set<String> must = new LinkedHashSet<>();
        s.path("mustInclude").forEach(m -> must.add(m.asText()));
        TravelConstraints tc = new TravelConstraints(
                s.hasNonNull("arrival") ? LocalDateTime.parse(s.path("arrival").asText()) : null,
                s.hasNonNull("departure") ? LocalDateTime.parse(s.path("departure").asText()) : null, null, null);
        return new PlanningContext(trip, places, weather, must, tc, MoveScenario.BALANCED);
    }

    private JsonNode read(String resource) throws Exception {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return mapper.readTree(in);
        }
    }
}
