package dev.planpick.trip;

import dev.planpick.agent.ManualPlanner;
import dev.planpick.agent.ValidationReport;
import dev.planpick.geo.GeoSearchService;
import dev.planpick.agent.UsageTally;
import dev.planpick.booking.Booking;
import dev.planpick.booking.TransportType;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.factcheck.FactCheckResult;
import dev.planpick.route.TransportOption;
import dev.planpick.sns.Candidate;

import java.util.List;
import java.util.Map;

/** API 응답 모양. 화면이 바로 그릴 수 있게 이름, 좌표, 시간을 펼쳐 둔다. */
public final class Views {

    private Views() {
    }

    public record TripView(String id, TripRequest request, String scenario, String status,
                           List<Candidate> candidates, List<SourceLog> sources, List<Booking> bookings,
                           LodgingView lodging, ConstraintView constraints, List<WeatherDay> weather,
                           PlanView plan, Map<String, FactCheckResult> factChecks,
                           List<Suggestion> suggestions, String confirmedAt, Destination destination, boolean hasCatalog,
                           Map<String, Lookup> locations, ManualDraft manual, List<Window> windows,
                           // 꼭 갈 곳의 우선순위(후보 id, 먼저 넣을 곳부터). 시간이 부족하면 앞쪽 장소를 먼저 넣는다.
                           List<String> selectionOrder,
                           // 저장 상태: SAVED(디스크 기록), MEMORY(저장 폴더 꺼짐), FAILED(마지막 변경을 기록하지 못함)
                           Storage storage) {
    }

    public record Storage(String state, String message) {}

    public record Lookup(String status, List<GeoSearchService.Location> matches) {}

    public record Window(int dayNo, String date, String start, String end) {}

    public record ManualDraft(List<ManualPlanner.Entry> entries, PlanView plan) {}

    public record SourceLog(String url, String platform, String title, String extractor, int found, String note,
                            String error) {
    }

    /**
     * 하루 일정의 출발점. kind 는 LODGING(숙소), STATION(도착역·공항), PLACE(직접 고른 위치)이고,
     * end 는 당일치기에서 출발점과 다른 곳으로 귀가할 때의 도착점이다.
     */
    public record LodgingView(String name, double lat, double lon, String kind, String label, PointView end) {
        public LodgingView(String name, double lat, double lon) {
            this(name, lat, lon, "LODGING", "숙소", null);
        }
    }

    public record PointView(String name, double lat, double lon) {
    }

    public record ConstraintView(String arrival, String departure, String firstDayStart, String lastDayEnd,
                                 TransportType arrivalMode, TransportType departureMode) {
    }

    public record PlanView(String engine, String status, String message, String summary, List<DayView> days,
                           List<ValidationReport.Issue> errors, List<ValidationReport.Issue> warnings,
                           int turns, int toolCalls, int revisions, UsageTally.Snapshot usage, List<String> trace) {
    }

    public record DayView(int dayNo, String date, String weekday, String theme, WeatherDay weather,
                          List<StopView> stops, LegView fromLodging, LegView toLodging, String windowStart, String windowEnd) {
    }

    public record StopView(int order, String placeId, String name, String category, double lat, double lon,
                           String start, String end, int durationMinutes, String note, boolean indoor,
                           boolean selectedByUser, LegView legToNext) {
    }

    public record LegView(String mode, int minutes, int fareWon, double km, List<TransportOption> options,
                          String kakaoUrl, String googleUrl) {
    }

    /** 일정에 넣지 않은 후보가 어느 날 동선과 가까운지. */
    public record Suggestion(String candidateId, String name, int dayNo, double km) {
    }

    public record SummaryRow(String time, String place, String category, int stayMinutes, String moveToNext,
                             String note, String check, String placeId, String visitDetails) {
    }

    public record SummaryDay(int dayNo, String date, String weekday, String theme, String weather,
                             List<SummaryRow> rows, int walkMinutes, int transitFareWon, int taxiFareWon) {
    }

    public record Summary(String tripId, String city, String confirmedAt, List<SummaryDay> days, ConstraintView flights, LodgingView lodging, Destination destination) {
    }

    public record RetimedStop(String placeId, String name, String plannedStart, String newStart, String newEnd,
                              String status) {
    }

    public record NextStopView(int dayNo, String date, String now, String currentLabel, Double currentLat,
                               Double currentLon, StopView next, LegView leg, String eta, int delayMinutes,
                               List<RetimedStop> remaining, String tip, boolean dayFinished,
                               ReturnView returnTrip) {
    }

    /**
     * 남은 방문 뒤 숙소나 귀가 지점으로 가는 구간. arriveAt 은 날짜까지 담은 도착 예상 시각이다. deadline 은 교통편 준비 여유를 뺀 도착 마감(교통편이 없으면 그날 복귀 시각),
     * late 는 그 마감보다 늦을 때 참이다.
     */
    public record ReturnView(String name, Double lat, Double lon, LegView leg, String eta, String arriveAt, String deadline,
                             String departure, String departureMode, int bufferMinutes, int lateMinutes, boolean late,
                             String message) {
    }
}
