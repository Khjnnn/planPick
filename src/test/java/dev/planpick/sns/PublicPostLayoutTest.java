package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import java.text.Normalizer;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 공개 링크에서 발견한 서식과 다른 상호·주소로 만든 오프라인 회귀 시험. */
class PublicPostLayoutTest {

    private static List<ExtractedPlaces.Item> parse(String text, SourceText.Cue... cues) {
        return StructuredPlaces.combine(new SourceText("", "pasted", "", text, "", List.of(cues)),
                new ExtractedPlaces()).places;
    }

    @Test
    void foodEmojisWithMultipleDescriptionLinesDoNotLeakHoursOrTips() {
        var stores = parse("""
                🌮 동네 맛집, 은하타코
                아침에도 문을 열어요
                새우와 생선이 맛있습니다
                레몬을 곁들여 보세요
                창가에서 정원을 볼 수 있어요
                서울 마포구 가상길 12
                영업시간: 08:00 ~ 12:00
                👨🏽‍🍳 이번 최애, 나무식당
                매일 메뉴가 바뀌어요
                늘 줄이 길지만 꿀팁은.. 대기표는 입구에서 받으세요
                서울 마포구 나무로 6
                영업시간: 11:20 ~ 21:20 (화요일 휴무)
                ☕️ 커피는 물빛카페
                서울 마포구 물빛길 4
                영업시간: 09:00 ~ 15:00
                """);
        assertThat(stores).extracting(i -> i.name).containsExactly("은하타코", "나무식당", "물빛카페");
        assertThat(stores).extracting(i -> i.areaHint).containsExactly("서울 마포구 가상길 12", "서울 마포구 나무로 6", "서울 마포구 물빛길 4");
        assertThat(stores.getFirst().reason).contains("08:00");
        assertThat(stores.get(1).reason).contains("21:20", "화요일 휴무");
        assertThat(stores.get(1).tip).isEqualTo("대기표는 입구에서 받으세요");
        assertThat(stores.getLast().reason).contains("15:00").doesNotContain("21:20", "휴무");
        assertThat(stores.getLast().tip).doesNotContain("대기표");
    }

    @Test
    void theOnlyRecognizedSectionDoesNotInheritAnotherStoresIntro() {
        var found = parse("""
                미리 가본 곳에서 대기 30분
                서울 서초구 가상로 101
                영업시간: 10:30~22:30
                📍 초록찻집
                서울 종로구 나뭇길 9
                """);
        assertThat(found).hasSize(1);
        var p = found.getFirst();
        assertThat(p.reason + p.tip + p.quote).doesNotContain("10:30", "대기");
        assertThat(p.areaHint).contains("나뭇길 9");
    }

    @Test
    void addressesAndMapsFollowStoresNotFieldLabelsAndAliasesJoinTheRightTimeline() {
        var stores = parse("""
                🚩일본 도심 나들이 영상입니다.
                1️⃣ 해질녘 / SunDown
                ▶️ 구글맵 : https://maps.app.goo.gl/sundown
                ▶️ 주소 : 大阪市中央区道頓堀1-2-8
                ▶️ 영업시간 : 10:00~18:00
                ✨ 바다백화점
                ▶︎ Google Maps : https://maps.app.goo.gl/sea
                ▶︎ 주소 : 大阪市中央区難波2-3-4
                [timeline]
                00:00 Highlights
                01:00 SUNDOWN
                02:00 바다백화점
                """);
        assertThat(stores).extracting(i -> i.name).containsExactly("해질녘", "바다백화점");
        assertThat(stores).extracting(i -> i.mapUrl).containsExactly("https://maps.app.goo.gl/sundown", "https://maps.app.goo.gl/sea");
        assertThat(stores).extracting(i -> i.areaHint).containsExactly("大阪市中央区道頓堀1-2-8", "大阪市中央区難波2-3-4");
        assertThat(stores.getFirst().reason).contains("18:00");
    }

    @Test
    void twoAddressesWithTheSameStoreNameRemainSeparate() {
        var stores = parse("""
                00:00 구름분식
                📍 부산 중구 달빛길 31
                [구름분식]
                📍 부산 수영구 별빛길 52
                """);
        assertThat(stores).extracting(i -> i.areaHint).containsExactly("부산 중구 달빛길 31", "부산 수영구 별빛길 52");
    }

    @Test
    void listingAndChapterUseOneCardEvenWithAnUnclosedLocalName() {
        var stores = parse("""
                01:00 오늘의 첫 식사 아침우동 (朝うどん
                [우동 - 아침우동 (朝うどん)]
                📍 주소: 2 Chome-1-6 Chuo, Japan
                """);
        assertThat(stores).extracting(i -> i.name).containsExactly("아침우동");
        assertThat(stores.getFirst().areaHint).startsWith("2 Chome");
        assertThat(stores.getFirst().quote).startsWith("01:00");
    }

    @Test
    void onlyNamedStoresAreExtractedFromInstructionLists() {
        assertThat(parse("""
                00:00 오늘의 일정
                01:10 1일차 이동
                02:12 점심 먹기
                04:56 지출 정리
                """)).isEmpty();
        var stores = parse("""
                📍 면 익힘 선택
                📍 주문 & 결제
                📍 밀가루 반죽 더 맛있게 먹는 법
                📍 솔직한 후기
                📍 하루식당 정보
                * 주소: 부산 수영구 가상로 63
                * 영업시간: 09:00~20:00
                """);
        assertThat(stores).extracting(i -> i.name).containsExactly("하루식당");
        assertThat(stores.getFirst().reason).contains("20:00");
    }

    @Test
    void shortBulletsCanEndWithTheSameLetterAsAParticle() {
        assertThat(parse("📍강원도 하루 코스\n•별나들이\n강원 강릉시 산길 28\n•밤마루\n강원 강릉시 바다로 3"))
                .extracting(i -> i.name).containsExactly("별나들이", "밤마루");
    }

    @Test
    void nfdStreetAddressAndDecorativeLinesAreHandledBeforeParsing() {
        var places = parse("동네 예쁜 카페 모래빛\n.\n.\n📍 " + Normalizer.normalize("동백면 햇살7길 13", Normalizer.Form.NFD));
        assertThat(places).extracting(p -> p.name).containsExactly("모래빛");
        assertThat(places.getFirst().areaHint).isEqualTo("동백면 햇살7길 13");
    }

    @Test
    void restaurantTagsAndSplitOpeningHoursAreNotPlaces() {
        var places = parse("""
                ▶︎星宮 天神店
                @example_store
                福岡市中央区天神1-3-8
                10:00〜14:30 LO
                17:00～21:30 LO
                """);
        assertThat(places).extracting(p -> p.name).containsExactly("星宮 天神店");
        assertThat(places.getFirst().areaHint).contains("天神1-3-8");
        assertThat(places.getFirst().reason).contains("14:30", "21:30");
    }

    @Test
    void restaurantsInAParkShareItsAddressButNeedIndividualReview() {
        var stores = parse("""
                1️⃣ <북문>보다 <서문> 이용하기
                2️⃣ 식당 공략하기
                <새벽: 밥상>에서 죽을, <노을식당>에서 샤브샤브를 추천해요!
                📌 은하랜드
                🏷️테마파크
                📍 서울 송파구 은하로 11
                """);
        assertThat(stores).extracting(i -> i.name).containsExactly("은하랜드", "새벽 밥상", "노을식당");
        assertThat(stores).extracting(i -> i.areaHint).containsOnly("서울 송파구 은하로 11");
        assertThat(stores.subList(1, 3)).allSatisfy(p -> assertThat(p.reason).contains("위치 확인 필요"));
    }

    @Test
    void shortAsideAboutAnotherStoreDoesNotMoveTheWholeTranscript() {
        var stores = parse("03:00 바다생선탕\n05:10 마루분식",
                new SourceText.Cue(205, "동생은 마루분식에 갔어요"),
                new SourceText.Cue(219, "바다생선탕에는 다른 메뉴도 있어요"),
                new SourceText.Cue(232, "메뉴: 노릇한 생선튀김"),
                new SourceText.Cue(295, "팁: 양념을 조금씩 추가하세요"));
        assertThat(stores.getFirst().feature).contains("생선튀김");
        assertThat(stores.getFirst().tip).contains("양념");
        assertThat(stores.getLast().feature + stores.getLast().tip).doesNotContain("생선", "양념");
    }
}
