package dev.planpick.agent;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.OpeningHours;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import dev.planpick.domain.WeatherDay;
import dev.planpick.place.PlaceQuery;
import dev.planpick.place.PlaceSourceException;
import dev.planpick.route.Distance;
import dev.planpick.route.RouteOptimizer;
import dev.planpick.route.TravelEstimator;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 교통편 시각과 숙소 왕복을 지키는 범위에서 고른 장소를 먼저 배치하고 식사와 주변 명소를 추가한다. */
@Component
public class BaselinePlanner {

    private static final int MAX_DETOUR_MINUTES = 60;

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
        Map<LocalDate, Schedule> routes = assignSelected(ctx, dates);
        List<ItineraryDraft.DayPlan> days = new ArrayList<>();
        if (!dates.isEmpty()) {
            Set<String> reserved = new HashSet<>(ctx.mustInclude());
            Pool pool;
            try {
                pool = pool(ctx);
            } catch (PlaceSourceException e) {
                if (ctx.mustInclude().isEmpty()) {
                    throw e;
                }
                // 자동 추천이 중단돼도 이미 위치를 확인한 필수 방문지로 계산할 수 있다.
                pool = new Pool(List.of(), Set.of());
            }
            for (Schedule route : routes.values()) {
                Schedule day = fill(ctx, route, pool, reserved, dates.size() - days.size());
                String theme = day.visits().isEmpty() ? "이동 · 자유 일정" : day.visits().getFirst().place().name() + " 주변";
                days.add(new ItineraryDraft.DayPlan(day.date().toString(), theme, day.stops()));
            }
        }
        ItineraryDraft draft = new ItineraryDraft("선택한 장소와 여행 가능 시간을 기준으로 구성했어요.", days);
        ValidationReport report = validator.validate(draft, ctx);
        return new AgentRunResult(report.ok() ? AgentRunResult.Status.SUCCEEDED : AgentRunResult.Status.NEEDS_REVIEW,
                "baseline", draft, report, 0, 0, 0, report.ok(), UsageTally.Snapshot.empty(), List.of(),
                report.ok() ? "일정이 검증을 통과했습니다." : "일정에서 확인이 필요한 부분이 있어요.");
    }

    /** 배치 가능한 날짜가 적은 장소부터 넣는다. 숙소 동선 순서가 같아도 휴무와 영업 마감이 우선이다. */
    private Map<LocalDate, Schedule> assignSelected(PlanningContext ctx, List<LocalDate> dates) {
        Map<LocalDate, Schedule> routes = new LinkedHashMap<>();
        dates.forEach(d -> routes.put(d, new Schedule(d, List.of(), List.of(), 0)));
        if (dates.isEmpty() || ctx.mustInclude().isEmpty()) {
            return routes;
        }
        Map<String, GeoPoint> points = new LinkedHashMap<>();
        String base = ctx.constraints().hasLodging() ? TravelConstraints.LODGING_ID : null;
        if (base != null) {
            points.put(base, ctx.constraints().lodging());
        }
        Map<String, List<LocalDate>> available = new LinkedHashMap<>();
        for (String id : ctx.mustInclude()) {
            ctx.place(id).ifPresent(p -> {
                List<LocalDate> fits = dates.stream()
                        .filter(d -> schedule(ctx, d, List.of(new Visit(p, Slot.ANY))) != null).toList();
                if (!fits.isEmpty()) {
                    available.put(id, fits);
                    points.put(id, p.point());
                }
            });
        }
        List<String> order = optimizer.order(points, base, base);
        order.removeIf(id -> !available.containsKey(id));
        order.sort(Comparator.comparingInt(id -> available.get(id).size()));
        for (String id : order) {
            Place p = ctx.place(id).orElseThrow();
            Schedule best = null;
            int bestCost = Integer.MAX_VALUE;
            for (LocalDate date : available.get(id)) {
                final Schedule current = routes.get(date);
                Schedule attempt = insert(ctx, current, new Visit(p, Slot.ANY));
                if (attempt == null) {
                    continue;
                }
                // 비가 오거나 일정이 이미 많은 날은 피하되, 필수 방문지를 빼지는 않는다.
                int cost = attempt.travelMinutes() - current.travelMinutes() + 20 * current.visits().size();
                if (!p.indoor() && rainy(ctx, date)) {
                    cost += 60;
                }
                // 야경은 저녁, 고른 식당은 식사 때 갈 수 있는 날을 먼저 고른다. 출발일 낮에 야경을 넣지 않도록 한다.
                List<Slot> wanted = preferredSlots(p);
                if (!wanted.isEmpty() && wanted.stream().noneMatch(slot -> insert(ctx, current, new Visit(p, slot)) != null)) {
                    cost += SLOT_MISS_PENALTY;
                }
                if (cost < bestCost) {
                    best = attempt;
                    bestCost = cost;
                }
            }
            if (best != null) {
                routes.put(best.date(), best);
            }
        }
        return routes;
    }

    private Schedule fill(PlanningContext ctx, Schedule route, Pool pool, Set<String> reserved, int daysLeft) {
        LocalDate date = route.date();
        int limit = ctx.trip().pace().maxStopsPerDay();
        // 작은 예시 데이터에서도 앞 며칠이 전체 식당과 명소를 소진하지 않도록 남은 날짜에 나눈다.
        List<Place> remaining = pool.places().stream().filter(p -> !reserved.contains(p.id())).toList();
        int foodCount = (int) remaining.stream().filter(p -> p.category() == PlaceCategory.FOOD).count();
        int meals = Math.ceilDiv(foodCount, daysLeft);
        int sights = Math.ceilDiv(remaining.size() - foodCount, daysLeft);
        GeoPoint base = ctx.constraints().hasLodging() ? ctx.constraints().lodging()
                : ctx.places().cityCenter(ctx.trip().city()).orElse(null);
        List<Place> open = remaining.stream()
                .filter(p -> !rainy(ctx, date) || p.indoor())
                .filter(p -> !p.closedDays().contains(date.getDayOfWeek())).toList();
        // 같은 거리의 장소라도 숙소 반대편이 아닌, 그날 방문할 동네 쪽을 우선한다.
        GeoPoint center = route.visits().isEmpty()
                ? open.stream().filter(p -> p.category() != PlaceCategory.FOOD).min(pool.nearest(base))
                        .map(Place::point).orElse(base)
                : route.visits().getFirst().place().point();
        List<Place> nearby = open.stream().sorted(pool.nearest(center)).toList();

        // 고른 식당은 식사 때, 야경은 저녁에 맞춰 본다. 안 되면 필수 장소를 모두 담은 원래 시간을 유지한다.
        for (Visit visit : route.visits()) {
            if (visit.place().category() == PlaceCategory.FOOD) {
                route = prefer(ctx, route, visit, List.of(Slot.LUNCH, Slot.DINNER));
            } else if (visit.place().category() == PlaceCategory.NIGHTVIEW) {
                route = prefer(ctx, route, visit, List.of(Slot.EVENING));
            }
        }
        for (Slot meal : List.of(Slot.LUNCH, Slot.DINNER)) {
            if (meals == 0 || route.visits().size() >= limit || route.hasMeal(meal)) {
                continue;
            }
            for (Place p : nearby) {
                if (p.category() == PlaceCategory.FOOD && !reserved.contains(p.id())) {
                    Schedule candidate = insertNearby(ctx, route, new Visit(p, meal));
                    if (candidate != null) {
                        reserved.add(p.id());
                        route = candidate;
                        meals--;
                        break;
                    }
                }
            }
        }
        for (Place p : nearby) {
            if (sights == 0 || route.visits().size() >= limit) {
                break;
            }
            if (p.category() == PlaceCategory.FOOD) {
                continue;
            }
            Slot slot = p.category() == PlaceCategory.NIGHTVIEW ? Slot.EVENING : Slot.ANY;
            Schedule candidate = insertNearby(ctx, route, new Visit(p, slot));
            if (candidate != null) {
                reserved.add(p.id());
                route = candidate;
                sights--;
            }
        }
        return route;
    }

    private static final int SLOT_MISS_PENALTY = 120;

    private static List<Slot> preferredSlots(Place p) {
        return switch (p.category()) {
            case NIGHTVIEW -> List.of(Slot.EVENING);
            case FOOD -> List.of(Slot.LUNCH, Slot.DINNER);
            default -> List.of();
        };
    }

    private Schedule prefer(PlanningContext ctx, Schedule day, Visit visit, List<Slot> options) {
        List<Visit> others = new ArrayList<>(day.visits());
        others.remove(visit);
        for (Slot slot : options) {
            if (slot != Slot.EVENING && others.stream().anyMatch(v -> v.slot() == slot)) {
                continue;
            }
            Schedule candidate = insert(ctx, day.date(), others, new Visit(visit.place(), slot));
            if (candidate != null) {
                return candidate;
            }
        }
        return day;
    }

    private Schedule insert(PlanningContext ctx, Schedule day, Visit visit) {
        return insert(ctx, day.date(), day.visits(), visit);
    }

    /** 자동 추천 한 곳 때문에 늘어나는 이동은 하루 가능 시간의 1/6, 최대 한 시간까지로 제한한다. */
    private Schedule insertNearby(PlanningContext ctx, Schedule day, Visit visit) {
        Schedule candidate = insert(ctx, day, visit);
        if (candidate == null || day.visits().isEmpty()) {
            return candidate;
        }
        long window = Duration.between(ctx.windowStart(day.date()), ctx.windowEnd(day.date())).toMinutes();
        int extra = candidate.travelMinutes() - day.travelMinutes();
        return extra <= Math.min(MAX_DETOUR_MINUTES, window / 6) ? candidate : null;
    }

    /** 빈자리에 넣어 본 뒤, 앞뒤 방문 시간과 숙소 복귀가 전부 가능한 경로 중 이동이 가장 짧은 것을 고른다. */
    private Schedule insert(PlanningContext ctx, LocalDate date, List<Visit> visits, Visit visit) {
        Schedule best = null;
        for (int i = visits.size(); i >= 0; i--) {
            List<Visit> attempt = new ArrayList<>(visits);
            attempt.add(i, visit);
            Schedule candidate = schedule(ctx, date, attempt);
            if (candidate != null && (best == null || candidate.travelMinutes() < best.travelMinutes())) {
                best = candidate;
            }
        }
        return best;
    }

    /** 자정을 넘긴 시간을 같은 날의 아침으로 잘못 계산하지 않도록 시작부터 분 단위 누적값을 쓴다. */
    private Schedule schedule(PlanningContext ctx, LocalDate date, List<Visit> visits) {
        GeoPoint base = ctx.constraints().lodging();
        GeoPoint previous = base;
        int time = (ctx.windowStart(date).toSecondOfDay() + 59) / 60;
        int end = ctx.windowEnd(date).toSecondOfDay() / 60;
        int total = 0;
        var scenario = ItineraryValidator.scenario(ctx, ctx.weather().get(date));
        List<ItineraryDraft.Stop> stops = new ArrayList<>();
        for (int i = 0; i < visits.size(); i++) {
            Visit visit = visits.get(i);
            Place p = visit.place();
            if (p.closedDays().contains(date.getDayOfWeek())) {
                return null;
            }
            int travel = previous == null ? 0 : estimator.estimate("prev", previous, p.id(), p.point(), scenario)
                    .recommended().minutes();
            // 숙소와 떨어진 동네를 하루에 보는 것은 허용하지만 추천 장소 사이의 장거리 횡단은 피한다.
            if (i > 0 && travel > MAX_DETOUR_MINUTES
                    && !(ctx.mustInclude().contains(visits.get(i - 1).place().id()) && ctx.mustInclude().contains(p.id()))) {
                return null;
            }
            total += travel;
            int start = Math.max(time + travel, visit.slot().from);
            if (p.hasOpeningHours() && !p.opens().equals(p.closes())) {
                boolean earlyHours = p.opens().isAfter(p.closes())
                        && start + p.stayMinutes() <= p.closes().toSecondOfDay() / 60;
                if (!earlyHours) {
                    start = Math.max(start, (p.opens().toSecondOfDay() + 59) / 60);
                }
            }
            if (p.breakStart() != null && p.breakEnd() != null && start < p.breakEnd().toSecondOfDay() / 60
                    && start + p.stayMinutes() > p.breakStart().toSecondOfDay() / 60) {
                start = p.breakEnd().toSecondOfDay() / 60;
            }
            if (start < 24 * 60 && OpeningHours.afterLastOrder(p, LocalTime.ofSecondOfDay(start * 60L))) {
                return null;
            }
            if (start >= visit.slot().until || p.stayMinutes() > end - start) {
                return null;
            }
            time = start + p.stayMinutes();
            LocalTime arrival = LocalTime.ofSecondOfDay(start * 60L);
            if (!ItineraryValidator.openDuring(p, arrival, LocalTime.ofSecondOfDay(time * 60L))) {
                return null;
            }
            stops.add(new ItineraryDraft.Stop(p.id(), arrival.toString(), p.stayMinutes(), visit.slot().label));
            previous = p.point();
        }
        if (base != null && !visits.isEmpty()) {
            int back = estimator.estimate(visits.getLast().place().id(), previous, TravelConstraints.LODGING_ID,
                    base, scenario).recommended().minutes();
            if (time + back > end) {
                return null;
            }
            total += back;
        }
        return new Schedule(date, visits, stops, total);
    }

    private static boolean rainy(PlanningContext ctx, LocalDate date) {
        WeatherDay weather = ctx.weather().get(date);
        return weather != null && weather.rainy();
    }

    private static Pool pool(PlanningContext ctx) {
        Map<String, Place> places = new LinkedHashMap<>();
        String city = ctx.trip().city();
        for (String interest : ctx.trip().interests()) {
            ctx.places().search(new PlaceQuery(city, null, interest, false, 20)).forEach(p -> places.put(p.id(), p));
        }
        Set<String> preferred = Set.copyOf(places.keySet());
        for (PlaceCategory c : PlaceCategory.values()) {
            ctx.places().search(new PlaceQuery(city, c, "", false, 20)).forEach(p -> places.put(p.id(), p));
        }
        return new Pool(List.copyOf(places.values()), preferred);
    }

    private record Pool(List<Place> places, Set<String> preferred) {
        Comparator<Place> nearest(GeoPoint point) {
            return Comparator.<Place, Boolean>comparing(p -> !preferred.contains(p.id()))
                    .thenComparingDouble(p -> point == null ? 0 : Distance.km(point, p.point()));
        }
    }

    private enum Slot {
        ANY(0, 24 * 60, ""),
        LUNCH(11 * 60 + 30, 14 * 60, "점심"),
        DINNER(18 * 60, 20 * 60 + 30, "저녁"),
        EVENING(17 * 60 + 30, 24 * 60, "저녁 전망");

        final int from;
        final int until;
        final String label;

        Slot(int from, int until, String label) {
            this.from = from;
            this.until = until;
            this.label = label;
        }
    }

    private record Visit(Place place, Slot slot) {
    }

    private record Schedule(LocalDate date, List<Visit> visits, List<ItineraryDraft.Stop> stops, int travelMinutes) {
        boolean hasMeal(Slot meal) {
            for (int i = 0; i < visits.size(); i++) {
                if (visits.get(i).place().category() == PlaceCategory.FOOD) {
                    int start = LocalTime.parse(stops.get(i).startTime()).toSecondOfDay() / 60;
                    if (start < meal.until && start + stops.get(i).durationMinutes() > meal.from) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
