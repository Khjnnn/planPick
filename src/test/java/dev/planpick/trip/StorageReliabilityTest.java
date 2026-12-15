package dev.planpick.trip;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * B01~B04: 저장 실패 알림과 재시도, 재시작 뒤 위치 검색 상태, 백업 가져오기 검증, 저장 요청 중복 방지.
 * 장애는 임시 폴더 안에서만 만든다(백업 폴더 자리에 같은 이름의 파일). 네트워크 없이 예시 데이터만 쓴다.
 */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
@AutoConfigureMockMvc
class StorageReliabilityTest {
    static {
        System.setProperty("planpick.offline", "true");
    }

    /** 오프라인 표시는 JVM 전역 값이라, 이 클래스가 끝나면 지워 뒤에 도는 단위 시험(모의 전송 주입)에 새지 않게 한다. */
    @org.junit.jupiter.api.AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    @Autowired TripService trips;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;
    @TempDir Path dir;

    @AfterEach
    void detach() {
        trips.useStore(null);
    }

    private ObjectNode booking() {
        return mapper.createObjectNode().put("city", "부산").put("arrival", "2027-01-04T09:00")
                .put("departure", "2027-01-06T19:30").put("arrivalMode", "TRAIN").put("departureMode", "TRAIN")
                .put("lodgingName", "샘플숙소").put("lat", 35.16).put("lon", 129.16);
    }

    private MvcResult send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, Object body) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn();
    }

    private JsonNode json(MvcResult r) throws Exception {
        return mapper.readTree(r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private String arrivalOnDisk(String id) throws Exception {
        TripSnapshot snap = new TripStore(dir, mapper).loadAll().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
        return snap.bookings().stream().filter(b -> b.kind().isTransport()).findFirst().orElseThrow().end().toString();
    }

    @Test
    void failedWriteIsReportedKeptForRetryAndSavedAfterTheFaultClears() throws Exception {
        trips.useStore(new TripStore(dir, mapper));
        String id = json(send(post("/api/trips/booked"), booking())).path("id").asText();
        assertThat(arrivalOnDisk(id)).startsWith("2027-01-04T09:00");

        // 백업 폴더 자리에 파일을 두어 이 임시 저장소에서만 쓰기 실패를 만든다.
        Path backups = dir.resolve("backups");
        Path aside = dir.resolve("aside");
        if (Files.isDirectory(backups)) Files.move(backups, aside);
        Files.createFile(backups);
        ObjectNode changed = booking().put("arrival", "2027-01-04T10:15");
        MvcResult failed = send(put("/api/trips/" + id + "/reservations"), changed);
        assertThat(failed.getResponse().getStatus()).isEqualTo(503);
        JsonNode body = json(failed);
        assertThat(body.path("code").asText()).isEqualTo("SAVE_FAILED");
        assertThat(body.path("error").asText()).contains("저장 폴더에 쓰지 못했어요");
        assertThat(body.path("trip").path("storage").path("state").asText()).isEqualTo("FAILED");
        // 마지막 정상 파일은 그대로다. 조회는 200 이지만 저장 안 됨을 표시한다.
        assertThat(arrivalOnDisk(id)).startsWith("2027-01-04T09:00");
        JsonNode viewed = json(mvc.perform(get("/api/trips/" + id)).andReturn());
        assertThat(viewed.path("storage").path("state").asText()).isEqualTo("FAILED");
        // 백업 파일로 받으면 메모리의 변경값(10:15)이 들어 있다.
        String exported = mvc.perform(get("/api/trips/" + id + "/backup.json")).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(exported).contains("2027-01-04T10:15");
        // 장애가 그대로면 다시 저장도 실패로 알린다.
        assertThat(mvc.perform(post("/api/trips/" + id + "/save")).andReturn().getResponse().getStatus()).isEqualTo(503);

        Files.delete(backups);
        if (Files.isDirectory(aside)) Files.move(aside, backups);
        // 같은 값을 다시 보내면 저장되고, 재시작(새 저장소로 다시 읽기) 뒤에도 10:15다.
        MvcResult retried = send(put("/api/trips/" + id + "/reservations"), changed);
        assertThat(retried.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(retried).path("storage").path("state").asText()).isEqualTo("SAVED");
        assertThat(arrivalOnDisk(id)).startsWith("2027-01-04T10:15");
        // 변경 없는 저장은 성공(UNCHANGED)이고 실패로 보이지 않는다.
        assertThat(new TripStore(dir, mapper).store(trips.sessionSnapshot(id)))
                .isIn(TripStore.SaveResult.WRITTEN, TripStore.SaveResult.UNCHANGED);
        assertThat(json(send(put("/api/trips/" + id + "/reservations"), changed)).path("storage").path("state").asText())
                .isEqualTo("SAVED");
        // 저장 기능 켜짐 여부는 개별 저장 결과와 따로 알린다.
        assertThat(json(mvc.perform(get("/api/status")).andReturn()).path("saved").asBoolean()).isTrue();
    }

    @Test
    void missingFileIsRestoredButExternalEditsArePreserved() throws Exception {
        trips.useStore(new TripStore(dir, mapper));
        String id = json(send(post("/api/trips/booked"), booking())).path("id").asText();
        String url = "/api/trips/" + id + "/save";
        Path file = dir.resolve(id + ".json");
        Files.move(file, dir.resolve("moved.bak"));
        assertThat(mvc.perform(post(url)).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(arrivalOnDisk(id)).isEqualTo("2027-01-04T09:00");
        String initial = Files.readString(file);
        String changed = initial.replace("샘플숙소", "외부숙소");
        assertThat(changed).isNotEqualTo(initial);
        Files.writeString(file, changed);
        MvcResult conflict = mvc.perform(post(url)).andReturn();
        assertThat(conflict.getResponse().getStatus()).isEqualTo(503);
        assertThat(json(conflict).path("error").asText()).contains("외부", "백업");
        assertThat(Files.readString(file)).isEqualTo(changed);
        Files.writeString(file, initial);
        assertThat(mvc.perform(post(url)).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void memoryModeSaysTheTripIsNotKept() throws Exception {
        trips.useStore(null);
        JsonNode view = json(send(post("/api/trips/booked"), booking()));
        assertThat(view.path("storage").path("state").asText()).isEqualTo("MEMORY");
    }

    @Test
    void searchingLookupsDoNotStayStuckAfterRestartCopyOrImport() throws Exception {
        TripStore store = new TripStore(dir, mapper);
        trips.useStore(store);
        String id = json(send(post("/api/trips/booked"), booking())).path("id").asText();
        String text = trips.export(id);
        // 저장 당시 검색 중이던 후보 하나를 흉내 낸다.
        ObjectNode snap = (ObjectNode) mapper.readTree(text);
        String candidateId = "c-" + UUID.randomUUID();
        snap.putArray("candidates").addObject().put("id", candidateId).put("name", "검색중카페").put("category", "CAFE")
                .put("areaHint", "").put("mentions", 1).putArray("sources").addObject().put("url", "https://example.com/a").put("platform", "WEB").put("title", "글");
        snap.putObject("locations").putObject(candidateId).put("status", "SEARCHING").putArray("matches");
        TripSnapshot parsed = store.parse(snap.toString());
        TripSession restored = TripSession.restore(parsed, new dev.planpick.place.SamplePlaceProvider(mapper));
        assertThat(restored.locations.get(candidateId).status()).isEqualTo("INTERRUPTED");
        // 복사·가져오기도 같은 복원 경로를 지나므로 검색 중으로 굳지 않는다.
        JsonNode imported = json(mvc.perform(post("/api/trips/import").contentType(MediaType.APPLICATION_JSON)
                .content(snap.toString())).andReturn());
        assertThat(imported.path("locations").path(candidateId).path("status").asText()).isNotEqualTo("SEARCHING");
        // 다시 열면 한 번 이어서 검색한다. 검색기는 오프라인이라 끝나면 유한한 상태로 바뀐다.
        String importedId = imported.path("id").asText();
        String last = "";
        for (int i = 0; i < 40; i++) {
            last = json(mvc.perform(get("/api/trips/" + importedId)).andReturn()).path("locations").path(candidateId).path("status").asText();
            JsonNode polled = json(mvc.perform(get("/api/trips/" + importedId + "/locations")).andReturn());
            last = polled.path(candidateId).path("status").asText(last);
            if (!List.of("SEARCHING", "INTERRUPTED").contains(last)) break;
            Thread.sleep(100);
        }
        assertThat(last).isIn("FOUND", "CHECK", "NOT_FOUND", "UNAVAILABLE");
        // 끝난 결과는 추가 저장 요청 없이도 디스크에 남는다.
        TripSnapshot onDisk = new TripStore(dir, mapper).loadAll().stream().filter(s -> s.id().equals(importedId))
                .findFirst().orElseThrow();
        assertThat(onDisk.locations().get(candidateId).status()).isEqualTo(last);
    }

    @Test
    void brokenBackupsAreRejectedInKoreanWithoutRegisteringAnything() throws Exception {
        trips.useStore(new TripStore(dir, mapper));
        String id = json(send(post("/api/trips/booked"), booking())).path("id").asText();
        trips.pickPlace(id, "busan-haeundae");
        trips.plan(id, "baseline");
        trips.confirm(id);
        String original = trips.export(id);
        String fileBefore = Files.readString(dir.resolve(id + ".json"));
        ObjectNode good = (ObjectNode) mapper.readTree(original);

        ObjectNode noRun = good.deepCopy();
        noRun.putNull("confirmedRun");
        ObjectNode future = good.deepCopy();
        future.put("version", 928);
        ObjectNode noPlan = good.deepCopy();
        noPlan.put("status", "PLANNED").putNull("lastRun");
        for (String body : List.of("", "null", "{\"version\":1,", "[1,2]", noRun.toString(), future.toString(), noPlan.toString(),
                original + "garbage", original + "{", original + "{}", original + "\nnull", original + "\n" + original)) {
            int before = trips.list().size();
            MvcResult r = mvc.perform(post("/api/trips/import").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
            assertThat(r.getResponse().getStatus()).as(body.length() > 40 ? body.substring(0, 40) : body).isEqualTo(400);
            assertThat(json(r).path("error").asText()).matches(".*[가-힣].*");
            assertThat(trips.list()).hasSize(before);
        }
        assertThat(Files.readString(dir.resolve(id + ".json"))).isEqualTo(fileBefore);

        // 정상본은 날짜·장소·확정 상태·요약까지 같게 돌아오고, 복사본을 고쳐도 원본은 그대로다.
        JsonNode restored = json(mvc.perform(post("/api/trips/import").contentType(MediaType.APPLICATION_JSON).content(original)).andReturn());
        String newId = restored.path("id").asText();
        assertThat(restored.path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(restored.path("request")).isEqualTo(mapper.readTree(original).path("request"));
        JsonNode s1 = json(mvc.perform(get("/api/trips/" + id + "/summary")).andReturn());
        JsonNode s2 = json(mvc.perform(get("/api/trips/" + newId + "/summary")).andReturn());
        assertThat(s2.path("days")).isEqualTo(s1.path("days"));
        String copyId = trips.copy(newId).id();
        trips.setScenario(copyId, dev.planpick.route.MoveScenario.RAINY);
        assertThat(trips.get(newId).scenario()).isEqualTo(trips.get(id).scenario());
    }

    @Test
    void oneCreateRequestMakesOneTripAcrossRetriesRestartsAndChangedInput() throws Exception {
        trips.useStore(new TripStore(dir, mapper));
        String requestId = UUID.randomUUID().toString();
        ObjectNode body = booking().put("requestId", requestId);
        String first = json(send(post("/api/trips/booked"), body)).path("id").asText();
        int count = trips.list().size();
        // 같은 요청 재전송(연타·응답 유실)은 같은 여행.
        assertThat(json(send(post("/api/trips/booked"), body)).path("id").asText()).isEqualTo(first);
        assertThat(trips.list()).hasSize(count);

        // 재시작: 새 서비스 상태를 흉내 내려고 저장소를 다시 붙인다(파일에서 요청 기록을 다시 읽는다).
        trips.useStore(null);
        trips.forgetRequestsForTest();
        trips.useStore(new TripStore(dir, mapper));
        assertThat(json(mvc.perform(get("/api/trips/created/" + requestId)).andReturn()).path("id").asText()).isEqualTo(first);
        assertThat(json(send(post("/api/trips/booked"), body)).path("id").asText()).isEqualTo(first);

        // 대기 중 출발 시각을 바꿔 같은 요청 id 로 보내면 조용히 무시하지 않고 고르게 한다.
        MvcResult changed = send(post("/api/trips/booked"), body.deepCopy().put("departure", "2027-01-06T21:00"));
        assertThat(changed.getResponse().getStatus()).isEqualTo(409);
        assertThat(json(changed).path("code").asText()).isEqualTo("REQUEST_CHANGED");
        assertThat(json(changed).path("existingId").asText()).isEqualTo(first);
        assertThat(trips.list()).hasSize(count);
        // 사용자가 기존 여행 고치기를 고르면 입력이 반영된다.
        ObjectNode update = booking().put("departure", "2027-01-06T21:00");
        assertThat(json(send(put("/api/trips/" + first + "/reservations"), update)).path("constraints").path("departure").asText())
                .startsWith("2027-01-06T21:00");
    }
}
