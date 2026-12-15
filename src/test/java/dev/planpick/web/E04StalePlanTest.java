package dev.planpick.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.planpick.agent.BaselinePlanner;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * E04 회귀(결정적): 일정을 계산하는 도중에 예약이 바뀌면, 다 만든 옛 일정은 저장되지 않아야 한다.
 * 계산 중간에 멈춰 세우고 그 사이 예약을 저장하므로, 타이밍에 기대는 반복 시험과 달리 매번 같은 순서로 겹친다.
 */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class E04StalePlanTest {
    static {
        System.setProperty("planpick.offline", "true");
    }

    /** 오프라인 표시는 JVM 전역 값이라, 이 클래스가 끝나면 지워 뒤에 도는 단위 시험에 새지 않게 한다. */
    @AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoSpyBean BaselinePlanner baseline;

    private ObjectNode booking(String departure) {
        return mapper.createObjectNode().put("city", "서울").put("arrival", "2027-01-04T08:00")
                .put("departure", departure).put("lodgingName", "시청 호텔")
                .put("area", "중구").put("lat", 37.5641).put("lon", 126.9781);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, Object body) {
        return req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private JsonNode read(MockHttpServletRequestBuilder req) throws Exception {
        var res = mvc.perform(req).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return mapper.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void reservationSavedDuringPlanningRejectsTheOldPlan() throws Exception {
        String trip = "/api/trips/" + read(json(post("/api/trips/booked"), booking("2027-01-06T20:00"))).path("id").asText();
        read(post(trip + "/places/seoul-gyeongbokgung"));
        read(post(trip + "/places/seoul-namsan"));

        CountDownLatch computing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(inv -> {
            computing.countDown();
            assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
            return inv.callRealMethod();
        }).when(baseline).plan(any());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> plan = pool.submit(() -> mvc.perform(post(trip + "/plan").param("engine", "baseline"))
                    .andReturn().getResponse().getStatus());
            assertThat(computing.await(20, TimeUnit.SECONDS)).as("일정 계산 시작").isTrue();
            // 계산이 멈춰 있는 동안 출발을 하루 앞당긴다. 저장은 막히지 않아야 한다.
            read(json(put(trip + "/reservations"), booking("2027-01-05T20:00")));
            release.countDown();
            assertThat(plan.get(30, TimeUnit.SECONDS)).as("옛 예약으로 만든 일정은 409로 거절").isEqualTo(409);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        JsonNode view = read(get(trip));
        assertThat(view.at("/constraints/departure").asText()).startsWith("2027-01-05T20:00");
        JsonNode p = view.path("plan");
        assertThat(p.isNull() || p.isMissingNode()).as("옛 일정이 남지 않음: " + p).isTrue();

        // 다시 만들면 새 예약을 따른다.
        JsonNode again = read(post(trip + "/plan").param("engine", "baseline"));
        JsonNode days = again.path("plan").path("days");
        assertThat(days.size()).isEqualTo(again.path("windows").size());
        assertThat(days.get(days.size() - 1).path("date").asText()).isEqualTo("2027-01-05");
    }
}
