package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 정확도 고정 원문(src/test/resources/accuracy)과 다른, 직접 만든 가상 원문으로 일반 규칙을 검사한다.
 * 실제 링크 수집 결과가 아니며, 특정 링크·상호에 맞춘 규칙이 아닌지 확인하는 용도다.
 */
class NewMaterialExtractionTest {
    private static ExtractedPlaces parse(String text) {
        return StructuredPlaces.combine(new SourceText("", "pasted", "", text, ""), new ExtractedPlaces());
    }

    @Test
    void menuChaptersAfterAStoreBecomeItsMenu() {
        ExtractedPlaces found = parse("""
                00:00 인트로
                01:10 늘봄칼국수 본점
                02:05 바지락칼국수
                02:40 들깨수제비
                04:20 해송막국수 주문진점
                05:00 명태회막국수
                07:30 마무리
                """);
        assertThat(found.places).extracting(p -> p.name).containsExactly("늘봄칼국수 본점", "해송막국수 주문진점");
        assertThat(found.places.getFirst().feature).contains("바지락칼국수(02:05)", "들깨수제비(02:40)");
        assertThat(found.places.getLast().feature).contains("명태회막국수(05:00)").doesNotContain("바지락");
    }

    @Test
    void storesNamedOnlyByTheirDishStaySeparate() {
        ExtractedPlaces found = parse("""
                01:00 할매국밥
                03:00 쌍둥이국밥
                05:00 원조물회 본점
                06:30 빨간떡볶이
                """);
        assertThat(found.places).extracting(p -> p.name)
                .containsExactly("할매국밥", "쌍둥이국밥", "원조물회 본점", "빨간떡볶이");
    }

    @Test
    void emojiHeadingKeepsLocalNameAddressPriceAndTipTogether() {
        ExtractedPlaces found = parse("""
                🍜 미소라멘 텐진점 (ミソラーメン 天神店)
                📍 福岡市中央区天神2-3-4
                💰 900엔~
                ✔️ 웨이팅 20분, 현금만 가능
                🍣 하마스시 나카스
                📍 福岡市博多区中洲1-1-1
                ✔️ 예약 불가, 카운터 8석
                """);
        assertThat(found.places).extracting(p -> p.name).containsExactly("미소라멘 텐진점", "하마스시 나카스");
        ExtractedPlaces.Item ramen = found.places.getFirst();
        assertThat(ramen.areaHint).isEqualTo("福岡市中央区天神2-3-4");
        assertThat(ramen.feature).contains("ミソラーメン 天神店", "900엔");
        assertThat(ramen.tip).contains("웨이팅 20분").doesNotContain("카운터");
        assertThat(found.places.getLast().areaHint).isEqualTo("福岡市博多区中洲1-1-1");
        assertThat(found.places.getLast().tip).contains("카운터 8석").doesNotContain("현금");
    }

    @Test
    void numberedPostKeepsEachPlacesMenuAndTip() {
        ExtractedPlaces found = parse("""
                강릉 하루 코스 정리
                1. 솔바람순두부
                📍강원 강릉시 초당순두부길 77
                대표 메뉴: 짬뽕순두부 11,000원
                주말 점심엔 30분 넘게 대기, 오픈런 추천
                2. 파도소리카페
                📍강원 강릉시 해안로 412
                시그니처 크림라떼 6,500원
                창가 자리는 예약 필수
                """);
        assertThat(found.places).extracting(p -> p.name).containsExactly("솔바람순두부", "파도소리카페");
        assertThat(found.places.getFirst().feature).contains("짬뽕순두부").doesNotContain("크림라떼");
        assertThat(found.places.getFirst().tip).contains("대기").doesNotContain("창가");
        assertThat(found.places.getLast().tip).contains("창가");
    }

    @Test
    void anAddressLineIsNeverTakenAsAPlaceName() {
        ExtractedPlaces found = parse("""
                📍 大阪市中央区難波1-2-3
                📍 서울 마포구 와우산로 21
                """);
        assertThat(found.places).isEmpty();
    }

    @Test
    void dishBeforeTownNameSplitsTheBranch() {
        assertThat(StructuredPlaces.splitBranch("푸른바다해장국송정본점")).isEqualTo("푸른바다해장국 송정본점");
        assertThat(StructuredPlaces.splitBranch("푸른바다해장국본점")).isEqualTo("푸른바다해장국 본점");
    }
}
