package dev.planpick.agent;

import dev.planpick.agent.ValidationReport.Issue;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.WeatherDay;
import dev.planpick.route.LegEstimate;
import dev.planpick.route.TravelEstimator;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Claude 가 낸 일정을 규칙으로 검사한다. 모델 출력은 그대로 믿지 않고, 지킬 수 없는 일정은 오류로 되돌린다.
 * 같은 검사를 오프라인 기본 플래너와 평가 러너도 쓴다.
 */
@Component
public class ItineraryValidator {

    /** 이동 시간 추정 오차를 감안한 허용치(분). */
    static final int TRAVEL_TOLERANCE_MIN = 5;
    static final LocalTime LUNCH_FROM = LocalTime.of(11, 0);
    static final LocalTime LUNCH_TO = LocalTime.of(14, 0);
    static final LocalTime DINNER_FROM = LocalTime.of(17, 30);
    static final LocalTime DINNER_TO = LocalTime.of(20, 30);

    private final TravelEstimator estimator;

    public ItineraryValidator(TravelEstimator estimator) {
        this.estimator = estimator;
    }

    public ValidationReport validate(ItineraryDraft draft, PlanningContext ctx) {
        List<Issue> errors = new ArrayList<>();
        List<Issue> warnings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<LocalDate> datesSeen = new HashSet<>();
        long usableDays = ctx.dates().stream().filter(ctx::usable).count();
        if (draft.days().size() != usableDays) {
            errors.add(new Issue(null, null, "DAY_COUNT",
                    "일정을 짤 수 있는 날은 " + usableDays + "일인데 " + draft.days().size() + "일치가 왔습니다."));
        }

        for (ItineraryDraft.DayPlan day : draft.days()) {
            LocalDate date;
            try {
                date = LocalDate.parse(day.date());
            } catch (DateTimeParseException | NullPointerException e) {
                errors.add(new Issue(day.date(), null, "BAD_DATE", "날짜는 yyyy-MM-dd 형식이어야 합니다."));
                continue;
            }
            if (!ctx.dates().contains(date) || !ctx.usable(date)) {
                errors.add(new Issue(day.date(), null, "DATE_OUT_OF_RANGE", "여행 기간에 일정을 짤 수 없는 날짜입니다."));
                continue;
            }
            if (!datesSeen.add(date)) {
                errors.add(new Issue(day.date(), null, "DUPLICATE_DATE", "같은 날짜가 두 번 나왔습니다."));
                continue;
            }
            checkDay(day, date, ctx, seen, errors, warnings);
        }

        for (String id : ctx.mustInclude()) {
            if (!seen.contains(id)) {
                errors.add(new Issue(null, id, "MISSING_SELECTED",
                        "사용자가 고른 후보 " + name(ctx, id) + " 이(가) 일정에 없습니다."));
            }
        }
        return new ValidationReport(errors, warnings);
    }

    private void checkDay(ItineraryDraft.DayPlan day, LocalDate date, PlanningContext ctx, Set<String> seen,
                          List<Issue> errors, List<Issue> warnings) {
        String d = day.date();
        LocalTime windowStart = ctx.windowStart(date);
        LocalTime windowEnd = ctx.windowEnd(date);
        WeatherDay weather = ctx.weather().get(date);
        boolean lunch = false;
        boolean dinner = false;
        String prevId = ctx.constraints().hasLodging() ? TravelConstraints.LODGING_ID : null;
        LocalTime prevEnd = windowStart;

        if (day.stops().size() > ctx.trip().pace().maxStopsPerDay()) {
            warnings.add(new Issue(d, null, "TOO_MANY_STOPS", "하루 " + day.stops().size()
                    + "곳은 선택한 여행 속도(최대 " + ctx.trip().pace().maxStopsPerDay() + "곳)보다 많습니다."));
        }

        for (ItineraryDraft.Stop stop : day.stops()) {
            Optional<Place> found = ctx.place(stop.placeId());
            if (found.isEmpty()) {
                errors.add(new Issue(d, stop.placeId(), "UNKNOWN_PLACE",
                        "없는 장소 id 입니다. search_places 결과의 id 만 쓰세요."));
                continue;
            }
            Place place = found.get();
            LocalTime start;
            try {
                start = LocalTime.parse(stop.startTime());
            } catch (DateTimeParseException | NullPointerException e) {
                errors.add(new Issue(d, place.id(), "BAD_TIME", "시작 시각은 HH:mm 형식이어야 합니다."));
                continue;
            }
            if (stop.durationMinutes() < 15) {
                errors.add(new Issue(d, place.id(), "BAD_DURATION", "머무는 시간은 15분 이상이어야 합니다."));
                continue;
            }
            LocalTime end = start.plusMinutes(stop.durationMinutes());
            if (end.isBefore(start)) {
                errors.add(new Issue(d, place.id(), "PAST_MIDNIGHT", "자정을 넘기는 일정은 지원하지 않습니다."));
                continue;
            }
            if (!seen.add(place.id())) {
                errors.add(new Issue(d, place.id(), "DUPLICATE_PLACE", place.name() + " 이(가) 두 번 들어갔습니다."));
            }
            if (start.isBefore(windowStart) || end.isAfter(windowEnd)) {
                errors.add(new Issue(d, place.id(), "OUTSIDE_DAY_WINDOW", place.name() + " 일정이 그날 가능한 시간("
                        + windowStart + "~" + windowEnd + ") 밖입니다."));
            }
            if (place.closedDays().contains(date.getDayOfWeek())) {
                errors.add(new Issue(d, place.id(), "CLOSED_DAY", place.name() + " 은(는) "
                        + korean(date.getDayOfWeek()) + "요일 휴무입니다."));
            }
            if (place.hasOpeningHours() && place.opens().isBefore(place.closes())
                    && (start.isBefore(place.opens()) || end.isAfter(place.closes()))) {
                errors.add(new Issue(d, place.id(), "OUTSIDE_OPENING_HOURS", place.name() + " 운영 시간은 "
                        + place.opens() + "~" + place.closes() + " 입니다."));
            }
            if (prevId != null) {
                Optional<GeoPoint> from = ctx.point(prevId);
                if (from.isPresent()) {
                    LegEstimate leg = estimator.estimate(prevId, from.get(), place.id(), place.point(), scenario(ctx, weather));
                    int needed = leg.recommended().minutes();
                    long gap = java.time.Duration.between(prevEnd, start).toMinutes();
                    if (gap < 0) {
                        errors.add(new Issue(d, place.id(), "OVERLAP", place.name() + " 이(가) 앞 일정과 겹칩니다."));
                    } else if (gap + TRAVEL_TOLERANCE_MIN < needed) {
                        errors.add(new Issue(d, place.id(), "NOT_ENOUGH_TRAVEL_TIME", "앞 장소에서 " + place.name()
                                + " 까지 " + leg.recommended().mode().label() + " 약 " + needed + "분이 걸리는데 "
                                + gap + "분만 비어 있습니다."));
                    }
                }
            } else if (start.isBefore(prevEnd)) {
                errors.add(new Issue(d, place.id(), "OVERLAP", place.name() + " 이(가) 앞 일정과 겹칩니다."));
            }
            if (weather != null && weather.rainy() && !place.indoor()) {
                warnings.add(new Issue(d, place.id(), "RAIN_OUTDOOR", "이날 비 올 확률이 "
                        + weather.precipitationProbability() + "%인데 " + place.name() + " 은(는) 실외입니다."));
            }
            if (place.category() == PlaceCategory.FOOD) {
                lunch |= overlaps(start, end, LUNCH_FROM, LUNCH_TO);
                dinner |= overlaps(start, end, DINNER_FROM, DINNER_TO);
            }
            prevId = place.id();
            prevEnd = end;
        }

        if (!lunch && covers(windowStart, windowEnd, LUNCH_FROM, LUNCH_TO)) {
            warnings.add(new Issue(d, null, "NO_LUNCH", "점심(11~14시) 식당이 없습니다."));
        }
        if (!dinner && covers(windowStart, windowEnd, DINNER_FROM, DINNER_TO)) {
            warnings.add(new Issue(d, null, "NO_DINNER", "저녁(17:30~20:30) 식당이 없습니다."));
        }
    }

    /** 비 오는 날에는 걷는 구간을 줄이는 시나리오로 이동 시간을 잰다. */
    static dev.planpick.route.MoveScenario scenario(PlanningContext ctx, WeatherDay weather) {
        return weather != null && weather.rainy() ? dev.planpick.route.MoveScenario.RAINY : ctx.scenario();
    }

    private static boolean overlaps(LocalTime s, LocalTime e, LocalTime from, LocalTime to) {
        return s.isBefore(to) && e.isAfter(from);
    }

    private static boolean covers(LocalTime s, LocalTime e, LocalTime from, LocalTime to) {
        return !s.isAfter(from) && !e.isBefore(to);
    }

    private static String name(PlanningContext ctx, String id) {
        return ctx.place(id).map(Place::name).orElse(id);
    }

    static String korean(java.time.DayOfWeek d) {
        return switch (d) {
            case MONDAY -> "월";
            case TUESDAY -> "화";
            case WEDNESDAY -> "수";
            case THURSDAY -> "목";
            case FRIDAY -> "금";
            case SATURDAY -> "토";
            case SUNDAY -> "일";
        };
    }
}
