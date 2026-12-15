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
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class ReservationFlowTest {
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
                .put("departure", "2027-01-04T23:00").put("lodgingName", "시청 호텔")
                .put("area", "중구").put("lat", 37.5641).put("lon", 126.9781);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, Object body) {
        return req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private JsonNode call(MockHttpServletRequestBuilder req) throws Exception {
        return mapper.readTree(mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    private String booked(ObjectNode body) throws Exception {
        return "/api/trips/" + call(json(post("/api/trips/booked"), body)).path("id").asText();
    }

    private JsonNode plan(String trip) throws Exception {
        return call(post(trip + "/plan").param("engine", "baseline")).path("plan");
    }

    private void conflict(MockHttpServletRequestBuilder req) throws Exception {
        mvc.perform(req).andExpect(status().isConflict());
    }

    @Test
    void incompleteBookingsAndImpossibleWindowsCannotStartPlanning() throws Exception {
        JsonNode emptyTrip = call(json(post("/api/trips"), """
                {"trip":{"city":"서울","startDate":"2027-01-04","days":1}}"""));
        conflict(post("/api/trips/" + emptyTrip.path("id").asText() + "/plan"));
        for (ObjectNode bad : List.of(booking().putNull("arrival"), booking().putNull("departure"),
                booking().put("lodgingName", " "), booking().putNull("lon"), booking().put("lat", 35.18),
                booking().put("departure", "2027-01-03T20:00"), booking().put("departure", "2027-01-04T12:00"),
                booking().put("departure", "2027-01-11T18:00"), booking().put("dayEnd", "09:00"),
                booking().put("checkIn", "2027-01-04T15:00").put("checkOut", "2027-01-04T11:00"))) {
            mvc.perform(json(post("/api/trips/booked"), bad)).andExpect(status().isBadRequest());
        }
    }

    @Test
    void oneDaySummaryIncludesBothFlightsAndTravelToAndFromTheHotel() throws Exception {
        String trip = booked(booking().put("arrival", "2027-01-04T13:00"));
        JsonNode day = plan(trip).at("/days/0");
        assertThat(day.path("windowStart").asText()).isEqualTo("14:30");
        assertThat(day.path("windowEnd").asText()).isEqualTo("20:30");
        int out = day.at("/fromLodging/minutes").asInt();
        int back = day.at("/toLodging/minutes").asInt();
        assertThat(out).isPositive();
        assertThat(back).isPositive();
        conflict(get(trip + "/summary"));
        JsonNode confirmed = call(post(trip + "/confirm"));
        JsonNode summary = call(get(trip + "/summary"));
        assertThat(summary.path("flights")).isEqualTo(confirmed.path("constraints"));
        assertThat(summary.path("lodging")).isEqualTo(confirmed.path("lodging"));
        JsonNode rows = summary.at("/days/0/rows");
        int last = rows.size() - 1;
        assertThat(rows.size()).isEqualTo(day.path("stops").size() + 4);
        assertThat(rows.at("/0/time").asText()).isEqualTo("13:00");
        assertThat(rows.get(last).path("time").asText()).isEqualTo("23:00");
        assertThat(rows.at("/1/category").asText()).isEqualTo("숙소 출발");
        assertThat(rows.at("/1/moveToNext").asText()).contains(out + "분");
        assertThat(rows.get(last - 2).path("moveToNext").asText()).contains(back + "분");
        assertThat(rows.get(last - 1).path("category").asText()).isEqualTo("숙소 복귀");
        assertThat(LocalTime.parse(rows.at("/1/time").asText())).isAfterOrEqualTo(LocalTime.of(14, 30));
        assertThat(LocalTime.parse(rows.get(last - 1).path("time").asText())).isBeforeOrEqualTo(LocalTime.of(20, 30));
        for (String extension : List.of(".csv", ".md")) {
            String export = mvc.perform(get(trip + "/summary" + extension)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(export).contains("여행지 도착", "시청 호텔", "숙소 복귀", "돌아가는 편 출발");
        }
    }

    @Test
    void lateArrivalKeepsTheFirstTravelDayAndTheRealSecondDayNumber() throws Exception {
        String trip = booked(booking().put("arrival", "2027-01-04T23:50").put("departure", "2027-01-05T23:00")
                .put("checkIn", "2027-01-04T15:00").put("checkOut", "2027-01-05T11:00"));
        JsonNode bookings = call(get(trip)).path("bookings");
        assertThat(bookings.findValuesAsText("kind")).containsExactly("FLIGHT", "FLIGHT", "HOTEL");
        assertThat(bookings.at("/2/start").asText()).startsWith("2027-01-04T15:00");
        assertThat(bookings.at("/2/end").asText()).startsWith("2027-01-05T11:00");
        JsonNode days = plan(trip).path("days");
        assertThat(days.size()).isEqualTo(2);
        assertThat(days.at("/0/stops").size()).isZero();
        assertThat(days.at("/1/dayNo").asInt()).isEqualTo(2);
        assertThat(days.at("/1/date").asText()).isEqualTo("2027-01-05");
        call(post(trip + "/confirm"));
        assertThat(call(get(trip + "/days/1/next")).path("dayFinished").asBoolean()).isTrue();
        assertThat(call(get(trip + "/days/2/next")).at("/next/placeId").asText()).isNotBlank();
        assertThat(call(get(trip + "/summary")).at("/days/0/rows/0/time").asText()).isEqualTo("23:50");
    }

    @Test
    void failedReservationEditsAreAtomicAndSuccessfulEditsPreserveChosenPlaces() throws Exception {
        String trip = booked(booking());
        JsonNode results = call(get(trip + "/places").param("keyword", "남산서울타워"));
        assertThat(results.at("/0/id").asText()).isEqualTo("seoul-namsan");
        mvc.perform(post(trip + "/places/busan-haeundae")).andExpect(status().isNotFound());
        JsonNode picked = call(post(trip + "/places/seoul-namsan"));
        JsonNode draft = plan(trip);
        assertThat(draft.path("status").asText()).isEqualTo("SUCCEEDED");
        call(post(trip + "/fact-check"));
        mvc.perform(json(put(trip + "/reservations"), booking().put("lat", 0))).andExpect(status().isBadRequest());
        JsonNode unchanged = call(get(trip));
        assertThat(unchanged.path("plan")).isEqualTo(draft);
        assertThat(unchanged.path("bookings")).isEqualTo(picked.path("bookings"));
        assertThat(unchanged.path("factChecks").size()).isPositive();
        JsonNode edited = call(json(put(trip + "/reservations"), booking().put("arrival", "2027-01-04T12:00")));
        assertThat(edited.path("candidates")).isEqualTo(picked.path("candidates"));
        assertThat(edited.path("factChecks").size()).isZero();
        assertThat(edited.path("plan").isNull()).isTrue();
        conflict(post(trip + "/confirm"));
        JsonNode fresh = plan(trip);
        assertThat(fresh.at("/days/0/windowStart").asText()).isEqualTo("13:30");
        assertThat(fresh.findValuesAsText("placeId")).contains("seoul-namsan");
    }

    @Test
    void changedTransportAndPlaceSelectionsInvalidateAnExistingPlan() throws Exception {
        String trip = booked(booking());
        plan(trip);
        call(json(put(trip + "/scenario"), "{\"scenario\":\"FAST\"}"));
        conflict(post(trip + "/confirm"));
        plan(trip);
        JsonNode picked = call(post(trip + "/places/seoul-namsan"));
        conflict(post(trip + "/confirm"));
        plan(trip);
        call(json(put(trip + "/candidates/" + picked.at("/candidates/0/id").asText() + "/selection"),
                "{\"selected\":false}"));
        conflict(post(trip + "/confirm"));
    }

    @Test
    void pinnedPlacesStayPrivateAndUseEnteredDuration() throws Exception {
        String trip = booked(booking());
        String other = booked(booking());
        ObjectNode input = mapper.createObjectNode().put("name", "내가 고른 식당").put("category", "FOOD")
                .put("lat", 37.57).put("lon", 126.98).put("minutes", 55).put("indoor", true);
        JsonNode picked = call(json(post(trip + "/places"), input));
        String placeId = picked.at("/candidates/0/placeId").asText();
        assertThat(placeId).startsWith("pin-");
        mvc.perform(post(other + "/places/" + placeId)).andExpect(status().isNotFound());
        JsonNode draft = plan(trip);
        assertThat(draft.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(draft.at("/days/0/stops")).anySatisfy(stop -> {
            assertThat(stop.path("placeId").asText()).isEqualTo(placeId);
            assertThat(stop.path("durationMinutes").asInt()).isEqualTo(55);
        });
        mvc.perform(json(post(trip + "/places"), input.put("lat", 35.10))).andExpect(status().isBadRequest());
        call(post(trip + "/confirm"));
        assertThat(call(get(trip + "/summary")).findValuesAsText("place")).contains("내가 고른 식당");
    }

    @Test
    void tuesdayPalaceVisitCannotBeConfirmed() throws Exception {
        String trip = booked(booking().put("arrival", "2027-01-05T08:00").put("departure", "2027-01-05T23:00"));
        call(post(trip + "/places/seoul-gyeongbokgung"));
        JsonNode draft = plan(trip);
        assertThat(draft.path("status").asText()).isEqualTo("NEEDS_REVIEW");
        assertThat(draft.path("errors").findValuesAsText("code")).contains("CLOSED_DAY");
        conflict(post(trip + "/confirm"));
        conflict(get(trip + "/summary"));
    }

    @Test
    void confirmationLocksInputsUntilExplicitlyReopened() throws Exception {
        String trip = booked(booking());
        plan(trip);
        JsonNode confirmed = call(post(trip + "/confirm"));
        assertThat(confirmed.path("confirmedAt").asText()).isNotBlank();
        conflict(json(put(trip + "/reservations"), booking()));
        conflict(json(put(trip + "/scenario"), "{\"scenario\":\"FAST\"}"));
        conflict(post(trip + "/places/seoul-namsan"));
        conflict(post(trip + "/plan"));
        assertThat(call(get(trip))).isEqualTo(confirmed);
        JsonNode reopened = call(delete(trip + "/confirm"));
        assertThat(reopened.path("status").asText()).isEqualTo("PLANNED");
        assertThat(reopened.path("confirmedAt").isNull()).isTrue();
        conflict(get(trip + "/summary"));
        JsonNode changed = call(json(put(trip + "/reservations"), booking().put("lodgingName", "새 숙소")));
        assertThat(changed.at("/lodging/name").asText()).isEqualTo("새 숙소");
        assertThat(changed.path("status").asText()).isEqualTo("DRAFT");
    }

    @Test
    void midnightIsNotMorningAndSkippingAStopDoesNotMoveTheTraveler() throws Exception {
        String trip = booked(booking());
        plan(trip);
        call(post(trip + "/confirm"));
        String day = trip + "/days/1";
        JsonNode late = call(get(day + "/next").param("now", "23:59"));
        assertThat(late.at("/remaining/0/newEnd").asText()).startsWith("+1일 ");
        assertThat(late.path("remaining").findValuesAsText("status")).doesNotContain("OK");
        JsonNode first = late.path("next");
        String done = day + "/stops/" + first.path("placeId").asText() + "/done";
        JsonNode skipped = call(json(post(done), "{\"now\":\"11:30\",\"skipped\":true}"));
        assertThat(skipped.path("currentLabel").asText()).isEqualTo("시청 호텔");
        assertThat(skipped.path("currentLat").asDouble()).isEqualTo(37.5641);
        assertThat(skipped.at("/next/placeId").asText()).isNotBlank().isNotEqualTo(first.path("placeId").asText());
        conflict(post(done));
        call(delete(day + "/progress"));
        JsonNode visited = call(json(post(done), "{\"now\":\"11:30\"}"));
        assertThat(visited.path("currentLabel")).isEqualTo(first.path("name"));
        assertThat(visited.path("currentLat")).isEqualTo(first.path("lat"));
        assertThat(visited.path("currentLon")).isEqualTo(first.path("lon"));
    }
}
