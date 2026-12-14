package dev.planpick.domain;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

/**
 * 일정에 넣을 수 있는 장소. 운영 시간과 휴무일을 모르면 null / 빈 집합으로 둔다.
 *
 * @param source sample, tourapi 처럼 데이터 출처
 */
public record Place(
        String id,
        String name,
        String city,
        PlaceCategory category,
        double lat,
        double lon,
        boolean indoor,
        int stayMinutes,
        LocalTime opens,
        LocalTime closes,
        Set<DayOfWeek> closedDays,
        List<String> tags,
        String source,
        LocalTime breakStart,
        LocalTime breakEnd,
        LocalTime lastOrder,
        String hoursSource) {

    public Place {
        closedDays = closedDays == null ? Set.of() : Set.copyOf(closedDays);
        tags = tags == null ? List.of() : List.copyOf(tags);
        if (stayMinutes <= 0) {
            stayMinutes = 60;
        }
    }

    public Place(String id, String name, String city, PlaceCategory category, double lat, double lon, boolean indoor,
                 int stayMinutes, LocalTime opens, LocalTime closes, Set<DayOfWeek> closedDays, List<String> tags,
                 String source) {
        this(id, name, city, category, lat, lon, indoor, stayMinutes, opens, closes, closedDays, tags, source,
                null, null, null, null);
    }

    /** 게시물 등 다른 출처의 영업시간을 덧붙인다. 이미 가진 값은 바꾸지 않는다. */
    public Place withHours(OpeningHours h, String from) {
        if (h == null || h.empty()) return this;
        boolean useRange = opens == null && h.opens() != null && h.closes() != null;
        java.util.Set<DayOfWeek> days = new java.util.HashSet<>(closedDays);
        days.addAll(h.closedDays());
        return new Place(id, name, city, category, lat, lon, indoor, stayMinutes,
                useRange ? h.opens() : opens, useRange ? h.closes() : closes, days, tags, source,
                breakStart != null ? breakStart : h.breakStart(), breakEnd != null ? breakEnd : h.breakEnd(),
                lastOrder != null ? lastOrder : h.lastOrder(), hoursSource != null ? hoursSource : from);
    }

    public GeoPoint point() {
        return new GeoPoint(lat, lon);
    }

    public boolean hasOpeningHours() {
        return opens != null && closes != null;
    }
}
