package dev.planpick.agent;

import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.route.TravelEstimator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 사용자가 고른 날짜와 순서를 유지하고 시작 시각을 비워 둔 방문지만 앞 일정에 이어 붙인다. */
public final class ManualPlanner {
    public record Entry(@Min(1) @Max(7) int dayNo, @NotBlank String placeId,
                        LocalTime start, @Min(15) @Max(480) int minutes) {}

    private final TravelEstimator estimator;
    private final ItineraryValidator validator;

    public ManualPlanner(TravelEstimator estimator, ItineraryValidator validator) {
        this.estimator = estimator;
        this.validator = validator;
    }

    public AgentRunResult plan(PlanningContext ctx, List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            throw new IllegalArgumentException("일정표에 방문할 장소를 한 곳 이상 넣어 주세요.");
        }
        List<LocalDate> dates = ctx.dates();
        Map<LocalDate, List<Entry>> byDate = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (Entry entry : entries) {
            if (entry == null || entry.placeId() == null || entry.placeId().isBlank()) {
                throw new IllegalArgumentException("일정표에 넣을 장소를 다시 선택해 주세요.");
            }
            if (entry.dayNo() < 1 || entry.dayNo() > dates.size()) {
                throw new IllegalArgumentException("여행 기간에 포함된 날짜를 선택해 주세요.");
            }
            LocalDate date = dates.get(entry.dayNo() - 1);
            if (!ctx.usable(date)) {
                throw new IllegalArgumentException(entry.dayNo() + "일차는 이동만 가능해요. 다른 날짜로 옮겨 주세요.");
            }
            if (!seen.add(entry.placeId())) {
                throw new IllegalArgumentException("같은 장소가 일정표에 두 번 들어갔어요. 한 번만 넣어 주세요.");
            }
            if (entry.minutes() < 15 || entry.minutes() > 480) {
                throw new IllegalArgumentException("머무는 시간은 15분에서 480분 사이로 입력해 주세요.");
            }
            if (entry.start() != null && (entry.start().getSecond() != 0 || entry.start().getNano() != 0)) {
                throw new IllegalArgumentException("방문 시각을 시와 분으로만 입력해 주세요.");
            }
            byDate.computeIfAbsent(date, key -> new ArrayList<>()).add(entry);
        }

        List<ItineraryDraft.DayPlan> days = new ArrayList<>();
        for (LocalDate date : dates) {
            if (!ctx.usable(date)) continue;
            List<ItineraryDraft.Stop> stops = schedule(ctx, date, byDate.getOrDefault(date, List.of()));
            days.add(new ItineraryDraft.DayPlan(date.toString(), stops.isEmpty() ? "자유 일정" : "직접 만든 일정", stops));
        }
        ItineraryDraft draft = new ItineraryDraft("일정표에 넣은 " + entries.size() + "곳을 선택한 순서대로 배치했어요.", days);
        ValidationReport report = validator.validate(draft, ctx, true);
        return new AgentRunResult(report.ok() ? AgentRunResult.Status.SUCCEEDED : AgentRunResult.Status.NEEDS_REVIEW,
                "manual", draft, report, 0, 0, 0, report.ok(), UsageTally.Snapshot.empty(), List.of(),
                report.ok() ? "직접 만든 일정을 확인했어요." : "일정표에서 방문 날짜나 시각, 머무는 시간을 조정해 주세요.");
    }

    private List<ItineraryDraft.Stop> schedule(PlanningContext ctx, LocalDate date, List<Entry> entries) {
        List<ItineraryDraft.Stop> stops = new ArrayList<>();
        LocalDateTime cursor = date.atTime(ctx.windowStart(date));
        String previousId = TravelConstraints.LODGING_ID;
        GeoPoint previous = ctx.constraints().lodging();
        var scenario = ItineraryValidator.scenario(ctx, ctx.weather().get(date));
        for (Entry entry : entries) {
            Place place = ctx.place(entry.placeId())
                    .orElseThrow(() -> new IllegalArgumentException("장소를 찾을 수 없어요. 후보 목록에서 다시 선택해 주세요."));
            if (!ctx.trip().city().strip().equals(place.city())) {
                throw new IllegalArgumentException(place.name() + "은 다른 여행지에 있어요. 현재 여행지의 후보를 선택해 주세요.");
            }
            LocalDateTime start;
            if (entry.start() != null) {
                // 고정한 시각은 그대로 두고 이동 시간 부족 등은 공통 검증기로 알린다.
                start = date.atTime(entry.start());
            } else {
                int travel = previous == null ? 0 : estimator.estimate(previousId, previous, place.id(), place.point(),
                        scenario).recommended().minutes();
                start = earliest(date, cursor.plusMinutes(travel), place, entry.minutes());
            }
            cursor = start.plusMinutes(entry.minutes());
            if (cursor.toLocalDate().isAfter(date)) {
                throw new IllegalArgumentException(entry.dayNo() + "일차 " + place.name()
                        + " 방문이 자정 전에 끝나지 않아요. 시간을 줄이거나 다른 날짜로 옮겨 주세요.");
            }
            stops.add(new ItineraryDraft.Stop(place.id(), start.toLocalTime().toString(), entry.minutes(), ""));
            previousId = place.id();
            previous = place.point();
        }
        return stops;
    }

    private static LocalDateTime earliest(LocalDate date, LocalDateTime arrival, Place place, int minutes) {
        LocalDateTime start = ceilMinute(arrival);
        if (!place.hasOpeningHours() || place.opens().equals(place.closes())) return afterBreak(date, start, place, minutes);
        // 심야 영업 장소는 새벽 마감 전에 방문을 마칠 수 있으면 저녁까지 기다리지 않는다.
        if (place.opens().isAfter(place.closes()) && !start.plusMinutes(minutes).isAfter(date.atTime(place.closes()))) {
            return start;
        }
        LocalDateTime opening = date.atTime(place.opens());
        start = start.isBefore(opening) ? ceilMinute(opening) : start;
        return afterBreak(date, start, place, minutes);
    }

    /** 브레이크타임에 걸리면 브레이크가 끝난 뒤로 미룬다. */
    private static LocalDateTime afterBreak(LocalDate date, LocalDateTime start, Place place, int minutes) {
        if (place.breakStart() == null || place.breakEnd() == null || !start.toLocalDate().equals(date)) return start;
        LocalDateTime bs = date.atTime(place.breakStart()), be = date.atTime(place.breakEnd());
        return start.isBefore(be) && start.plusMinutes(minutes).isAfter(bs) ? be : start;
    }

    private static LocalDateTime ceilMinute(LocalDateTime time) {
        LocalDateTime minute = time.truncatedTo(ChronoUnit.MINUTES);
        return minute.isBefore(time) ? minute.plusMinutes(1) : minute;
    }
}
