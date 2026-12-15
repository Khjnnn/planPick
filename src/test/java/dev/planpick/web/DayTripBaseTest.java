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
import java.util.Map;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 숙소 없이 역에서 시작하는 당일치기. 예시 장소만 쓰고 외부 호출은 하지 않는다. */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class DayTripBaseTest {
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

    /** 2026-12-17(목) 부산 KTX 당일치기. 부산역에서 시작한다. */
    private ObjectNode dayTrip() {
        return mapper.createObjectNode().put("city", "부산").put("arrival", "2026-12-17T08:00")
                .put("departure", "2026-12-17T20:00").put("arrivalMode", "TRAIN").put("departureMode", "TRAIN")
                .put("arrivalStation", "부산역").put("departureStation", "부산역")
                .put("baseKind", "STATION").put("lodgingName", "부산역").put("lat", 35.1151).put("lon", 129.0403);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, Object body) {
        return req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private JsonNode read(MockHttpServletRequestBuilder req, int status) throws Exception {
        var res = mvc.perform(req).andExpect(status().is(status)).andReturn().getResponse();
        return mapper.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void priorityCanBeShownAndChanged() throws Exception {
        String id = read(json(post("/api/trips/booked"), dayTrip()), 200).path("id").asText();
        String trip = "/api/trips/" + id;
        read(post(trip + "/places/busan-haeundae"), 200);
        JsonNode view = read(post(trip + "/places/busan-gamcheon"), 200);
        List<String> order = new ArrayList<>();
        view.path("selectionOrder").forEach(n -> order.add(n.asText()));
        assertThat(order).hasSize(2);
        List<String> reversed = new ArrayList<>(order);
        java.util.Collections.reverse(reversed);
        JsonNode changed = read(json(put(trip + "/priority"),
                mapper.createObjectNode().set("order", mapper.valueToTree(reversed))), 200);
        List<String> after = new ArrayList<>();
        changed.path("selectionOrder").forEach(n -> after.add(n.asText()));
        assertThat(after).isEqualTo(reversed);
        read(json(put(trip + "/priority"), mapper.createObjectNode().set("order", mapper.valueToTree(List.of(order.get(0))))), 400);
    }

    @Test
    void savingTheSameNewTripTwiceMakesOneTrip() throws Exception {
        ObjectNode body = dayTrip().put("requestId", "req-dup-1");
        String first = read(json(post("/api/trips/booked"), body), 200).path("id").asText();
        String second = read(json(post("/api/trips/booked"), body), 200).path("id").asText();
        assertThat(second).isEqualTo(first);
        assertThat(read(get("/api/trips/created/req-dup-1"), 200).path("id").asText()).isEqualTo(first);
        read(get("/api/trips/created/req-unknown"), 404);
        // 요청 id 가 다르면 새 여행이다.
        String other = read(json(post("/api/trips/booked"), dayTrip().put("requestId", "req-dup-2")), 200)
                .path("id").asText();
        assertThat(other).isNotEqualTo(first);
    }

    @Test
    void stationDayTripMakesNoHotelBooking() throws Exception {
        JsonNode trip = read(json(post("/api/trips/booked"), dayTrip()), 200);
        assertThat(trip.path("bookings")).extracting(b -> b.path("kind").asText()).containsExactly("TRAIN", "TRAIN");
        assertThat(trip.path("lodging").path("kind").asText()).isEqualTo("STATION");
        assertThat(trip.path("lodging").path("name").asText()).isEqualTo("부산역");
        assertThat(trip.path("lodging").path("end").isNull()).isTrue();
    }

    @Test
    void differentReturnStationIsUsedForTheLastLeg() throws Exception {
        ObjectNode body = dayTrip().put("endName", "센텀역").put("endLat", 35.1690).put("endLon", 129.1300);
        String id = read(json(post("/api/trips/booked"), body), 200).path("id").asText();
        String trip = "/api/trips/" + id;
        read(post(trip + "/places/busan-haeundae"), 200);
        read(post(trip + "/places/busan-dongbaek"), 200);
        JsonNode planned = read(post(trip + "/plan?engine=baseline"), 200);
        JsonNode day = planned.path("plan").path("days").get(0);
        assertThat(day.path("fromLodging").isObject()).isTrue();
        assertThat(day.path("toLodging").isObject()).isTrue();
        assertThat(planned.path("lodging").path("end").path("name").asText()).isEqualTo("센텀역");

        read(post(trip + "/confirm"), 200);
        JsonNode summary = read(get(trip + "/summary"), 200);
        JsonNode rows = summary.path("days").get(0).path("rows");
        assertThat(rows).extracting(r -> r.path("place").asText() + "|" + r.path("category").asText())
                .contains("부산역|출발", "센텀역|도착").noneMatch(r -> r.contains("숙소"));
    }

    @Test
    void stationBaseNeedsASameDayTrip() throws Exception {
        JsonNode res = read(json(post("/api/trips/booked"), dayTrip().put("departure", "2026-12-18T20:00")), 400);
        assertThat(res.path("error").asText()).contains("당일치기에서만");
        JsonNode hotel = read(json(post("/api/trips/booked"), dayTrip().put("checkIn", "2026-12-17T15:00")), 400);
        assertThat(hotel.path("error").asText()).contains("체크인");
        JsonNode end = read(json(post("/api/trips/booked"), dayTrip().put("endName", "센텀역")), 400);
        assertThat(end.path("error").asText()).contains("정확한 위치");
    }

    @Test
    void lodgingDayTripAndOvernightTripKeepTheHotel() throws Exception {
        ObjectNode withHotel = dayTrip().put("baseKind", "LODGING").put("lodgingName", "해운대 예시 호텔")
                .put("lat", 35.1590).put("lon", 129.1600);
        JsonNode sameDay = read(json(post("/api/trips/booked"), withHotel), 200);
        assertThat(sameDay.path("bookings")).extracting(b -> b.path("kind").asText()).contains("HOTEL");
        JsonNode overnight = read(json(post("/api/trips/booked"), withHotel.deepCopy()
                .put("departure", "2026-12-18T20:00").put("endName", "센텀역").put("endLat", 35.169).put("endLon", 129.13)), 400);
        assertThat(overnight.path("error").asText()).contains("당일치기에서만");
        JsonNode legacy = read(json(post("/api/trips/booked"), withHotel.deepCopy().put("departure", "2026-12-18T20:00")
                .without("baseKind")), 200);
        assertThat(legacy.path("lodging").path("kind").asText()).isEqualTo("LODGING");
    }

    @Test
    void stationTripBackupRestoresTheBase() throws Exception {
        ObjectNode body = dayTrip().put("endName", "센텀역").put("endLat", 35.1690).put("endLon", 129.1300);
        String id = read(json(post("/api/trips/booked"), body), 200).path("id").asText();
        String exported = mvc.perform(get("/api/trips/" + id + "/backup.json")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(mapper.readTree(exported).path("base").path("kind").asText()).isEqualTo("STATION");
        JsonNode imported = read(post("/api/trips/import").contentType(MediaType.APPLICATION_JSON).content(exported), 200);
        assertThat(imported.path("lodging").path("kind").asText()).isEqualTo("STATION");
        assertThat(imported.path("lodging").path("end").path("name").asText()).isEqualTo("센텀역");
    }

    private List<String> plannedSelections(String trip) throws Exception {
        JsonNode planned = read(post(trip + "/plan?engine=baseline"), 200);
        List<String> names = new ArrayList<>();
        planned.path("plan").path("days").forEach(d -> d.path("stops").forEach(st -> {
            if (st.path("selectedByUser").asBoolean()) {
                names.add(st.path("placeId").asText());
            }
        }));
        return names;
    }

    @Test
    void removingTwoToAddThreeFitsMoreSelectedPlaces() throws Exception {
        // 검토에서 찾은 배치: 한 곳씩 바꾸는 교환으로는 3곳에 머물지만 4곳을 담는 조합이 있다.
        ObjectNode body = dayTrip().put("arrival", "2026-12-17T09:00").put("departure", "2026-12-17T18:00")
                .put("endName", "노포역").put("endLat", 35.2835).put("endLon", 129.0953);
        String trip = "/api/trips/" + read(json(post("/api/trips/booked"), body), 200).path("id").asText();
        for (String id : List.of("busan-taejongdae", "busan-yonggungsa", "busan-gamcheon", "busan-museum",
                "busan-gijang", "busan-huinnyeoul", "busan-songdo-cable")) {
            read(post(trip + "/places/" + id), 200);
        }
        assertThat(plannedSelections(trip)).hasSize(4);
    }

    @Test
    void priorityFollowsTheOrderPlacesWereSelected() throws Exception {
        ObjectNode body = dayTrip().put("arrival", "2026-12-17T10:10").put("departure", "2026-12-17T17:00");
        String trip = "/api/trips/" + read(json(post("/api/trips/booked"), body), 200).path("id").asText();
        Map<String, String> ids = new LinkedHashMap<>();
        for (Object[] p : new Object[][]{{"먼곳", 35.0532, 129.0870}, {"가까운곳", 35.1577, 129.0596}}) {
            ObjectNode place = mapper.createObjectNode().put("name", (String) p[0]).put("category", "CULTURE")
                    .put("lat", (Double) p[1]).put("lon", (Double) p[2]).put("address", "부산 예시길")
                    .put("minutes", 180).put("indoor", true).put("candidateOnly", true);
            JsonNode view = read(json(post(trip + "/places"), place), 200);
            view.path("candidates").forEach(c -> ids.put(c.path("name").asText(), c.path("id").asText()));
        }
        // 후보로는 먼곳을 먼저 넣었지만 꼭 갈 곳으로는 가까운곳을 먼저 골랐다.
        for (String name : List.of("가까운곳", "먼곳")) {
            read(json(put(trip + "/candidates/" + ids.get(name) + "/selection"),
                    mapper.createObjectNode().put("selected", true)), 200);
        }
        List<String> planned = plannedSelections(trip);
        assertThat(planned).hasSize(1);
        JsonNode view = read(get(trip), 200);
        String nearPlace = null;
        for (JsonNode c : view.path("candidates")) {
            if (c.path("name").asText().equals("가까운곳")) {
                nearPlace = c.path("placeId").asText();
            }
        }
        assertThat(planned).containsExactly(nearPlace);
    }

    @Test
    void stationDayTripRejectsAHotelBookingAndABrokenBackup() throws Exception {
        String id = read(json(post("/api/trips/booked"), dayTrip()), 200).path("id").asText();
        JsonNode refused = read(json(post("/api/trips/" + id + "/bookings"),
                mapper.createObjectNode().put("kind", "HOTEL").put("hotelName", "가상 호텔")), 400);
        assertThat(refused.toString()).contains("숙소 예약을 추가할 수 없어요");
        assertThat(read(get("/api/trips/" + id), 200).path("bookings").toString()).doesNotContain("HOTEL");

        String exported = mvc.perform(get("/api/trips/" + id + "/backup.json")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        ObjectNode broken = (ObjectNode) mapper.readTree(exported);
        ((ObjectNode) broken.path("request")).put("days", 2);
        JsonNode rejected = read(post("/api/trips/import").contentType(MediaType.APPLICATION_JSON)
                .content(broken.toString()), 400);
        assertThat(rejected.toString()).contains("출발 지점 정보가 올바르지 않아요");
    }
}
