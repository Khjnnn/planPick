package dev.planpick.config;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.SamplePlaceProvider;
import dev.planpick.place.TourApiPlaceProvider;
import dev.planpick.weather.OpenMeteoWeatherProvider;
import dev.planpick.weather.WeatherProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import dev.planpick.agent.BaselinePlanner;
import dev.planpick.agent.ItineraryValidator;
import dev.planpick.agent.PlannerAgent;
import dev.planpick.agent.UsageTally;
import dev.planpick.booking.BookingReader;
import dev.planpick.factcheck.FactCheckService;
import dev.planpick.factcheck.WebFactChecker;
import dev.planpick.route.TravelEstimator;
import dev.planpick.sns.CandidateResolver;
import dev.planpick.sns.ClaudePlaceExtractor;
import dev.planpick.sns.DictionaryPlaceExtractor;
import dev.planpick.sns.PlaceExtractor;
import dev.planpick.sns.SafeFetcher;
import dev.planpick.sns.SourceReader;
import dev.planpick.sns.UrlGuard;
import dev.planpick.sns.YtDlpYoutubeReader;
import dev.planpick.trip.TripService;
import dev.planpick.trip.CandidateLookups;

import java.util.List;
import java.util.Optional;

@Configuration
@EnableConfigurationProperties(PlanPickProperties.class)
public class AppConfig {

    /** 처음 쓸 때 만든다. 환경 변수나 ant auth login 프로필에서 자격 증명을 읽는다. */
    @Bean
    @Lazy
    public AnthropicClient anthropicClient() {
        return AnthropicOkHttpClient.fromEnv();
    }

    @Bean
    public PlaceProvider placeProvider(PlanPickProperties props, ObjectMapper mapper) {
        if (!Offline.on() && "tourapi".equalsIgnoreCase(props.places().source()) && !props.tourApi().serviceKey().isBlank()) {
            return new TourApiPlaceProvider(mapper, props.tourApi().baseUrl(), props.tourApi().serviceKey());
        }
        return new SamplePlaceProvider(mapper);
    }

    @Bean
    public WeatherProvider weatherProvider(PlanPickProperties props, ObjectMapper mapper) {
        if (!props.weather().enabled() || Offline.on()) {
            return (point, from, to) -> List.of();
        }
        return new OpenMeteoWeatherProvider(mapper, props.weather().baseUrl());
    }

    /** 링크 추출, 캡처 읽기, 팩트체크처럼 일정 생성 밖에서 쓴 토큰을 모은다. */
    @Bean
    public UsageTally sideUsage() {
        return new UsageTally();
    }

    @Bean
    public SourceReader sourceReader(ObjectMapper mapper, PlanPickProperties props) {
        return new SourceReader(new SafeFetcher(new UrlGuard()), new YtDlpYoutubeReader(mapper, props.youtube()));
    }

    @Bean
    public WebFactChecker webFactChecker(ClaudeGateway gateway, PlanPickProperties props, UsageTally sideUsage) {
        return new WebFactChecker(gateway, props, sideUsage);
    }

    @Bean
    public TripService tripService(PlaceProvider places, WeatherProvider weather, SourceReader reader,
                                   ClaudeGateway gateway, PlanPickProperties props, UsageTally sideUsage,
                                   PlannerAgent agent, BaselinePlanner baseline, ItineraryValidator validator,
                                   TravelEstimator estimator, WebFactChecker web, CandidateLookups lookups,
                                   com.fasterxml.jackson.databind.ObjectMapper mapper) {
        PlaceExtractor claude = new ClaudePlaceExtractor(gateway, props, sideUsage);
        PlaceExtractor dictionary = new DictionaryPlaceExtractor(places);
        BookingReader bookingReader = new BookingReader(gateway, props, sideUsage);
        TripService service = new TripService(places, weather, reader,
                () -> gateway.available() ? claude : dictionary,
                new CandidateResolver(places),
                () -> gateway.available() ? Optional.of(bookingReader) : Optional.empty(),
                agent, baseline, validator, estimator, new FactCheckService(places, web), lookups);
        // 비워 두면 메모리에만 둔다(테스트 기본값). 기본값은 실행 폴더의 data/trips.
        String dir = System.getProperty("planpick.store.dir",
                System.getenv().getOrDefault("PLANPICK_DATA_DIR", "data/trips"));
        if (!dir.isBlank()) {
            int loaded = service.useStore(new dev.planpick.trip.TripStore(java.nio.file.Path.of(dir), mapper));
            org.slf4j.LoggerFactory.getLogger(AppConfig.class).info("저장된 여행 {}건을 {} 에서 불러왔어요", loaded, dir);
        }
        return service;
    }
}
