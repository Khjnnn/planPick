package dev.planpick.weather;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.WeatherDay;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

public interface WeatherProvider {

    /** 예보가 없는 날짜(너무 먼 미래 등)는 결과에서 빠진다. */
    List<WeatherDay> forecast(GeoPoint point, LocalDate from, LocalDate to);

    /** 여행지 현지 날짜 기준 예보. 시간대를 사용하지 않는 제공자는 기존 조회를 유지한다. */
    default List<WeatherDay> forecast(GeoPoint point, LocalDate from, LocalDate to, ZoneId timezone) {
        return forecast(point, from, to);
    }
}
