package dev.planpick.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** E04 회귀: 야간 교통편, 같은 링크 재등록, 예약 저장과 일정 생성이 겹칠 때. 키 없이 오프라인 예시 데이터로만 돈다. */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class E04RegressionTest {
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
                .put("departure", "2027-01-06T20:00").put("lodgingName", "시청 호텔")
                .put("area", "중구").put("lat", 37.5641).put("lon", 126.9781);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, Object body) {
        return req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private int status(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req).andReturn().getResponse().getStatus();
    }

    private JsonNode read(MockHttpServletRequestBuilder req) throws Exception {
        var res = mvc.perform(req).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return mapper.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private String booked(ObjectNode body) throws Exception {
        return "/api/trips/" + read(json(post("/api/trips/booked"), body)).path("id").asText();
    }

    /** 밤 늦게 도착해 이틀 뒤 자정을 넘겨 떠나는 항공·기차: 도착일과 출발일엔 방문이 없고 사이 날만 쓴다. */
    @ParameterizedTest
    @ValueSource(strings = {"FLIGHT", "TRAIN"})
    void lateNightArrivalAndAfterMidnightDepartureUseOnlyTheFullDay(String mode) throws Exception {
        ObjectNode body = booking().put("arrival", "2027-01-04T23:30").put("departure", "2027-01-06T00:40")
                .put("arrivalMode", mode).put("departureMode", mode);
        if (mode.equals("TRAIN")) body.put("arrivalStation", "서울역").put("departureStation", "서울역");
        String trip = booked(body);
        JsonNode view = read(get(trip));
        assertThat(view.path("bookings").findValuesAsText("kind")).containsExactly(mode, mode, "HOTEL");
        JsonNode windows = view.path("windows");
        assertThat(windows.size()).isEqualTo(3);
        assertThat(windows.at("/0/start").isNull()).as("도착한 밤").isTrue();
        assertThat(windows.at("/2/start").isNull()).as("자정 넘어 떠나는 날").isTrue();
        assertThat(windows.at("/1/start").isTextual()).isTrue();

        JsonNode plan = read(post(trip + "/plan").param("engine", "baseline")).path("plan");
        assertThat(plan.path("errors").size()).as(plan.path("errors").toString()).isZero();
        JsonNode days = plan.path("days");
        assertThat(days.at("/0/stops").size()).isZero();
        assertThat(days.at("/1/stops").size()).isPositive();
        assertThat(days.at("/2/stops").size()).isZero();
        // 사이 날의 마지막 방문은 그날 안에 끝나고, 떠나는 시각(다음 날 00:40)을 넘기지 않는다.
        JsonNode stops = days.at("/1/stops");
        LocalDateTime lastEnd = LocalDateTime.parse(days.at("/1/date").asText() + "T" + stops.get(stops.size() - 1).path("end").asText());
        assertThat(lastEnd).isBefore(LocalDateTime.parse("2027-01-06T00:40").minusHours(1));
        read(post(trip + "/confirm"));
        assertThat(read(get(trip + "/days/1/next")).path("dayFinished").asBoolean()).isTrue();
        assertThat(read(get(trip + "/days/2/next")).at("/next/placeId").asText()).isNotBlank();
    }

    /** 같은 링크를 다시 넣으면 후보와 기록이 늘지 않고, 이미 고른 후보와 위치는 그대로다. */
    @Test
    void sameLinkTwiceKeepsCandidatesAndSelection() throws Exception {
        String trip = booked(booking());
        ObjectNode source = mapper.createObjectNode().put("url", "https://www.youtube.com/watch?v=AbCdEfGhIjK")
                .put("pastedText", "📍 가상국밥집\n메뉴: 순대국\n\n📍 가상찻집\n팁: 창가 자리");
        JsonNode first = read(json(post(trip + "/sources"), source));
        assertThat(first.path("candidates").findValuesAsText("name")).contains("가상국밥집", "가상찻집");
        JsonNode soup = null;
        for (JsonNode c : first.path("candidates")) if (c.path("name").asText().equals("가상국밥집")) soup = c;
        assertThat(soup).isNotNull();
        String candidateId = soup.path("id").asText();
        JsonNode picked = read(json(post(trip + "/places"), mapper.createObjectNode().put("name", "가상국밥집")
                .put("category", "FOOD").put("lat", 37.566).put("lon", 126.982).put("minutes", 40).put("indoor", true)
                .put("candidateId", candidateId)));
        JsonNode pickedCandidate = null;
        for (JsonNode c : picked.path("candidates")) if (c.path("id").asText().equals(candidateId)) pickedCandidate = c;
        assertThat(pickedCandidate).isNotNull();

        JsonNode again = read(json(post(trip + "/sources"), source));
        assertThat(again.path("candidates").size()).isEqualTo(picked.path("candidates").size());
        assertThat(again.path("sources").size()).isEqualTo(1);
        JsonNode still = null;
        for (JsonNode c : again.path("candidates")) if (c.path("id").asText().equals(candidateId)) still = c;
        assertThat(still).as("다시 넣어도 같은 후보").isNotNull();
        assertThat(still.path("placeId").asText()).isEqualTo(pickedCandidate.path("placeId").asText());
        assertThat(still.path("lat").asDouble()).isEqualTo(37.566);
        assertThat(again.path("selectionOrder")).isEqualTo(picked.path("selectionOrder"));
    }

    /**
     * 예약 저장(여행 기간 변경)과 일정 생성을 동시에 보내도 옛 예약으로 만든 일정이 새 예약 위에 남지 않는다.
     * 두 요청은 각각 성공하거나 "처리 중 바뀌었어요"(409)로 끝나고, 500은 없다. 저장이 409면 이전 예약이 그대로 남는다.
     */
    @Test
    void savingReservationsWhileGeneratingNeverLeavesAStalePlan() throws Exception {
        String trip = booked(booking());
        read(post(trip + "/places/seoul-gyeongbokgung"));
        read(post(trip + "/places/seoul-namsan"));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statuses = new ArrayList<>();
        String saved = "2027-01-06T20:00";
        try {
            for (int i = 0; i < 24; i++) {
                String departure = i % 2 == 0 ? "2027-01-05T20:00" : "2027-01-06T20:00";
                CountDownLatch go = new CountDownLatch(1);
                Future<Integer> plan = pool.submit(() -> { go.await(); return status(post(trip + "/plan").param("engine", "baseline")); });
                Future<Integer> save = pool.submit(() -> { go.await();
                    return status(json(put(trip + "/reservations"), booking().put("departure", departure))); });
                go.countDown();
                statuses.add(plan.get());
                int saveStatus = save.get();
                statuses.add(saveStatus);
                // 생성이 먼저 끝나면 저장이 409(새로고침 안내)로 거절될 수 있다. 그때는 이전 예약이 그대로여야 한다.
                if (saveStatus == 200) saved = departure;
                JsonNode view = read(get(trip));
                assertThat(view.at("/constraints/departure").asText()).as("회차 " + i + " 저장 " + saveStatus).startsWith(saved);
                JsonNode p = view.path("plan");
                if (!p.isNull() && !p.isMissingNode()) {
                    // 남아 있는 일정은 지금 예약의 날짜 수와 마지막 날짜를 따라야 한다.
                    assertThat(p.path("days").size()).as("회차 " + i).isEqualTo(view.path("windows").size());
                    assertThat(p.at("/days/" + (p.path("days").size() - 1) + "/date").asText()).isEqualTo(saved.substring(0, 10));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).allMatch(s -> s == 200 || s == 409);
        assertThat(statuses).contains(200);
        // 마지막으로 한 번 더 저장하면(겹치는 생성 없이) 반드시 반영된다.
        read(json(put(trip + "/reservations"), booking().put("departure", "2027-01-05T20:00")));
        assertThat(read(get(trip)).at("/constraints/departure").asText()).startsWith("2027-01-05T20:00");
    }
}
