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

    @Test
    void readsBtShorthandWithoutTakingWordsThatContainBt() {
        var h = OpeningHours.parse("11:00 - 22:00 (BT15:00-16:30)");
        assertThat(h.opens()).isEqualTo(LocalTime.of(11, 0));
        assertThat(h.closes()).isEqualTo(LocalTime.of(22, 0));
        assertThat(h.breakStart()).isEqualTo(LocalTime.of(15, 0));
        assertThat(h.breakEnd()).isEqualTo(LocalTime.of(16, 30));
        assertThat(OpeningHours.parse("10:00-20:00 bt: 14:00~15:00").breakEnd()).isEqualTo(LocalTime.of(15, 0));
        // 단어 속 bt 는 브레이크타임이 아니다.
        assertThat(OpeningHours.parse("debt 10:00-11:00").breakStart()).isNull();
    }

    /** 계획·직접 편집·여행 중 재계산이 같이 쓰는 방문 판정. 경계는 포함, 휴무와 자정 넘김까지 본다. */
    @Test
    void visitRuleSharedByPlannerManualAndTripGuidance() {
        java.time.LocalDate thu = java.time.LocalDate.of(2026, 12, 17);
        Place food = new Place("pin-3", "가상식당", "부산", PlaceCategory.FOOD, 35.1, 129.0, true, 30,
                null, null, Set.of(), List.of(), "manual")
                .withHours(OpeningHours.parse("11:00~21:00 (브레이크타임 15:00~17:00, 라스트오더 19:00) 매주 금요일 휴무"), "게시물");
        var v = OpeningHours.visit(food, thu, thu.atTime(15, 30), 30);
        assertThat(v.kind()).isEqualTo("BREAK");
        assertThat(v.start()).isEqualTo(thu.atTime(17, 0));
        assertThat(OpeningHours.visit(food, thu, thu.atTime(14, 30), 30).ok()).isTrue();
        assertThat(OpeningHours.visit(food, thu, thu.atTime(14, 31), 30).kind()).isEqualTo("BREAK");
        assertThat(OpeningHours.visit(food, thu, thu.atTime(19, 0), 30).ok()).isTrue();
        assertThat(OpeningHours.visit(food, thu, thu.atTime(19, 1), 30).kind()).isEqualTo("AFTER_LAST_ORDER");
        assertThat(OpeningHours.visit(food, thu, thu.atTime(9, 0), 30).start()).isEqualTo(thu.atTime(11, 0));
        assertThat(OpeningHours.visit(food, thu.plusDays(1), thu.plusDays(1).atTime(12, 0), 30).kind())
                .isEqualTo("CLOSED_DAY");

        Place bar = new Place("pin-4", "가상이자카야", "후쿠오카", PlaceCategory.FOOD, 33.5, 130.4, true, 60,
                null, null, Set.of(), List.of(), "manual").withHours(OpeningHours.parse("18:00-02:00 L.O 01:00"), "게시물");
        assertThat(OpeningHours.visit(bar, thu, thu.atTime(23, 30), 60).ok()).isTrue();
        assertThat(OpeningHours.visit(bar, thu, thu.atTime(0, 30), 60).ok()).isTrue();
        // 새벽 라스트오더(01:00)를 넘겨 도착하면 주문할 수 없고, 새벽 마감 뒤라면 그날 저녁 개점까지 미룬다.
        assertThat(OpeningHours.visit(bar, thu, thu.atTime(1, 10), 30).kind()).isEqualTo("AFTER_LAST_ORDER");
        assertThat(OpeningHours.visit(bar, thu, thu.atTime(1, 30), 60).start()).isEqualTo(thu.atTime(18, 0));
        assertThat(OpeningHours.visit(bar, thu, thu.atTime(15, 0), 60).start()).isEqualTo(thu.atTime(18, 0));
    }
}
