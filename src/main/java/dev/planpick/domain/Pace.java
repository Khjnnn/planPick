package dev.planpick.domain;

/** 하루 일정의 빡빡함. 하루에 넣을 수 있는 최대 방문지 수를 정한다. */
public enum Pace {
    RELAXED(4), NORMAL(6), PACKED(8);

    private final int maxStopsPerDay;

    Pace(int maxStopsPerDay) {
        this.maxStopsPerDay = maxStopsPerDay;
    }

    public int maxStopsPerDay() {
        return maxStopsPerDay;
    }
}
