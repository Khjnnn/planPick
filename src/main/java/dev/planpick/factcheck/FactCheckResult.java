package dev.planpick.factcheck;

import java.util.Comparator;
import java.util.List;

/** 장소 하나의 확인 결과. 화면 배지는 level 로, 자세한 이유는 findings 로 보여준다. */
public record FactCheckResult(String placeId, String name, Level level, List<Finding> findings) {

    public enum Level {
        /** 확인한 범위에서 문제 없음. */
        OK(0),
        /** 확인할 정보가 없음. */
        UNKNOWN(1),
        /** 가도 되지만 주의할 점이 있음(비, 이전 등). */
        CAUTION(2),
        /** 그날 갈 수 없음(휴무, 폐업). */
        PROBLEM(3);

        private final int severity;

        Level(int severity) {
            this.severity = severity;
        }

        public int severity() {
            return severity;
        }
    }

    /**
     * @param kind   CLOSED_DAY, HOURS, WEATHER, TOUR_API, WEB
     * @param source 근거 출처(데이터 이름이나 웹 주소)
     */
    public record Finding(String kind, Level level, String message, String source) {
    }

    public static FactCheckResult of(String placeId, String name, List<Finding> findings) {
        Level level = findings.stream().map(Finding::level).max(Comparator.comparingInt(Level::severity))
                .orElse(Level.OK);
        return new FactCheckResult(placeId, name, level, List.copyOf(findings));
    }
}
