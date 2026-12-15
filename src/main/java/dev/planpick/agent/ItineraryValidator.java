package dev.planpick.agent;

import dev.planpick.agent.ValidationReport.Issue;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.OpeningHours;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.WeatherDay;
import dev.planpick.route.LegEstimate;
import dev.planpick.route.TravelEstimator;
import org.springframework.stereotype.Component;

import java.time.Duration;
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

    /**
     * 식사로 인정하는 허용 범위. 자동 일정은 이 안에서 선호 시각(점심 11:30, 저녁 18:00)을 먼저 고르고,
     * 안 되면 허용 범위의 이른 시각(11:00, 17:30)으로 넣는다.
     */
    static final LocalTime LUNCH_FROM = LocalTime.of(11, 0);
    static final LocalTime LUNCH_TO = LocalTime.of(14, 0);
    static final LocalTime DINNER_FROM = LocalTime.of(17, 30);
    static final LocalTime DINNER_TO = LocalTime.of(20, 30);
    /** 야경으로 보는 시작 시각. 이보다 이르면 낮 방문으로 알린다. */
    static final LocalTime EVENING_FROM = LocalTime.of(17, 30);

    private final TravelEstimator estimator;

    public ItineraryValidator(TravelEstimator estimator) {
        this.estimator = estimator;
    }

    public ValidationReport validate(ItineraryDraft draft, PlanningContext ctx) {
        return validate(draft, ctx, false);
    }

    /** 직접 편집한 일정에서만 사용자가 장소 등록 때 정한 체류 시간을 바꿀 수 있다. */
    public ValidationReport validate(ItineraryDraft draft, PlanningContext ctx, boolean manual) {
        List<Issue> errors = new ArrayList<>();
        List<Issue> warnings = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<LocalDate> datesSeen = new HashSet<>();
        List<LocalDate> usableDays = ctx.dates().stream().filter(ctx::usable).toList();
        if (draft.days().size() != usableDays.size()) {
            errors.add(new Issue(null, null, "DAY_COUNT",
                    "일정을 짤 수 있는 날은 " + usableDays.size() + "일인데 " + draft.days().size() + "일치가 왔습니다."));
        }
        if (draft.days().stream().allMatch(day -> day.stops().isEmpty())) {
            errors.add(new Issue(null, null, "EMPTY_ITINERARY",
                    "방문 가능한 장소가 없어요. 교통편 시간과 출발·귀가 위치(숙소나 역), 여행 시간을 확인해 주세요."));
        }

        LocalDate previousDate = null;
        for (ItineraryDraft.DayPlan day : draft.days()) {
            LocalDate date;
            try {
                date = LocalDate.parse(day.date());
            } catch (DateTimeParseException | NullPointerException e) {
                errors.add(new Issue(day.date(), null, "BAD_DATE", "날짜는 yyyy-MM-dd 형식이어야 합니다."));
                continue;
            }
            if (!usableDays.contains(date)) {
                errors.add(new Issue(day.date(), null, "DATE_OUT_OF_RANGE", "여행 기간에 일정을 짤 수 없는 날짜입니다."));
                continue;
            }
            if (!datesSeen.add(date)) {
                errors.add(new Issue(day.date(), null, "DUPLICATE_DATE", "같은 날짜가 두 번 나왔습니다."));
                continue;
            }
            if (previousDate != null && date.isBefore(previousDate)) {
                errors.add(new Issue(day.date(), null, "DATE_ORDER", "여행 날짜를 시간 순서대로 정렬해 주세요."));
            }
            previousDate = date;
            checkDay(day, date, ctx, manual, seen, errors, warnings);
        }

        for (String id : ctx.mustInclude()) {
            if (!seen.contains(id)) {
                ctx.place(id).filter(p -> !usableDays.isEmpty()
                                && usableDays.stream().allMatch(d -> p.closedDays().contains(d.getDayOfWeek())))
                        .ifPresent(p -> errors.add(new Issue(null, id, "CLOSED_DAY",
                                p.name() + "은 여행 가능한 날에 모두 휴무예요. 선택을 해제하거나 날짜를 바꿔 주세요.")));
                errors.add(new Issue(null, id, "MISSING_SELECTED",
                        "선택한 장소를 일정에 넣지 못했어요. " + name(ctx, id) + "의 방문 가능 시간을 확인해 주세요."));
            }
        }
        return new ValidationReport(errors, warnings);
    }

    private void checkDay(ItineraryDraft.DayPlan day, LocalDate date, PlanningContext ctx, boolean manual, Set<String> seen,
                          List<Issue> errors, List<Issue> warnings) {
        String d = day.date();
        LocalTime windowStart = ctx.windowStart(date);
        LocalTime windowEnd = ctx.windowEnd(date);
        WeatherDay weather = ctx.weather().get(date);
        if (day.stops().isEmpty()) {
            warnings.add(new Issue(d, null, "FREE_DAY", "방문지 없이 이동하거나 쉬는 날이에요."));
            return;
        }
        boolean lunch = false;
        boolean dinner = false;
        String prevId = ctx.constraints().hasLodging() ? TravelConstraints.LODGING_ID : null;
        LocalTime prevEnd = windowStart;

        if (day.stops().size() > ctx.trip().pace().maxStopsPerDay()) {
            warnings.add(new Issue(d, null, "TOO_MANY_STOPS", "하루 " + day.stops().size()
                    + "곳은 선택한 여행 속도(최대 " + ctx.trip().pace().maxStopsPerDay() + "곳)보다 많습니다."));
        }

        for (ItineraryDraft.Stop stop : day.stops()) {
            Optional<Place> found = stop.placeId() == null ? Optional.empty() : ctx.place(stop.placeId());
            if (found.isEmpty()) {
                errors.add(new Issue(d, stop.placeId(), "UNKNOWN_PLACE",
                        "없는 장소 id 입니다. search_places 결과의 id 만 쓰세요."));
                continue;
            }
            Place place = found.get();
            if (!ctx.trip().city().trim().equals(place.city())) {
                errors.add(new Issue(d, place.id(), "WRONG_CITY", place.name() + "은 여행 도시 밖에 있어요."));
            }
            LocalTime start;
            try {
                start = LocalTime.parse(stop.startTime());
                if (stop.startTime().length() != 5) {
                    errors.add(new Issue(d, place.id(), "BAD_TIME", "시작 시각은 HH:mm 형식이어야 합니다."));
                    continue;
                }
            } catch (DateTimeParseException | NullPointerException e) {
                errors.add(new Issue(d, place.id(), "BAD_TIME", "시작 시각은 HH:mm 형식이어야 합니다."));
                continue;
            }
            if (!manual && "manual".equals(place.source()) && stop.durationMinutes() != place.stayMinutes()) {
                errors.add(new Issue(d, place.id(), "STAY_MISMATCH",
                        place.name() + "에 머무는 시간을 입력한 " + place.stayMinutes() + "분으로 맞춰 주세요."));
            }
            if (stop.durationMinutes() < 15) {
                errors.add(new Issue(d, place.id(), "BAD_DURATION", "머무는 시간은 15분 이상이어야 합니다."));
                continue;
            }
            if (stop.durationMinutes() >= 24 * 60 - start.toSecondOfDay() / 60) {
                errors.add(new Issue(d, place.id(), "PAST_MIDNIGHT", "자정을 넘기는 일정은 지원하지 않습니다."));
                continue;
            }
            LocalTime end = start.plusMinutes(stop.durationMinutes());
            if (!seen.add(place.id())) {
                errors.add(new Issue(d, place.id(), "DUPLICATE_PLACE", place.name() + " 이(가) 두 번 들어갔습니다."));
            }
            if (start.isBefore(windowStart) || end.isAfter(windowEnd)) {
                errors.add(new Issue(d, place.id(), "OUTSIDE_DAY_WINDOW", place.name() + " 일정이 그날 가능한 시간("
                        + windowStart + "~" + windowEnd + ") 밖입니다."));
            }
            // 게시물에서 읽은 시간은 바뀌었을 수 있어 경고로 알리고, 확인된 자료의 시간만 오류로 막는다.
            String basis = place.hoursSource() == null ? "" : "(" + place.hoursSource() + " 기준)";
            List<Issue> hoursIssues = place.hoursSource() == null ? errors : warnings;
            if (place.closedDays().contains(date.getDayOfWeek())) {
                hoursIssues.add(new Issue(d, place.id(), "CLOSED_DAY", place.name() + " 은(는) "
                        + korean(date.getDayOfWeek()) + "요일 휴무입니다" + basis + "."));
            }
            if (!openDuring(place, start, end)) {
                hoursIssues.add(new Issue(d, place.id(), "OUTSIDE_OPENING_HOURS", place.name() + " 운영 시간은 "
                        + place.opens() + "~" + place.closes() + " 입니다" + basis + "."));
            }
            if (OpeningHours.inBreak(place, start, end)) {
                hoursIssues.add(new Issue(d, place.id(), "BREAK_TIME", place.name() + " 은(는) " + place.breakStart()
                        + "~" + place.breakEnd() + " 브레이크타임이라 " + start + "~" + end + " 방문과 겹칩니다" + basis + "."));
            }
            if (OpeningHours.afterLastOrder(place, start)) {
                hoursIssues.add(new Issue(d, place.id(), "AFTER_LAST_ORDER", place.name() + " 라스트오더가 "
                        + place.lastOrder() + "인데 " + start + "에 도착합니다" + basis + "."));
            }
            if (prevId != null) {
                Optional<GeoPoint> from = ctx.point(prevId);
                if (from.isPresent()) {
                    LegEstimate leg = estimator.estimate(prevId, from.get(), place.id(), place.point(), scenario(ctx, weather));
                    int needed = leg.recommended().minutes();
                    long gap = Duration.between(prevEnd, start).toMinutes();
                    boolean fromBase = TravelConstraints.LODGING_ID.equals(prevId);
                    String origin = fromBase ? base(ctx) + "에서 " : "앞 장소에서 ";
                    if (start.isBefore(prevEnd)) {
                        // 첫 장소가 출발 가능 시각보다 이르면 OUTSIDE_DAY_WINDOW 로 이미 알린다.
                        if (!fromBase) {
                            errors.add(new Issue(d, place.id(), "OVERLAP", place.name() + " 이(가) 앞 일정과 겹칩니다."));
                        }
                    } else if (gap < needed) {
                        errors.add(new Issue(d, place.id(), "NOT_ENOUGH_TRAVEL_TIME", origin + place.name()
                                + " 까지 " + leg.recommended().mode().label() + " 약 " + needed + "분이 걸리는데 "
                                + gap + "분만 비어 있습니다."));
                    } else if (gap - needed >= LONG_WAIT_MINUTES) {
                        // 화면과 요약표는 출발점을 첫 장소 시작에서 이동 시간을 뺀 시각에 떠나는 것으로 보여 준다.
                        // 그래서 첫 장소 앞의 여유는 출발 전 시간으로, 장소 사이의 여유는 도착 뒤 기다리는 시간으로 쓴다.
                        String period = fromBase
                                ? prevEnd + "~" + start.minusMinutes(needed) + " 약 " + (gap - needed) + "분은 "
                                        + base(ctx) + "에서 출발 전 여유예요(" + start.minusMinutes(needed) + " 출발, "
                                        + leg.recommended().mode().label() + " 약 " + needed + "분). "
                                : prevEnd.plusMinutes(needed) + "~" + start + " 약 " + (gap - needed) + "분이 비어요("
                                        + prevEnd + "에 앞 장소를 나와 약 " + needed + "분 이동한 뒤). ";
                        warnings.add(new Issue(d, place.id(), "LONG_WAIT", period
                                + waitCause(place, start, fromBase, stop.note(),
                                fromBase ? prevEnd : prevEnd.plusMinutes(needed))
                                + " 아래 후보 중 원하는 곳을 직접 넣거나 순서를 바꿀 수 있어요. 고르지 않은 장소는 "
                                + "자동으로 넣지 않아요."));
                    }
                }
            } else if (start.isBefore(prevEnd)) {
                errors.add(new Issue(d, place.id(), "OVERLAP", place.name() + " 이(가) 앞 일정과 겹칩니다."));
            }
            if (weather != null && weather.rainy() && !place.indoor()) {
                warnings.add(new Issue(d, place.id(), "RAIN_OUTDOOR", "이날 비 올 확률이 "
                        + weather.precipitationProbability() + "%인데 " + place.name() + " 은(는) 실외입니다."));
            }
            if (place.category() == PlaceCategory.NIGHTVIEW && start.isBefore(EVENING_FROM)) {
                warnings.add(new Issue(d, place.id(), "NIGHTVIEW_DAYTIME", nightViewNote(ctx, place, start)));
            }
            if (place.category() == PlaceCategory.FOOD) {
                lunch |= overlaps(start, end, LUNCH_FROM, LUNCH_TO);
                dinner |= overlaps(start, end, DINNER_FROM, DINNER_TO);
            }
            prevId = place.id();
            prevEnd = end;
        }

        GeoPoint home = ctx.constraints().returnPoint(date);
        if (home != null && prevId != null && !TravelConstraints.LODGING_ID.equals(prevId)) {
            int minutes = estimator.estimate(prevId, ctx.point(prevId).orElseThrow(),
                    ctx.constraints().returnId(date), home, scenario(ctx, weather)).recommended().minutes();
            if (Duration.between(prevEnd, windowEnd).toMinutes() < minutes) {
                errors.add(new Issue(d, prevId, "NOT_ENOUGH_RETURN_TIME", "마지막 장소에서 "
                        + ctx.constraints().returnName(date) + "까지 약 " + minutes + "분이 걸려 " + windowEnd
                        + "까지 가기 어려워요."));
            } else if (Duration.between(prevEnd, windowEnd).toMinutes() - minutes >= FREE_TIME_MINUTES) {
                long free = Duration.between(prevEnd, windowEnd).toMinutes() - minutes;
                warnings.add(new Issue(d, null, "FREE_TIME", "마지막 장소를 " + prevEnd + "에 나와 "
                        + ctx.constraints().returnName(date) + "까지 약 " + minutes + "분 걸리고, " + windowEnd
                        + "까지 약 " + free + "분이 남아요. 아래 후보를 직접 넣거나 머무는 시간을 늘릴 수 있어요."));
            }
        }

        if (!lunch && covers(windowStart, windowEnd, LUNCH_FROM, LUNCH_TO)) {
            warnings.add(new Issue(d, null, "NO_LUNCH", "점심(11~14시) 식당이 없습니다."));
        }
        if (!dinner && covers(windowStart, windowEnd, DINNER_FROM, DINNER_TO)) {
            warnings.add(new Issue(d, null, "NO_DINNER", "저녁(17:30~20:30) 식당이 없습니다."));
        }
    }

    /** 이동을 빼고도 이만큼 비면 빈 시간으로 알린다. */
    static final int LONG_WAIT_MINUTES = 60;
    /** 마지막 장소 뒤 귀가까지 이만큼 남으면 알린다. */
    static final int FREE_TIME_MINUTES = 90;

    /**
     * 왜 기다리는지. 기다리는 동안 문을 여는 시각과 식사·야경 시간대가 함께 걸리면 둘 다 말한다.
     * 운영 시작, 브레이크타임, 식사·야경 시간대 순서로 확인하고 모르면 앞 일정 때문이라고 한다.
     */
    static String waitCause(Place place, LocalTime start, boolean fromBase, String slot, LocalTime idleFrom) {
        boolean hours = place.hasOpeningHours() && !place.opens().equals(place.closes());
        boolean opensDuringWait = hours && place.opens().isAfter(idleFrom) && !place.opens().isAfter(start);
        String meal = "점심".equals(slot) || "저녁".equals(slot) ? slot + " 식사 시간"
                : "저녁 전망".equals(slot) ? "저녁 야경 시간" : null;
        if (opensDuringWait && meal != null && start.isAfter(place.opens().plusMinutes(1))) {
            return place.name() + "이(가) " + place.opens() + "에 문을 열고, " + meal + "에 맞춰 " + start
                    + "에 들어가도록 잡아서 기다려요.";
        }
        if (hours && !start.isAfter(place.opens().plusMinutes(1))) {
            return place.name() + "이(가) " + place.opens() + "에 문을 열어서 기다려요.";
        }
        if (place.breakEnd() != null && start.equals(place.breakEnd())) {
            return place.name() + "의 브레이크타임이 " + place.breakEnd() + "에 끝나서 기다려요.";
        }
        if (meal != null) {
            return place.name() + "을(를) " + meal + "에 맞추느라 기다려요.";
        }
        if (place.category() == PlaceCategory.NIGHTVIEW && !start.isBefore(EVENING_FROM)) {
            return place.name() + "을(를) 저녁 야경 시간에 맞추느라 기다려요.";
        }
        return fromBase ? "첫 장소를 이 시각으로 정해서 기다려요." : "앞 장소에서 예정보다 일찍 나오게 돼요.";
    }

    /** 야경 장소를 낮에 넣은 경우. 다른 날 저녁이 가능한지, 아니면 어떤 선택이 있는지 알려 준다. */
    private String nightViewNote(PlanningContext ctx, Place place, LocalTime start) {
        String head = place.name() + "은(는) 야경 장소인데 " + start + " 낮 방문으로 잡혀 있어요. ";
        List<String> evenings = new ArrayList<>();
        for (LocalDate date : ctx.dates()) {
            if (!ctx.usable(date) || place.closedDays().contains(date.getDayOfWeek())) {
                continue;
            }
            GeoPoint base = ctx.constraints().lodging();
            int travel = base == null ? 0 : estimator.estimate(TravelConstraints.LODGING_ID, base, place.id(),
                    place.point(), scenario(ctx, ctx.weather().get(date))).recommended().minutes();
            int from = Math.max(EVENING_FROM.toSecondOfDay() / 60, (ctx.windowStart(date).toSecondOfDay() + 59) / 60 + travel);
            int back = 0;
            GeoPoint home = ctx.constraints().returnPoint(date);
            if (home != null) {
                back = estimator.estimate(place.id(), place.point(), ctx.constraints().returnId(date), home,
                        scenario(ctx, ctx.weather().get(date))).recommended().minutes();
            }
            if (BaselinePlanner.earliestStart(date, place, from, ctx.windowEnd(date).toSecondOfDay() / 60 - back) >= 0) {
                evenings.add(date.getMonthValue() + "월 " + date.getDayOfMonth() + "일");
            }
        }
        if (!evenings.isEmpty()) {
            return head + String.join(", ", evenings) + " 저녁에는 넣을 수 있어요. 일정 편집에서 그날 저녁으로 옮겨 보세요.";
        }
        return head + "여행 가능 시간 안에는 저녁(" + EVENING_FROM + " 이후)에 " + place.stayMinutes()
                + "분 머물고 돌아갈 시간이 없어 야경은 볼 수 없어요. 낮 방문으로 두거나, 선택을 해제하거나, "
                + "귀가 교통편을 늦춰 다시 짜 보세요.";
    }

    private static String base(PlanningContext ctx) {
        String name = ctx.constraints().lodgingName();
        return name == null || name.isBlank() ? "숙소" : name;
    }

    /** 비 오는 날에는 걷는 구간을 줄이는 시나리오로 이동 시간을 잰다. */
    static dev.planpick.route.MoveScenario scenario(PlanningContext ctx, WeatherDay weather) {
        return weather != null && weather.rainy() ? dev.planpick.route.MoveScenario.RAINY : ctx.scenario();
    }

    /** 심야 영업이면 자정 이후나 저녁 영업 구간 하나에 체류 전체가 들어가야 한다. */
    static boolean openDuring(Place p, LocalTime start, LocalTime end) {
        if (!p.hasOpeningHours() || p.opens().equals(p.closes())) {
            return true;
        }
        if (p.opens().isAfter(p.closes())) {
            return !start.isBefore(p.opens()) || !end.isAfter(p.closes());
        }
        return !start.isBefore(p.opens()) && !end.isAfter(p.closes());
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
