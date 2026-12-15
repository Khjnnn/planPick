package dev.planpick.trip;

import dev.planpick.agent.AgentRunResult;
import dev.planpick.booking.Booking;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.factcheck.FactCheckResult;
import dev.planpick.route.MoveScenario;
import dev.planpick.place.PlaceProvider;
import dev.planpick.sns.Candidate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 여행 하나의 작업 상태. 변경은 TripService 가 이 객체를 잠그고 하고, 저장소가 있으면 변경 뒤 디스크에도 남긴다. */
public class TripSession {

    public enum Status {
        DRAFT, PLANNED, CONFIRMED
    }

    final String id;
    final TripPlaces places;
    Destination destination;
    TripRequest request;
    long revision;
    MoveScenario scenario;
    final Map<String, Candidate> candidates = new LinkedHashMap<>();
    /** 꼭 갈 곳을 고른 순서. 앞에 있을수록 일정에 넣을 우선순위가 높다. */
    final List<String> selectionOrder = new ArrayList<>();
    final Map<String, Views.Lookup> locations = new LinkedHashMap<>();
    Views.ManualDraft manual;
    final List<Views.SourceLog> sources = new ArrayList<>();
    final List<Booking> bookings = new ArrayList<>();
    /** 하루 일정의 출발점. 이름은 호환을 위해 lodging 이지만 역이나 직접 고른 위치일 수 있다. */
    GeoPoint lodging;
    String lodgingName;
    TripBase.Kind baseKind = TripBase.Kind.LODGING;
    /** 당일치기에서 출발점과 다른 곳으로 귀가할 때의 도착점. */
    GeoPoint finish;
    String finishName;

    boolean hasLodgingBase() {
        return baseKind == TripBase.Kind.LODGING;
    }

    /** 사용자에게 보여 줄 출발점 이름. */
    String baseName() {
        return lodgingName == null || lodgingName.isBlank() ? TripBase.label(baseKind) : lodgingName;
    }
    Map<LocalDate, WeatherDay> weather = Map.of();
    AgentRunResult lastRun;
    Status status = Status.DRAFT;
    AgentRunResult confirmedRun;
    LocalDateTime confirmedAt;
    final Map<String, FactCheckResult> factChecks = new LinkedHashMap<>();
    /** 날짜별로 다녀왔거나 건너뛴 장소 id. */
    final Map<Integer, Set<String>> finished = new HashMap<>();

    final Map<Integer, Set<String>> skipped = new HashMap<>();
    /** 이 여행을 만든 저장 요청(없으면 null). */
    TripSnapshot.CreateRequest createRequest;
    /** 마지막 저장이 실패했으면 그 안내. 화면에 저장 안 됨을 알리고 다시 저장하거나 백업 받게 한다. */
    String saveError;
    /** 마지막으로 디스크에 쓴 시각. 목록 정렬에 쓴다. */
    java.time.Instant updatedAt = java.time.Instant.now();

    void requireEditable() {
        if (status == Status.CONFIRMED) {
            throw new IllegalStateException("먼저 일정 확정을 풀어 주세요.");
        }
    }

    void invalidatePlan() {
        requireEditable();
        revision++;
        lastRun = null;
        status = Status.DRAFT;
        factChecks.clear();
        finished.clear();
        skipped.clear();
    }

    void checkRevision(long expected) {
        if (revision != expected) {
            throw new IllegalStateException("처리 중 여행 정보가 바뀌었어요. 새로고침하고 다시 시도해 주세요.");
        }
    }

    TripSession(String id, TripRequest request, MoveScenario scenario, PlaceProvider places, Destination destination) {
        this.destination = destination;
        this.places = new TripPlaces(places, request.city(), destination);
        this.id = id;
        this.request = request;
        this.scenario = scenario;
    }

    Set<String> finishedOn(int dayNo) {
        return finished.computeIfAbsent(dayNo, d -> new HashSet<>());
    }

    TripSnapshot snapshot() {
        return new TripSnapshot(TripSnapshot.CURRENT, id, java.time.Instant.now(), request, destination, revision,
                scenario, List.copyOf(candidates.values()), new LinkedHashMap<>(locations), manual,
                List.copyOf(sources), List.copyOf(bookings), lodging, lodgingName, new java.util.TreeMap<>(weather), lastRun, status,
                confirmedRun, confirmedAt, new LinkedHashMap<>(factChecks), copy(finished), copy(skipped),
                places.ownPlaces().stream().sorted(java.util.Comparator.comparing(dev.planpick.domain.Place::id)).toList(),
                TripBase.of(baseKind, finish, finishName), storedSelectionOrder(), createRequest);
    }

    /** 선택이 풀린 후보는 빼고, 다른 경로로 새로 선택된 후보는 뒤에 붙인다. */
    List<String> selectionOrder() {
        selectionOrder.removeIf(id -> !candidates.containsKey(id) || !candidates.get(id).selected());
        candidates.values().stream().filter(Candidate::selected).map(Candidate::id)
                .filter(id -> !selectionOrder.contains(id)).forEach(selectionOrder::add);
        return List.copyOf(selectionOrder);
    }

    /** 방금 고른 후보를 우선순위 맨 뒤로 보낸다. */
    void markSelected(String candidateId) {
        selectionOrder();
        selectionOrder.remove(candidateId);
        selectionOrder.add(candidateId);
    }

    private List<String> storedSelectionOrder() {
        List<String> order = selectionOrder();
        List<String> listed = candidates.values().stream().filter(Candidate::selected).map(Candidate::id).toList();
        return order.equals(listed) ? null : order;
    }

    static TripSession restore(TripSnapshot snap, PlaceProvider catalog) {
        TripSession s = new TripSession(snap.id(), snap.request(), snap.scenario() == null ? MoveScenario.BALANCED
                : snap.scenario(), catalog, snap.destination());
        s.revision = snap.revision();
        if (snap.savedAt() != null) s.updatedAt = snap.savedAt();
        if (snap.candidates() != null) snap.candidates().forEach(c -> s.candidates.put(c.id(), c));
        if (snap.locations() != null) s.locations.putAll(snap.locations());
        s.manual = snap.manual();
        if (snap.sources() != null) s.sources.addAll(snap.sources());
        if (snap.bookings() != null) s.bookings.addAll(snap.bookings());
        s.lodging = snap.lodging();
        s.lodgingName = snap.lodgingName();
        if (snap.base() != null) {
            s.baseKind = snap.base().kind();
            s.finish = snap.base().finish();
            s.finishName = snap.base().finishName();
        }
        if (snap.selectionOrder() != null) s.selectionOrder.addAll(snap.selectionOrder());
        s.createRequest = snap.createRequest();
        // 저장 당시 진행 중이던 위치 검색은 다시 시작될 때까지 끝나지 않는다. 끝없는 대기 대신 재시도 상태로 둔다.
        s.locations.replaceAll((key, lookup) -> lookup != null && "SEARCHING".equals(lookup.status())
                ? new Views.Lookup("INTERRUPTED", List.of()) : lookup);
        s.weather = snap.weather() == null ? Map.of() : Map.copyOf(snap.weather());
        s.lastRun = snap.lastRun();
        s.status = snap.status() == null ? Status.DRAFT : snap.status();
        s.confirmedRun = snap.confirmedRun();
        s.confirmedAt = snap.confirmedAt();
        if (snap.factChecks() != null) s.factChecks.putAll(snap.factChecks());
        if (snap.finished() != null) snap.finished().forEach((k, v) -> s.finished.put(k, new HashSet<>(v)));
        if (snap.skipped() != null) snap.skipped().forEach((k, v) -> s.skipped.put(k, new HashSet<>(v)));
        if (snap.ownPlaces() != null) snap.ownPlaces().forEach(s.places::save);
        return s;
    }

    private static Map<Integer, Set<String>> copy(Map<Integer, Set<String>> source) {
        Map<Integer, Set<String>> out = new java.util.TreeMap<>();
        source.forEach((k, v) -> out.put(k, new java.util.TreeSet<>(v)));
        return out;
    }
}
