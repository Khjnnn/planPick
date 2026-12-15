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
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class ManualFlowTest {
    static {
        System.setProperty("planpick.offline", "true");
    }

    /** 오프라인 표시는 JVM 전역 값이라, 이 클래스가 끝나면 지워 뒤에 도는 단위 시험(모의 전송 주입)에 새지 않게 한다. */
    @org.junit.jupiter.api.AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    private static final String PALACE = "seoul-gyeongbokgung";
    private static final String VILLAGE = "seoul-bukchon";
    private static final String STREAM = "seoul-cheonggyecheon";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private JsonNode call(MockHttpServletRequestBuilder request) throws Exception {
        return mapper.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private ObjectNode booking() {
        return mapper.createObjectNode().put("city", "서울").put("arrival", "2027-01-04T08:00")
                .put("departure", "2027-01-05T21:00").put("lodgingName", "시청 호텔")
                .put("lat", 37.5641).put("lon", 126.9781);
    }

    private String book() throws Exception {
        var trip = call(post("/api/trips/booked").contentType(MediaType.APPLICATION_JSON).content(booking().toString()));
        return "/api/trips/" + trip.path("id").asText();
    }

    private ObjectNode visit(String id, int day, String start, int minutes) {
        return mapper.createObjectNode().put("placeId", id).put("dayNo", day).put("start", start).put("minutes", minutes);
    }

    private MockHttpServletRequestBuilder manual(String trip, boolean apply, ObjectNode... entries) {
        ObjectNode body = mapper.createObjectNode().put("apply", apply);
        body.putArray("entries").addAll(List.of(entries));
        return put(trip + "/manual").contentType(MediaType.APPLICATION_JSON).content(body.toString());
    }

    private List<String> selected(JsonNode trip) {
        List<String> ids = new ArrayList<>();
        for (JsonNode c : trip.path("candidates")) {
            if (c.path("selected").asBoolean()) ids.add(c.path("placeId").asText());
        }
        return ids;
    }

    private ObjectNode searchResult() {
        return mapper.createObjectNode().put("name", "별가람 카페").put("category", "CAFE")
                .put("address", "서울 중구 세종대로 10").put("lat", 37.565).put("lon", 126.98)
                .put("minutes", 45).put("indoor", true);
    }

    private MockHttpServletRequestBuilder pin(String trip, ObjectNode place) {
        return post(trip + "/places").contentType(MediaType.APPLICATION_JSON).content(place.toString());
    }

    @Test
    void addingSearchResultOnceSavesThePinAndRequestedDayWithoutChangingTheAutomaticPlan() throws Exception {
        String trip = book();
        call(post(trip + "/places/" + PALACE));
        var automatic = call(post(trip + "/plan").param("engine", "baseline"));
        call(manual(trip, false, visit(STREAM, 1, "12:00", 45)));

        var result = searchResult().put("dayNo", 2);
        var added = call(pin(trip, result));
        String id = added.at("/manual/plan/days/1/stops/0/placeId").asText();
        assertThat(id).startsWith("pin-");
        assertThat(added.at("/manual/plan/days/1/stops/0/durationMinutes").asInt()).isEqualTo(45);
        assertThat(added.at("/manual/entries").findValuesAsText("placeId")).containsExactly(STREAM, id);
        assertThat(added.path("candidates").findValuesAsText("placeId")).containsExactlyInAnyOrder(PALACE, id);
        assertThat(selected(added)).containsExactly(PALACE);
        assertThat(added.path("plan")).isEqualTo(automatic.path("plan"));

        var edited = call(manual(trip, false, visit(STREAM, 1, "12:00", 45), visit(id, 2, "14:00", 35)));
        call(pin(trip, result));
        var saved = call(get(trip));
        assertThat(saved.at("/manual/entries")).isEqualTo(edited.at("/manual/entries"));
        assertThat(saved.path("candidates").findValuesAsText("placeId")).containsExactlyInAnyOrder(PALACE, id);
        assertThat(selected(saved)).containsExactly(PALACE);
        assertThat(saved.path("plan")).isEqualTo(automatic.path("plan"));
    }

    @Test
    void invalidDayAndMidnightOverflowDoNotLeaveAnOrphanPinOrModifyTheDraft() throws Exception {
        String trip = book();
        call(post(trip + "/places/" + PALACE));
        var before = call(manual(trip, false, visit(STREAM, 2, "22:45", 45)));
        for (int day : List.of(3, 2)) {
            var invalid = searchResult().put("dayNo", day).put("needsReview", true);
            mvc.perform(pin(trip, invalid)).andExpect(status().isBadRequest());
            var after = call(get(trip));
            assertThat(after.path("manual")).isEqualTo(before.path("manual"));
            assertThat(after.path("candidates")).isEqualTo(before.path("candidates"));
            assertThat(after.path("locations")).isEqualTo(before.path("locations"));
        }
    }

    @Test
    void keepsTheSearchAlternativesAcrossReloadAndRejectsUnrelatedCoordinates() throws Exception {
        String trip = book();
        var input = searchResult().put("dayNo", 1).put("needsReview", true);
        var alternatives = input.putArray("alternatives");
        alternatives.add(searchResult());
        alternatives.add(searchResult().put("name", "별가람 별관").put("lat", 37.567));
        String cid = call(pin(trip, input)).at("/candidates/0/id").asText();
        JsonNode lookup = call(get(trip)).path("locations").path(cid);
        assertThat(lookup.path("status").asText()).isEqualTo("CHECK");
        assertThat(lookup.path("matches").findValuesAsText("name")).containsExactly("별가람 카페", "별가람 별관");
        mvc.perform(pin(trip, input.put("lat", 37.568))).andExpect(status().isBadRequest());
        assertThat(call(get(trip)).path("candidates").size()).isOne();
    }

    @Test
    void confirmingTheSuggestedLocationClearsTheFlagWithoutDuplicatingTheStop() throws Exception {
        String trip = book();
        var added = call(pin(trip, searchResult().put("dayNo", 1).put("needsReview", true)));
        String cid = added.at("/candidates/0/id").asText();
        var saved = call(get(trip));
        assertThat(saved.path("locations").path(cid).path("status").asText()).isEqualTo("CHECK");
        var confirmed = call(pin(trip, searchResult().put("candidateId", cid)
                .put("editLocation", true).put("needsReview", false)));
        assertThat(confirmed.path("locations").path(cid).path("status").asText()).isNotEqualTo("CHECK");
        assertThat(confirmed.path("candidates").size()).isEqualTo(1);
        assertThat(confirmed.at("/manual/entries")).isEqualTo(added.at("/manual/entries"));
        assertThat(selected(confirmed)).isEmpty();
    }

    @Test
    void previewReordersAndMovesOnlyRequestedStopsWithoutOverwritingAutomaticPlan() throws Exception {
        String trip = book();
        call(post(trip + "/places/" + PALACE));
        var automatic = call(post(trip + "/plan").param("engine", "baseline"));
        assertThat(automatic.at("/plan/days").findValuesAsText("placeId")).contains(PALACE);

        var preview = call(manual(trip, false, visit(STREAM, 1, "11:00", 25), visit(VILLAGE, 1, null, 45)));
        assertThat(preview.at("/manual/plan/engine").asText()).isEqualTo("manual");
        assertThat(preview.at("/manual/plan/days/0/stops").findValuesAsText("placeId")).containsExactly(STREAM, VILLAGE);
        assertThat(preview.at("/manual/plan/days/1/stops").size()).isZero();
        assertThat(preview.path("plan")).isEqualTo(automatic.path("plan"));
        assertThat(selected(preview)).containsExactly(PALACE);

        var reordered = call(manual(trip, false, visit(VILLAGE, 2, "12:00", 35), visit(STREAM, 2, null, 25)));
        var saved = call(get(trip));
        assertThat(saved.path("manual")).isEqualTo(reordered.path("manual"));
        assertThat(saved.at("/manual/entries").findValuesAsText("placeId")).containsExactly(VILLAGE, STREAM);
        assertThat(saved.at("/manual/entries/1/start").isNull()).isTrue();
        assertThat(saved.at("/manual/plan/days/0/stops").size()).isZero();
        assertThat(saved.at("/manual/plan/days/1/stops").findValuesAsText("placeId")).containsExactly(VILLAGE, STREAM);
        assertThat(saved.at("/manual/plan/days/1/stops/0/start").asText()).isEqualTo("12:00");
        assertThat(saved.at("/manual/plan/days/1/stops/0/durationMinutes").asInt()).isEqualTo(35);
        assertThat(saved.path("plan")).isEqualTo(automatic.path("plan"));
        var cleared = call(manual(trip, false));
        assertThat(cleared.path("manual").isNull()).isTrue();
        assertThat(cleared.path("plan")).isEqualTo(automatic.path("plan"));
    }

    @Test
    void rejectedApplyPreservesPreviousPlanDraftAndSelections() throws Exception {
        String trip = book();
        var first = call(manual(trip, true, visit(STREAM, 1, null, 45)));
        var closed = visit(PALACE, 2, "13:00", 60);
        var preview = call(manual(trip, false, closed));
        assertThat(preview.at("/manual/plan/status").asText()).isEqualTo("NEEDS_REVIEW");
        assertThat(preview.at("/manual/plan/errors").findValuesAsText("code")).contains("CLOSED_DAY");
        for (var invalid : List.of(manual(trip, true, closed), manual(trip, true),
                manual(trip, true, visit(STREAM, 1, null, 14)),
                manual(trip, true, visit(STREAM, 1, null, 30), visit(STREAM, 2, null, 30)))) {
            mvc.perform(invalid).andExpect(status().isBadRequest());
        }
        var after = call(get(trip));
        assertThat(after.path("plan")).isEqualTo(first.path("plan"));
        assertThat(after.path("manual")).isEqualTo(preview.path("manual"));
        assertThat(selected(after)).containsExactly(STREAM);
    }

    @Test
    void applyReplacesSelectionAndConfirmedSummaryUsesEditedPinDuration() throws Exception {
        String trip = book();
        ObjectNode pin = mapper.createObjectNode().put("name", "직접 추가한 카페").put("category", "CAFE")
                .put("lat", 37.565).put("lon", 126.98).put("minutes", 60).put("indoor", true);
        var added = call(post(trip + "/places").contentType(MediaType.APPLICATION_JSON).content(pin.toString()));
        String id = added.at("/candidates/0/placeId").asText();
        call(post(trip + "/places/" + PALACE));
        var applied = call(manual(trip, true, visit(id, 1, "12:00", 35), visit(STREAM, 2, null, 30)));
        assertThat(applied.path("status").asText()).isEqualTo("PLANNED");
        assertThat(applied.at("/plan/status").asText()).isEqualTo("SUCCEEDED");
        assertThat(applied.at("/plan/engine").asText()).isEqualTo("manual");
        assertThat(applied.at("/plan/days/0/stops/0/end").asText()).isEqualTo("12:35");
        assertThat(applied.at("/plan/days/1/stops/0/selectedByUser").asBoolean()).isTrue();
        assertThat(selected(applied)).containsExactlyInAnyOrder(id, STREAM);
        assertThat(call(post(trip + "/confirm")).path("status").asText()).isEqualTo("CONFIRMED");

        var summary = call(get(trip + "/summary"));
        JsonNode row = summary.at("/days/0/rows/2");
        assertThat(row.path("place").asText()).isEqualTo("직접 추가한 카페");
        assertThat(row.path("stayMinutes").asInt()).isEqualTo(35);
        assertThat(summary.at("/days/1/rows").findValuesAsText("place")).contains("청계천");
        assertThat(summary.path("days").findValuesAsText("place")).doesNotContain("경복궁");
        mvc.perform(manual(trip, false)).andExpect(status().isConflict());
        mvc.perform(manual(trip, true, visit(PALACE, 1, null, 45))).andExpect(status().isConflict());
        assertThat(call(get(trip + "/summary"))).isEqualTo(summary);
    }

    @Test
    void shorteningTheTripRetainsDisplacedEntriesForEditing() throws Exception {
        String trip = book();
        var preview = call(manual(trip, false, visit(STREAM, 2, null, 40)));
        var shorter = booking().put("departure", "2027-01-04T21:00");
        var updated = call(put(trip + "/reservations").contentType(MediaType.APPLICATION_JSON).content(shorter.toString()));
        assertThat(updated.at("/manual/entries")).isEqualTo(preview.at("/manual/entries"));
        assertThat(updated.at("/manual/plan").isNull()).isTrue();
        var moved = call(manual(trip, true, visit(STREAM, 1, null, 40)));
        assertThat(moved.at("/plan/days/0/stops/0/placeId").asText()).isEqualTo(STREAM);
    }
}
