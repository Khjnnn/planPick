package dev.planpick.agent;

import com.anthropic.core.JsonValue;
import com.anthropic.models.beta.messages.BetaTool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.WeatherDay;
import dev.planpick.place.PlaceQuery;
import dev.planpick.route.LegEstimate;
import dev.planpick.route.RouteOptimizer;
import dev.planpick.route.TravelEstimator;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 일정 에이전트가 쓰는 도구 4개의 정의와 실행. 도구는 모두 결정적(deterministic)인 서버 코드라
 * 테스트에서 Claude 없이 그대로 검증할 수 있다.
 */
@Component
public class PlannerTools {

    public static final String SEARCH_PLACES = "search_places";
    public static final String GET_WEATHER = "get_weather";
    public static final String OPTIMIZE_ROUTE = "optimize_route";
    public static final String SUBMIT_ITINERARY = "submit_itinerary";

    private final ObjectMapper mapper;
    private final RouteOptimizer optimizer;
    private final TravelEstimator estimator;
    private final ItineraryValidator validator;

    public PlannerTools(ObjectMapper mapper, RouteOptimizer optimizer, TravelEstimator estimator,
                        ItineraryValidator validator) {
        this.mapper = mapper;
        this.optimizer = optimizer;
        this.estimator = estimator;
        this.validator = validator;
    }

    /** strict 모드 도구 정의. strict 에서는 모든 속성이 required 이고 additionalProperties 가 false 여야 한다. */
    public List<BetaTool> definitions() {
        return List.of(
                tool(SEARCH_PLACES, "여행 도시의 장소를 찾는다. 결과의 id 만 일정에 쓸 수 있다. "
                                + "운영 시간, 휴무 요일, 실내 여부, 권장 체류 시간이 함께 온다.",
                        Map.of(
                                "city", str("도시 이름. 예: 서울, 부산"),
                                "category", Map.of("type", "string", "enum",
                                        List.of("ANY", "ATTRACTION", "CULTURE", "NATURE", "FOOD", "CAFE", "SHOPPING", "NIGHTVIEW"),
                                        "description", "분류. 상관없으면 ANY"),
                                "keyword", str("이름이나 태그 키워드. 없으면 빈 문자열"),
                                "indoor_only", Map.of("type", "boolean", "description", "비 오는 날 실내만 찾을 때 true"),
                                "limit", Map.of("type", "integer", "description", "최대 개수(1~20)")),
                        List.of("city", "category", "keyword", "indoor_only", "limit")),
                tool(GET_WEATHER, "여행 기간의 날씨 예보를 본다. 예보가 없는 날짜는 비어 있다.",
                        Map.of("date", str("yyyy-MM-dd, 전체 기간이면 ALL")),
                        List.of("date")),
                tool(OPTIMIZE_ROUTE, "하루에 갈 장소들의 이동 거리가 짧은 방문 순서와 구간별 이동 방법, 시간 추정을 돌려준다. "
                                + "숙소가 있으면 start_place_id 에 lodging 을 넣어 숙소 복귀까지 계산한다.",
                        Map.of(
                                "place_ids", Map.of("type", "array", "items", Map.of("type", "string")),
                                "start_place_id", str("고정 출발지 id. 없으면 빈 문자열")),
                        List.of("place_ids", "start_place_id")),
                tool(SUBMIT_ITINERARY, "완성한 일정을 제출한다. 서버가 검증해서 오류가 있으면 is_error 로 이유를 돌려주니 고쳐서 다시 제출한다.",
                        Map.of("summary", str("일정 전체를 두세 문장으로 요약"),
                                "days", Map.of("type", "array", "items", daySchema())),
                        List.of("summary", "days")));
    }

    private static Map<String, Object> daySchema() {
        Map<String, Object> stop = Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("place_id", "start_time", "duration_minutes", "note"),
                "properties", Map.of(
                        "place_id", str("search_places 결과의 id"),
                        "start_time", str("HH:mm"),
                        "duration_minutes", Map.of("type", "integer"),
                        "note", str("왜 이 순서와 시간인지 한 줄")));
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("date", "theme", "stops"),
                "properties", Map.of(
                        "date", str("yyyy-MM-dd"),
                        "theme", str("그날의 주제"),
                        "stops", Map.of("type", "array", "items", stop)));
    }

    public ToolOutcome execute(String name, JsonNode input, PlanningContext ctx) {
        try {
            return switch (name) {
                case SEARCH_PLACES -> ToolOutcome.ok(searchPlaces(input, ctx));
                case GET_WEATHER -> ToolOutcome.ok(weather(input, ctx));
                case OPTIMIZE_ROUTE -> optimizeRoute(input, ctx);
                case SUBMIT_ITINERARY -> submit(input, ctx);
                default -> ToolOutcome.fail(json(Map.of("error", "알 수 없는 도구: " + name)));
            };
        } catch (IllegalArgumentException e) {
            return ToolOutcome.fail(json(Map.of("error", e.getMessage())));
        } catch (Exception e) {
            return ToolOutcome.fail(json(Map.of("error", "도구 실행 실패: " + e.getClass().getSimpleName())));
        }
    }

    String searchPlaces(JsonNode in, PlanningContext ctx) {
        String city = in.path("city").asText(ctx.trip().city());
        PlaceQuery q = new PlaceQuery(city, PlaceCategory.fromNullable(in.path("category").asText("ANY")),
                in.path("keyword").asText(""), in.path("indoor_only").asBoolean(false), in.path("limit").asInt(10));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Place p : ctx.places().search(q)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id());
            m.put("name", p.name());
            m.put("category", p.category().name());
            m.put("indoor", p.indoor());
            m.put("stay_minutes", p.stayMinutes());
            m.put("hours", p.hasOpeningHours() ? p.opens() + "-" + p.closes() : "unknown");
            m.put("closed_days", p.closedDays().stream().map(Enum::name).sorted().toList());
            m.put("tags", p.tags());
            m.put("selected_by_user", ctx.mustInclude().contains(p.id()));
            out.add(m);
        }
        return json(Map.of("count", out.size(), "places", out));
    }

    String weather(JsonNode in, PlanningContext ctx) {
        String date = in.path("date").asText("ALL");
        List<Map<String, Object>> out = new ArrayList<>();
        for (LocalDate d : ctx.dates()) {
            if (!"ALL".equalsIgnoreCase(date) && !d.toString().equals(date)) {
                continue;
            }
            WeatherDay w = ctx.weather().get(d);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", d.toString());
            if (w == null) {
                m.put("forecast", "unavailable");
            } else {
                m.put("summary", w.summary());
                m.put("temp_max", w.tempMax());
                m.put("temp_min", w.tempMin());
                m.put("rain_probability", w.precipitationProbability());
            }
            out.add(m);
        }
        return json(Map.of("days", out));
    }

    ToolOutcome optimizeRoute(JsonNode in, PlanningContext ctx) {
        Map<String, GeoPoint> points = new LinkedHashMap<>();
        List<String> unknown = new ArrayList<>();
        for (JsonNode n : in.path("place_ids")) {
            String id = n.asText();
            ctx.point(id).ifPresentOrElse(p -> points.put(id, p), () -> unknown.add(id));
        }
        String start = in.path("start_place_id").asText("");
        if (!start.isEmpty()) {
            ctx.point(start).ifPresentOrElse(p -> points.put(start, p), () -> unknown.add(start));
        }
        if (!unknown.isEmpty()) {
            return ToolOutcome.fail(json(Map.of("error", "없는 장소 id", "ids", unknown)));
        }
        String fixedStart = start.isEmpty() ? null : start;
        String end = TravelConstraints.LODGING_ID.equals(fixedStart) && points.size() > 1 ? fixedStart : null;
        if (end != null && ctx.constraints().finish() != null) {
            // 당일치기에서 다른 역으로 귀가하면 돌아가는 구간도 그 역까지로 잰다.
            points.put(TravelConstraints.FINISH_ID, ctx.constraints().finish());
            end = TravelConstraints.FINISH_ID;
        }
        List<String> order = optimizer.order(points, fixedStart, end);
        List<Map<String, Object>> legs = new ArrayList<>();
        for (int i = 0; i + 1 < order.size(); i++) {
            LegEstimate leg = estimator.estimate(order.get(i), points.get(order.get(i)),
                    order.get(i + 1), points.get(order.get(i + 1)), ctx.scenario());
            Map<String, Object> entry = new LinkedHashMap<>(Map.of("from", leg.fromId(), "to", leg.toId(),
                    "km", leg.distanceKm(), "mode", leg.recommended().mode().name(), "minutes", leg.recommended().minutes()));
            if (ctx.domestic()) {
                entry.put("fare_won", leg.recommended().fareWon());
            }
            legs.add(entry);
        }
        return ToolOutcome.ok(json(Map.of("order", order,
                "total_km", Math.round(optimizer.totalKm(order, points) * 10) / 10.0,
                "legs", legs,
                "note", "직선 거리 기반 추정치입니다. 비 오는 날은 도보 구간이 줄어듭니다.")));
    }

    ToolOutcome submit(JsonNode in, PlanningContext ctx) throws Exception {
        ItineraryDraft draft = mapper.treeToValue(in, ItineraryDraft.class);
        ValidationReport report = validator.validate(draft, ctx);
        if (!report.ok()) {
            return new ToolOutcome(json(Map.of("accepted", false, "errors", report.errors(),
                    "warnings", report.warnings(), "hint", "오류를 모두 고친 일정 전체를 다시 제출하세요.")),
                    true, null, report);
        }
        return new ToolOutcome(json(Map.of("accepted", true, "warnings", report.warnings())), false, draft, report);
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> str(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static BetaTool tool(String name, String description, Map<String, Object> properties, List<String> required) {
        BetaTool.InputSchema.Properties.Builder props = BetaTool.InputSchema.Properties.builder();
        properties.forEach((k, v) -> props.putAdditionalProperty(k, JsonValue.from(v)));
        return BetaTool.builder()
                .name(name)
                .description(description)
                .strict(true)
                .inputSchema(BetaTool.InputSchema.builder()
                        .properties(props.build())
                        .required(required)
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                        .build())
                .build();
    }
}
