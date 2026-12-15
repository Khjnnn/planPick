package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 검증용 링크와 무관한 가상의 상호로 지점 분리·지역 판별 규칙을 확인한다. */
class BranchAndAreaTest {

    @Test
    void splitsBranchSuffixAndAreaWords() {
        assertThat(StructuredPlaces.splitBranch("행복순두부본점")).isEqualTo("행복순두부 본점");
        assertThat(StructuredPlaces.splitBranch("행복순두부강릉본점")).isEqualTo("행복순두부 강릉본점");
        assertThat(StructuredPlaces.splitBranch("행복순두부속초점")).isEqualTo("행복순두부 속초점");
        assertThat(StructuredPlaces.splitBranch("행복순두부2호점")).isEqualTo("행복순두부 2호점");
        assertThat(StructuredPlaces.splitBranch("행복순두부수원")).isEqualTo("행복순두부 수원");
    }

    @Test
    void leavesNamesWithoutBranchAlone() {
        assertThat(StructuredPlaces.splitBranch("진주회관")).isEqualTo("진주회관");      // 지역명이 앞에 있음
        assertThat(StructuredPlaces.splitBranch("강릉식당")).isEqualTo("강릉식당");
        assertThat(StructuredPlaces.splitBranch("시청점")).isEqualTo("시청점");          // 남는 상호가 없음
        assertThat(StructuredPlaces.splitBranch("우리 분식 본점")).isEqualTo("우리 분식 본점");
        assertThat(StructuredPlaces.splitBranch("ラーメン一番 本店")).isEqualTo("ラーメン一番 本店");
        assertThat(StructuredPlaces.splitBranch("고성")).isEqualTo("고성");
    }

    @Test
    void flagsAddressOutsideDestinationOnly() {
        assertThat(AreaNames.outsideDestination("강릉", "강원 속초시 중앙로 1")).isEqualTo("속초");
        assertThat(AreaNames.outsideDestination("강릉", "강원 강릉시 경강로 1")).isEmpty();
        assertThat(AreaNames.outsideDestination("부산", "부산 해운대구 중동 1")).isEmpty();
        assertThat(AreaNames.outsideDestination("부산광역시", "울산 남구 삼산로 1")).isEqualTo("울산");
        assertThat(AreaNames.outsideDestination("제주", "제주특별자치도 서귀포시 중문로 1")).isEmpty();
        assertThat(AreaNames.outsideDestination("제주도", "제주특별자치도 서귀포시 중문로 1")).isEmpty();
        assertThat(AreaNames.outsideDestination("제주시", "제주특별자치도 서귀포시 중문로 1")).isEqualTo("서귀포");
        assertThat(AreaNames.outsideDestination("후쿠오카", "Tenjin 3 Chome")).isEmpty();
        assertThat(AreaNames.outsideDestination("부산", "")).isEmpty();
    }

    @Test
    void separatesConditionalVerbEndingsFromSearchHints() {
        assertThat(AreaNames.clues("있었으면 주문하면 생각하면 보려면 자갈치역 근처 한경면 서면"))
                .containsExactly("자갈치역", "한경면");
    }

    @Test
    void keepsDishOnlyHeadingButMarksItForReview() {
        var text = new SourceText("https://example.com/v", "YOUTUBE", "먹방 여행",
                "00:00 인트로\n01:00 대왕순대국밥\n02:00 행복순두부본점\n", "");
        var places = StructuredPlaces.combine(text, new ExtractedPlaces()).places;
        assertThat(places).extracting(p -> p.name).contains("대왕순대국밥", "행복순두부 본점");
        assertThat(places.stream().filter(p -> p.name.equals("대왕순대국밥")).findFirst().orElseThrow().reason)
                .contains("확인 필요");
        assertThat(places.stream().filter(p -> p.name.equals("행복순두부 본점")).findFirst().orElseThrow().reason)
                .doesNotContain("확인 필요");
    }

    @Test
    void pinLineWithOnlyANeighbourhoodIsTheAddressNotThePlace() {
        var text = new SourceText("https://example.com/p", "INSTAGRAM", "후쿠오카 라멘",
                "후쿠오카 라멘 추천\n\n1. 가상라멘\n📍 福岡市中央区天神\n돈코츠가 진해요\n\n2. 카페 소라\n📍 부산 해운대구 중동\n", "");
        var places = StructuredPlaces.combine(text, new ExtractedPlaces()).places;
        assertThat(places).extracting(p -> p.name).containsExactly("가상라멘", "카페 소라");
        assertThat(places).extracting(p -> p.areaHint).containsExactly("福岡市中央区天神", "부산 해운대구 중동");
    }

    @Test
    void localityDetectorKeepsRealNames() {
        assertThat(StructuredPlaces.looksLikeLocality("福岡市中央区天神")).isTrue();
        assertThat(StructuredPlaces.looksLikeLocality("福岡県福岡市博多区")).isTrue();
        assertThat(StructuredPlaces.looksLikeLocality("부산 해운대구 중동")).isTrue();
        assertThat(StructuredPlaces.looksLikeLocality("ラーメン一番")).isFalse();
        assertThat(StructuredPlaces.looksLikeLocality("一蘭 天神店")).isFalse();
        assertThat(StructuredPlaces.looksLikeLocality("해운대 암소갈비")).isFalse();
        assertThat(StructuredPlaces.looksLikeLocality("전주 한옥마을")).isFalse();
    }
}
