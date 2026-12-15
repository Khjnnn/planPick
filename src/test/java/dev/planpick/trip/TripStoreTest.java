package dev.planpick.trip;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.place.SamplePlaceProvider;
import dev.planpick.route.MoveScenario;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** 서버 재시작은 같은 폴더를 새 저장소 객체로 다시 읽어 재현한다. 네트워크 없이 예시 장소만 쓴다. */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
class TripStoreTest {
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
    @TempDir Path dir;

    @AfterEach
    void detach() {
        trips.useStore(null);
    }

    private String book() throws Exception {
        var booked = mapper.createObjectNode().put("city", "서울").put("arrival", "2027-01-04T08:00")
                .put("departure", "2027-01-05T21:00").put("lodgingName", "시청 호텔")
                .put("lat", 37.5641).put("lon", 126.9781);
        return trips.saveReservations(null, mapper.treeToValue(booked, BookedTrip.class)).id();
    }

    @Test
    void restartSkipsTrailingContentButAcceptsWhitespace() throws Exception {
        trips.useStore(new TripStore(dir, mapper));
        String id = book();
        Path file = dir.resolve(id + ".json");
        String text = Files.readString(file);
        Files.writeString(file, text + "\n{}");
        assertThat(new TripStore(dir, mapper).loadAll()).isEmpty();
        assertThat(Files.readString(file)).isEqualTo(text + "\n{}");
        Files.writeString(file, text + "\n  ");
        assertThat(new TripStore(dir, mapper).loadAll()).hasSize(1);
    }

    @Test
    void tripsSurviveARestartAndCopiesOrImportsNeverOverwriteTheOriginal() throws Exception {
        TripStore store = new TripStore(dir, mapper);
        trips.useStore(store);
        String id = book();
        trips.pickPlace(id, "seoul-gyeongbokgung");
        trips.plan(id, "baseline");
        Path file = dir.resolve(id + ".json");
        assertThat(file).exists();
        JsonNode saved = mapper.readTree(Files.readString(file));
        assertThat(saved.path("lastRun").isNull()).isFalse();

        // 새 저장소 객체로 다시 읽으면(재시작) 후보·일정이 그대로 돌아온다.
        TripSnapshot again = new TripStore(dir, mapper).loadAll().stream()
                .filter(s -> s.id().equals(id)).findFirst().orElseThrow();
        TripSession restored = TripSession.restore(again, new SamplePlaceProvider(mapper));
        assertThat(restored.candidates.values()).extracting(c -> c.placeId()).contains("seoul-gyeongbokgung");
        assertThat(restored.lastRun).isNotNull();
        assertThat((JsonNode) mapper.valueToTree(trips.view(restored).plan()))
                .isEqualTo((JsonNode) mapper.valueToTree(trips.get(id).plan()));

        // 같은 내용이면 다시 쓰지 않고, 바뀌면 이전 내용을 백업으로 남긴다.
        String before = Files.readString(file);
        trips.get(id);
        assertThat(Files.readString(file)).isEqualTo(before);
        trips.setScenario(id, MoveScenario.RAINY);
        try (var backups = Files.list(dir.resolve("backups"))) {
            assertThat(backups.count()).isGreaterThanOrEqualTo(1);
        }

        // 복사와 백업 들이기는 새 id 를 쓰고 원본 파일을 건드리지 않는다.
        String original = Files.readString(file);
        var copy = trips.copy(id);
        var imported = trips.importTrip(trips.export(id));
        assertThat(copy.id()).isNotEqualTo(id);
        assertThat(imported.id()).isNotIn(id, copy.id());
        assertThat(Files.readString(file)).isEqualTo(original);
        assertThat(trips.list()).extracting(TripSnapshot.Summary::id).contains(id, copy.id(), imported.id());
        assertThat(dir.resolve(copy.id() + ".json")).exists();
    }

    @Test
    void unreadableFilesAreSkippedAndKept() throws Exception {
        Path broken = dir.resolve("12345678-1234-1234-1234-123456789012.json");
        Files.writeString(broken, "{broken");
        assertThat(new TripStore(dir, mapper).loadAll()).isEmpty();
        assertThat(broken).exists();
    }
}
