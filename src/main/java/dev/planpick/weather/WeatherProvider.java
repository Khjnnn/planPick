package dev.planpick.weather;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.WeatherDay;

import java.time.LocalDate;
import java.util.List;

public interface WeatherProvider {

    /** 예보가 없는 날짜(너무 먼 미래 등)는 결과에서 빠진다. */
    List<WeatherDay> forecast(GeoPoint point, LocalDate from, LocalDate to);
}
