package dev.planpick.route;

import java.util.List;

/**
 * 두 장소 사이 한 구간. recommended 는 시나리오 규칙에 따라 고른 방법이다.
 */
public record LegEstimate(String fromId, String toId, double distanceKm, List<TransportOption> options,
                          TransportOption recommended) {

    public TransportOption option(TransportMode mode) {
        return options.stream().filter(o -> o.mode() == mode).findFirst().orElse(recommended);
    }
}
