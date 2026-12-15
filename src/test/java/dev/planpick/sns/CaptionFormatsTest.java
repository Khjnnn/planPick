package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** C01~C03: 짧은 캡션 형식, 줄바꿈·기호 변형, 산문, 세로선 구분, 챕터 메뉴. 이름은 모두 가상의 예시다. */
class CaptionFormatsTest {
    private static ExtractedPlaces parse(String text) {
        return StructuredPlaces.combine(new SourceText("", "pasted", "", text, ""), new ExtractedPlaces());
    }

    private static java.util.List<String> names(String text) {
        return parse(text).places.stream().map(p -> p.name).toList();
    }

    @Test
    void plainNumberedNamesAreKeptAndUnclearOnesAskForReview() {
        var found = parse("1. 은빛해녀촌\n2. 카페 파도정원");
        assertThat(found.places).extracting(p -> p.name).containsExactly("은빛해녀촌", "카페 파도정원");
        assertThat(found.places.getFirst().reason).contains("확인 필요");
        assertThat(found.places.getLast().category).isEqualTo("CAFE");
        // 번호 목록이라도 안내 문장이면 장소가 아니다.
        assertThat(names("1. 주차는 근처 공영주차장\n2. 웨이팅 필수예요")).isEmpty();
        assertThat(names("1. 일찍 가세요.\n2. 현금만 받아요.")).isEmpty();
        // 한 줄짜리 번호는 근거가 없으면 장소로 보지 않는다.
        assertThat(names("1. 은빛해녀촌")).isEmpty();
    }

    @Test
    void nameWithDashDescriptionKeepsTheNameAndMovesTheRestToTipOrMenu() {
        var one = parse("카페 파도정원 – 일몰 맛집");
        assertThat(one.places).extracting(p -> p.name).containsExactly("카페 파도정원");
        assertThat(one.places.getFirst().tip).isEqualTo("일몰 맛집");
        for (String dash : new String[]{"–", "—", "-"}) {
            assertThat(names("카페 파도정원 " + dash + " 일몰 맛집")).containsExactly("카페 파도정원");
        }

        var two = parse("1) 바다빛식당 — 고등어구이 12,000원\n2) 파도정원카페 — 해질녘 창가 추천");
        assertThat(two.places).extracting(p -> p.name).containsExactly("바다빛식당", "파도정원카페");
        assertThat(two.places.getFirst().feature).contains("고등어구이").contains("12,000원");
        assertThat(two.places.getLast().tip).isEqualTo("해질녘 창가 추천");
        // 일반 문장의 대시는 나누지 않는다.
        assertThat(names("오늘은 정말 – 최고의 하루였다")).isEmpty();
    }

    @Test
    void lineBeforeAnAddressIsTheName() {
        var found = parse("카페 파도정원\n📍부산 수영구 광안해변로 219");
        assertThat(found.places).extracting(p -> p.name).containsExactly("카페 파도정원");
        assertThat(found.places.getFirst().areaHint).isEqualTo("부산 수영구 광안해변로 219");
        assertThat(names("카페 파도정원\n\n📍 부산 수영구 광안해변로 219")).containsExactly("카페 파도정원");
        assertThat(names("카페 파도정원\n주소: 부산 수영구 광안해변로 219")).containsExactly("카페 파도정원");
    }

    @Test
    void roadWithoutBuildingNumberIsAnAddressHintNotAName() {
        for (String road : new String[]{"📍부산 수영구 광안해변로", "📍부산 수영구 광안해변로 219"}) {
            var found = parse("1. 파도정원카페\n" + road);
            assertThat(found.places).extracting(p -> p.name).containsExactly("파도정원카페");
            assertThat(found.places.getFirst().areaHint).isEqualTo(road.substring(2));
        }
    }

    @Test
    void pipeSeparatedLineSplitsNameLocalNameAddressPriceAndTip() {
        var found = parse("📍 호시카페 (星珈琲) | 福岡市中央区天神2-3-4 | 900엔\n팁: 창가석 예약");
        assertThat(found.places).hasSize(1);
        var p = found.places.getFirst();
        assertThat(p.name).isEqualTo("호시카페");
        assertThat(p.areaHint).isEqualTo("福岡市中央区天神2-3-4");
        assertThat(p.feature).contains("星珈琲").contains("900엔");
        assertThat(p.tip).isEqualTo("창가석 예약");
        assertThat(p.name + p.areaHint).doesNotContain("900");
    }

    @Test
    void chapterMenusStayWithTheirStore() {
        var found = parse("00:00 달빛식당 본점\n00:44 양념갈비\n02:12 포구카페\n03:02 아인슈페너");
        assertThat(found.places).extracting(p -> p.name).containsExactly("달빛식당 본점", "포구카페");
        assertThat(found.places.getFirst().feature).contains("양념갈비");
        assertThat(found.places.getLast().feature).contains("아인슈페너");
        // 메뉴 이름만 있는 챕터가 첫 장소면 확정하지 않고 확인을 요청한다.
        var dish = parse("00:00 비빔칼국수\n01:10 감자국수");
        assertThat(dish.places).allSatisfy(p -> assertThat(p.reason).contains("확인 필요"));
        // 상호가 음식 이름으로 끝나는 가게가 이어지면 각각 가게로 둔다.
        assertThat(names("00:00 할매국밥\n03:00 쌍둥이국밥")).containsExactly("할매국밥", "쌍둥이국밥");
    }

    @Test
    void sectionLabelsAndLinksAreNotPlaces() {
        var found = parse("[영상 제목]\n후쿠오카 정보\n\n[설명]\n00:00 히노데 하카타점(카이센동)\n"
                + "https://goo.gl/maps/wczqxDJcZSj8zgmK6\n01:00 츠케멘 토마토야");
        assertThat(found.places).extracting(p -> p.name).containsExactly("히노데 하카타점", "츠케멘 토마토야");
    }

    @Test
    void proseMentionsBecomeCandidatesToReview() {
        var found = parse("모모스커피에서 커피를 마시고 정숙이네에서 저녁을 먹었다");
        assertThat(found.places).extracting(p -> p.name).containsExactly("모모스커피", "정숙이네");
        assertThat(found.places).allSatisfy(p -> assertThat(p.reason).contains("확인 필요"));
        assertThat(names("부산에서 친구네에서 놀았다")).isEmpty();
    }

    @Test
    void branchSuffixDoesNotHideTheKindOfStore() {
        // C07: 제목 없이 붙여넣은 챕터에서도 지점명 앞의 업종 단어로 식당을 구분한다.
        var found = parse("18:07 할매재첩국부산본점\n19:00 바다전망대\n20:00 예시호텔 부산");
        assertThat(found.places).extracting(p -> p.category).containsExactly("FOOD", "NIGHTVIEW", "ATTRACTION");
        assertThat(found.places.get(2).reason).contains("숙박시설");
    }
}
