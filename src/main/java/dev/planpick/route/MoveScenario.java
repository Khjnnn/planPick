package dev.planpick.route;

/** 이동 시나리오. 구간마다 어떤 이동 방법을 고를지 정하는 규칙 묶음. */
public enum MoveScenario {
    /** 가까우면 걷고 멀면 대중교통. 기본값. */
    BALANCED("균형", 1.2),
    /** 대중교통 위주로 비용을 아낀다. 1.5km 까지는 걷는다. */
    BUDGET("비용 절약", 1.5),
    /** 20분 이상 걸리는 구간은 택시로 시간을 아낀다. */
    FAST("시간 절약", 0.8),
    /** 비 오는 날. 걷는 구간을 줄인다. */
    RAINY("비 오는 날", 0.4);

    private final String label;
    private final double walkLimitKm;

    MoveScenario(String label, double walkLimitKm) {
        this.label = label;
        this.walkLimitKm = walkLimitKm;
    }

    public String label() {
        return label;
    }

    public double walkLimitKm() {
        return walkLimitKm;
    }
}
