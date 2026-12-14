package dev.planpick;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import dev.planpick.agent.ItineraryValidator;
import dev.planpick.agent.PlanningContext;
import dev.planpick.agent.TravelConstraints;
import dev.planpick.domain.Pace;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.place.SamplePlaceProvider;
import dev.planpick.route.MoveScenario;
import dev.planpick.route.TravelEstimator;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 테스트용 공용 준비물. 키 없이 돌아가는 예시 데이터만 쓴다. */
public final class Fixtures {

    /** 2027-01-04 는 월요일, 01-05 는 화요일(경복궁 휴무). */
    public static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);
    public static final LocalDate TUESDAY = LocalDate.of(2027, 1, 5);

    public static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());
    public static final SamplePlaceProvider PLACES = new SamplePlaceProvider(MAPPER);
    public static final TravelEstimator ESTIMATOR = new TravelEstimator();
    public static final ItineraryValidator VALIDATOR = new ItineraryValidator(ESTIMATOR);

    private Fixtures() {
    }

    public static TripRequest seoul(LocalDate start, int days) {
        return new TripRequest("서울", start, days, null, null, Pace.NORMAL, List.of(), "");
    }

    public static PlanningContext ctx(TripRequest trip, Set<String> mustInclude, Map<LocalDate, WeatherDay> weather) {
        return new PlanningContext(trip, PLACES, weather, mustInclude, TravelConstraints.none(), MoveScenario.BALANCED);
    }

    public static WeatherDay rain(LocalDate date) {
        return new WeatherDay(date, "비", 8, 2, 80);
    }
}
