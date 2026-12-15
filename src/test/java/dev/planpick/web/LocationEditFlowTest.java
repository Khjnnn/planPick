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

/**
 * A01·A02: 직접 넣은 장소의 위치를 바꿀 때 주소와 ID가 섞이지 않는지 서버 쪽에서 확인한다.
 * 브라우저가 예전 주소를 그대로 보내도 멀리 옮긴 핀에는 붙지 않아야 한다.
 */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class LocationEditFlowTest {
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

    private JsonNode call(MockHttpServletRequestBuilder req, Object body) throws Exception {
        if (body != null) req = req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        var r = mvc.perform(req).andReturn().getResponse();
        String text = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(text).isLessThan(300);
        return mapper.readTree(text);
    }

    private String trip() throws Exception {
        ObjectNode body = mapper.createObjectNode().put("city", "부산").put("arrival", "2026-12-17T09:00")
                .put("departure", "2026-12-17T21:00").put("arrivalMode", "TRAIN").put("departureMode", "TRAIN")
                .put("lodgingName", "부산역").put("baseKind", "STATION").put("lat", 35.1151).put("lon", 129.0403)
                .put("scenario", "BALANCED").put("pace", "NORMAL");
        return call(post("/api/trips/booked"), body).path("id").asText();
    }

    private ObjectNode pin(String name, double lat, double lon, String address) {
        return mapper.createObjectNode().put("name", name).put("category", "CAFE").put("minutes", 60).put("indoor", true)
                .put("lat", lat).put("lon", lon).put("address", address).put("candidateOnly", true);
    }

    private static JsonNode candidate(JsonNode trip, String id) {
        for (JsonNode c : trip.path("candidates")) if (c.path("id").asText().equals(id)) return c;
        return null;
    }

    @Test
    void farPinMoveDropsOldAddressButNearbyNudgeKeepsFloor() throws Exception {
        String id = trip();
        JsonNode t = call(post("/api/trips/" + id + "/places"), pin("남포 예시카페", 35.097, 129.030, "부산 중구 남포동 1234 3층").put("dayNo", 1));
        JsonNode cafe = t.path("candidates").get(0);
        String cid = cafe.path("id").asText();

        // 같은 건물 안 20m 이동: 층까지 적힌 주소 유지
        t = call(post("/api/trips/" + id + "/places"), pin("남포 예시카페", 35.09715, 129.03005, "부산 중구 남포동 1234 3층")
                .put("candidateId", cid).put("editLocation", true));
        assertThat(candidate(t, cid).path("areaHint").asText()).isEqualTo("부산 중구 남포동 1234 3층");
        assertThat(t.path("locations").path(cid).path("status").asText()).isNotEqualTo("CHECK");

        // 13km 이동인데 예전 주소를 그대로 보냄: 주소를 비우고 확인 필요로 남긴다
        t = call(post("/api/trips/" + id + "/places"), pin("남포 예시카페", 35.1585, 129.1615, "부산 중구 남포동 1234 3층")
                .put("candidateId", cid).put("editLocation", true));
        JsonNode moved = candidate(t, cid);
        assertThat(moved.path("areaHint").asText()).isEmpty();
        assertThat(moved.path("lat").asDouble()).isEqualTo(35.1585);
        assertThat(t.path("locations").path(cid).path("status").asText()).isEqualTo("CHECK");

        // 더 짧은 새 주소를 고르면 그대로 쓰고 확인 필요를 푼다
        t = call(post("/api/trips/" + id + "/places"), pin("해운대 예시카페", 35.158, 129.161, "부산 해운대구 우동 1")
                .put("candidateId", cid).put("editLocation", true));
        moved = candidate(t, cid);
        assertThat(moved.path("areaHint").asText()).isEqualTo("부산 해운대구 우동 1");
        assertThat(moved.path("name").asText()).isEqualTo("해운대 예시카페");
        assertThat(moved.path("placeId").asText()).isEqualTo(cafe.path("placeId").asText());
        assertThat(t.path("locations").path(cid).isMissingNode() || !t.path("locations").path(cid).path("status").asText().equals("CHECK")).isTrue();
        assertThat(t.path("manual").path("entries")).hasSize(1);

        JsonNode again = call(get("/api/trips/" + id), null);
        assertThat(candidate(again, cid).path("areaHint").asText()).isEqualTo("부산 해운대구 우동 1");
    }

    @Test
    void firstCoordinateOnlyPinDoesNotInheritThePostAddress() throws Exception {
        String base = "/api/trips/" + trip();
        String oldAddress = "부산 수영구 광안해변로 219";
        JsonNode original = call(post(base + "/sources"), mapper.createObjectNode()
                .put("pastedText", "📍 예시바다카페\n주소: " + oldAddress)).at("/candidates/0");
        assertThat(original.path("areaHint").asText()).contains("광안해변로");
        String cid = original.path("id").asText();
        call(post(base + "/places"), pin("예시바다카페", 35.099, 129.030, "").put("candidateId", cid).put("dayNo", 1));
        JsonNode saved = call(get(base), null);
        assertThat(candidate(saved, cid).path("areaHint").asText()).isEmpty();
        assertThat(saved.path("locations").path(cid).path("status").asText()).isEqualTo("CHECK");
        assertThat(saved.path("locations").path(cid).path("matches")).isEmpty();
        var manual = mapper.createObjectNode().put("apply", true);
        manual.set("entries", saved.at("/manual/entries"));
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base + "/manual"), manual);
        call(post(base + "/confirm"), mapper.createObjectNode());
        String days = call(get(base + "/summary"), null).path("days").toString();
        assertThat(days).contains("위치 확인 필요").doesNotContain("광안해변로");
    }

    @Test
    void addingAnotherPlaceKeepsEarlierPlaceAndGivesNewId() throws Exception {
        String id = trip();
        JsonNode t = call(post("/api/trips/" + id + "/places"), pin("남포 예시카페", 35.097, 129.030, "부산 중구 남포동 1234").put("dayNo", 1));
        String first = t.path("candidates").get(0).path("id").asText();
        ObjectNode beach = pin("해운대해수욕장 예시", 35.1587, 129.1604, "부산 해운대구 우동").put("dayNo", 1);
        beach.put("category", "NATURE").put("indoor", false);
        t = call(post("/api/trips/" + id + "/places"), beach);
        assertThat(t.path("candidates")).hasSize(2);
        JsonNode cafe = candidate(t, first);
        assertThat(cafe.path("category").asText()).isEqualTo("CAFE");
        assertThat(cafe.path("lat").asDouble()).isEqualTo(35.097);
        JsonNode other = t.path("candidates").get(0).path("id").asText().equals(first) ? t.path("candidates").get(1) : t.path("candidates").get(0);
        assertThat(other.path("category").asText()).isEqualTo("NATURE");
        assertThat(other.path("placeId").asText()).isNotEqualTo(cafe.path("placeId").asText());
        assertThat(t.path("manual").path("entries")).hasSize(2);
    }
}
