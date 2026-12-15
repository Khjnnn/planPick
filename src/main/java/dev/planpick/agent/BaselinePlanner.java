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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
        Map<String, List<LocalDate>> available = new LinkedHashMap<>();
        Search search = new Search();
        Map<LocalDate, Schedule> routes = assignSelected(ctx, dates, available, search);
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
                // 사용자가 장소를 골랐으면 고르지 않은 장소를 일정에 넣지 않는다. 빈 시간은 후보로만 안내한다.
                Schedule day = ctx.mustInclude().isEmpty()
                        ? fill(ctx, route, pool, reserved, dates.size() - days.size())
                        : preferSlots(ctx, route);
                String theme = day.visits().isEmpty() ? "이동 · 자유 일정" : day.visits().getFirst().place().name() + " 주변";
                days.add(new ItineraryDraft.DayPlan(day.date().toString(), theme, day.stops()));
            }
        }
        ItineraryDraft draft = new ItineraryDraft("선택한 장소와 여행 가능 시간을 기준으로 구성했어요.", days);
        ValidationReport report = explainMissing(ctx, validator.validate(draft, ctx), routes, dates, available,
                search);
        return new AgentRunResult(report.ok() ? AgentRunResult.Status.SUCCEEDED : AgentRunResult.Status.NEEDS_REVIEW,
                "baseline", draft, report, 0, 0, 0, report.ok(), UsageTally.Snapshot.empty(), List.of(),
                report.ok() ? "일정이 검증을 통과했습니다." : "일정에서 확인이 필요한 부분이 있어요.");
    }

    /**
     * 배치 가능한 날짜가 적은 장소부터 넣은 뒤, 빠진 장소가 있으면 다른 장소를 다른 날로 옮기거나 한 곳을 빼고
     * 여러 곳을 넣는 교환을 시도한다. 비교 기준은 담은 장소 수, 먼저 고른 장소 우선, 총 이동 시간 순서다.
     */
    private Map<LocalDate, Schedule> assignSelected(PlanningContext ctx, List<LocalDate> dates,
                                                    Map<String, List<LocalDate>> available, Search search) {
        Map<LocalDate, Schedule> routes = new LinkedHashMap<>();
        dates.forEach(d -> routes.put(d, new Schedule(d, List.of(), List.of(), 0)));
        if (dates.isEmpty() || ctx.mustInclude().isEmpty()) {
            return routes;
        }
        Map<String, GeoPoint> points = new LinkedHashMap<>();
        TravelConstraints tc = ctx.constraints();
        String base = tc.hasLodging() ? TravelConstraints.LODGING_ID : null;
        String end = base;
        if (base != null) {
            points.put(base, tc.lodging());
        }
        if (tc.finish() != null) {
            points.put(TravelConstraints.FINISH_ID, tc.finish());
            end = TravelConstraints.FINISH_ID;
        }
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
        List<String> order = optimizer.order(points, base, end);
        order.removeIf(id -> !available.containsKey(id));
        order.sort(Comparator.comparingInt(id -> available.get(id).size()));
        for (String id : order) {
            Schedule best = bestPlacement(ctx, routes, ctx.place(id).orElseThrow(), available.get(id));
            if (best != null) {
                routes.put(best.date(), best);
            }
        }
        return improve(ctx, routes, available, search);
    }

    /** 장소 하나를 넣을 날과 위치. 비 오는 날, 이미 많은 날, 저녁·식사 시간대가 없는 날은 비용을 높인다. */
    private Schedule bestPlacement(PlanningContext ctx, Map<LocalDate, Schedule> routes, Place p, List<LocalDate> days) {
        Schedule best = null;
        int bestCost = Integer.MAX_VALUE;
        for (LocalDate date : days) {
            final Schedule current = routes.get(date);
            if (current == null) {
                continue;
            }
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
        return best;
    }

    private static final int MAX_IMPROVE_ROUNDS = 30;

    /** 빠진 고른 장소를 다시 넣어 본다. 결과가 나아질 때만 바꾸고, 횟수를 제한해 계산이 길어지지 않게 한다. */
    private Map<LocalDate, Schedule> improve(PlanningContext ctx, Map<LocalDate, Schedule> routes,
                                             Map<String, List<LocalDate>> available, Search search) {
        List<String> priority = List.copyOf(ctx.mustInclude());
        for (int round = 0; round < MAX_IMPROVE_ROUNDS; round++) {
            List<String> missing = missing(routes, priority, available);
            if (missing.isEmpty()) {
                break;
            }
            Map<LocalDate, Schedule> next = insertMissing(ctx, copy(routes), missing, available);
            if (!better(next, routes, priority)) {
                next = bestNeighbour(ctx, routes, missing, available, priority);
            }
            if (next == null || !better(next, routes, priority)) {
                break;
            }
            routes = next;
        }
        return polish(ctx, exhaustive(ctx, routes, available, priority, search));
    }

    /** 고른 장소가 이 수 이하이면 조합을 모두 확인해 가장 많이 담는 배치를 찾는다. */
    private static final int EXHAUSTIVE_LIMIT = 10;
    /** 조합 확인 상한. 계산이 길어지지 않게 한다. */
    private static final int EXHAUSTIVE_BUDGET = 3000;

    /**
     * 한 곳씩 빼고 넣는 교환으로는 두 곳을 빼고 세 곳을 넣어야 나아지는 경우를 찾지 못한다. 고른 장소가 적으면
     * 지금보다 많이 담는 조합을 큰 것부터 모두 확인하고, 같은 수에서는 먼저 고른 장소와 짧은 이동을 고른다.
     * 조합마다 넣는 순서 몇 가지로 실제 시간표를 만들어 보고, 만들어지는 조합만 받아들인다.
     */
    private Map<LocalDate, Schedule> exhaustive(PlanningContext ctx, Map<LocalDate, Schedule> routes,
                                                Map<String, List<LocalDate>> available, List<String> priority,
                                                Search search) {
        List<String> ids = priority.stream().filter(available::containsKey).toList();
        if (ids.isEmpty()) {
            return routes;
        }
        if (routes.size() == 1) {
            LocalDate date = routes.keySet().iterator().next();
            Schedule day = ids.size() <= SINGLE_DAY_LIMIT ? bestDay(ctx, date, ids, search) : null;
            if (ids.size() > SINGLE_DAY_LIMIT) {
                search.cut = true;
            }
            if (day != null) {
                Map<LocalDate, Schedule> result = new LinkedHashMap<>();
                result.put(date, day);
                return better(result, routes, priority) ? result : routes;
            }
        }
        int placed = placedIds(routes).size();
        if (ids.size() > EXHAUSTIVE_LIMIT) {
            search.cut |= routes.size() > 1;
            return routes;
        }
        int[] budget = {EXHAUSTIVE_BUDGET};
        // 같은 수를 담는 조합도 비교해야 먼저 고른 장소를 빼고 늦게 고른 장소를 담는 배치를 바로잡을 수 있다.
        for (int k = ids.size(); k >= placed && k > 0; k--) {
            Map<LocalDate, Schedule> best = null;
            for (List<String> subset : combinations(ids, k)) {
                if (budget[0]-- <= 0) {
                    search.cut = true;
                    return best != null && better(ctx, best, routes, priority) ? best : routes;
                }
                Map<LocalDate, Schedule> built = build(ctx, routes.keySet(), subset, available, search);
                if (built != null && (best == null || better(ctx, built, best, priority))) {
                    best = built;
                }
            }
            if (best != null) {
                return better(ctx, best, routes, priority) ? best : routes;
            }
        }
        return routes;
    }

    /**
     * 하루 일정이면 이 수까지 고른 장소의 조합과 방문 순서를 함께 모두 확인한다. 실제 한도는 아래 상태 수 예산이며,
     * 예산을 다 쓰면 빠른 방식 결과를 쓰고 화면에 근사 결과임을 알린다.
     */
    private static final int SINGLE_DAY_LIMIT = 20;
    /** 하루 탐색에서 만들 수 있는 중간 상태 상한. 넘으면 기존 방식 결과를 쓴다. */
    private static final int SINGLE_DAY_STATE_BUDGET = 400_000;

    /**
     * 하루 일정에서 담을 장소와 순서를 함께 고른다. 같은 장소 집합을 같은 곳에서 끝낸 상태 중 더 늦게 끝나고
     * 더 많이 이동한 상태는 버린다. 일찍 도착해서 나빠지는 경우가 없으므로 결과는 전수 확인과 같다.
     * 이동 시간은 장소 쌍마다 한 번만 계산한다. 비교 기준은 담은 수, 먼저 고른 장소, 이동 시간 순서다.
     */
    private Schedule bestDay(PlanningContext ctx, LocalDate date, List<String> ids, Search search) {
        int n = ids.size();
        Place[] places = new Place[n];
        for (int i = 0; i < n; i++) {
            places[i] = ctx.place(ids.get(i)).orElseThrow();
        }
        var scenario = ItineraryValidator.scenario(ctx, ctx.weather().get(date));
        GeoPoint base = ctx.constraints().lodging();
        GeoPoint finish = ctx.constraints().returnPoint(date);
        int[] from = new int[n];
        int[] back = new int[n];
        int[][] between = new int[n][n];
        for (int i = 0; i < n; i++) {
            Place p = places[i];
            from[i] = base == null ? 0 : estimator.estimate("prev", base, p.id(), p.point(), scenario).recommended().minutes();
            back[i] = finish == null ? 0 : estimator.estimate(p.id(), p.point(), ctx.constraints().returnId(date), finish,
                    scenario).recommended().minutes();
            for (int j = 0; j < n; j++) {
                if (i != j) {
                    between[i][j] = estimator.estimate("prev", p.point(), places[j].id(), places[j].point(), scenario)
                            .recommended().minutes();
                }
            }
        }
        int dayStart = (ctx.windowStart(date).toSecondOfDay() + 59) / 60;
        int end = ctx.windowEnd(date).toSecondOfDay() / 60;
        Map<Long, List<DayState>> seen = new HashMap<>();
        List<DayState> layer = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            DayState s = step(date, places[i], i, dayStart + from[i], from[i], end, 0, null);
            if (s != null && keep(seen, s)) {
                layer.add(s);
            }
        }
        int states = layer.size();
        DayState[] bestFor = new DayState[1 << n];
        int[] bestTravel = new int[1 << n];
        while (!layer.isEmpty()) {
            List<DayState> next = new ArrayList<>();
            for (DayState s : layer) {
                if (s.dominated) {
                    continue;
                }
                if (s.time + back[s.last] <= end) {
                    int total = s.travel + back[s.last];
                    if (bestFor[s.mask] == null || total < bestTravel[s.mask]) {
                        bestFor[s.mask] = s;
                        bestTravel[s.mask] = total;
                    }
                }
                for (int j = 0; j < n; j++) {
                    if ((s.mask >> j & 1) == 1) {
                        continue;
                    }
                    int t = between[s.last][j];
                    DayState ns = step(date, places[j], j, s.time + t, s.travel + t, end, s.mask, s);
                    if (ns != null && keep(seen, ns)) {
                        next.add(ns);
                        if (++states > SINGLE_DAY_STATE_BUDGET) {
                            search.cut = true;
                            return null;
                        }
                    }
                }
            }
            layer = next;
        }
        int best = -1;
        for (int mask = 1; mask < bestFor.length; mask++) {
            if (bestFor[mask] == null) {
                continue;
            }
            if (best < 0 || betterMask(mask, bestTravel[mask], best, bestTravel[best], n)) {
                best = mask;
            }
        }
        if (best < 0) {
            return null;
        }
        List<Visit> visits = new ArrayList<>();
        for (DayState s = bestFor[best]; s != null; s = s.parent) {
            visits.addFirst(new Visit(places[s.last], Slot.ANY));
        }
        return schedule(ctx, date, visits);
    }

    /** 앞쪽 비트가 먼저 고른 장소다. */
    private static boolean betterMask(int a, int travelA, int b, int travelB, int n) {
        if (Integer.bitCount(a) != Integer.bitCount(b)) {
            return Integer.bitCount(a) > Integer.bitCount(b);
        }
        for (int i = 0; i < n; i++) {
            if ((a >> i & 1) != (b >> i & 1)) {
                return (a >> i & 1) == 1;
            }
        }
        return travelA < travelB;
    }

    private static DayState step(LocalDate date, Place p, int index, int arrival, int travel, int end, int mask,
                                 DayState parent) {
        int start = startAt(date, p, Slot.ANY, arrival, end);
        return start < 0 ? null : new DayState(mask | 1 << index, index, start + p.stayMinutes(), travel, parent);
    }

    /** 같은 장소 집합·같은 마지막 장소에서 끝 시각과 이동이 모두 나쁘지 않은 상태만 남긴다. */
    private static boolean keep(Map<Long, List<DayState>> seen, DayState s) {
        List<DayState> list = seen.computeIfAbsent(((long) s.mask << 5) | s.last, k -> new ArrayList<>());
        for (DayState other : list) {
            if (!other.dominated && other.time <= s.time && other.travel <= s.travel) {
                return false;
            }
        }
        for (DayState other : list) {
            if (s.time <= other.time && s.travel <= other.travel) {
                other.dominated = true;
            }
        }
        list.removeIf(o -> o.dominated);
        list.add(s);
        return true;
    }

    private static final class DayState {
        final int mask;
        final int last;
        final int time;
        final int travel;
        final DayState parent;
        boolean dominated;

        DayState(int mask, int last, int time, int travel, DayState parent) {
            this.mask = mask;
            this.last = last;
            this.time = time;
            this.travel = travel;
            this.parent = parent;
        }
    }

    /** 고른 순서, 가까운 길 순서, 넣을 날이 적은 순서로 넣어 보고 모두 넣은 첫 배치를 돌려준다. */
    private Map<LocalDate, Schedule> build(PlanningContext ctx, Set<LocalDate> dates, List<String> subset,
                                           Map<String, List<LocalDate>> available, Search search) {
        Map<LocalDate, Schedule> exact = partition(ctx, dates, subset, available, search);
        if (exact != null) {
            return exact;
        }
        TravelConstraints tc = ctx.constraints();
        Map<String, GeoPoint> points = new LinkedHashMap<>();
        String base = tc.hasLodging() ? TravelConstraints.LODGING_ID : null;
        String end = base;
        if (base != null) {
            points.put(base, tc.lodging());
        }
        if (tc.finish() != null) {
            points.put(TravelConstraints.FINISH_ID, tc.finish());
            end = TravelConstraints.FINISH_ID;
        }
        subset.forEach(id -> points.put(id, ctx.place(id).orElseThrow().point()));
        List<String> route = new ArrayList<>(optimizer.order(points, base, end));
        route.removeIf(id -> !subset.contains(id));
        List<String> scarce = new ArrayList<>(subset);
        scarce.sort(Comparator.comparingInt(id -> available.get(id).size()));
        Map<LocalDate, Schedule> best = null;
        for (List<String> order : List.of(subset, route, scarce, subset.reversed())) {
            Map<LocalDate, Schedule> attempt = new LinkedHashMap<>();
            dates.forEach(d -> attempt.put(d, new Schedule(d, List.of(), List.of(), 0)));
            boolean all = true;
            for (String id : order) {
                Schedule placedDay = bestPlacement(ctx, attempt, ctx.place(id).orElseThrow(), available.get(id));
                if (placedDay == null) {
                    all = false;
                    break;
                }
                attempt.put(placedDay.date(), placedDay);
            }
            if (all && (best == null || travel(attempt) < travel(best))) {
                best = attempt;
            }
        }
        return best;
    }

    /** 여러 날 일정에서 하루 탐색을 부를 수 있는 횟수. 넘으면 빠른 방식 결과를 쓴다. */
    private static final int PARTITION_BUDGET = 4000;

    /**
     * 여러 날 일정에서 장소를 어느 날에 둘지 모두 나눠 보고, 날마다 하루 탐색으로 실제 시간표를 만든다.
     * 한 곳씩 넣는 방식은 첫날을 먼저 채워 둘째 날에 긴 장소가 남는 배치를 고치지 못한다.
     * 모두 넣는 나눔이 없으면 null, 예산을 다 쓰면 기록하고 null 을 돌려 기존 방식으로 넘긴다.
     */
    private Map<LocalDate, Schedule> partition(PlanningContext ctx, Set<LocalDate> dates, List<String> subset,
                                               Map<String, List<LocalDate>> available, Search search) {
        if (dates.size() < 2 || subset.size() > SINGLE_DAY_LIMIT) {
            return null;
        }
        List<String> order = new ArrayList<>(subset);
        order.sort(Comparator.comparingInt(id -> available.get(id).size()));
        Map<LocalDate, List<String>> groups = new LinkedHashMap<>();
        dates.forEach(d -> groups.put(d, new ArrayList<>()));
        Map<LocalDate, Schedule> best = assign(ctx, order, 0, groups, available, search, null);
        return best == null ? null : best;
    }

    private Map<LocalDate, Schedule> assign(PlanningContext ctx, List<String> order, int index,
                                            Map<LocalDate, List<String>> groups, Map<String, List<LocalDate>> available,
                                            Search search, Map<LocalDate, Schedule> best) {
        if (search.partitionChecks > PARTITION_BUDGET) {
            search.cut = true;
            return best;
        }
        if (index == order.size()) {
            Map<LocalDate, Schedule> routes = new LinkedHashMap<>();
            for (var entry : groups.entrySet()) {
                Schedule day = entry.getValue().isEmpty()
                        ? new Schedule(entry.getKey(), List.of(), List.of(), 0)
                        : fullDay(ctx, entry.getKey(), entry.getValue(), search);
                if (day == null) {
                    return best;
                }
                routes.put(entry.getKey(), day);
            }
            return best == null || cost(ctx, routes) < cost(ctx, best) ? routes : best;
        }
        String id = order.get(index);
        Set<List<String>> tried = new HashSet<>();
        for (LocalDate date : available.get(id)) {
            List<String> group = groups.get(date);
            if (group == null || !tried.add(sameShape(ctx, date, group, available))) {
                continue;
            }
            group.add(id);
            if (fullDay(ctx, date, group, search) != null) {
                best = assign(ctx, order, index + 1, groups, available, search, best);
            }
            group.removeLast();
        }
        return best;
    }

    /** 나눔 비교 비용. 야경을 낮에, 식당을 식사 시간 밖에 두는 날은 이동 시간보다 크게 불리하게 본다. */
    private int cost(PlanningContext ctx, Map<LocalDate, Schedule> routes) {
        int total = travel(routes);
        for (Schedule day : routes.values()) {
            total += SLOT_MISS_PENALTY * slotMisses(ctx, day);
        }
        return total;
    }

    /** 시간창과 귀가 지점뿐 아니라 후보별 휴무·방문 가능 여부도 같아야 빈 날짜를 맞바꿀 수 있다. */
    private static List<String> sameShape(PlanningContext ctx, LocalDate date, List<String> group,
                                          Map<String, List<LocalDate>> available) {
        if (!group.isEmpty()) return List.of(date.toString());
        List<String> key = new ArrayList<>(List.of("empty", ctx.windowStart(date).toString(),
                ctx.windowEnd(date).toString(), String.valueOf(ctx.constraints().returnId(date)),
                String.valueOf(ctx.weather().get(date))));
        available.forEach((id, dates) -> { if (dates.contains(date)) key.add(id); });
        return key;
    }

    /** 고른 장소를 그날 모두 넣는 가장 짧은 시간표. 못 넣으면 null. 같은 날·같은 장소 묶음은 한 번만 계산한다. */
    private Schedule fullDay(PlanningContext ctx, LocalDate date, List<String> ids, Search search) {
        List<String> key = new ArrayList<>(ids);
        key.sort(null);
        key.addFirst(date.toString());
        if (search.days.containsKey(key)) {
            return search.days.get(key).orElse(null);
        }
        search.partitionChecks++;
        Schedule day = bestDay(ctx, date, ids, search);
        Optional<Schedule> result = day != null && day.visits().size() == ids.size()
                ? Optional.of(day) : Optional.empty();
        search.days.put(key, result);
        return result.orElse(null);
    }

    /** 한 번의 계획 계산에서 탐색 한도에 걸렸는지와 하루 계산 결과를 기록한다. */
    private static final class Search {
        boolean cut;
        int partitionChecks;
        final Map<List<String>, Optional<Schedule>> days = new HashMap<>();
    }

    /** ids 에서 k 개를 고르는 조합. 앞쪽(먼저 고른) 장소가 들어간 조합부터 나온다. */
    private static List<List<String>> combinations(List<String> ids, int k) {
        List<List<String>> out = new ArrayList<>();
        int[] idx = new int[k];
        for (int i = 0; i < k; i++) {
            idx[i] = i;
        }
        while (true) {
            List<String> pick = new ArrayList<>(k);
            for (int i : idx) {
                pick.add(ids.get(i));
            }
            out.add(pick);
            int i = k - 1;
            while (i >= 0 && idx[i] == ids.size() - k + i) {
                i--;
            }
            if (i < 0) {
                return out;
            }
            idx[i]++;
            for (int j = i + 1; j < k; j++) {
                idx[j] = idx[j - 1] + 1;
            }
        }
    }

    private static List<String> missing(Map<LocalDate, Schedule> routes, List<String> priority,
                                        Map<String, List<LocalDate>> available) {
        Set<String> placed = placedIds(routes);
        return priority.stream().filter(available::containsKey).filter(id -> !placed.contains(id)).toList();
    }

    private Map<LocalDate, Schedule> insertMissing(PlanningContext ctx, Map<LocalDate, Schedule> routes,
                                                   List<String> missing, Map<String, List<LocalDate>> available) {
        for (String id : missing) {
            Schedule best = bestPlacement(ctx, routes, ctx.place(id).orElseThrow(), available.get(id));
            if (best != null) {
                routes.put(best.date(), best);
            }
        }
        return routes;
    }

    /**
     * 이미 넣은 장소 한 곳을 다른 날로 옮기거나 잠시 빼고 빠진 장소를 넣어 본다. 뺀 장소는 다시 넣을 자리가
     * 있으면 되돌린다. 먼 장소를 거리만 보고 빼지 않도록, 담은 수나 우선순위가 나아질 때만 받아들인다.
     */
    private Map<LocalDate, Schedule> bestNeighbour(PlanningContext ctx, Map<LocalDate, Schedule> routes,
                                                   List<String> missing, Map<String, List<LocalDate>> available,
                                                   List<String> priority) {
        Map<LocalDate, Schedule> best = null;
        for (Schedule day : routes.values()) {
            for (Visit visit : day.visits()) {
                Map<LocalDate, Schedule> without = remove(ctx, routes, day, visit);
                if (without == null) {
                    continue;
                }
                List<LocalDate> others = available.getOrDefault(visit.place().id(), List.of()).stream()
                        .filter(d -> !d.equals(day.date())).toList();
                // 1) 다른 날로 옮기고 비게 된 자리에 빠진 장소를 넣는다.
                Schedule moved = bestPlacement(ctx, without, visit.place(), others);
                if (moved != null) {
                    Map<LocalDate, Schedule> attempt = copy(without);
                    attempt.put(moved.date(), moved);
                    attempt = insertMissing(ctx, attempt, missing, available);
                    if (better(attempt, routes, priority) && (best == null || better(attempt, best, priority))) {
                        best = attempt;
                    }
                }
                // 2) 잠시 빼고 빠진 장소를 넣은 뒤, 뺀 장소를 넣을 자리가 남았는지 본다.
                Map<LocalDate, Schedule> attempt = insertMissing(ctx, copy(without), missing, available);
                Schedule back = bestPlacement(ctx, attempt, visit.place(),
                        available.getOrDefault(visit.place().id(), List.of()));
                if (back != null) {
                    attempt.put(back.date(), back);
                }
                if (better(attempt, routes, priority) && (best == null || better(attempt, best, priority))) {
                    best = attempt;
                }
            }
        }
        return best;
    }

    private Map<LocalDate, Schedule> remove(PlanningContext ctx, Map<LocalDate, Schedule> routes, Schedule day,
                                            Visit visit) {
        List<Visit> rest = new ArrayList<>(day.visits());
        rest.remove(visit);
        Schedule shorter = rest.isEmpty() ? new Schedule(day.date(), List.of(), List.of(), 0)
                : schedule(ctx, day.date(), rest);
        if (shorter == null) {
            return null;
        }
        Map<LocalDate, Schedule> result = copy(routes);
        result.put(day.date(), shorter);
        return result;
    }

    /** 담은 장소가 같으면 하루 안에서 방문 순서를 바꿔 이동 시간을 줄인다. */
    private Map<LocalDate, Schedule> polish(PlanningContext ctx, Map<LocalDate, Schedule> routes) {
        Map<LocalDate, Schedule> result = copy(routes);
        for (LocalDate date : result.keySet()) {
            Schedule day = result.get(date);
            boolean changed = true;
            for (int round = 0; changed && round < MAX_IMPROVE_ROUNDS; round++) {
                changed = false;
                for (Visit visit : day.visits()) {
                    List<Visit> rest = new ArrayList<>(day.visits());
                    rest.remove(visit);
                    Schedule attempt = insert(ctx, date, rest, visit);
                    if (attempt != null && attempt.travelMinutes() < day.travelMinutes()) {
                        day = attempt;
                        changed = true;
                        break;
                    }
                }
            }
            result.put(date, day);
        }
        return result;
    }

    /** a 가 b 보다 나은지: 담은 장소 수, 먼저 고른 장소 포함 여부, 총 이동 시간 순으로 비교한다. */
    private static boolean better(Map<LocalDate, Schedule> a, Map<LocalDate, Schedule> b, List<String> priority) {
        Set<String> inA = placedIds(a);
        Set<String> inB = placedIds(b);
        if (inA.size() != inB.size()) {
            return inA.size() > inB.size();
        }
        for (String id : priority) {
            if (inA.contains(id) != inB.contains(id)) {
                return inA.contains(id);
            }
        }
        return travel(a) < travel(b);
    }

    /** 같은 장소를 담았으면 식당·야경 시간대를 지킨 정도와 이동 시간으로 비교한다. */
    private boolean better(PlanningContext ctx, Map<LocalDate, Schedule> a, Map<LocalDate, Schedule> b,
                           List<String> priority) {
        if (placedIds(a).equals(placedIds(b))) {
            return cost(ctx, a) < cost(ctx, b);
        }
        return better(a, b, priority);
    }

    private static Set<String> placedIds(Map<LocalDate, Schedule> routes) {
        Set<String> ids = new HashSet<>();
        routes.values().forEach(s -> s.visits().forEach(v -> ids.add(v.place().id())));
        return ids;
    }

    private static int travel(Map<LocalDate, Schedule> routes) {
        return routes.values().stream().mapToInt(Schedule::travelMinutes).sum();
    }

    private static Map<LocalDate, Schedule> copy(Map<LocalDate, Schedule> routes) {
        return new LinkedHashMap<>(routes);
    }

    /** 넣지 못한 고른 장소마다 이유와 할 수 있는 일을 알려 준다. 검증 코드는 그대로 둔다. */
    private ValidationReport explainMissing(PlanningContext ctx, ValidationReport report,
                                            Map<LocalDate, Schedule> routes, List<LocalDate> dates,
                                            Map<String, List<LocalDate>> available, Search search) {
        if (report.errors().stream().noneMatch(i -> "MISSING_SELECTED".equals(i.code()))) {
            if (search.cut) {
                List<ValidationReport.Issue> warnings = new ArrayList<>(report.warnings());
                warnings.add(new ValidationReport.Issue(null, null, "LIMITED_SEARCH",
                        "고른 장소가 많아 모든 조합을 확인하지 못한 빠른 계산 결과예요. 더 짧은 동선이 있을 수 있어요."));
                return new ValidationReport(report.errors(), warnings);
            }
            return report;
        }
        List<ValidationReport.Issue> errors = new ArrayList<>();
        for (ValidationReport.Issue issue : report.errors()) {
            if (!"MISSING_SELECTED".equals(issue.code()) || issue.placeId() == null) {
                errors.add(issue);
                continue;
            }
            String message = ctx.place(issue.placeId())
                    .map(p -> p.name() + "은(는) " + missingReason(ctx, p, routes, dates, available))
                    .orElse(issue.message())
                    + (search.cut ? " " + LIMITED : "");
            errors.add(new ValidationReport.Issue(issue.date(), issue.placeId(), issue.code(), message));
        }
        return new ValidationReport(errors, report.warnings());
    }

    /** 탐색 한도에 걸려 빠른 방식 결과를 쓴 경우. 실제로 불가능하다고 단정하지 않는다. */
    static final String LIMITED = "고른 장소가 많아 모든 조합을 확인하지 못한 빠른 계산 결과예요. "
            + "순서를 바꾸거나 직접 배치하면 더 넣을 수 있을지도 몰라요.";

    private String missingReason(PlanningContext ctx, Place p, Map<LocalDate, Schedule> routes, List<LocalDate> dates,
                                 Map<String, List<LocalDate>> available) {
        if (dates.isEmpty()) {
            return "넣을 수 있는 날이 없어요. 도착·출발 시각을 확인해 주세요.";
        }
        if (dates.stream().allMatch(d -> p.closedDays().contains(d.getDayOfWeek()))) {
            return "여행 가능한 날이 모두 휴무라 넣지 못했어요. 날짜를 바꾸거나 선택을 해제해 주세요.";
        }
        List<LocalDate> fits = available.get(p.id());
        if (fits == null || fits.isEmpty()) {
            LocalTime from = dates.stream().map(ctx::windowStart).min(LocalTime::compareTo).orElseThrow();
            LocalTime to = dates.stream().map(ctx::windowEnd).max(LocalTime::compareTo).orElseThrow();
            if (p.hasOpeningHours() && !p.opens().isAfter(p.closes())
                    && (!p.opens().isBefore(to) || !p.closes().isAfter(from))) {
                return "운영 시간(" + p.opens() + "~" + p.closes() + ")이 여행 가능 시간(" + from + "~" + to
                        + ")과 겹치지 않아 넣지 못했어요. 도착이나 귀가 시각을 바꾸거나 선택을 해제해 주세요.";
            }
            return aloneReason(ctx, p, dates);
        }
        boolean oneDay = dates.size() == 1;
        // 이미 넣은 장소 한 곳을 빼면 들어가는지 본다. 사용자가 고른 순서가 늦은 장소부터 제안한다.
        List<String> priority = new ArrayList<>(ctx.mustInclude());
        java.util.Collections.reverse(priority);
        for (String other : priority) {
            for (LocalDate date : fits) {
                Schedule day = routes.get(date);
                if (day == null) {
                    continue;
                }
                for (Visit visit : day.visits()) {
                    if (!visit.place().id().equals(other)) {
                        continue;
                    }
                    Map<LocalDate, Schedule> without = remove(ctx, routes, day, visit);
                    if (without != null && insert(ctx, without.get(date), new Visit(p, Slot.ANY)) != null) {
                        List<String> order = List.copyOf(ctx.mustInclude());
                        boolean earlier = order.indexOf(other) < order.indexOf(p.id());
                        String who = (earlier ? "먼저 고른 " : "나중에 고른 ") + visit.place().name();
                        return who + "와(과) 함께 넣기엔 시간이 부족해 넣지 못했어요. " + returnNote(ctx, p, date)
                                + who + "을(를) 빼면 갈 수 있어요"
                                + (oneDay ? ". 귀가 시각을 늦춰도 돼요." : ". 일정을 하루 늘려도 돼요.");
                    }
                }
            }
        }
        String returnNote = returnNote(ctx, p, fits.getFirst());
        return "고른 장소를 모두 돌기에 시간이 부족해 넣지 못했어요. " + returnNote
                + (oneDay ? "귀가 시각을 늦추거나 덜 중요한 장소의 선택을 해제해 보세요."
                        : "덜 중요한 장소의 선택을 해제하거나 일정을 하루 늘려 보세요.");
    }

    /** 이 장소 하나만 넣어도 안 되는 이유. 출발점에서 가고, 머물고, 귀가 지점까지 가는 최소 시간을 보여 준다. */
    private String aloneReason(PlanningContext ctx, Place p, List<LocalDate> dates) {
        LocalDate date = dates.stream().max(Comparator.comparingLong(
                d -> Duration.between(ctx.windowStart(d), ctx.windowEnd(d)).toMinutes())).orElseThrow();
        var scenario = ItineraryValidator.scenario(ctx, ctx.weather().get(date));
        GeoPoint base = ctx.constraints().lodging();
        GeoPoint finish = ctx.constraints().returnPoint(date);
        int go = base == null ? 0 : estimator.estimate("base", base, p.id(), p.point(), scenario).recommended().minutes();
        int back = finish == null ? 0 : estimator.estimate(p.id(), p.point(), ctx.constraints().returnId(date), finish,
                scenario).recommended().minutes();
        long window = Duration.between(ctx.windowStart(date), ctx.windowEnd(date)).toMinutes();
        int need = go + p.stayMinutes() + back;
        if (need > window) {
            String home = ctx.constraints().returnName(date);
            String note = finish != null && base != null && !finish.equals(base)
                    ? " 귀가 지점(" + home + ")이 출발 지점과 달라 마지막 이동이 " + back + "분이에요." : "";
            return "가서 머물고 " + home + "까지 가는 데 최소 " + need + "분(가는 길 " + go + "분, 머무는 " + p.stayMinutes()
                    + "분, 돌아가는 길 " + back + "분)이 필요한데 여행 가능 시간은 " + window + "분이라 넣지 못했어요."
                    + note + " 귀가 시각을 늦추거나 머무는 시간을 줄여 보세요.";
        }
        return "머무는 " + p.stayMinutes() + "분과 오가는 시간은 " + need + "분이라 여행 가능 시간 " + window
                + "분 안에 들지만, 운영 시간이나 휴무 때문에 맞는 시각이 없어 넣지 못했어요. 운영 시간을 확인하거나 "
                + "귀가 시각을 바꿔 보세요.";
    }

    /** 귀가 지점이 출발 지점과 다르면 이 장소에서 귀가 지점까지 걸리는 시간을 알려 준다. */
    private String returnNote(PlanningContext ctx, Place p, LocalDate date) {
        GeoPoint base = ctx.constraints().lodging();
        GeoPoint finish = ctx.constraints().returnPoint(date);
        if (finish == null || base == null || finish.equals(base)) {
            return "";
        }
        var scenario = ItineraryValidator.scenario(ctx, ctx.weather().get(date));
        int back = estimator.estimate(p.id(), p.point(), ctx.constraints().returnId(date), finish, scenario)
                .recommended().minutes();
        int fromBase = estimator.estimate(p.id(), p.point(), "base", base, scenario).recommended().minutes();
        return "귀가 지점(" + ctx.constraints().returnName(date) + ")이 출발 지점과 달라 여기서 귀가 지점까지 약 " + back
                + "분이 걸려요(출발 지점까지는 약 " + fromBase + "분). ";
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

        route = preferSlots(ctx, route);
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

    /** 고른 식당은 식사 때, 야경은 저녁에 맞춰 본다. 안 되면 필수 장소를 모두 담은 원래 시간을 유지한다. */
    private Schedule preferSlots(PlanningContext ctx, Schedule route) {
        for (Visit visit : route.visits()) {
            if (visit.place().category() == PlaceCategory.FOOD) {
                route = prefer(ctx, route, visit, MEALS);
            } else if (visit.place().category() == PlaceCategory.NIGHTVIEW) {
                route = prefer(ctx, route, visit, List.of(Slot.EVENING));
            }
        }
        return route;
    }

    private static final int SLOT_MISS_PENALTY = 120;

    private static List<Slot> preferredSlots(Place p) {
        return switch (p.category()) {
            case NIGHTVIEW -> List.of(Slot.EVENING);
            case FOOD -> MEALS;
            default -> List.of();
        };
    }

    /** 선호 시각(점심 11:30, 저녁 18:00)을 먼저, 안 되면 허용 범위의 이른 시각(11:00, 17:30)을 본다. */
    private static final List<Slot> MEALS = List.of(Slot.LUNCH, Slot.DINNER, Slot.LUNCH_EARLY, Slot.DINNER_EARLY);

    /** 이 날 일정에서 식당·야경을 원하는 시간대에 두지 못한 수. 여러 날 나눔을 고를 때 이동 시간보다 먼저 본다. */
    private int slotMisses(PlanningContext ctx, Schedule day) {
        Schedule arranged = preferSlots(ctx, day);
        int misses = 0;
        for (Visit visit : arranged.visits()) {
            List<Slot> wanted = preferredSlots(visit.place());
            if (!wanted.isEmpty() && !wanted.contains(visit.slot())) {
                misses++;
            }
        }
        return misses;
    }

    private Schedule prefer(PlanningContext ctx, Schedule day, Visit visit, List<Slot> options) {
        List<Visit> others = new ArrayList<>(day.visits());
        others.remove(visit);
        for (Slot slot : options) {
            if (slot != Slot.EVENING && others.stream().anyMatch(v -> v.slot().label.equals(slot.label))) {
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
        GeoPoint finish = ctx.constraints().returnPoint(date);
        GeoPoint previous = base;
        int time = (ctx.windowStart(date).toSecondOfDay() + 59) / 60;
        int end = ctx.windowEnd(date).toSecondOfDay() / 60;
        int total = 0;
        var scenario = ItineraryValidator.scenario(ctx, ctx.weather().get(date));
        List<ItineraryDraft.Stop> stops = new ArrayList<>();
        for (int i = 0; i < visits.size(); i++) {
            Visit visit = visits.get(i);
            Place p = visit.place();
            int travel = previous == null ? 0 : estimator.estimate("prev", previous, p.id(), p.point(), scenario)
                    .recommended().minutes();
            // 숙소와 떨어진 동네를 하루에 보는 것은 허용하지만 추천 장소 사이의 장거리 횡단은 피한다.
            if (i > 0 && travel > MAX_DETOUR_MINUTES
                    && !(ctx.mustInclude().contains(visits.get(i - 1).place().id()) && ctx.mustInclude().contains(p.id()))) {
                return null;
            }
            total += travel;
            int start = startAt(date, p, visit.slot(), time + travel, end);
            if (start < 0) {
                return null;
            }
            time = start + p.stayMinutes();
            LocalTime arrival = LocalTime.ofSecondOfDay(start * 60L);
            stops.add(new ItineraryDraft.Stop(p.id(), arrival.toString(), p.stayMinutes(), visit.slot().label));
            previous = p.point();
        }
        if (finish != null && !visits.isEmpty()) {
            int back = estimator.estimate(visits.getLast().place().id(), previous, ctx.constraints().returnId(date),
                    finish, scenario).recommended().minutes();
            if (time + back > end) {
                return null;
            }
            total += back;
        }
        return new Schedule(date, visits, stops, total);
    }

    /**
     * 도착한 뒤 실제로 머물기 시작하는 시각(분). 휴무, 운영 시간, 브레이크 타임, 마지막 주문, 시간대,
     * 귀가 전 마감을 확인하고 들를 수 없으면 -1을 돌려준다. 일찍 도착해서 늦게 시작하는 경우는 없다.
     */
    private static int startAt(LocalDate date, Place p, Slot slot, int arrival, int end) {
        int start = earliestStart(date, p, Math.max(arrival, slot.from), end);
        return start >= slot.until ? -1 : start;
    }

    /** 추천과 대안 안내가 같은 영업창과 주문 마감 조건을 사용한다. end는 귀가 이동을 제외한 한계다. */
    static int earliestStart(LocalDate date, Place p, int arrival, int end) {
        if (p.closedDays().contains(date.getDayOfWeek())) {
            return -1;
        }
        int start = arrival;
        if (p.hasOpeningHours() && !p.opens().equals(p.closes())) {
            boolean earlyHours = p.opens().isAfter(p.closes())
                    && start + p.stayMinutes() <= p.closes().toSecondOfDay() / 60
                    && !OpeningHours.afterLastOrder(p, LocalTime.ofSecondOfDay(start * 60L));
            if (!earlyHours) {
                start = Math.max(start, (p.opens().toSecondOfDay() + 59) / 60);
            }
        }
        if (p.breakStart() != null && p.breakEnd() != null && start < p.breakEnd().toSecondOfDay() / 60
                && start + p.stayMinutes() > p.breakStart().toSecondOfDay() / 60) {
            start = p.breakEnd().toSecondOfDay() / 60;
            if (p.hasOpeningHours() && p.opens().isAfter(p.closes()) && start < p.opens().toSecondOfDay() / 60
                    && (start + p.stayMinutes() > p.closes().toSecondOfDay() / 60
                    || OpeningHours.afterLastOrder(p, LocalTime.ofSecondOfDay(start * 60L)))) {
                start = p.opens().toSecondOfDay() / 60;
            }
        }
        if (start < 24 * 60 && OpeningHours.afterLastOrder(p, LocalTime.ofSecondOfDay(start * 60L))) {
            return -1;
        }
        if (start >= 24 * 60 || p.stayMinutes() > end - start || start + p.stayMinutes() >= 24 * 60) {
            return -1;
        }
        int leave = start + p.stayMinutes();
        if (!ItineraryValidator.openDuring(p, LocalTime.ofSecondOfDay(start * 60L), LocalTime.ofSecondOfDay(leave * 60L))) {
            return -1;
        }
        return start;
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
            if (c == PlaceCategory.HOTEL) continue; // 이미 숙소를 예약한 여행이다.
            ctx.places().search(new PlaceQuery(city, c, "", false, 20)).forEach(p -> places.put(p.id(), p));
        }
        return new Pool(places.values().stream().filter(p -> p.category() != PlaceCategory.HOTEL).toList(), preferred);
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
        LUNCH_EARLY(11 * 60, 14 * 60, "점심"),
        DINNER_EARLY(17 * 60 + 30, 20 * 60 + 30, "저녁"),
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
