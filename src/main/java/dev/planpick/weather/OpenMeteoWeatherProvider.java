package dev.planpick.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.WeatherDay;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Open-Meteo 일별 예보(키 불필요, 최대 16일). 범위를 벗어난 날짜는 빈 결과로 둔다.
 * 실패해도 일정 생성을 막지 않도록 빈 목록을 돌려주고, 에이전트에는 "예보 없음"으로 전달된다.
 */
public class OpenMeteoWeatherProvider implements WeatherProvider {

    private static final int MAX_FORECAST_DAYS = 15;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String baseUrl;

    public OpenMeteoWeatherProvider(ObjectMapper mapper, String baseUrl) {
        this.mapper = mapper;
        this.baseUrl = baseUrl;
    }

    @Override
    public List<WeatherDay> forecast(GeoPoint point, LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        LocalDate last = today.plusDays(MAX_FORECAST_DAYS);
        LocalDate start = from.isBefore(today) ? today : from;
        LocalDate end = to.isAfter(last) ? last : to;
        if (start.isAfter(end)) {
            return List.of();
        }
        String url = baseUrl + "?latitude=" + point.lat() + "&longitude=" + point.lon()
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                + "&timezone=Asia%2FSeoul&start_date=" + start + "&end_date=" + end;
        try {
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return List.of();
            }
            JsonNode daily = mapper.readTree(res.body()).path("daily");
            List<WeatherDay> days = new ArrayList<>();
            for (int i = 0; i < daily.path("time").size(); i++) {
                days.add(new WeatherDay(
                        LocalDate.parse(daily.path("time").get(i).asText()),
                        WeatherCodes.korean(daily.path("weather_code").get(i).asInt()),
                        daily.path("temperature_2m_max").get(i).asDouble(),
                        daily.path("temperature_2m_min").get(i).asDouble(),
                        daily.path("precipitation_probability_max").get(i).asInt(0)));
            }
            return days;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return List.of();
        }
    }
}
