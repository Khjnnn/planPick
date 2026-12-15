package dev.planpick.sns;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** C03·C04: 챕터·지도 링크·자막 전환이 인접 가게와 섞이지 않는지. 이름과 문장은 모두 가상의 예시다. */
class ChapterEvidenceTest {
    private static ExtractedPlaces parse(String text, List<SourceText.Cue> cues) {
        return StructuredPlaces.combine(new SourceText("", "youtube", "", text, "", cues), new ExtractedPlaces());
    }

    private static ExtractedPlaces.Item named(ExtractedPlaces found, String name) {
        return found.places.stream().filter(p -> p.name.startsWith(name)).findFirst().orElseThrow();
    }

    private static String all(ExtractedPlaces.Item p) {
        return String.join(" ", String.valueOf(p.feature), String.valueOf(p.tip), String.valueOf(p.reason), String.valueOf(p.quote));
    }

    @Test
    void eachStoreKeepsItsOwnMapLink() {
        var found = parse("00:00 해돋이 하카타점(카이센동)\nhttps://goo.gl/maps/aaaa1111\n01:00 츠케멘 예시야\n"
                + "https://goo.gl/maps/bbbb2222\n02:16 야키니쿠 예시\nhttps://goo.gl/maps/cccc3333\n03:07 고하냐 예시(생선)\n"
                + "https://goo.gl/maps/dddd4444", List.of());
        assertThat(found.places).extracting(p -> p.name)
                .containsExactly("해돋이 하카타점", "츠케멘 예시야", "야키니쿠 예시", "고하냐 예시");
        assertThat(found.places).extracting(p -> p.mapUrl).containsExactly(
                "https://goo.gl/maps/aaaa1111", "https://goo.gl/maps/bbbb2222",
                "https://goo.gl/maps/cccc3333", "https://goo.gl/maps/dddd4444");
    }

    @Test
    void adsCommentsPricesAndLinksAreNotPlaces() {
        var found = parse("[영상 제목]\n먹방 여행\n[설명]\n00:00 잡설\n01:00 달빛식당 본점\n02:00 양념갈비\n"
                + "광고 문의 example@example.com\n본 영상은 유료 광고를 포함하지 않습니다\n가격 15,000원\n"
                + "https://www.example.com/shop\n#부산맛집 #먹방\n[댓글]\n여기 진짜 맛있어요!", List.of());
        assertThat(found.places).extracting(p -> p.name).containsExactly("달빛식당 본점");
        assertThat(found.places.getFirst().feature).contains("양념갈비");
        assertThat(all(found.places.getFirst())).doesNotContain("광고").doesNotContain("example").doesNotContain("맛있어요");
        // 메뉴 챕터 뒤에 가게 설명이 이어지면 메뉴로 접지 않는다.
        assertThat(parse("00:00 달빛식당 본점\n01:00 바다정원 카페\n📍부산 수영구 광안해변로 219", List.of()).places)
                .extracting(p -> p.name).containsExactly("달빛식당 본점", "바다정원 카페");
    }

    @Test
    void transitionToTheNextStoreBeforeItsChapterStaysWithTheNextStore() {
        var cues = List.of(
                new SourceText.Cue(13 * 60 + 40, "김밥 한 줄 들고 바다를 봤어요"),
                new SourceText.Cue(14 * 60, "포장해 가는 손님이 많아요"),
                new SourceText.Cue(14 * 60 + 19, "다음은 바닷가 미역국 먹으러 갑니다"),
                new SourceText.Cue(14 * 60 + 25, "미역국집 앞에서 웨이팅 30분 했어요"),
                new SourceText.Cue(14 * 60 + 40, "국물이 진하고 전복이 큼직해요"),
                new SourceText.Cue(15 * 60, "갈치조림이 유명한 집이에요"));
        var found = parse("13:34 예시김밥\n14:31 바닷가미역국\n14:54 은빛갈치", cues);
        var kimbap = named(found, "예시김밥");
        var soup = named(found, "바닷가미역국");
        assertThat(all(kimbap)).doesNotContain("미역국").doesNotContain("전복").doesNotContain("대기");
        assertThat(soup.tip).contains("30분");
        assertThat(all(soup)).doesNotContain("김밥").doesNotContain("갈치");
        assertThat(all(named(found, "은빛갈치"))).doesNotContain("미역국");
    }

    @Test
    void stationAndAreaCluesAreKeptAsEvidenceWhenThereIsNoAddress() {
        var cues = List.of(new SourceText.Cue(25 * 60 + 30, "자갈치역에서 내려서 조금 걸으면 나와요"),
                new SourceText.Cue(25 * 60 + 50, "아구찜이 매콤하고 양이 많아요"));
        var found = parse("25:20 바다식당\n26:26 경주", cues);
        assertThat(found.places).extracting(p -> p.name).containsExactly("바다식당");
        assertThat(found.places.getFirst().reason).contains("원문 단서 자갈치역");
        assertThat(AreaNames.clues("이 지역은 처음인데 남포동 쪽으로 걸었어요. 냉면도 먹고 운동도 했어요"))
                .containsExactly("남포동");
    }

    @Test
    void storesAfterAnotherRegionChapterAreMarkedAsThatSegment() {
        var found = parse("24:34 예시팥빙수 본점\n26:26 경주\n27:50 밀면식당", List.of());
        assertThat(found.places).extracting(p -> p.name).containsExactly("예시팥빙수 본점", "밀면식당");
        assertThat(found.places.getFirst().reason).doesNotContain("구간");
        assertThat(found.places.getLast().reason).contains("영상의 경주 구간에 나온 곳");
        assertThat(CandidateResolver.withOutsideNote(found.places.getLast().reason, "부산", ""))
                .contains("목적지 밖(경주)일 수 있어 확인 필요");
        // 목적지가 그 지역이면 밖이라고 하지 않는다.
        assertThat(CandidateResolver.withOutsideNote(found.places.getLast().reason, "경주", "")).doesNotContain("목적지 밖");
    }
}
