package dev.planpick.domain;

import java.time.LocalDate;

/**
 * 하루 날씨 요약.
 *
 * @param precipitationProbability 최대 강수 확률(%)
 */
public record WeatherDay(LocalDate date, String summary, double tempMax, double tempMin,
                         int precipitationProbability) {

    public boolean rainy() {
        return precipitationProbability >= 60;
    }
}
