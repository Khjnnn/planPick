package dev.planpick.sns;

import dev.planpick.domain.OpeningHours;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PlaceKindsTest {
    @Test
    void facilityAndRetailAreNotClassifiedFromFoodVideoTitle() {
        var source = new SourceText("", "youtube", "맛집 투어",
                "00:00 무지개 해안 정거장\n01:00 바다회의장\n02:00 별빛호텔\n03:00 오월키친", "");
        var candidates = new CandidateResolver(null).merge(List.of(),
                StructuredPlaces.combine(source, new ExtractedPlaces()), source, "", false);
        assertThat(candidates).extracting(Candidate::category)
                .containsExactly("ATTRACTION", "ATTRACTION", "HOTEL", "FOOD");
    }

    @Test
    void usesLocalCategoryInsteadOfAdjacentRestaurantDescription() {
        var item = new ExtractedPlaces.Item("푸른별 어드벤처", "FOOD", "", "", "", null);
        assertThat(PlaceKinds.classify(item,"다이닝과 레스토랑이 있어요","맛집 모음")).isEqualTo("ATTRACTION");
        item.name = "오월의 정원";
        assertThat(PlaceKinds.classify(item, "🏷️카페, 베이커리", "")).isEqualTo("CAFE");
        item.name = "はな 道頓堀本店";
        assertThat(PlaceKinds.classify(item, "てっちり · ずわい蟹", "")).isEqualTo("FOOD");
        item.feature = "생활용품이 많은 편집샵";
        assertThat(PlaceKinds.classify(item, "", "맛집 여행")).isEqualTo("SHOPPING");
    }

    @Test
    void japaneseNextDayCloseAndOrderTimes() {
        var hours = OpeningHours.parse("12:00〜翌3:00（L.O. 翌2:00）");
        assertThat(hours.opens()).isEqualTo(LocalTime.NOON);
        assertThat(hours.closes()).isEqualTo(LocalTime.of(3, 0));
        assertThat(hours.lastOrder()).isEqualTo(LocalTime.of(2, 0));
    }
}
