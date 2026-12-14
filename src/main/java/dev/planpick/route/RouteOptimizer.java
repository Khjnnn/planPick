package dev.planpick.route;

import dev.planpick.domain.GeoPoint;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 하루 방문 순서를 정한다. 최근접 이웃으로 시작해 2-opt 로 교차 구간을 푼다.
 * 방문지가 하루 10곳 안팎이라 정확한 최적해 대신 이 정도 휴리스틱이면 충분하다.
 */
@Component
public class RouteOptimizer {

    /**
     * @param points  장소 id 와 좌표
     * @param startId 고정 출발지(숙소 등). 없으면 null
     * @param endId   고정 도착지. 없으면 null
     * @return 방문 순서대로 정렬한 id 목록
     */
    public List<String> order(Map<String, GeoPoint> points, String startId, String endId) {
        List<String> free = new ArrayList<>(points.keySet());
        free.remove(startId);
        free.remove(endId);
        List<String> route = new ArrayList<>();
        String current = startId;
        if (current == null && !free.isEmpty()) {
            current = westmost(free, points);
            free.remove(current);
        }
        if (current != null) {
            route.add(current);
        }
        while (!free.isEmpty()) {
            String last = route.get(route.size() - 1);
            String next = free.get(0);
            for (String c : free) {
                if (Distance.km(points.get(last), points.get(c)) < Distance.km(points.get(last), points.get(next))) {
                    next = c;
                }
            }
            route.add(next);
            free.remove(next);
        }
        if (endId != null && points.containsKey(endId)) {
            route.add(endId);
        }
        twoOpt(route, points, startId != null, endId != null);
        return route;
    }

    public double totalKm(List<String> route, Map<String, GeoPoint> points) {
        double sum = 0;
        for (int i = 0; i + 1 < route.size(); i++) {
            sum += Distance.km(points.get(route.get(i)), points.get(route.get(i + 1)));
        }
        return sum;
    }

    private void twoOpt(List<String> route, Map<String, GeoPoint> points, boolean fixedStart, boolean fixedEnd) {
        int from = fixedStart ? 1 : 0;
        int to = route.size() - (fixedEnd ? 1 : 0);
        boolean improved = true;
        int guard = 0;
        while (improved && guard++ < 100) {
            improved = false;
            for (int i = from; i < to - 1; i++) {
                for (int k = i + 1; k < to; k++) {
                    List<String> candidate = new ArrayList<>(route);
                    java.util.Collections.reverse(candidate.subList(i, k + 1));
                    if (totalKm(candidate, points) + 1e-9 < totalKm(route, points)) {
                        route.clear();
                        route.addAll(candidate);
                        improved = true;
                    }
                }
            }
        }
    }

    private static String westmost(List<String> ids, Map<String, GeoPoint> points) {
        String best = ids.get(0);
        for (String id : ids) {
            if (points.get(id).lon() < points.get(best).lon()) {
                best = id;
            }
        }
        return best;
    }

    /** 테스트와 도구 응답용으로 순서를 유지한 좌표 맵을 만든다. */
    public static Map<String, GeoPoint> ordered(List<String> ids, Map<String, GeoPoint> all) {
        Map<String, GeoPoint> m = new LinkedHashMap<>();
        ids.forEach(id -> m.put(id, all.get(id)));
        return m;
    }
}
