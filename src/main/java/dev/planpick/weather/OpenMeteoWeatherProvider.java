package dev.planpick.weather;

import dev.planpick.config.Offline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.WeatherDay;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Open-Meteo 일별 예보(키 불필요, 최대 16일). 범위를 벗어난 날짜는 빈 결과로 둔다.
 * 실패해도 일정 생성을 막지 않도록 빈 목록을 돌려주고, 에이전트에는 "예보 없음"으로 전달된다.
 */
public class OpenMeteoWeatherProvider implements WeatherProvider {

    private static final int FORECAST_DAYS = 16;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final Clock clock;

    public OpenMeteoWeatherProvider(ObjectMapper mapper, String baseUrl) {
        this(mapper, baseUrl, Clock.system(ZoneId.of("Asia/Seoul")));
    }

    OpenMeteoWeatherProvider(ObjectMapper mapper, String baseUrl, Clock clock) {
        this.mapper = mapper;
        this.baseUrl = baseUrl;
        this.clock = clock;
    }

    @Override
    public List<WeatherDay> forecast(GeoPoint point, LocalDate from, LocalDate to) {
        return forecast(point, from, to, clock.getZone());
    }

    @Override
    public List<WeatherDay> forecast(GeoPoint point, LocalDate from, LocalDate to, ZoneId timezone) {
        ZoneId zone = timezone == null ? clock.getZone() : timezone;
        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate last = today.plusDays(FORECAST_DAYS - 1);
        LocalDate start = from.isBefore(today) ? today : from;
        LocalDate end = to.isAfter(last) ? last : to;
        if (start.isAfter(end)) {
            return List.of();
        }
        String url = baseUrl + "?latitude=" + point.lat() + "&longitude=" + point.lon()
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                + "&timezone=" + URLEncoder.encode(zone.getId(), StandardCharsets.UTF_8)
                + "&start_date=" + start + "&end_date=" + end;
        try {
            Offline.check("Open-Meteo 날씨");
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return List.of();
            }
            JsonNode daily = mapper.readTree(res.body()).path("daily");
            List<WeatherDay> days = new ArrayList<>();
            for (int i = 0; i < daily.path("time").size(); i++) {
                // 날짜별로 검증해 누락된 관측값을 0으로 표시하거나 다른 날짜의 예보를 잃지 않는다.
                LocalDate date;
                try {
                    date = LocalDate.parse(daily.path("time").path(i).asText());
                } catch (DateTimeParseException e) {
                    continue;
                }
                if (date.isBefore(start) || date.isAfter(end)) {
                    continue;
                }
                JsonNode code = daily.path("weather_code").path(i);
                JsonNode high = daily.path("temperature_2m_max").path(i);
                JsonNode low = daily.path("temperature_2m_min").path(i);
                JsonNode rain = daily.path("precipitation_probability_max").path(i);
                if (!numeric(code) || code.asDouble() != code.asInt() || code.asInt() < 0 || code.asInt() > 99
                        || !numeric(high) || !numeric(low) || high.asDouble() < low.asDouble()
                        || !numeric(rain) || rain.asDouble() < 0 || rain.asDouble() > 100) {
                    continue;
                }
                days.add(new WeatherDay(date, WeatherCodes.korean(code.asInt()), high.asDouble(), low.asDouble(),
                        (int) Math.round(rain.asDouble())));
            }
            return days;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return List.of();
        }
    }

    private static boolean numeric(JsonNode value) {
        return value.isNumber() && Double.isFinite(value.asDouble());
    }
}
