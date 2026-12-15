package dev.planpick.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * D01·D02: 여행 중 '다음 장소'가 브레이크타임·라스트오더를 지키고, 마지막 방문 뒤에도 귀가 구간과 지연을 알려 주는지.
 * 예시 장소 자료만 쓰고 외부로 나가지 않는다.
 */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class OpeningRulesFlowTest {
    static {
        System.setProperty("planpick.offline", "true");
    }

    /** 오프라인 표시는 JVM 전역 값이라, 이 클래스가 끝나면 지워 뒤에 도는 단위 시험(모의 전송 주입)에 새지 않게 한다. */
    @org.junit.jupiter.api.AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private static final String DAY = "2026-12-17";

    private ObjectNode dayTrip() {
        return mapper.createObjectNode().put("city", "부산").put("arrival", DAY + "T08:00").put("departure", DAY + "T23:50")
                .put("arrivalMode", "TRAIN").put("departureMode", "TRAIN").put("arrivalStation", "부산역")
                .put("departureStation", "노포역").put("lodgingName", "부산역").put("baseKind", "STATION")
                .put("endName", "노포역").put("endLat", 35.2835).put("endLon", 129.0953)
                .put("lat", 35.1151).put("lon", 129.0403).put("dayStart", "09:00").put("dayEnd", "23:00")
                .put("scenario", "BALANCED").put("pace", "NORMAL");
    }

    private JsonNode call(MockHttpServletRequestBuilder req, Object body) throws Exception {
        if (body != null) req = req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        var r = mvc.perform(req).andReturn().getResponse();
        String text = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(text).isLessThan(300);
        return mapper.readTree(text);
    }

    /** 식당 하나를 12:00에 30분 넣고 확정한 여행. 식당과 출발점은 같은 좌표다. */
    private String[] confirmedMeal(ObjectNode booking, String hours) throws Exception {
        String id = call(post("/api/trips/booked"), booking).path("id").asText();
        JsonNode c = call(post("/api/trips/" + id + "/sources"), mapper.createObjectNode()
                .put("pastedText", "📍 휴식식당\n영업시간: " + hours + "\n추천 메뉴: 비빔밥")).path("candidates").get(0);
        JsonNode t = call(post("/api/trips/" + id + "/places"), mapper.createObjectNode().put("name", c.path("name").asText())
                .put("category", "FOOD").put("minutes", 30).put("indoor", true).put("lat", 35.1151).put("lon", 129.0403)
                .put("candidateId", c.path("id").asText()).put("candidateOnly", true).put("dayNo", 1));
        ObjectNode entry = ((ObjectNode) t.path("manual").path("entries").get(0).deepCopy()).put("start", "12:00");
        ObjectNode manual = mapper.createObjectNode().put("apply", true);
        manual.putArray("entries").add(entry);
        call(put("/api/trips/" + id + "/manual"), manual);
        call(post("/api/trips/" + id + "/confirm"), mapper.createObjectNode());
        return new String[]{id, entry.path("placeId").asText()};
    }

    private JsonNode next(String id, String now) throws Exception {
        return call(get("/api/trips/" + id + "/days/1/next").param("now", now), null);
    }

    @Test
    void breakAndLastOrderAreNeverReportedAsOk() throws Exception {
        String id = confirmedMeal(dayTrip(), "11:00 - 21:00 (브레이크타임 15:00-17:00, 라스트오더 19:00)")[0];

        JsonNode inBreak = next(id, "15:30");
        assertThat(inBreak.path("remaining").get(0).path("status").asText()).contains("브레이크타임").isNotEqualTo("OK");
        assertThat(inBreak.path("remaining").get(0).path("newStart").asText()).isEqualTo("17:00");
        assertThat(inBreak.path("tip").asText()).contains("17:00부터");

        JsonNode late = next(id, "19:20");
        assertThat(late.path("remaining").get(0).path("status").asText()).contains("라스트오더").isNotEqualTo("OK");
        assertThat(late.path("tip").asText()).contains("주문할 수 없어요");

        // 경계: 브레이크 시작 시각에 끝나는 방문과 라스트오더 정각 도착은 들어갈 수 있다.
        assertThat(next(id, "14:30").path("remaining").get(0).path("status").asText()).isEqualTo("OK");
        assertThat(next(id, "19:00").path("remaining").get(0).path("status").asText()).isEqualTo("OK");
        assertThat(next(id, "17:00").path("remaining").get(0).path("status").asText()).isEqualTo("OK");
    }

    @Test
    void btShorthandIsStoredAndUsedForPlacementAndGuidance() throws Exception {
        String id = confirmedMeal(dayTrip(), "11:00 - 22:00 (BT15:00-16:30)")[0];
        JsonNode place = call(get("/api/trips/" + id + "/backup.json"), null).path("ownPlaces").get(0);
        assertThat(place.path("breakStart").asText()).isEqualTo("15:00:00");
        assertThat(place.path("breakEnd").asText()).isEqualTo("16:30:00");
        JsonNode wait = next(id, "15:10");
        assertThat(wait.path("remaining").get(0).path("newStart").asText()).isEqualTo("16:30");
        assertThat(wait.path("remaining").get(0).path("status").asText()).contains("브레이크타임 15:00~16:30");
    }

    @Test
    void lastVisitDoneOrSkippedStillShowsTheReturnLegAndDelay() throws Exception {
        String[] trip = confirmedMeal(dayTrip(), "11:00 - 21:00 (브레이크타임 15:00-17:00, 라스트오더 19:00)");
        JsonNode done = call(post("/api/trips/" + trip[0] + "/days/1/stops/" + trip[1] + "/done"),
                mapper.createObjectNode().put("now", "22:45").put("skipped", false));
        assertThat(done.path("dayFinished").asBoolean()).isTrue();
        JsonNode back = done.path("returnTrip");
        assertThat(back.path("name").asText()).isEqualTo("노포역");
        assertThat(back.path("leg").path("minutes").asInt()).isPositive();
        assertThat(back.path("arriveAt").asText()).startsWith("2026-12-18T");
        assertThat(back.path("departure").asText()).isEqualTo("23:50");
        assertThat(back.path("bufferMinutes").asInt()).isEqualTo(40);
        assertThat(back.path("late").asBoolean()).isTrue();
        assertThat(done.path("tip").asText()).doesNotContain("일정을 모두 마쳤어요").contains("귀가가 남았어요").contains("다음 날(12월 18일)").contains("놓칠 수");

        // 같은 날 다시 시작해 건너뛰기로 끝내도 귀가 구간은 남는다. 21:00 출발이면 제시간 대조군이다.
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                "/api/trips/" + trip[0] + "/days/1/progress"), null);
        JsonNode skipped = call(post("/api/trips/" + trip[0] + "/days/1/stops/" + trip[1] + "/done"),
                mapper.createObjectNode().put("now", "21:00").put("skipped", true));
        assertThat(skipped.path("returnTrip").path("late").asBoolean()).isFalse();
        assertThat(skipped.path("returnTrip").path("eta").asText()).doesNotStartWith("+");
        assertThat(skipped.path("tip").asText()).contains("준비 여유 40분을 두고도");
    }

    @Test
    void liveDateAfterMidnightIsNotReplacedByThePlannedDay() throws Exception {
        String[] trip = confirmedMeal(dayTrip(), "11:00 - 21:00");
        String day = "/api/trips/" + trip[0] + "/days/1";
        JsonNode completed = call(post(day + "/stops/" + trip[1] + "/done"),
                mapper.createObjectNode().put("date", "2026-12-18").put("now", "00:07")
                        .put("lat", 35.2835).put("lon", 129.0953).put("skipped", true));
        JsonNode refreshed = call(get(day + "/next").param("now", "00:07").param("date", "2026-12-18")
                .param("lat", "35.2835").param("lon", "129.0953"), null);
        for (JsonNode nav : java.util.List.of(completed, refreshed)) {
            assertThat(nav.path("dayFinished").asBoolean()).isTrue();
            assertThat(nav.at("/returnTrip/late").asBoolean()).isTrue();
            assertThat(nav.at("/returnTrip/lateMinutes").asInt()).isEqualTo(57);
            assertThat(nav.at("/returnTrip/arriveAt").asText()).isEqualTo("2026-12-18T00:07");
            assertThat(nav.path("tip").asText()).contains("17분 지났어요").doesNotContain("분 남아요");
        }
        // 시각만 주는 구형 요청은 해당 일차의 미리보기다.
        assertThat(next(trip[0], "00:07").at("/returnTrip/late").asBoolean()).isFalse();
        assertThat(mvc.perform(get(day + "/next").param("date", "2026-12-18"))
                .andReturn().getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void lodgingNightReturnsToTheLodgingWithoutATransportDeadline() throws Exception {
        ObjectNode stay = dayTrip().put("departure", "2026-12-18T18:00").put("baseKind", "LODGING")
                .put("lodgingName", "숙소").putNull("endName").putNull("endLat").putNull("endLon")
                .put("departureStation", "부산역");
        String[] trip = confirmedMeal(stay, "11:00 - 21:00");
        JsonNode done = call(post("/api/trips/" + trip[0] + "/days/1/stops/" + trip[1] + "/done"),
                mapper.createObjectNode().put("now", "13:00").put("skipped", false));
        JsonNode back = done.path("returnTrip");
        assertThat(back.path("name").asText()).isEqualTo("숙소");
        assertThat(back.path("departure").isNull()).isTrue();
        assertThat(back.path("late").asBoolean()).isFalse();
    }
}
