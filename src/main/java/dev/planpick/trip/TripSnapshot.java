package dev.planpick.trip;

import dev.planpick.agent.AgentRunResult;
import dev.planpick.booking.Booking;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.factcheck.FactCheckResult;
import dev.planpick.route.MoveScenario;
import dev.planpick.sns.Candidate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 디스크에 남기는 여행 한 건. 필드를 지우거나 이름을 바꾸면 version 을 올리고 읽기 쪽에서 옛 형식을 받는다. */
public record TripSnapshot(int version, String id, Instant savedAt, TripRequest request, Destination destination,
                           long revision, MoveScenario scenario, List<Candidate> candidates,
                           Map<String, Views.Lookup> locations, Views.ManualDraft manual,
                           List<Views.SourceLog> sources, List<Booking> bookings, GeoPoint lodging, String lodgingName,
                           Map<LocalDate, WeatherDay> weather, AgentRunResult lastRun, TripSession.Status status,
                           AgentRunResult confirmedRun, LocalDateTime confirmedAt,
                           Map<String, FactCheckResult> factChecks, Map<Integer, Set<String>> finished,
                           Map<Integer, Set<String>> skipped, List<Place> ownPlaces,
                           @com.fasterxml.jackson.annotation.JsonInclude(
                                   com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) TripBase base,
                           // 꼭 갈 곳을 고른 순서(우선순위). 후보 목록 순서와 같으면 남기지 않아 예전 파일과 같은 모양을 유지한다.
                           @com.fasterxml.jackson.annotation.JsonInclude(
                                   com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<String> selectionOrder,
                           // 이 여행을 만든 저장 요청. 응답이 끊겨 같은 요청을 다시 보내도 재시작 뒤까지 여행을 한 번만 만든다.
                           @com.fasterxml.jackson.annotation.JsonInclude(
                                   com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) CreateRequest createRequest) {
    public static final int CURRENT = 1;

    /** 새 여행 저장 요청 id, 입력 지문, 받은 시각. */
    public record CreateRequest(String id, String fingerprint, Instant at) {}

    /** 목록 화면용 요약. */
    public record Summary(String id, String city, String countryCode, LocalDate startDate, LocalDate endDate,
                          String lodgingName, String status, int candidates, Instant savedAt) {}

    Summary summary(Instant updatedAt) {
        return new Summary(id, request.city(), destination.countryCode(), request.startDate(), request.startDate().plusDays(request.days() - 1),
                lodgingName, status.name(), candidates == null ? 0 : candidates.size(), updatedAt);
    }

    TripSnapshot withoutSavedAt() {
        return new TripSnapshot(version, id, null, request, destination, revision, scenario, candidates, locations,
                manual, sources, bookings, lodging, lodgingName, weather, lastRun, status, confirmedRun, confirmedAt,
                factChecks, finished, skipped, ownPlaces, base, selectionOrder, createRequest);
    }

    TripSnapshot withId(String newId, Instant at) {
        return new TripSnapshot(version, newId, at, request, destination, revision, scenario, candidates, locations,
                manual, sources, bookings, lodging, lodgingName, weather, lastRun, status, confirmedRun, confirmedAt,
                factChecks, finished, skipped, ownPlaces, base, selectionOrder, createRequest);
    }
}
