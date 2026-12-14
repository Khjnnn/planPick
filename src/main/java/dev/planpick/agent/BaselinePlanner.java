package dev.planpick.agent;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.WeatherDay;
import dev.planpick.place.PlaceQuery;
import dev.planpick.route.Distance;
import dev.planpick.route.RouteOptimizer;
import dev.planpick.route.TravelEstimator;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Claude 없이 규칙만으로 일정을 짜는 기본 플래너.
 * 키가 없을 때 데모가 돌게 하고, 평가에서 에이전트와 비교하는 기준선(baseline) 역할을 한다.
 */
@Component
public class BaselinePlanner {

    private static final LocalTime LUNCH_AT = LocalTime.of(11, 30);
    private static final LocalTime DINNER_AT = LocalTime.of(18, 0);
    private static final int MEAL_MINUTES = 70;

    private final RouteOptimizer optimizer;
    private final TravelEstimator estimator;
    private final ItineraryValidator validator;

    public BaselinePlanner(RouteOptimizer optimizer, TravelEstimator estimator, ItineraryValidator validator) {
        this.optimizer = optimizer;
        this.estimator = estimator;
        this.validator = validator;
    }

    public AgentRunResult plan(PlanningContext ctx) {
        List<LocalDate> dates = ctx.dates().stream().filter(ctx::usable).toList();
        Set<String> used = new HashSet<>();
        Map<LocalDate, List<Place>> mustByDay = assignSelected(ctx, dates);
        List<Place> sights = pool(ctx, false);
        List<Place> foods = pool(ctx, true);

        List<ItineraryDraft.DayPlan> days = new ArrayList<>();
        for (LocalDate date : dates) {
            WeatherDay weather = ctx.weather().get(date);
            boolean rainy = weather != null && weather.rainy();
            List<Place> must = mustByDay.getOrDefault(date, List.of());
            must.forEach(p -> used.add(p.id()));
            List<Place> mustFood = new ArrayList<>(must.stream().filter(p -> p.category() == PlaceCategory.FOOD).toList());
            List<Place> daySights = new ArrayList<>(must.stream().filter(p -> p.category() != PlaceCategory.FOOD).toList());

            GeoPoint anchor = daySights.isEmpty()
                    ? (ctx.constraints().hasLodging() ? ctx.constraints().lodging() : center(ctx, sights))
                    : centroid(daySights);
            int target = Math.max(1, ctx.trip().pace().maxStopsPerDay() - 2);
            sights.stream()
                    .filter(p -> !used.contains(p.id()) && !p.closedDays().contains(date.getDayOfWeek()))
                    .filter(p -> !rainy || p.indoor())
                    .sorted(Comparator.comparingDouble(p -> Distance.km(anchor, p.point())))
                    .limit(Math.max(0, target - daySights.size()))
                    .forEach(p -> {
                        daySights.add(p);
                        used.add(p.id());
                    });

            List<ItineraryDraft.Stop> stops = schedule(ctx, date, daySights, mustFood, foods, used);
            String theme = daySights.isEmpty() ? "자유 일정" : daySights.get(0).name() + " 주변";
            days.add(new ItineraryDraft.DayPlan(date.toString(), theme, stops));
        }
        ItineraryDraft draft = new ItineraryDraft("규칙 기반 기본 플래너가 만든 일정입니다.", days);
        ValidationReport report = validator.validate(draft, ctx);
        return new AgentRunResult(report.ok() ? AgentRunResult.Status.SUCCEEDED : AgentRunResult.Status.NEEDS_REVIEW,
                "baseline", draft, report, 0, 0, 0, report.ok(), UsageTally.Snapshot.empty(), List.of(),
                report.ok() ? "기본 플래너 일정이 검증을 통과했습니다." : "기본 플래너 일정에 고칠 점이 남았습니다.");
    }

    private List<ItineraryDraft.Stop> schedule(PlanningContext ctx, LocalDate date, List<Place> sights,
                                               List<Place> mustFood, List<Place> foods, Set<String> used) {
        boolean hasLodging = ctx.constraints().hasLodging();
        Map<String, GeoPoint> points = new LinkedHashMap<>();
        if (hasLodging) {
            points.put(TravelConstraints.LODGING_ID, ctx.constraints().lodging());
        }
        sights.forEach(p -> points.put(p.id(), p.point()));
        List<String> order = optimizer.order(points, hasLodging ? TravelConstraints.LODGING_ID : null, null);
        order.remove(TravelConstraints.LODGING_ID);

        Map<String, Place> byId = new LinkedHashMap<>();
        sights.forEach(p -> byId.put(p.id(), p));
        LocalTime t = ctx.windowStart(date);
        LocalTime end = ctx.windowEnd(date);
        GeoPoint prev = hasLodging ? ctx.constraints().lodging() : null;
        boolean lunch = !t.isBefore(LocalTime.of(14, 0));
        boolean dinner = end.isBefore(LocalTime.of(19, 0));
        List<ItineraryDraft.Stop> stops = new ArrayList<>();

        for (String id : order) {
            Place sight = byId.get(id);
            if (!lunch && !t.isBefore(LUNCH_AT)) {
                Slot s = meal(ctx, date, prev, t, end, mustFood, foods, used);
                if (s != null) {
                    stops.add(s.stop);
                    t = s.end;
                    prev = s.point;
                }
                lunch = true;
            }
            if (!dinner && !t.isBefore(DINNER_AT)) {
                Slot s = meal(ctx, date, prev, t, end, mustFood, foods, used);
                if (s != null) {
                    stops.add(s.stop);
                    t = s.end;
                    prev = s.point;
                }
                dinner = true;
            }
            Slot s = fit(ctx, date, sight, prev, t, end, sight.stayMinutes(), "");
            if (s != null) {
                stops.add(s.stop);
                t = s.end;
                prev = s.point;
            }
        }
        if (!lunch) {
            Slot s = meal(ctx, date, prev, later(t, LUNCH_AT), end, mustFood, foods, used);
            if (s != null) {
                stops.add(s.stop);
                t = s.end;
                prev = s.point;
            }
        }
        if (!dinner) {
            Slot s = meal(ctx, date, prev, later(t, DINNER_AT), end, mustFood, foods, used);
            if (s != null) {
                stops.add(s.stop);
            }
        }
        return stops;
    }

    private Slot meal(PlanningContext ctx, LocalDate date, GeoPoint prev, LocalTime t, LocalTime end,
                      List<Place> mustFood, List<Place> foods, Set<String> used) {
        List<Place> options = new ArrayList<>(mustFood);
        GeoPoint from = prev;
        WeatherDay w = ctx.weather().get(date);
        boolean rainy = w != null && w.rainy();
        // 사용자가 고른 곳은 비가 와도 넣고, 자동으로 채우는 식당은 비 오는 날 실내만 고른다.
        foods.stream().filter(p -> !used.contains(p.id()))
                .filter(p -> !rainy || p.indoor())
                .sorted(Comparator.comparingDouble(p -> from == null ? 0 : Distance.km(from, p.point())))
                .forEach(options::add);
        for (Place p : options) {
            if (p.closedDays().contains(date.getDayOfWeek())) {
                continue;
            }
            Slot s = fit(ctx, date, p, prev, t, end, MEAL_MINUTES, "식사");
            if (s != null) {
                used.add(p.id());
                mustFood.remove(p);
                return s;
            }
        }
        return null;
    }

    private Slot fit(PlanningContext ctx, LocalDate date, Place p, GeoPoint prev, LocalTime t, LocalTime end,
                     int minutes, String note) {
        int travel = prev == null ? 0 : estimator.estimate("prev", prev, p.id(), p.point(),
                ItineraryValidator.scenario(ctx, ctx.weather().get(date))).recommended().minutes();
        LocalTime start = round5(t.plusMinutes(travel));
        if (p.hasOpeningHours() && p.opens().isBefore(p.closes()) && start.isBefore(p.opens())) {
            start = p.opens();
        }
        LocalTime finish = start.plusMinutes(minutes);
        if (finish.isBefore(start) || finish.isAfter(end)) {
            return null;
        }
        if (p.hasOpeningHours() && p.opens().isBefore(p.closes()) && finish.isAfter(p.closes())) {
            return null;
        }
        String why = travel > 0 ? "이동 약 " + travel + "분" : "";
        String text = (note + " " + why).trim();
        return new Slot(new ItineraryDraft.Stop(p.id(), start.toString(), minutes, text), finish, p.point());
    }

    /** 고른 후보를 날짜에 나눈다. 경도 순으로 묶어 같은 동네가 한 날에 모이게 하고, 휴무일은 피한다. */
    Map<LocalDate, List<Place>> assignSelected(PlanningContext ctx, List<LocalDate> dates) {
        Map<LocalDate, List<Place>> out = new LinkedHashMap<>();
        if (dates.isEmpty()) {
            return out;
        }
        List<Place> selected = ctx.mustInclude().stream().map(ctx::place).flatMap(Optional::stream)
                .sorted(Comparator.comparingDouble(Place::lon)).toList();
        int perDay = (int) Math.ceil(selected.size() / (double) dates.size());
        for (int i = 0; i < selected.size(); i++) {
            Place p = selected.get(i);
            int preferred = Math.min(dates.size() - 1, perDay == 0 ? 0 : i / perDay);
            LocalDate chosen = dates.get(preferred);
            for (int k = 0; k < dates.size() && p.closedDays().contains(chosen.getDayOfWeek()); k++) {
                chosen = dates.get((preferred + k + 1) % dates.size());
            }
            out.computeIfAbsent(chosen, d -> new ArrayList<>()).add(p);
        }
        return out;
    }

    private List<Place> pool(PlanningContext ctx, boolean food) {
        List<Place> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        String city = ctx.trip().city();
        List<PlaceCategory> cats = food ? List.of(PlaceCategory.FOOD)
                : List.of(PlaceCategory.ATTRACTION, PlaceCategory.CULTURE, PlaceCategory.NATURE,
                PlaceCategory.SHOPPING, PlaceCategory.CAFE, PlaceCategory.NIGHTVIEW);
        if (!food) {
            for (String interest : ctx.trip().interests()) {
                ctx.places().search(new PlaceQuery(city, null, interest, false, 20)).stream()
                        .filter(p -> p.category() != PlaceCategory.FOOD && ids.add(p.id())).forEach(out::add);
            }
        }
        for (PlaceCategory c : cats) {
            ctx.places().search(new PlaceQuery(city, c, "", false, 20)).stream()
                    .filter(p -> ids.add(p.id())).forEach(out::add);
        }
        return out;
    }

    private GeoPoint center(PlanningContext ctx, List<Place> fallback) {
        return ctx.places().cityCenter(ctx.trip().city())
                .orElseGet(() -> fallback.isEmpty() ? new GeoPoint(37.5665, 126.9780) : fallback.get(0).point());
    }

    private static GeoPoint centroid(List<Place> ps) {
        return new GeoPoint(ps.stream().mapToDouble(Place::lat).average().orElse(0),
                ps.stream().mapToDouble(Place::lon).average().orElse(0));
    }

    private static LocalTime later(LocalTime a, LocalTime b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalTime round5(LocalTime t) {
        int m = t.getMinute() % 5;
        return m == 0 ? t.withSecond(0).withNano(0) : t.plusMinutes(5 - m).withSecond(0).withNano(0);
    }

    private record Slot(ItineraryDraft.Stop stop, LocalTime end, GeoPoint point) {
    }
}
