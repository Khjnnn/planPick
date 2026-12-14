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
    final Map<String, Views.Lookup> locations = new LinkedHashMap<>();
    Views.ManualDraft manual;
    final List<Views.SourceLog> sources = new ArrayList<>();
    final List<Booking> bookings = new ArrayList<>();
    GeoPoint lodging;
    String lodgingName;
    Map<LocalDate, WeatherDay> weather = Map.of();
    AgentRunResult lastRun;
    Status status = Status.DRAFT;
    AgentRunResult confirmedRun;
    LocalDateTime confirmedAt;
    final Map<String, FactCheckResult> factChecks = new LinkedHashMap<>();
    /** 날짜별로 다녀왔거나 건너뛴 장소 id. */
    final Map<Integer, Set<String>> finished = new HashMap<>();

    final Map<Integer, Set<String>> skipped = new HashMap<>();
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
                places.ownPlaces().stream().sorted(java.util.Comparator.comparing(dev.planpick.domain.Place::id)).toList());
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
