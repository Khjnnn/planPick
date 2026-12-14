package dev.planpick.route;

import dev.planpick.domain.GeoPoint;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RouteTest {

    private final RouteOptimizer optimizer = new RouteOptimizer();
    private final TravelEstimator estimator = new TravelEstimator();

    @Test
    void ordersPointsOnALineWithoutZigzag() {
        Map<String, GeoPoint> pts = new LinkedHashMap<>();
        pts.put("a", new GeoPoint(37.50, 127.00));
        pts.put("d", new GeoPoint(37.50, 127.03));
        pts.put("b", new GeoPoint(37.50, 127.01));
        pts.put("c", new GeoPoint(37.50, 127.02));
        List<String> route = optimizer.order(pts, "a", null);
        assertThat(route).containsExactly("a", "b", "c", "d");
        assertThat(optimizer.totalKm(route, pts)).isLessThan(3.0);
    }

    @Test
    void shortHopIsWalkedAndLongHopIsNot() {
        GeoPoint a = new GeoPoint(37.5796, 126.9770);
        GeoPoint near = new GeoPoint(37.5826, 126.9830);
        GeoPoint far = new GeoPoint(37.5112, 127.0981);
        assertThat(estimator.estimate("a", a, "n", near, MoveScenario.BALANCED).recommended().mode())
                .isEqualTo(TransportMode.WALK);
        LegEstimate longLeg = estimator.estimate("a", a, "f", far, MoveScenario.BALANCED);
        assertThat(longLeg.recommended().mode()).isNotEqualTo(TransportMode.WALK);
        assertThat(longLeg.options()).hasSize(3);
    }

    @Test
    void rainyScenarioPrefersTaxiForMediumHops() {
        GeoPoint a = new GeoPoint(37.5796, 126.9770);
        GeoPoint b = new GeoPoint(37.5700, 126.9990);
        assertThat(estimator.estimate("a", a, "b", b, MoveScenario.RAINY).recommended().mode())
                .isEqualTo(TransportMode.TAXI);
    }

    @Test
    void deepLinksCarryCoordinates() {
        GeoPoint a = new GeoPoint(37.5, 127.0);
        GeoPoint b = new GeoPoint(37.6, 127.1);
        assertThat(DeepLinks.google(a, b, TransportMode.TRANSIT))
                .startsWith("https://www.google.com/maps/dir/?api=1").contains("travelmode=transit");
        assertThat(DeepLinks.kakao("가", a, "나", b)).startsWith("https://map.kakao.com/link/");
    }
}
