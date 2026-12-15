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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 2026-12-14 독립 QA에서 찾은 문제의 회귀 테스트. 키 없이 예시 데이터로만 돈다. */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class QaRegressionTest {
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

    private ObjectNode booking() {
        return mapper.createObjectNode().put("city", "서울").put("arrival", "2027-01-04T08:00")
                .put("departure", "2027-01-05T20:00").put("lodgingName", "시청 호텔")
                .put("area", "중구").put("lat", 37.5641).put("lon", 126.9781);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, Object body) {
        return req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private JsonNode read(MockHttpServletRequestBuilder req, int status) throws Exception {
        var res = mvc.perform(req).andExpect(status().is(status)).andReturn().getResponse();
        return mapper.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private String booked() throws Exception {
        return "/api/trips/" + read(json(post("/api/trips/booked"), booking()), 200).path("id").asText();
    }

    @Test
    void hotelBookedForOtherDatesIsRejected() throws Exception {
        JsonNode late = read(json(post("/api/trips/booked"), booking()
                .put("checkIn", "2027-01-20T15:00").put("checkOut", "2027-01-21T11:00")), 400);
        assertThat(late.path("error").asText()).contains("여행 기간과 겹치지 않아요");
        JsonNode early = read(json(post("/api/trips/booked"), booking()
                .put("checkIn", "2026-12-20T15:00").put("checkOut", "2026-12-21T11:00")), 400);
        assertThat(early.path("error").asText()).contains("여행 기간과 겹치지 않아요");
        // 도착 전날 밤 체크인처럼 일부만 겹치는 숙박은 그대로 받는다.
        read(json(post("/api/trips/booked"), booking()
                .put("checkIn", "2027-01-03T22:00").put("checkOut", "2027-01-05T11:00")), 200);
    }

    @Test
    void validationMessagesAreKorean() throws Exception {
        JsonNode res = read(json(post("/api/trips/booked"), booking().put("lodgingName", " ")), 400);
        assertThat(res.path("error").asText()).isEqualTo("입력값을 확인해 주세요: 숙소 이름 항목이 비어 있어요.");
    }

    @Test
    void unknownScenarioIsAPlainBadRequest() throws Exception {
        JsonNode res = read(json(put(booked() + "/scenario"), "{\"scenario\":\"FASTEST\"}"), 400);
        assertThat(res.path("error").asText()).isEqualTo("이동 방식을 목록에서 다시 골라 주세요.");
    }

    @Test
    void backupWithBrokenDestinationOrDatesIsNotImported() throws Exception {
        String trip = booked();
        String backup = mvc.perform(get(trip + "/backup.json")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        ObjectNode zone = (ObjectNode) mapper.readTree(backup);
        ((ObjectNode) zone.path("destination")).put("timezone", "Mars/Base");
        read(json(post("/api/trips/import"), zone), 400);
        ObjectNode lat = (ObjectNode) mapper.readTree(backup);
        ((ObjectNode) lat.path("destination")).put("lat", 999);
        read(json(post("/api/trips/import"), lat), 400);
        ObjectNode days = (ObjectNode) mapper.readTree(backup);
        ((ObjectNode) days.path("request")).put("days", 30);
        read(json(post("/api/trips/import"), days), 400);
        read(json(post("/api/trips/import"), backup), 200);
    }

    @Test
    void sameSourceTwiceKeepsOneLogLine() throws Exception {
        String trip = booked();
        String body = "{\"pastedText\":\"오늘은 가상국밥에서 점심을 먹었어요.\"}";
        read(json(post(trip + "/sources"), body), 200);
        JsonNode view = read(json(post(trip + "/sources"), body), 200);
        assertThat(view.path("sources").size()).isEqualTo(1);
    }
}
