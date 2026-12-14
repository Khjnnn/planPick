package dev.planpick.route;

import dev.planpick.domain.GeoPoint;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 직선 거리로 구간별 이동 시간과 요금을 어림한다. 실시간 길찾기 API 없이도 일정 검증이 돌도록 만든 기준값이다.
 * 숫자는 서울 도심 기준 대략값이라, 화면에서는 "약"을 붙이고 실제 길찾기는 지도 앱 링크로 넘긴다.
 */
@Component
public class TravelEstimator {

    /** 직선 거리 대비 실제 이동 거리 보정 계수. */
    static final double DETOUR = 1.3;
    static final double WALK_KMH = 4.5;
    static final double TRANSIT_KMH = 22;
    static final int TRANSIT_OVERHEAD_MIN = 12;
    static final double TAXI_KMH = 25;
    static final int TAXI_OVERHEAD_MIN = 5;
    static final int TRANSIT_BASE_FARE = 1550;
    static final int TAXI_BASE_FARE = 4800;
    static final double TAXI_BASE_KM = 1.6;
    static final int TAXI_FARE_PER_KM = 763;

    public LegEstimate estimate(String fromId, GeoPoint from, String toId, GeoPoint to, MoveScenario scenario) {
        double straight = Distance.km(from, to);
        double road = straight * DETOUR;
        TransportOption walk = new TransportOption(TransportMode.WALK, ceil(road / WALK_KMH * 60), 0);
        TransportOption transit = new TransportOption(TransportMode.TRANSIT,
                TRANSIT_OVERHEAD_MIN + ceil(road / TRANSIT_KMH * 60),
                TRANSIT_BASE_FARE + 100 * (int) Math.max(0, Math.ceil((road - 10) / 5)));
        TransportOption taxi = new TransportOption(TransportMode.TAXI,
                TAXI_OVERHEAD_MIN + ceil(road / TAXI_KMH * 60),
                (int) Math.round((TAXI_BASE_FARE + Math.max(0, road - TAXI_BASE_KM) * TAXI_FARE_PER_KM) / 100.0) * 100);
        TransportOption recommended = recommend(straight, road, walk, transit, taxi, scenario);
        return new LegEstimate(fromId, toId, round1(straight), List.of(walk, transit, taxi), recommended);
    }

    private static TransportOption recommend(double straight, double road, TransportOption walk,
                                             TransportOption transit, TransportOption taxi, MoveScenario scenario) {
        if (straight <= scenario.walkLimitKm()) {
            return walk;
        }
        return switch (scenario) {
            case FAST -> transit.minutes() >= 20 ? taxi : transit;
            case RAINY -> road <= 5 ? taxi : transit;
            case BUDGET, BALANCED -> transit.minutes() < walk.minutes() ? transit : walk;
        };
    }

    private static int ceil(double minutes) {
        return (int) Math.ceil(minutes);
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
