package dev.planpick.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.WeatherDay;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class OpenMeteoWeatherProviderTest {
    private static final GeoPoint SEOUL = new GeoPoint(37.5665, 126.978);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-13T15:01:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);

    private HttpServer server;
    private OpenMeteoWeatherProvider provider;
    private volatile String query;
    private volatile String response = "{}";

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/forecast", exchange -> {
            query = exchange.getRequestURI().getQuery();
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        provider = new OpenMeteoWeatherProvider(new ObjectMapper(),
                "http://127.0.0.1:" + server.getAddress().getPort() + "/forecast", CLOCK);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void clipsRequestAndResponseToSixteenDaysIncludingTodayInSeoul() {
        response = """
                {"daily":{
                  "time":["2026-12-13","2026-12-14","2026-12-29","2026-12-30"],
                  "weather_code":[3,2,61,3],
                  "temperature_2m_max":[7,6.8,3.4,1],
                  "temperature_2m_min":[1,2.1,-1.5,0],
                  "precipitation_probability_max":[5,57,100,2]}}
                """;
        assertThat(provider.forecast(SEOUL, TODAY.minusDays(3), TODAY.plusDays(30))).containsExactly(
                new WeatherDay(TODAY, "구름 조금", 6.8, 2.1, 57),
                new WeatherDay(TODAY.plusDays(15), "비", 3.4, -1.5, 100));
        assertThat(query).contains("latitude=37.5665", "longitude=126.978", "timezone=Asia/Seoul",
                "start_date=2026-12-14", "end_date=2026-12-29",
                "daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max");
    }

    @Test
    void usesDestinationTimeZoneForBothTheForecastWindowAndTheRequest() {
        // 서울이 14일 자정일 때 로스앤젤레스는 아직 13일이다.
        GeoPoint losAngeles = new GeoPoint(34.0522, -118.2437);
        response = """
                {"daily":{
                  "time":["2026-12-13","2026-12-28","2026-12-29"],
                  "weather_code":[0,3,2],
                  "temperature_2m_max":[20,22,21],
                  "temperature_2m_min":[10,11,10],
                  "precipitation_probability_max":[0,20,10]}}
                """;
        assertThat(provider.forecast(losAngeles, TODAY.minusDays(3), TODAY.plusDays(30),
                ZoneId.of("America/Los_Angeles"))).containsExactly(
                new WeatherDay(TODAY.minusDays(1), "맑음", 20, 10, 0),
                new WeatherDay(TODAY.plusDays(14), "흐림", 22, 11, 20));
        assertThat(query).contains("timezone=America/Los_Angeles", "start_date=2026-12-13", "end_date=2026-12-28");
    }

    @Test
    void skipsNullShortAndMalformedRowsWithoutLosingGoodDatesOrRealZeros() {
        response = """
                {"daily":{
                  "time":["2026-12-14","2026-12-15","2026-12-16","2026-12-17","2026-12-18",
                          "bad-date","2026-12-20","2026-12-21","2026-12-22"],
                  "weather_code":[0,null,1,1,1,3,3,3,3],
                  "temperature_2m_max":[0,1,null,1,1,1,1,2,1],
                  "temperature_2m_min":[-3,0,0,"unknown",0,0,0,0,0],
                  "precipitation_probability_max":[0,20,20,20,null,20,101,60]}}
                """;
        assertThat(provider.forecast(SEOUL, TODAY, TODAY.plusDays(8))).containsExactly(
                new WeatherDay(TODAY, "맑음", 0, -3, 0),
                new WeatherDay(TODAY.plusDays(7), "흐림", 2, 0, 60));
    }

    @Test
    void doesNotContactServerOutsideForecastWindow() {
        assertThat(provider.forecast(SEOUL, TODAY.minusDays(5), TODAY.minusDays(1))).isEmpty();
        assertThat(provider.forecast(SEOUL, TODAY.plusDays(16), TODAY.plusDays(20))).isEmpty();
        assertThat(query).isNull();
    }
}
