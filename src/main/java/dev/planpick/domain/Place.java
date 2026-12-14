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
        String source) {

    public Place {
        closedDays = closedDays == null ? Set.of() : Set.copyOf(closedDays);
        tags = tags == null ? List.of() : List.copyOf(tags);
        if (stayMinutes <= 0) {
            stayMinutes = 60;
        }
    }

    public GeoPoint point() {
        return new GeoPoint(lat, lon);
    }

    public boolean hasOpeningHours() {
        return opens != null && closes != null;
    }
}
