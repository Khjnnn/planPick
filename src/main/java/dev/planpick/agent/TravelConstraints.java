package dev.planpick.agent;

import dev.planpick.booking.TransportType;
import dev.planpick.domain.GeoPoint;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 교통편과 숙소에서 가져온 일정 제약. 시각은 여행지 기준이다.
 *
 * @param arrival   여행지 도착 시각(첫날 일정 시작을 늦춘다)
 * @param departure 여행지 출발 시각(마지막 날 일정을 일찍 끝낸다)
 * @param lodging   숙소 좌표. 매일 일정의 출발점과 도착점이 된다
 * @param arrivalMode 여행지까지 오는 교통수단
 * @param departureMode 여행지에서 돌아가는 교통수단
 * @param finish    마지막 날 일정을 마치고 향하는 곳(귀가 역·공항 등). 없으면 출발점으로 돌아온다
 * @param finishName 마지막 날 도착점 이름
 */
public record TravelConstraints(LocalDateTime arrival, LocalDateTime departure, GeoPoint lodging, String lodgingName,
                                TransportType arrivalMode, TransportType departureMode,
                                GeoPoint finish, String finishName) {

    public static final String LODGING_ID = "lodging";
    public static final String FINISH_ID = "finish";
    public static final int ARRIVAL_BUFFER_MIN = TransportType.FLIGHT.arrivalBuffer();
    public static final int DEPARTURE_BUFFER_MIN = TransportType.FLIGHT.departureBuffer();

    public TravelConstraints {
        arrivalMode = arrivalMode == null ? TransportType.FLIGHT : arrivalMode;
        departureMode = departureMode == null ? TransportType.FLIGHT : departureMode;
    }

    public TravelConstraints(LocalDateTime arrival, LocalDateTime departure, GeoPoint lodging, String lodgingName,
                             TransportType arrivalMode, TransportType departureMode) {
        this(arrival, departure, lodging, lodgingName, arrivalMode, departureMode, null, null);
    }

    /** 구버전 요청에서 교통수단을 생략하면 기존 항공편 기준을 유지한다. */
    public TravelConstraints(LocalDateTime arrival, LocalDateTime departure, GeoPoint lodging, String lodgingName) {
        this(arrival, departure, lodging, lodgingName, TransportType.FLIGHT, TransportType.FLIGHT);
    }

    public static TravelConstraints none() {
        return new TravelConstraints(null, null, null, null);
    }

    public boolean hasLodging() {
        return lodging != null;
    }

    /** 이날 일정을 마친 뒤 돌아갈 곳이 출발점과 다른지. 당일치기에서 다른 역으로 귀가할 때만 참이다. */
    public boolean endsElsewhere(LocalDate date) {
        return finish != null && (departure == null || date.equals(departure.toLocalDate()));
    }

    /** 이날 마지막 장소 다음에 향하는 지점. */
    public GeoPoint returnPoint(LocalDate date) {
        return endsElsewhere(date) ? finish : lodging;
    }

    public String returnId(LocalDate date) {
        return endsElsewhere(date) ? FINISH_ID : LODGING_ID;
    }

    /** 사용자에게 보여 줄 귀가 지점 이름. */
    public String returnName(LocalDate date) {
        if (endsElsewhere(date)) {
            return finishName == null || finishName.isBlank() ? "도착 지점" : finishName;
        }
        return lodgingName == null || lodgingName.isBlank() ? "숙소" : lodgingName;
    }

    /** 그날 일정을 시작할 수 있는 가장 이른 시각. 도착 전날이면 null(그날은 일정 없음). */
    public LocalTime earliestStart(LocalDate date, LocalTime dayStart) {
        if (arrival == null) {
            return dayStart;
        }
        LocalDateTime ready = arrival.plusMinutes(arrivalMode.arrivalBuffer());
        if (date.isBefore(ready.toLocalDate())) {
            return null;
        }
        return ready.isAfter(date.atTime(dayStart)) ? ready.toLocalTime() : dayStart;
    }

    /** 그날 일정을 끝내야 하는 시각. 출발 뒤 날짜면 null. */
    public LocalTime latestEnd(LocalDate date, LocalTime dayEnd) {
        if (departure == null) {
            return dayEnd;
        }
        LocalDateTime leave = departure.minusMinutes(departureMode.departureBuffer());
        if (date.isAfter(leave.toLocalDate())) {
            return null;
        }
        return leave.isBefore(date.atTime(dayEnd)) ? leave.toLocalTime() : dayEnd;
    }
}
