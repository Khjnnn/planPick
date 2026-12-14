package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StructuredPlacesTest {
    private static ExtractedPlaces parse(String text) {
        return StructuredPlaces.combine(new SourceText("", "pasted", "", text, ""), new ExtractedPlaces());
    }

    @Test
    void extractsTimestampedPlacesAndSkipsChapterHeadingsAndBusinessHours() {
        ExtractedPlaces found = parse("""
                00:00 인트로
                03:30 별가람식당
                04:12 하늘호텔
                05:30 스위트룸
                06:00 수영장
                07:31 호텔 딸기빙수
                08:01 강릉
                [12:31] - 강변미술관
                1:00:01 | Karasuma Coffee
                11:00 - 22:00 (BT15:00-16:30)
                72:51 outro
                """);
        assertThat(found.places).extracting(item -> item.name)
                .containsExactly("별가람식당", "하늘호텔", "강변미술관", "Karasuma Coffee");
        assertThat(found.places).extracting(item -> item.category)
                .containsExactly("FOOD", "ATTRACTION", "CULTURE", "CAFE");
        assertThat(found.places.getFirst().quote).isEqualTo("03:30 별가람식당");
        assertThat(found.places.get(1).reason).contains("숙박시설");
    }

    @Test
    void linksAddressAndHoursToTheRightPlace() {
        ExtractedPlaces found = parse("""
                🚩양산 은빛국수
                📍경남 양산시 달빛로14번길 1-2
                ⏰11:00 - 22:00 (BT15:00-16:30)

                📍한강카페
                주소: 서울 영등포구 산책로 53
                영업시간: 09:00~17:00
                #카페 #여행
                """);
        assertThat(found.places).extracting(item -> item.name).containsExactly("은빛국수", "한강카페");
        ExtractedPlaces.Item first = found.places.getFirst();
        assertThat(first.category).isEqualTo("FOOD");
        assertThat(first.areaHint).isEqualTo("경남 양산시 달빛로14번길 1-2");
        assertThat(first.quote).isEqualTo("경남 양산시 달빛로14번길 1-2\n11:00 - 22:00");
        assertThat(first.reason).contains("BT15:00-16:30");
        assertThat(found.places.getLast().areaHint).isEqualTo("서울 영등포구 산책로 53");
        assertThat(found.places.getLast().reason).contains("09:00~17:00");
    }

    @Test
    void deduplicatesAndPreservesExistingReviewsAndUnrelatedPlaces() {
        SourceText source = new SourceText("", "youtube", "", "03:30 햇살카페\n11:10 햇살 카페", "");
        ExtractedPlaces existing = new ExtractedPlaces();
        existing.places.add(new ExtractedPlaces.Item("햇살 카페", "CAFE", "서울", "대기가 길어요", "",
                ExtractedPlaces.Stance.NOT_RECOMMEND));
        existing.places.add(new ExtractedPlaces.Item("숲길", "NATURE", "", "", "", ExtractedPlaces.Stance.NEUTRAL));
        ExtractedPlaces combined = StructuredPlaces.combine(source, existing);
        assertThat(combined.places).extracting(item -> item.name).containsExactly("햇살 카페", "숲길");
        ExtractedPlaces.Item first = combined.places.getFirst();
        assertThat(first.quote).isEqualTo("03:30 햇살카페");
        assertThat(first.areaHint).isEqualTo("서울");
        assertThat(first.reason).isEqualTo("대기가 길어요");
        assertThat(first.stance).isEqualTo(ExtractedPlaces.Stance.NOT_RECOMMEND);
    }

    @Test
    void timedCaptionsBelongOnlyToTheirChapterIncludingUnlistedSectionBoundaries() {
        var source = new SourceText("", "youtube", "", """
                00:00 인트로
                01:00 북쪽식당
                01:42 수영장
                02:00 작은카페

                [자막]
                09:30 여는 시간
                """, "", List.of(
                new SourceText.Cue(48, "주차 무료"),
                new SourceText.Cue(60, "저는 들깨국수를 주문했어요"),
                new SourceText.Cue(65, "20분쯤 기다렸고요"),
                new SourceText.Cue(102, "메뉴: 스무디"),
                new SourceText.Cue(103, "팁: 수영장 사전 예약"),
                new SourceText.Cue(120, "테라스에서 정원이 보입니다"),
                new SourceText.Cue(126, "주차는 안 됩니다")));
        var found = StructuredPlaces.combine(source, new ExtractedPlaces());
        assertThat(found.places).extracting(i -> i.name).containsExactly("북쪽식당", "작은카페");
        assertThat(found.places.getFirst().feature).isEqualTo("주문 메뉴 · 들깨국수");
        assertThat(found.places.getFirst().tip).isEqualTo("방문 당시 약 20분 대기");
        assertThat(found.places.getLast().feature).isEqualTo("테라스에서 정원이 보입니다");
        assertThat(found.places.getLast().tip).isEqualTo("주차는 안 됩니다");
    }

    @Test
    void singleReelCanExplainAPlaceBeforeTheAddress() {
        var place = parse("""
                단호박, 버섯, 양파가 푸짐하게 올라가요
                밥에 얹어 먹어도 맛있고
                맵기조절도 가능해
                🚩고운식당
                📍경기 수원시 햇살로 27-3 2층
                ⏰11:00~21:00
                """).places.getFirst();
        assertThat(place.areaHint).isEqualTo("경기 수원시 햇살로 27-3 2층");
        assertThat(place.feature).isEqualTo("단호박, 버섯, 양파 토핑");
        assertThat(place.tip).isEqualTo("맵기 조절 가능");
        assertThat(place.reason).contains("11:00~21:00");
    }

    @Test
    void keepsHintsSeparateAndDoesNotConfuseAmountsOrTimeWithStreetNumbers() {
        var found = parse("""
                📍수풀박물관
                특징: 희귀 식물 전시
                📌 꿀팁: 평일 오전에 입장
                📍봄갈비
                계산하면 11,500원이에요
                주문 가격이 1인분에 18,000원입니다
                특대가 130,000원이에요
                메뉴: 양념갈비
                11:00 - 21:00
                """);
        assertThat(found.places).extracting(i -> i.name).containsExactly("수풀박물관", "봄갈비");
        assertThat(found.places).extracting(i -> i.feature).containsExactly("희귀 식물 전시", "양념갈비");
        assertThat(found.places).extracting(i -> i.tip).containsExactly("평일 오전에 입장", "");
        assertThat(found.places).extracting(i -> i.areaHint).containsOnly("");
    }

    @Test
    void preservesModelHighlightsAndUsesOnlyDirectReviewEvidenceForDictionaryHits() {
        var input = new ExtractedPlaces();
        var cafe = new ExtractedPlaces.Item("햇살카페", "CAFE", "", "", "", ExtractedPlaces.Stance.NEUTRAL);
        cafe.feature = "수제 티라미수";
        input.places.add(cafe);
        var source = new SourceText("", "pasted", "", """
                📍햇살카페
                주소: 서울 중구 햇살로 50
                메뉴: 티라미수
                팁: 테이크아웃 할인
                """, "");
        var merged = StructuredPlaces.combine(source, input).places.getFirst();
        assertThat(merged.feature).isEqualTo("수제 티라미수");
        assertThat(merged.tip).isEqualTo("테이크아웃 할인");
        assertThat(merged.areaHint).isEqualTo("서울 중구 햇살로 50");

        input.places.add(new ExtractedPlaces.Item("빛카페", "CAFE", "", "", "", ExtractedPlaces.Stance.NEUTRAL));
        var post = new SourceText("", "pasted", "", "햇살카페와 빛카페 중 한 곳만 예약 가능\n빛카페는 주차 불가", "");
        var results = StructuredPlaces.combine(post, input);
        assertThat(results.places).extracting(i -> i.tip).containsExactly("", "빛카페는 주차 불가");
    }

    @Test
    void skipsAddressOnlyPostsAndLinksAndDoesNotReadArbitrarySentences() {
        assertThat(parse("""
                📍서울 종로구 세종대로 101
                📌 주소: 강원도 어딘가
                10:00 https://example.org
                여기는 여행 일기입니다.
                """).places).isEmpty();
    }

    @Test
    void instagramKeycapsAndUnicodeLineBreaksKeepMenusAndJapaneseAddressesTogether() {
        var found = parse("📌 여행 전에 저장 필수!\u2028🥢1️⃣ 별빛 다이닝\u2028📍103 1 Chome-9-25 Daimyo, Fukuoka, 810-0041"
                + "\u2028🔖 추천 메뉴 : 우동, 고등어회\u2028⭐️ 구글리뷰 :4.3\u2029🥢2️⃣ 미도리"
                + "\u2028📍 〒810-0801 Fukuoka, Nakasu, 4 Chome−1−１０\u2028🔖 추천 메뉴 : 복어 코스요리");
        assertThat(found.places).extracting(i -> i.name).containsExactly("별빛 다이닝", "미도리");
        assertThat(found.places).extracting(i -> i.category).containsOnly("FOOD");
        assertThat(found.places).extracting(i -> i.feature).containsExactly("우동, 고등어회", "복어 코스요리");
        assertThat(found.places.getFirst().areaHint).startsWith("103 1 Chome-9-25");
        assertThat(found.places.getFirst().reason).contains("4.3");
        assertThat(found.places.getLast().areaHint).endsWith("4 Chome−1−１０");
        assertThat(found.places.getLast().reason).doesNotContain("4.3");
    }

    @Test
    void attachesOnlyTheChapterMapAndSeparatesFoodFromName() {
        var text = new SourceText("", "youtube", "일본 맛집", """
                00:00 하늘 하카타점(카이센동)
                https://goo.gl/maps/0123456
                01:20 오오모리(생선) https://maps.app.goo.gl/1234567
                """, "", List.of(new SourceText.Cue(85, "다른 가게는 웨이팅에 포기했어요")));
        var found = StructuredPlaces.combine(text, new ExtractedPlaces());
        assertThat(found.places).extracting(i -> i.name).containsExactly("하늘 하카타점", "오오모리");
        assertThat(found.places).extracting(i -> i.mapUrl)
                .containsExactly("https://goo.gl/maps/0123456", "https://maps.app.goo.gl/1234567");
        assertThat(found.places).extracting(i -> i.feature).containsExactly("소개 메뉴 · 카이센동", "소개 메뉴 · 생선");
        assertThat(found.places.getLast().tip).isEmpty();
    }

    @Test
    void doesNotAttachAListOfUnlabelledMapLinksToTheLastPlace() {
        var found = parse("""
                00:00 하늘식당
                01:20 푸른식당
                https://goo.gl/maps/0123456
                https://maps.app.goo.gl/1234567
                """);
        assertThat(found.places).hasSize(2).allMatch(i -> i.mapUrl.isBlank());
    }

    @Test
    void overseasStreetAbbreviationsAndJapaneseLabelsAreDetailsNotExtraPlaces() {
        var found = parse("""
                📍North Cafe
                📍15 Main St, Sample
                Menu: Flat white
                店名：中央食堂
                住所：福岡県福岡市博多区住吉一丁目2番
                おすすめメニュー：うどん
                営業時間：11:00 - 15:00
                """);
        assertThat(found.places).extracting(i -> i.name).containsExactly("North Cafe", "中央食堂");
        assertThat(found.places).extracting(i -> i.category).containsExactly("CAFE", "FOOD");
        assertThat(found.places).extracting(i -> i.feature).containsExactly("Flat white", "うどん");
        assertThat(found.places.getFirst().areaHint).isEqualTo("15 Main St, Sample");
        assertThat(found.places.getLast().areaHint).endsWith("住吉一丁目2番");
        assertThat(found.places.getLast().reason).contains("11:00 - 15:00");
    }
}
