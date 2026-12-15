package dev.planpick.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 키 없이 처음부터 끝까지: 여행 만들기 → 글 붙여넣기 → 후보 고르기 → 일정 → 확정 → 요약표 → 다음 장소. */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false"})
@AutoConfigureMockMvc
class TripFlowTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean dev.planpick.geo.CandidateLocator locator;

    static {
        System.setProperty("planpick.offline", "true");
    }

    /** 오프라인 표시는 JVM 전역 값이라, 이 클래스가 끝나면 지워 뒤에 도는 단위 시험(모의 전송 주입)에 새지 않게 한다. */
    @org.junit.jupiter.api.AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;

    private JsonNode call(MockHttpServletRequestBuilder req) throws Exception {
        String body = mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void fullOfflineFlow() throws Exception {
        assertThat(call(get("/api/status")).path("claude").asBoolean()).isFalse();

        JsonNode trip = call(json(post("/api/trips"), """
                {"trip":{"city":"서울","startDate":"2027-01-04","days":2,"pace":"NORMAL"},"scenario":"BALANCED"}"""));
        String id = trip.path("id").asText();

        call(json(post("/api/trips/" + id + "/bookings"), """
                {"kind":"FLIGHT","arrivalTime":"2027-01-04T07:30"}"""));
        call(json(post("/api/trips/" + id + "/bookings"), """
                {"kind":"FLIGHT","departureTime":"2027-01-05T23:30"}"""));
        call(json(put("/api/trips/" + id + "/lodging"), """
                {"name":"명동 숙소","lat":37.561,"lon":126.985}"""));
        trip = call(json(post("/api/trips/" + id + "/sources"), """
                {"pastedText":"브이로그 자막: 남산서울타워 야경 보고 광장시장에서 빈대떡 먹었어요"}"""));
        JsonNode cands = trip.path("candidates");
        assertThat(cands.size()).isGreaterThanOrEqualTo(2);
        for (JsonNode c : cands) {
            if (!c.path("placeId").isNull()) {
                call(json(put("/api/trips/" + id + "/candidates/" + c.path("id").asText() + "/selection"),
                        "{\"selected\":true}"));
            }
        }

        trip = call(post("/api/trips/" + id + "/plan").param("engine", "baseline"));
        JsonNode plan = trip.path("plan");
        assertThat(plan.path("errors").size()).isZero();
        assertThat(plan.path("days").size()).isEqualTo(2);
        String all = plan.toString();
        assertThat(all).contains("seoul-namsan", "seoul-gwangjang");

        trip = call(post("/api/trips/" + id + "/fact-check"));
        assertThat(trip.path("factChecks").size()).isPositive();

        trip = call(post("/api/trips/" + id + "/confirm"));
        assertThat(trip.path("status").asText()).isEqualTo("CONFIRMED");

        JsonNode summary = call(get("/api/trips/" + id + "/summary"));
        assertThat(summary.path("days").size()).isEqualTo(2);
        assertThat(summary.path("days").get(0).path("rows").size()).isPositive();
        mvc.perform(get("/api/trips/" + id + "/summary.csv")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"));
        mvc.perform(get("/api/trips/" + id + "/summary.md")).andExpect(status().isOk());

        JsonNode next = call(get("/api/trips/" + id + "/days/1/next").param("now", "10:00"));
        String firstStop = next.path("next").path("placeId").asText();
        assertThat(firstStop).isNotBlank();
        JsonNode after = call(json(post("/api/trips/" + id + "/days/1/stops/" + firstStop + "/done"), "{\"now\":\"11:30\"}"));
        assertThat(after.path("next").path("placeId").asText()).isNotEqualTo(firstStop);
    }

    @Test
    void unknownTripIs404AndBadInputIs400() throws Exception {
        mvc.perform(get("/api/trips/nope")).andExpect(status().isNotFound());
        mvc.perform(json(post("/api/trips"), "{\"trip\":{\"city\":\"\",\"startDate\":\"2027-01-04\",\"days\":9}}"))
                .andExpect(status().isBadRequest());
    }
}
