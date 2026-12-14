package dev.planpick.sns;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 실제 링크와 다른 게시물 형태도 읽는지 본다. 이름과 주소는 모두 지어낸 값이다. */
class PostLayoutsTest {

    private static List<ExtractedPlaces.Item> read(String body) {
        return StructuredPlaces.combine(new SourceText("https://example.com/p", "INSTAGRAM", "여행", body, ""),
                new ExtractedPlaces()).places;
    }

    @Test
    void bracketedNames() {
        var places = read("먹킷리스트\n\n[가상타코야키 도톤보리점]\n📍 大阪府大阪市中央区道頓堀1-6-1\n🕐 11:00-22:00\n문어가 커요\n\n"
                + "[카페 미도리]\n📍 大阪府大阪市北区梅田3-1-3\n말차 파르페 1,280엔\n\n#여행");
        assertThat(places).extracting(p -> p.name).containsExactly("가상타코야키 도톤보리점", "카페 미도리");
    }

    @Test
    void squareBullets() {
        var places = read("■ 가상규카츠\n주소: 大阪府大阪市浪速区難波中2-4-5\n웨이팅 30분\n■ 가상전망대\n주소: 大阪府大阪市北区大淀中1-1-88\n야경 명소");
        assertThat(places).extracting(p -> p.name).containsExactly("가상규카츠", "가상전망대");
        assertThat(places.getFirst().areaHint).contains("難波中2-4-5");
    }

    @Test
    void squareBulletWithoutLocationIsNotAPlace() {
        assertThat(read("■ 오늘의 일기\n날씨가 좋았다\n■ 내일 계획\n일찍 자기")).isEmpty();
    }

    @Test
    void nameDashAddressOnOneLine() {
        var places = read("Food guide\n📍Gamsa Noodle House - 12 Insadong-gil, Jongno-gu, Seoul\nCash only\n"
                + "📍Moonlight Bakery - 34 Yeonnam-ro, Mapo-gu, Seoul\nSells out by 2pm");
        assertThat(places).extracting(p -> p.name).containsExactly("Gamsa Noodle House", "Moonlight Bakery");
        assertThat(places.getFirst().areaHint).isEqualTo("12 Insadong-gil, Jongno-gu, Seoul");
    }

    @Test
    void dashBulletsAreDetailsNotPlaces() {
        var places = read("1️⃣ 가상베이글\n- 서울 성동구 연무장길 10\n- 오픈런 필수\n2️⃣ 카페 가상\n- 서울 성동구 성수이로 20");
        assertThat(places).extracting(p -> p.name).containsExactly("가상베이글", "카페 가상");
        assertThat(places.getFirst().areaHint).isEqualTo("서울 성동구 연무장길 10");
    }
}
