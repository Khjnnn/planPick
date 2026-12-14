package dev.planpick.factcheck;

import dev.planpick.domain.Place;
import dev.planpick.domain.WeatherDay;
import dev.planpick.factcheck.FactCheckResult.Finding;
import dev.planpick.factcheck.FactCheckResult.Level;
import dev.planpick.place.PlaceDetail;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.TourApiPlaceProvider;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 추천 장소를 일정에 넣기 전에 확인한다.
 * <ol>
 *   <li>정해진 날짜가 휴무 요일인지(장소 데이터)</li>
 *   <li>그날 비 예보가 있는데 실외인지(날씨)</li>
 *   <li>관광공사 소개 정보의 쉬는 날, 이용 시간(TourAPI 를 쓸 때)</li>
 *   <li>폐업, 이전, 정기 휴무(웹 검색, 켰을 때만)</li>
 * </ol>
 */
public class FactCheckService {

    private final PlaceProvider places;
    private final WebFactChecker web;

    public FactCheckService(PlaceProvider places, WebFactChecker web) {
        this.places = places;
        this.web = web;
    }

    public FactCheckResult check(Place place, List<LocalDate> plannedDates, Map<LocalDate, WeatherDay> weather) {
        List<Finding> findings = new ArrayList<>();
        for (LocalDate date : plannedDates) {
            if (place.closedDays().contains(date.getDayOfWeek())) {
                findings.add(new Finding("CLOSED_DAY", Level.PROBLEM,
                        date + " 은(는) 정기 휴무 요일입니다.", place.source()));
            }
            WeatherDay w = weather.get(date);
            if (w != null && w.rainy() && !place.indoor()) {
                findings.add(new Finding("WEATHER", Level.CAUTION, date + " 비 올 확률 "
                        + w.precipitationProbability() + "%, 실외 장소입니다.", "Open-Meteo 예보"));
            } else if (w == null && !plannedDates.isEmpty()) {
                findings.add(new Finding("WEATHER", Level.UNKNOWN, date + " 날씨 예보가 아직 없습니다(16일 이후).",
                        "Open-Meteo 예보"));
            }
        }
        if (!place.hasOpeningHours()) {
            findings.add(new Finding("HOURS", Level.UNKNOWN, "운영 시간 정보가 없습니다.", place.source()));
        }
        if (places instanceof TourApiPlaceProvider tour) {
            Optional<PlaceDetail> detail = safe(() -> tour.detail(place));
            detail.ifPresent(d -> {
                if (!d.restDaysText().isBlank()) {
                    findings.add(new Finding("TOUR_API", Level.CAUTION, "쉬는 날: " + d.restDaysText(), d.source()));
                }
                if (!d.hoursText().isBlank()) {
                    findings.add(new Finding("TOUR_API", Level.OK, "이용 시간: " + d.hoursText(), d.source()));
                }
            });
        }
        if (web.enabled()) {
            safe(() -> web.check(place)).ifPresentOrElse(v -> findings.add(fromWeb(v)),
                    () -> findings.add(new Finding("WEB", Level.UNKNOWN, "웹 검색으로 확인하지 못했습니다.", "")));
        } else {
            findings.add(new Finding("WEB", Level.UNKNOWN,
                    "폐업 여부는 웹 검색 확인을 켜야 볼 수 있습니다.", ""));
        }
        return FactCheckResult.of(place.id(), place.name(), findings);
    }

    static Finding fromWeb(WebVerdict v) {
        String src = v.sources == null || v.sources.isEmpty() ? "" : v.sources.get(0);
        String holiday = v.regularHoliday == null || v.regularHoliday.isBlank() ? "" : " 정기 휴무: " + v.regularHoliday;
        return switch (v.status == null ? WebVerdict.Status.UNKNOWN : v.status) {
            case CLOSED -> new Finding("WEB", Level.PROBLEM, "폐업으로 보입니다. " + v.evidence + holiday, src);
            case MOVED -> new Finding("WEB", Level.CAUTION, "이전한 것으로 보입니다. " + v.evidence + holiday, src);
            case OPEN -> new Finding("WEB", holiday.isEmpty() ? Level.OK : Level.CAUTION,
                    "영업 중으로 보입니다. " + v.evidence + holiday, src);
            case UNKNOWN -> new Finding("WEB", Level.UNKNOWN, "영업 여부를 확실히 알 수 없습니다. " + v.evidence, src);
        };
    }

    private static <T> Optional<T> safe(java.util.function.Supplier<Optional<T>> s) {
        try {
            return s.get();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
