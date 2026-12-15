package dev.planpick.trip;

import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.sns.Candidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateEvidenceTest {
    private final Location address = new Location("부산 중구 별빛길 1", "부산 중구 별빛길 1",
            35.16, 129.14, "KR", "Kakao", "Asia/Seoul", false, "");

    private Candidate candidate(String reason) {
        return new Candidate("1", "별빛식당", "FOOD", null, null, null, reason, "", null,
                List.of(), 1, false, address.address(), "", "", 60);
    }

    @Test
    void facilityAddressIsNotTheConfirmedEntranceOfAStoreInsideIt() {
        assertThat(CandidateLookups.checkEvidence(candidate("본문에 표시된 장소"), List.of(address), false))
                .containsExactly(address);
        assertThat(CandidateLookups.checkEvidence(candidate("시설 내 매장 · 정확한 위치 확인 필요"), List.of(address), true))
                .containsExactly(address.forReview());
    }

    @Test
    void aParentFacilityNameOrContradictingTownStillRequiresConfirmation() {
        var facility = new Location("별빛놀이공원", address.address(), address.lat(), address.lon(),
                "KR", "지도 링크", "", false, "");
        assertThat(CandidateLookups.checkEvidence(candidate("지도 링크"), List.of(facility), false))
                .containsExactly(facility.forReview());
        assertThat(CandidateLookups.checkEvidence(candidate("주소가 목적지 밖(김해)이에요"), List.of(address), true))
                .containsExactly(address.forReview());
    }

    @Test
    void translatedLabelIsNotAConflictForAPreciseSourcePin() {
        var translated = new Location("Etoile", "", 48.853, 2.349, "FR", "Google 지도", "", false, "");
        assertThat(CandidateLookups.checkEvidence(candidate("지도 링크"), List.of(translated), true))
                .containsExactly(translated);
        assertThat(CandidateLookups.checkEvidence(candidate("본문에 표시된 장소"), List.of(translated), false))
                .containsExactly(translated.forReview());
    }
}
