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

/** 여행 하나의 작업 상태. 데모라 메모리에만 둔다. 변경은 TripService 가 이 객체를 잠그고 한다. */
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
}
