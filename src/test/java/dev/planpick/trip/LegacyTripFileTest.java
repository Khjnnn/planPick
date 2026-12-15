package dev.planpick.trip;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.planpick.place.SamplePlaceProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** 당일치기 기준점이 생기기 전(e70c395)에 저장된 여행 파일을 열고 다시 저장해도 내용이 바뀌지 않는지 본다. */
@SpringBootTest(properties = {"planpick.weather.enabled=false", "planpick.fact-check.web-search=false",
        "planpick.places.source=sample"})
class LegacyTripFileTest {
    static {
        System.setProperty("planpick.offline", "true");
    }

    /** 오프라인 표시는 JVM 전역 값이라, 이 클래스가 끝나면 지워 뒤에 도는 단위 시험(모의 전송 주입)에 새지 않게 한다. */
    @org.junit.jupiter.api.AfterAll
    static void leaveOfflineMode() {
        System.clearProperty("planpick.offline");
    }

    @Autowired ObjectMapper mapper;
    @Autowired TripService trips;

    @Test
    void oldLodgingTripRoundTripsWithoutChanges() throws Exception {
        String original;
        try (var in = getClass().getResourceAsStream("/legacy/trip-v1-busan.json")) {
            original = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        TripStore store = new TripStore(Path.of("build/tmp/legacy-store"), mapper);
        TripSnapshot snap = store.parse(original);
        TripSession session = TripSession.restore(snap, new SamplePlaceProvider(mapper));
        assertThat(session.baseKind).isEqualTo(TripBase.Kind.LODGING);
        assertThat(session.finish).isNull();

        ObjectNode before = (ObjectNode) mapper.readTree(original);
        ObjectNode after = (ObjectNode) mapper.readTree(store.write(session.snapshot()));
        before.remove("savedAt");
        after.remove("savedAt");
        // B03: 저장 당시 진행 중이던 위치 검색은 재시작 뒤 이어지지 않으므로 '중단됨'으로 기록한다. 그 밖의 값은 그대로다.
        assertThat(before.at("/locations/cand-0c3701da/status").asText()).isEqualTo("SEARCHING");
        ((ObjectNode) before.at("/locations/cand-0c3701da")).put("status", "INTERRUPTED");
        assertThat(after.has("base")).isFalse();
        assertThat((JsonNode) after).isEqualTo(before);

        // 화면에는 기존과 같은 숙소 기준점으로 보인다.
        var lodging = TripService.lodgingView(session);
        assertThat(lodging.kind()).isEqualTo("LODGING");
        assertThat(lodging.name()).isEqualTo(snap.lodgingName());
        assertThat(lodging.end()).isNull();
    }
}
