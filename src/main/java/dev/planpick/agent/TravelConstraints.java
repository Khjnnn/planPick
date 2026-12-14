package dev.planpick.agent;

import dev.planpick.domain.GeoPoint;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 항공권, 숙소 캡처에서 읽은 일정 제약. 값이 없으면 null.
 *
 * @param arrival   여행지 도착 시각(첫날 일정 시작을 늦춘다)
 * @param departure 여행지 출발 시각(마지막 날 일정을 일찍 끝낸다)
 * @param lodging   숙소 좌표. 매일 일정의 출발점과 도착점이 된다
 */
public record TravelConstraints(LocalDateTime arrival, LocalDateTime departure, GeoPoint lodging, String lodgingName) {

    public static final String LODGING_ID = "lodging";
    /** 공항 도착 뒤 짐 찾고 시내로 들어오는 시간. */
    public static final int ARRIVAL_BUFFER_MIN = 90;
    /** 출발 전에 공항에 가 있어야 하는 여유. */
    public static final int DEPARTURE_BUFFER_MIN = 150;

    public static TravelConstraints none() {
        return new TravelConstraints(null, null, null, null);
    }

    public boolean hasLodging() {
        return lodging != null;
    }

    /** 그날 일정을 시작할 수 있는 가장 이른 시각. 도착 전날이면 null(그날은 일정 없음). */
    public LocalTime earliestStart(LocalDate date, LocalTime dayStart) {
        if (arrival == null || date.isAfter(arrival.toLocalDate())) {
            return dayStart;
        }
        if (date.isBefore(arrival.toLocalDate())) {
            return null;
        }
        LocalDateTime ready = arrival.plusMinutes(ARRIVAL_BUFFER_MIN);
        if (!ready.toLocalDate().equals(date)) {
            return null;
        }
        return ready.toLocalTime().isAfter(dayStart) ? ready.toLocalTime() : dayStart;
    }

    /** 그날 일정을 끝내야 하는 시각. 출발 뒤 날짜면 null. */
    public LocalTime latestEnd(LocalDate date, LocalTime dayEnd) {
        if (departure == null || date.isBefore(departure.toLocalDate())) {
            return dayEnd;
        }
        if (date.isAfter(departure.toLocalDate())) {
            return null;
        }
        LocalDateTime leave = departure.minusMinutes(DEPARTURE_BUFFER_MIN);
        if (!leave.toLocalDate().equals(date)) {
            return null;
        }
        return leave.toLocalTime().isBefore(dayEnd) ? leave.toLocalTime() : dayEnd;
    }
}
