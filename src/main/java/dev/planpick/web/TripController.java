package dev.planpick.web;

import dev.planpick.agent.ManualPlanner.Entry;
import dev.planpick.booking.BookingExtraction;
import dev.planpick.config.ClaudeGateway;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.Place;
import dev.planpick.trip.BookedTrip;
import dev.planpick.trip.TripPlaces;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import dev.planpick.route.MoveScenario;
import dev.planpick.trip.TripService;
import dev.planpick.trip.Views;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TripController {

    static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;

    private final TripService trips;
    private final ClaudeGateway gateway;

    public TripController(TripService trips, ClaudeGateway gateway) {
        this.trips = trips;
        this.gateway = gateway;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("claude", gateway.available(), "places", trips.usesTourApi() ? "tourapi" : "sample",
                "saved", trips.persistent());
    }

    public record CreateTripRequest(@NotNull @Valid TripRequest trip, MoveScenario scenario) {
    }

    @PostMapping("/trips")
    public Views.TripView create(@Valid @RequestBody CreateTripRequest body) {
        return trips.create(body.trip(), body.scenario());
    }

    @PostMapping("/trips/booked")
    public Views.TripView booked(@Valid @RequestBody BookedTrip body) {
        return trips.saveReservations(null, body);
    }

    /** 저장 응답을 못 받았을 때 같은 요청으로 만든 여행이 있는지 확인한다. */
    @GetMapping("/trips/created/{requestId}")
    public Map<String, String> created(@PathVariable String requestId) {
        return trips.createdBy(requestId).map(id -> Map.of("id", id))
                .orElseThrow(() -> new TripService.NotFoundException("아직 만들어진 여행이 없어요."));
    }

    @PutMapping("/trips/{id}/reservations")
    public Views.TripView reservations(@PathVariable String id, @Valid @RequestBody BookedTrip body) {
        return trips.saveReservations(id, body);
    }

    @PostMapping(value = "/bookings/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BookingExtraction preview(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("5MB 이하의 예약 이미지를 선택해 주세요.");
        }
        return trips.previewBooking(file.getBytes(), file.getContentType());
    }

    @GetMapping("/trips/{id}/places")
    public List<Place> places(@PathVariable String id, @RequestParam(defaultValue = "") String keyword) {
        return trips.searchPlaces(id, keyword);
    }

    @PostMapping("/trips/{id}/places")
    public Views.TripView addPlace(@PathVariable String id, @Valid @RequestBody TripPlaces.Input body) {
        return trips.addPlace(id, body);
    }

    public record PriorityBody(@NotNull List<String> order) {
    }

    @PutMapping("/trips/{id}/priority")
    public Views.TripView priority(@PathVariable String id, @Valid @RequestBody PriorityBody body) {
        return trips.setPriority(id, body.order());
    }

    @PostMapping("/trips/{id}/places/{placeId}")
    public Views.TripView pick(@PathVariable String id, @PathVariable String placeId) {
        return trips.pickPlace(id, placeId);
    }

    @GetMapping("/trips/{id}")
    public Views.TripView get(@PathVariable String id) {
        return trips.get(id);
    }

    @GetMapping("/trips")
    public List<dev.planpick.trip.TripSnapshot.Summary> list() {
        return trips.list();
    }

    @PostMapping("/trips/{id}/copy")
    public Views.TripView copy(@PathVariable String id) {
        return trips.copy(id);
    }

    @GetMapping(value = "/trips/{id}/backup.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> backup(@PathVariable String id) throws IOException {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"planpick-" + id + ".json\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body(trips.export(id).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping(value = "/trips/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Views.TripView restore(@RequestBody(required = false) String json) {
        if (json != null && json.length() > 5_000_000) throw new IllegalArgumentException("백업 파일이 너무 커요.");
        return trips.importTrip(json);
    }

    /** 저장 폴더에 쓰지 못한 변경을 다시 저장한다. */
    @PostMapping("/trips/{id}/save")
    public Views.TripView save(@PathVariable String id) {
        return trips.retrySave(id);
    }

    @PutMapping("/trips/{id}/scenario")
    public Views.TripView scenario(@PathVariable String id, @RequestBody Map<String, String> body) {
        MoveScenario scenario;
        try {
            scenario = MoveScenario.valueOf(body.getOrDefault("scenario", "BALANCED"));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("이동 방식을 목록에서 다시 골라 주세요.");
        }
        return trips.setScenario(id, scenario);
    }

    public record SourceRequest(String url, String pastedText) {
    }

    @PostMapping("/trips/{id}/sources")
    public Views.TripView addSource(@PathVariable String id, @RequestBody SourceRequest body) {
        if ((body.url() == null || body.url().isBlank()) && (body.pastedText() == null || body.pastedText().isBlank())) {
            throw new IllegalArgumentException("링크나 글을 넣어 주세요.");
        }
        return trips.addSource(id, body.url(), body.pastedText());
    }

    @GetMapping("/trips/{id}/locations")
    public Map<String, Views.Lookup> locations(@PathVariable String id) {
        return trips.locations(id);
    }

    public record ManualRequest(@NotNull List<@NotNull @Valid Entry> entries, boolean apply) {}

    @PutMapping("/trips/{id}/manual")
    public Views.TripView manual(@PathVariable String id, @Valid @RequestBody ManualRequest request) {
        return trips.manual(id, request.entries(), request.apply());
    }

    @PutMapping("/trips/{id}/candidates/{candidateId}/selection")
    public Views.TripView select(@PathVariable String id, @PathVariable String candidateId,
                                 @RequestBody Map<String, Boolean> body) {
        return trips.select(id, candidateId, Boolean.TRUE.equals(body.get("selected")));
    }

    @PostMapping(value = "/trips/{id}/bookings/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Views.TripView bookingImage(@PathVariable String id, @RequestParam("file") MultipartFile file)
            throws IOException {
        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("이미지는 5MB 까지 올릴 수 있어요.");
        }
        return trips.addBookingImage(id, file.getBytes(), file.getContentType());
    }

    @PostMapping("/trips/{id}/bookings")
    public Views.TripView bookingManual(@PathVariable String id, @RequestBody BookingExtraction body) {
        return trips.addBookingManual(id, body);
    }

    @DeleteMapping("/trips/{id}/bookings/{bookingId}")
    public Views.TripView removeBooking(@PathVariable String id, @PathVariable String bookingId) {
        return trips.removeBooking(id, bookingId);
    }

    public record LodgingRequest(double lat, double lon, String name) {
    }

    @PutMapping("/trips/{id}/lodging")
    public Views.TripView lodging(@PathVariable String id, @RequestBody LodgingRequest body) {
        return trips.setLodging(id, body.lat(), body.lon(), body.name());
    }

    @PostMapping("/trips/{id}/plan")
    public Views.TripView plan(@PathVariable String id, @RequestParam(defaultValue = "auto") String engine) {
        return trips.plan(id, engine);
    }

    @PostMapping("/trips/{id}/fact-check")
    public Views.TripView factCheck(@PathVariable String id) {
        return trips.factCheck(id);
    }

    @PostMapping("/trips/{id}/confirm")
    public Views.TripView confirm(@PathVariable String id) {
        return trips.confirm(id);
    }

    @DeleteMapping("/trips/{id}/confirm")
    public Views.TripView unconfirm(@PathVariable String id) {
        return trips.unconfirm(id);
    }

    @GetMapping("/trips/{id}/summary")
    public Views.Summary summary(@PathVariable String id) {
        return trips.summary(id);
    }

    @GetMapping("/trips/{id}/summary.csv")
    public ResponseEntity<byte[]> summaryCsv(@PathVariable String id) {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"planpick-" + id + ".csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(trips.summaryCsv(id).getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping(value = "/trips/{id}/summary.md", produces = "text/markdown;charset=UTF-8")
    public String summaryMarkdown(@PathVariable String id) {
        return trips.summaryMarkdown(id);
    }

    @GetMapping("/trips/{id}/days/{dayNo}/next")
    public Views.NextStopView next(@PathVariable String id, @PathVariable int dayNo,
                                   @RequestParam(required = false) String now,
                                   @RequestParam(required = false) String date,
                                   @RequestParam(required = false) Double lat,
                                   @RequestParam(required = false) Double lon) {
        return trips.next(id, dayNo, parseDate(date), parse(now), lat, lon);
    }

    public record MarkRequest(String now, Double lat, Double lon, boolean skipped, String date) {
    }

    @PostMapping("/trips/{id}/days/{dayNo}/stops/{placeId}/done")
    public Views.NextStopView done(@PathVariable String id, @PathVariable int dayNo, @PathVariable String placeId,
                                   @RequestBody(required = false) MarkRequest body) {
        MarkRequest b = body == null ? new MarkRequest(null, null, null, false, null) : body;
        return trips.markStop(id, dayNo, placeId, parseDate(b.date()), parse(b.now()), b.lat(), b.lon(), b.skipped());
    }

    @DeleteMapping("/trips/{id}/days/{dayNo}/progress")
    public Views.NextStopView reset(@PathVariable String id, @PathVariable int dayNo) {
        return trips.resetDay(id, dayNo);
    }

    private static LocalTime parse(String now) {
        return now == null || now.isBlank() ? null : LocalTime.parse(now);
    }

    private static LocalDate parseDate(String date) {
        return date == null || date.isBlank() ? null : LocalDate.parse(date);
    }
}
