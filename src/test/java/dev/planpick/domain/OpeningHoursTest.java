package dev.planpick.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OpeningHoursTest {

    @Test
    void readsKoreanLine() {
        var h = OpeningHours.parse("11:00~21:00 (브레이크타임 15:00~17:00, 라스트오더 20:30) 매주 월요일 휴무");
        assertThat(h.opens()).isEqualTo(LocalTime.of(11, 0));
        assertThat(h.closes()).isEqualTo(LocalTime.of(21, 0));
        assertThat(h.breakStart()).isEqualTo(LocalTime.of(15, 0));
        assertThat(h.breakEnd()).isEqualTo(LocalTime.of(17, 0));
        assertThat(h.lastOrder()).isEqualTo(LocalTime.of(20, 30));
        assertThat(h.closedDays()).containsExactly(DayOfWeek.MONDAY);
    }

    @Test
    void readsJapaneseAndShortForms() {
        var h = OpeningHours.parse("11:30〜22:00(L.O.21:30) 定休日：水曜日");
        assertThat(h.opens()).isEqualTo(LocalTime.of(11, 30));
        assertThat(h.lastOrder()).isEqualTo(LocalTime.of(21, 30));
        assertThat(h.closedDays()).containsExactly(DayOfWeek.WEDNESDAY);

        var k = OpeningHours.parse("17시~새벽 2시, B/T 없음, 화,수 휴무");
        assertThat(k.closedDays()).containsExactlyInAnyOrder(DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY);
        assertThat(k.breakStart()).isNull();

        var night = OpeningHours.parse("18:00-02:00 라스트오더 01:00");
        assertThat(night.opens()).isEqualTo(LocalTime.of(18, 0));
        assertThat(night.closes()).isEqualTo(LocalTime.of(2, 0));
    }

    @Test
    void ignoresMonthsAndOpenAllYear() {
        assertThat(OpeningHours.parse("1월 휴무 없이 연중무휴").closedDays()).isEmpty();
        assertThat(OpeningHours.parse("12월 25일 휴무").closedDays()).isEmpty();
        assertThat(OpeningHours.parse("영상 03:12").empty()).isTrue();
    }

    @Test
    void breakAndLastOrderRules() {
        Place food = new Place("pin-1", "가상식당", "부산", PlaceCategory.FOOD, 35.1, 129.0, true, 60,
                null, null, Set.of(), List.of(), "manual")
                .withHours(OpeningHours.parse("11:00~21:00 브레이크 15:00~17:00 라스트오더 20:00"), "게시물");
        assertThat(food.opens()).isEqualTo(LocalTime.of(11, 0));
        assertThat(food.hoursSource()).isEqualTo("게시물");
        assertThat(OpeningHours.inBreak(food, LocalTime.of(14, 30), LocalTime.of(15, 30))).isTrue();
        assertThat(OpeningHours.inBreak(food, LocalTime.of(17, 0), LocalTime.of(18, 0))).isFalse();
        assertThat(OpeningHours.afterLastOrder(food, LocalTime.of(20, 10))).isTrue();
        assertThat(OpeningHours.afterLastOrder(food, LocalTime.of(19, 50))).isFalse();

        Place bar = new Place("pin-2", "가상이자카야", "후쿠오카", PlaceCategory.FOOD, 33.5, 130.4, true, 60,
                null, null, Set.of(), List.of(), "manual").withHours(OpeningHours.parse("18:00-02:00 L.O 01:00"), "게시물");
        assertThat(OpeningHours.afterLastOrder(bar, LocalTime.of(23, 30))).isFalse();
        assertThat(OpeningHours.afterLastOrder(bar, LocalTime.of(1, 30))).isTrue();
    }
}
