package dev.planpick.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.planpick.geo.GeoSearchService.Location;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class WorldTripTest {
    static {
        System.setProperty("planpick.offline", "true");
    }

    /** 오프라인 표시는 JVM 전역 값이라, 이 클래스가 끝나면 지워 뒤에 도는 단위 시험(모의 전송 주입)에 새지 않게 한다. */
    @org.junit.jupiter.api.AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean dev.planpick.geo.CandidateLocator locator;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private ObjectNode booking(String city, String countryCode, String timezone, double lat, double lon) {
        ObjectNode body = mapper.createObjectNode().put("city", city)
                .put("arrival", "2027-01-04T10:00").put("departure", "2027-01-04T22:00")
                .put("lodgingName", city + " 호텔").put("lat", lat).put("lon", lon);
        body.putObject("destination").put("countryCode", countryCode).put("timezone", timezone)
                .put("lat", lat).put("lon", lon);
        return body;
    }

    private ObjectNode tokyo() {
        return booking("도쿄", "JP", "Asia/Tokyo", 35.6895, 139.6917)
                .put("arrivalMode", "TRAIN").put("arrivalStation", "도쿄역")
                .put("departureMode", "FLIGHT").put("departureStation", "하네다공항")
                .put("lat", 35.6812).put("lon", 139.7671);
    }

    private MockHttpServletRequestBuilder jsonPost(String path, ObjectNode body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private JsonNode call(MockHttpServletRequestBuilder request) throws Exception {
        return mapper.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void automaticLookupKeepsTheChosenBranchAndHighlightsThroughExport() throws Exception {
        Location a = new Location("수풀박물관 본관", "Tokyo 1", 35.6813, 139.7671, "JP", "지도", "Asia/Tokyo", false, "");
        Location b = new Location("수풀박물관 별관", "Tokyo 2", 35.6814, 139.7672, "JP", "지도", "Asia/Tokyo", false, "");
        when(locator.locate(org.mockito.ArgumentMatchers.eq("수풀박물관"), org.mockito.ArgumentMatchers.eq(""), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("도쿄"), org.mockito.ArgumentMatchers.eq("JP"), org.mockito.ArgumentMatchers.eq(35.6812), org.mockito.ArgumentMatchers.eq(139.7671))).thenReturn(List.of(a, b));
        String trip = "/api/trips/" + call(jsonPost("/api/trips/booked", tokyo())).path("id").asText();
        String text = "📍수풀박물관\n특징: 희귀 식물 전시\n꿀팁: 평일 오전에 입장";
        JsonNode extracted = call(jsonPost(trip + "/sources", mapper.createObjectNode().put("pastedText", text)));
        String cid = extracted.at("/candidates/0/id").asText();
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
            JsonNode lookup = call(get(trip + "/locations")).path(cid);
            assertThat(lookup.path("status").asText()).isEqualTo("CHECK");
            assertThat(lookup.path("matches").size()).isEqualTo(2);
        });
        ObjectNode place = mapper.createObjectNode().put("candidateId", cid).put("name", b.name())
                .put("address", b.address()).put("lat", b.lat()).put("lon", b.lon()).put("minutes", 45)
                .put("category", "CULTURE").put("candidateOnly", true);
        JsonNode linked = call(jsonPost(trip + "/places", place));
        assertThat(linked.at("/candidates/0/selected").asBoolean(true)).isFalse();
        assertThat(linked.path("locations").path(cid).path("matches").findValuesAsText("address"))
                .containsExactly(b.address());
        ObjectNode draft = mapper.createObjectNode().put("apply", true);
        draft.putArray("entries").addObject().put("placeId", linked.at("/candidates/0/placeId").asText())
                .put("dayNo", 1).put("minutes", 45);
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(trip + "/manual")
                .contentType(MediaType.APPLICATION_JSON).content(draft.toString()));
        call(post(trip + "/confirm"));
        for (String ext : List.of(".csv", ".md")) {
            String file = mvc.perform(get(trip + "/summary" + ext)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(file).contains(b.address(), "희귀 식물 전시", "평일 오전에 입장").doesNotContain(a.address());
        }
    }

    @Test
    void changingTheAutoPickedBranchRecalculatesTheRouteAndKeepsTheUserEditedSchedule() throws Exception {
        Location a = new Location("수풀박물관 본관", "Tokyo 1", 35.6813, 139.7671, "JP", "지도", "Asia/Tokyo", false, "");
        Location b = new Location("수풀박물관 별관", "Tokyo 2", 35.7148, 139.7967, "JP", "지도", "Asia/Tokyo", false, "");
        when(locator.locate(org.mockito.ArgumentMatchers.eq("수풀박물관"), org.mockito.ArgumentMatchers.eq(""), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("도쿄"), org.mockito.ArgumentMatchers.eq("JP"), org.mockito.ArgumentMatchers.eq(35.6812), org.mockito.ArgumentMatchers.eq(139.7671))).thenReturn(List.of(a, b));
        String trip = "/api/trips/" + call(jsonPost("/api/trips/booked", tokyo())).path("id").asText();
        var text = mapper.createObjectNode().put("pastedText", "📍수풀박물관\n꿀팁: 평일 오전에 입장");
        JsonNode extracted = call(jsonPost(trip + "/sources", text));
        String cid = extracted.at("/candidates/0/id").asText();
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(call(get(trip + "/locations")).path(cid).path("matches").size()).isEqualTo(2));
        ObjectNode first = mapper.createObjectNode().put("candidateId", cid).put("name", a.name())
                .put("address", a.address()).put("lat", a.lat()).put("lon", a.lon())
                .put("category", "CULTURE").put("minutes", 60).put("indoor", true)
                .put("dayNo", 1).put("needsReview", true);
        var added = call(jsonPost(trip + "/places", first));
        String id = added.at("/manual/entries/0/placeId").asText();
        assertThat(id).startsWith("pin-");
        var lookup = added.path("locations").path(cid);
        assertThat(lookup.path("status").asText()).isEqualTo("CHECK");
        assertThat(lookup.path("matches").findValuesAsText("address")).containsExactly(a.address(), b.address());

        var next = mapper.createObjectNode().put("name", "역 앞 카페").put("category", "CAFE")
                .put("lat", 35.6815).put("lon", 139.768).put("minutes", 30).put("dayNo", 1);
        String nextId = call(jsonPost(trip + "/places", next)).at("/manual/entries/1/placeId").asText();
        ObjectNode draft = mapper.createObjectNode().put("apply", false);
        var entries = draft.putArray("entries");
        entries.addObject().put("placeId", id).put("dayNo", 1).put("minutes", 35).put("start", "12:00");
        entries.addObject().put("placeId", nextId).put("dayNo", 1).put("minutes", 30);
        var before = call(put(trip + "/manual").contentType(MediaType.APPLICATION_JSON).content(draft.toString()));
        var change = first.deepCopy().put("name", b.name()).put("address", b.address())
                .put("lat", b.lat()).put("lon", b.lon()).put("editLocation", true).put("needsReview", false);
        change.remove("dayNo");
        call(jsonPost(trip + "/places", change));
        var saved = call(get(trip));
        assertThat(saved.path("locations").path(cid).path("status").asText()).isNotEqualTo("CHECK");
        assertThat(saved.path("candidates").findValuesAsText("placeId")).containsExactlyInAnyOrder(id, nextId);
        var candidate = saved.path("candidates").findParents("id").stream()
                .filter(c -> cid.equals(c.path("id").asText())).findFirst().orElseThrow();
        assertThat(candidate.path("placeId").asText()).isEqualTo(id);
        assertThat(candidate.path("areaHint").asText()).isEqualTo(b.address());
        assertThat(candidate.path("tip").asText()).isEqualTo("평일 오전에 입장");
        assertThat(saved.at("/manual/entries")).isEqualTo(before.at("/manual/entries"));
        String firstStop = "/manual/plan/days/0/stops/0";
        assertThat(saved.at(firstStop + "/placeId").asText()).isEqualTo(id);
        assertThat(saved.at(firstStop + "/lat").asDouble()).isEqualTo(b.lat());
        assertThat(saved.at(firstStop + "/end").asText()).isEqualTo("12:35");
        assertThat(saved.at(firstStop + "/legToNext/km").asDouble())
                .isGreaterThan(before.at(firstStop + "/legToNext/km").asDouble());
        assertThat(saved.at("/manual/plan/days/0/stops/1/start"))
                .isNotEqualTo(before.at("/manual/plan/days/0/stops/1/start"));
    }

    @Test
    void sameNameStoreInsideTheDestinationIsNotConfirmedForAnotherRegionSegment() throws Exception {
        // C06: 영상의 경주 구간에 나온 가게를 부산 안의 같은 이름 가게로 확정하지 않는다.
        Location busanStore = new Location("모래밀면", "부산광역시 남구 예시로 1", 35.13, 129.09, "KR", "지도", "Asia/Seoul", false, "");
        when(locator.locate(org.mockito.ArgumentMatchers.eq("모래밀면"), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("KR"),
                org.mockito.ArgumentMatchers.anyDouble(), org.mockito.ArgumentMatchers.anyDouble())).thenReturn(List.of(busanStore));
        ObjectNode busan = booking("부산", "KR", "Asia/Seoul", 35.1796, 129.0756).put("lat", 35.158).put("lon", 129.161);
        String trip = "/api/trips/" + call(jsonPost("/api/trips/booked", busan)).path("id").asText();
        JsonNode extracted = call(jsonPost(trip + "/sources",
                mapper.createObjectNode().put("pastedText", "24:34 예시빙수 본점\n26:26 경주\n27:50 모래밀면")));
        JsonNode noodle = null;
        for (JsonNode c : extracted.path("candidates")) if (c.path("name").asText().equals("모래밀면")) noodle = c;
        assertThat(noodle).isNotNull();
        assertThat(noodle.path("reason").asText()).contains("경주 구간", "목적지 밖(경주)");
        // C07: 영상에 나온 숙박시설은 후보일 뿐이고 예약한 숙소를 바꾸지 않는다.
        JsonNode withHotel = call(jsonPost(trip + "/sources",
                mapper.createObjectNode().put("pastedText", "05:00 예시하얏트 부산\n08:39 예시대구탕 미포본점")));
        assertThat(withHotel.at("/lodging/name").asText()).isEqualTo("부산 호텔");
        assertThat(withHotel.at("/lodging/lat").asDouble()).isEqualTo(35.158);
        String cid = noodle.path("id").asText();
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(call(get(trip + "/locations")).path(cid).path("status").asText()).isEqualTo("CHECK"));
    }

    @Test
    void lateLookupDoesNotReplaceAManuallyPinnedLocation() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        Location found = new Location("별가람식당", "Tokyo 1", 35.6813, 139.7671, "JP", "지도", "Asia/Tokyo", false, "");
        when(locator.locate(org.mockito.ArgumentMatchers.eq("별가람식당"), org.mockito.ArgumentMatchers.eq(""), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("도쿄"), org.mockito.ArgumentMatchers.eq("JP"), org.mockito.ArgumentMatchers.eq(35.6812), org.mockito.ArgumentMatchers.eq(139.7671))).thenAnswer(invocation -> {
            started.countDown();
            release.await(4, TimeUnit.SECONDS);
            return List.of(found);
        });
        String trip = "/api/trips/" + call(jsonPost("/api/trips/booked", tokyo())).path("id").asText();
        JsonNode extracted = call(jsonPost(trip + "/sources",
                mapper.createObjectNode().put("pastedText", "03:30 별가람식당\n05:00 수풀박물관")));
        String cid = extracted.at("/candidates/0/id").asText();
        try {
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(call(get(trip + "/locations")).path(cid).path("status").asText()).isEqualTo("SEARCHING");
            call(jsonPost(trip + "/places", mapper.createObjectNode().put("candidateId", cid)
                    .put("name", "별가람식당").put("lat", 35.6831).put("lon", 139.7685).put("minutes", 45)
                    .put("category", "FOOD").put("address", "Tokyo 2")));
        } finally {
            release.countDown();
        }
        String second = extracted.at("/candidates/1/id").asText();
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(call(get(trip + "/locations")).path(second).path("status").asText()).isEqualTo("NOT_FOUND"));
        assertThat(call(get(trip + "/locations")).has(cid)).isFalse();
        assertThat(call(get(trip)).at("/candidates/0/areaHint").asText()).isEqualTo("Tokyo 2");
        // 사용자가 고른 위치는 일정·지도 핀까지 그대로 이어진다. 뒤늦게 온 자동 검색 결과(35.6813)는 쓰지 않는다.
        JsonNode plan = call(post(trip + "/plan").param("engine", "baseline")).path("plan");
        JsonNode stop = null;
        for (JsonNode s : plan.at("/days/0/stops")) if (s.path("name").asText().equals("별가람식당")) stop = s;
        assertThat(stop).isNotNull();
        assertThat(stop.path("lat").asDouble()).isEqualTo(35.6831);
        assertThat(stop.path("lon").asDouble()).isEqualTo(139.7685);
        assertThat(call(get(trip)).toString()).doesNotContain("Tokyo 1");
    }

    @Test
    void tokyoTrainArrivalAndReturnFlightAllowAConfirmedPlanWithoutACatalog() throws Exception {
        ObjectNode body = tokyo();
        JsonNode saved = call(jsonPost("/api/trips/booked", body));
        String trip = "/api/trips/" + saved.path("id").asText();
        assertThat(saved.path("destination")).isEqualTo(body.path("destination"));
        assertThat(saved.path("hasCatalog").asBoolean(true)).isFalse();
        assertThat(saved.at("/lodging/name").asText()).isEqualTo("도쿄 호텔");
        assertThat(saved.at("/lodging/lat").asDouble()).isEqualTo(35.6812);
        assertThat(saved.at("/constraints/arrivalMode").asText()).isEqualTo("TRAIN");
        assertThat(saved.at("/constraints/departureMode").asText()).isEqualTo("FLIGHT");
        assertThat(saved.path("bookings").findValuesAsText("kind")).containsExactly("TRAIN", "FLIGHT", "HOTEL");

        ObjectNode place = mapper.createObjectNode().put("name", "센소지").put("category", "ATTRACTION")
                .put("lat", 35.7148).put("lon", 139.7967).put("minutes", 60);
        JsonNode picked = call(jsonPost(trip + "/places", place));
        String placeId = picked.at("/candidates/0/placeId").asText();
        assertThat(placeId).startsWith("pin-");
        JsonNode plan = call(post(trip + "/plan").param("engine", "baseline")).path("plan");
        assertThat(plan.path("status").asText()).isEqualTo("SUCCEEDED");
        JsonNode day = plan.at("/days/0");
        assertThat(day.path("windowStart").asText()).isEqualTo("10:30");
        assertThat(day.path("windowEnd").asText()).isEqualTo("19:30");
        assertThat(day.at("/stops/0/placeId").asText()).isEqualTo(placeId);
        assertThat(day.at("/stops/0/selectedByUser").asBoolean()).isTrue();
        for (String leg : List.of("fromLodging", "toLodging")) {
            assertThat(day.path(leg).path("kakaoUrl").isNull()).isTrue();
            assertThat(day.path(leg).path("googleUrl").asText()).contains("google.com/maps/");
        }

        call(post(trip + "/confirm"));
        JsonNode summary = call(get(trip + "/summary"));
        assertThat(summary.path("destination")).isEqualTo(saved.path("destination"));
        assertThat(summary.at("/days/0/rows").findValuesAsText("place"))
                .contains("도쿄역 도착", "하네다공항 출발");
        String markdown = mvc.perform(get(trip + "/summary.md")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(markdown).contains("Asia/Tokyo", "도쿄역", "하네다공항", "도쿄 호텔", "센소지").doesNotContain("원");
    }

    @Test
    void domesticCityOutsideCatalogAcceptsDistantLodgingOnlyAfterConfirmation() throws Exception {
        ObjectNode body = booking("여수", "KR", "Asia/Seoul", 34.7604, 127.6622)
                .put("lodgingName", "부산 호텔").put("lat", 35.1796).put("lon", 129.0756);
        mvc.perform(jsonPost("/api/trips/booked", body)).andExpect(status().isBadRequest());
        JsonNode saved = call(jsonPost("/api/trips/booked", body.put("confirmDistance", true)));
        JsonNode trip = call(get("/api/trips/" + saved.path("id").asText()));
        assertThat(trip.at("/request/city").asText()).isEqualTo("여수");
        assertThat(trip.path("destination")).isEqualTo(body.path("destination"));
        assertThat(trip.path("hasCatalog").asBoolean(true)).isFalse();
        assertThat(trip.at("/lodging/lat").asDouble()).isEqualTo(35.1796);
        assertThat(trip.at("/lodging/lon").asDouble()).isEqualTo(129.0756);
    }

    @Test
    void distanceConfirmationCannotBypassCoordinateOrTimeZoneValidation() throws Exception {
        ObjectNode invalidCenter = booking("도쿄", "JP", "Asia/Tokyo", 91.0, 139.6917).put("lat", 35.6812);
        ObjectNode invalidZone = booking("도쿄", "JP", "Asia/Unknown", 35.6895, 139.6917);
        ObjectNode invalidLodging = tokyo().put("lat", -91.0);
        for (ObjectNode bad : List.of(invalidCenter, invalidZone, invalidLodging)) {
            mvc.perform(jsonPost("/api/trips/booked", bad.put("confirmDistance", true)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void pinningAPastedChapterSelectsTheSameCandidateAndPreservesItsQuoteAndSource() throws Exception {
        JsonNode saved = call(jsonPost("/api/trips/booked", tokyo()));
        String trip = "/api/trips/" + saved.path("id").asText();
        String chapter = "03:30 별가람식당";
        JsonNode extracted = call(jsonPost(trip + "/sources", mapper.createObjectNode().put("pastedText", chapter)));
        JsonNode candidate = extracted.at("/candidates/0");
        assertThat(candidate.path("name").asText()).isEqualTo("별가람식당");
        assertThat(candidate.path("quote").asText()).isEqualTo(chapter);
        assertThat(candidate.at("/sources/0/platform").asText()).isEqualTo("pasted");
        assertThat(candidate.path("placeId").isNull()).isTrue();
        assertThat(candidate.path("selected").asBoolean(true)).isFalse();

        ObjectNode place = mapper.createObjectNode().put("candidateId", candidate.path("id").asText())
                .put("name", "별가람식당").put("category", "FOOD").put("lat", 35.6831).put("lon", 139.7685)
                .put("minutes", 50).put("indoor", true);
        JsonNode updated = call(jsonPost(trip + "/places", place));
        assertThat(updated.path("candidates").size()).isEqualTo(1);
        JsonNode resolved = updated.at("/candidates/0");
        assertThat(resolved.path("id")).isEqualTo(candidate.path("id"));
        assertThat(resolved.path("quote")).isEqualTo(candidate.path("quote"));
        assertThat(resolved.path("sources")).isEqualTo(candidate.path("sources"));
        assertThat(resolved.path("placeId").asText()).startsWith("pin-");
        assertThat(resolved.path("selected").asBoolean()).isTrue();
    }
}
