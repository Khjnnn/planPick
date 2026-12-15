package dev.planpick.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.planpick.geo.CandidateLocator;
import dev.planpick.geo.GeoSearchService.Location;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * B02 남은 조건: 자동 위치 검색이 끝나기 전에 사용자가 직접 위치를 고르면, 뒤늦게 끝난 검색 결과가
 * 사용자의 선택을 덮어쓰거나 '확인 필요'로 되돌리지 않는다. 검색을 멈춰 세워 순서를 매번 같게 만든다.
 */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class LookupRaceTest {
    static {
        System.setProperty("planpick.offline", "true");
    }

    @AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean CandidateLocator locator;

    private JsonNode read(MockHttpServletRequestBuilder req) throws Exception {
        var res = mvc.perform(req).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return mapper.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, Object body) {
        return req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private static JsonNode find(JsonNode trip, String name) {
        for (JsonNode c : trip.path("candidates")) if (c.path("name").asText().equals(name)) return c;
        return null;
    }

    @Test
    void lateLookupDoesNotOverwriteAManualPick() throws Exception {
        CountDownLatch searching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        Location far = new Location("가상골목식당 다른 지점", "서울 노원구 가상로 1", 37.65, 127.06, "KR",
                "모의 검색", "Asia/Seoul", false, "");
        when(locator.locate(eq("가상골목식당"), any(), any(), anyString(), anyString(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    searching.countDown();
                    assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
                    finished.countDown();
                    return List.of(far);
                });
        when(locator.refine(any(), anyString(), anyString())).thenAnswer(inv -> inv.getArgument(0));

        ObjectNode booking = mapper.createObjectNode().put("city", "서울").put("arrival", "2027-01-04T08:00")
                .put("departure", "2027-01-05T20:00").put("lodgingName", "시청 호텔")
                .put("area", "중구").put("lat", 37.5641).put("lon", 126.9781);
        String trip = "/api/trips/" + read(json(post("/api/trips/booked"), booking)).path("id").asText();
        JsonNode t = read(json(post(trip + "/sources"), mapper.createObjectNode()
                .put("pastedText", "📍 가상골목식당\n메뉴: 칼국수\n팁: 점심엔 줄이 길어요")));
        JsonNode cand = find(t, "가상골목식당");
        assertThat(cand).isNotNull();
        assertThat(searching.await(20, TimeUnit.SECONDS)).as("자동 위치 검색 시작").isTrue();
        assertThat(read(get(trip)).at("/locations/" + cand.path("id").asText() + "/status").asText()).isEqualTo("SEARCHING");

        // 검색이 멈춰 있는 동안 직접 고른다.
        JsonNode picked = read(json(post(trip + "/places"), mapper.createObjectNode().put("name", "가상골목식당")
                .put("category", "FOOD").put("lat", 37.5700).put("lon", 126.9830).put("minutes", 45).put("indoor", true)
                .put("address", "서울 종로구 가상길 7").put("candidateId", cand.path("id").asText())));
        JsonNode mine = find(picked, "가상골목식당");
        assertThat(mine.path("lat").asDouble()).isEqualTo(37.5700);

        release.countDown();
        assertThat(finished.await(20, TimeUnit.SECONDS)).isTrue();
        Thread.sleep(300); // 검색 스레드가 결과를 반영하려고 시도할 시간을 준다.

        JsonNode after = read(get(trip));
        JsonNode still = find(after, "가상골목식당");
        assertThat(still.path("lat").asDouble()).as("직접 고른 좌표 유지").isEqualTo(37.5700);
        assertThat(still.path("lon").asDouble()).isEqualTo(126.9830);
        assertThat(still.path("placeId").asText()).isEqualTo(mine.path("placeId").asText());
        JsonNode lookup = after.path("locations").path(still.path("id").asText());
        assertThat(lookup.toString()).as("뒤늦은 검색 결과가 붙지 않음").doesNotContain("다른 지점", "SEARCHING");
        assertThat(after.toString()).doesNotContain("가상로 1");
    }
}
