package dev.planpick.trip;

import dev.planpick.domain.GeoPoint;
import dev.planpick.geo.CandidateLocator;
import dev.planpick.geo.SourceLocations;
import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.sns.Candidate;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 한 번에 한 링크씩 검색한다. 느린 위치 조회는 사용자의 선택과 일정 변경을 막지 않는다. */
@Component
public final class CandidateLookups {
    private final CandidateLocator locator;
    private final SourceLocations evidence;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), Thread.ofPlatform().daemon().name("candidate-search-", 1).factory());

    public CandidateLookups(CandidateLocator locator, SourceLocations evidence) {
        this.evidence = evidence;
        this.locator = locator;
        workers.allowCoreThreadTimeOut(true);
    }

    @PreDestroy
    void close() {
        workers.shutdownNow();
    }

    private volatile java.util.function.Consumer<TripSession> onUpdate = s -> { };

    /** 검색 결과가 바뀌면 호출한다(여행 잠금 안에서). 재시작해도 결과가 남도록 저장에 쓴다. */
    void onUpdate(java.util.function.Consumer<TripSession> listener) {
        this.onUpdate = listener == null ? s -> { } : listener;
    }

    private record Task(Candidate candidate, Views.Lookup pending) {}

    /** 호출자는 해당 여행의 잠금을 보유해야 한다. */
    void enqueue(TripSession s) {
        if (s.lodging == null) return;
        List<Task> batch = new ArrayList<>();
        for (Candidate c : s.candidates.values()) {
            if (c.sources().isEmpty() || s.locations.containsKey(c.id())
                    || c.placeId() != null && c.placeId().startsWith("pin-")) continue;
            Views.Lookup pending = new Views.Lookup("SEARCHING", List.of());
            s.locations.put(c.id(), pending);
            batch.add(new Task(c, pending));
        }
        if (batch.isEmpty()) return;
        String city = s.request.city();
        String country = s.destination.countryCode();
        GeoPoint lodging = s.lodging;
        try {
            // 사용자가 직접 누른 지도 검색이 이 자동 검색 뒤에 오래 밀리지 않게 한다(A05).
            workers.execute(() -> dev.planpick.geo.GeoPriority.background(() -> lookup(s, batch, city, country, lodging)));
        } catch (RejectedExecutionException e) {
            batch.forEach(t -> finish(s, t, "UNAVAILABLE", List.of()));
        }
    }

    private void lookup(TripSession s, List<Task> batch, String city, String country, GeoPoint origin) {
        try {
            locator.warm(batch.stream().map(t -> t.candidate().name()).toList(), city, country);
        } catch (RuntimeException ignored) {
            // 일괄 조회를 지원하지 않는 지역도 개별 이름이나 주소로 찾을 수 있다.
        }
        for (Task task : batch) {
            Candidate c = task.candidate();
            synchronized (s) {
                if (s.locations.get(c.id()) != task.pending()) continue;
            }
            try {
                var sourcePoint = evidence.locate(c, country, origin);
                List<Location> matches = sourcePoint
                        .map(point -> List.of(locator.refine(point, c.name(), country)))
                        .orElseGet(() -> locator.locate(c.name(), c.areaHint(), clueText(c), city, country, origin.lat(), origin.lon())
                                .stream().filter(Objects::nonNull).limit(3).toList());
                // 현지 상호가 있는 원문 핀은 주소 보완 후 출처 URL이 매장 안내 URL로 바뀔 수도 있다.
                boolean explicitPin = sourcePoint.filter(p -> !p.approximate() && !p.name().equals(p.address()))
                        .isPresent() && c.sources().stream().anyMatch(ref -> !ref.mapUrl().isBlank());
                matches = checkEvidence(c, matches, explicitPin);
                String status = matches.isEmpty() ? "NOT_FOUND"
                        : matches.size() > 1 || matches.getFirst().approximate() ? "CHECK" : "FOUND";
                finish(s, task, status, matches);
            } catch (RuntimeException e) {
                finish(s, task, "UNAVAILABLE", List.of());
            }
        }
    }

    private static final java.util.regex.Pattern OUTSIDE = java.util.regex.Pattern.compile("목적지 밖\\(([^)]+)\\)");

    /** 원문 지도 링크나 시설 주소가 있어도 그 안의 개별 매장을 확정한 것은 아니다. */
    static List<Location> checkEvidence(Candidate c, List<Location> matches, boolean explicitPin) {
        String reason = Objects.toString(c.reason(), "");
        var outside = OUTSIDE.matcher(reason);
        String area = outside.find() ? outside.group(1) : "";
        boolean inside = reason.contains("시설 내 매장");
        // 원문에 직접 찍힌 핀의 현지 상호와 번역명은 문자 차이만으로 충돌로 보지 않는다.
        return matches.stream().map(p -> inside || !p.address().contains(area)
                || !explicitPin && CandidateLocator.conflictingName(c.name(), p) ? p.forReview() : p).toList();
    }

    /** 위치 정렬에만 쓰는 원문 단서. 외부 검색어에는 넣지 않는다. */
    private static String clueText(Candidate c) {
        return String.join(" ", java.util.Objects.toString(c.reason(), ""), java.util.Objects.toString(c.quote(), ""),
                c.feature(), c.tip());
    }

    private void finish(TripSession s, Task task, String status, List<Location> matches) {
        synchronized (s) {
            // 사용자가 이미 위치를 골랐거나 재검색을 시작했으면 뒤늦은 결과는 버린다.
            String id = task.candidate().id();
            if (s.locations.get(id) == task.pending()) {
                s.locations.put(id, new Views.Lookup(status, matches));
                try {
                    onUpdate.accept(s);
                } catch (RuntimeException ignored) {
                    // 저장 실패는 여행 화면의 저장 상태로 알린다. 검색 결과는 메모리에 남는다.
                }
            }
        }
    }
}
