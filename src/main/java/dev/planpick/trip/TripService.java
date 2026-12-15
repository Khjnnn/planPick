package dev.planpick.trip;

import dev.planpick.agent.AgentRunResult;
import dev.planpick.agent.BaselinePlanner;
import dev.planpick.agent.ItineraryDraft;
import dev.planpick.agent.ItineraryValidator;
import dev.planpick.agent.ManualPlanner;
import dev.planpick.agent.PlannerAgent;
import dev.planpick.agent.PlanningContext;
import dev.planpick.agent.TravelConstraints;
import dev.planpick.booking.Booking;
import dev.planpick.booking.BookingExtraction;
import dev.planpick.booking.BookingMapper;
import dev.planpick.booking.BookingReader;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.OpeningHours;
import dev.planpick.domain.Place;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.factcheck.FactCheckResult;
import dev.planpick.factcheck.FactCheckService;
import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.place.PlaceProvider;
import dev.planpick.place.PlaceQuery;
import dev.planpick.place.TourApiPlaceProvider;
import dev.planpick.route.DeepLinks;
import dev.planpick.route.Distance;
import dev.planpick.route.LegEstimate;
import dev.planpick.route.MoveScenario;
import dev.planpick.route.TransportMode;
import dev.planpick.route.TransportOption;
import dev.planpick.route.TravelEstimator;
import dev.planpick.sns.Candidate;
import dev.planpick.sns.CandidateResolver;
import dev.planpick.sns.ExtractedPlaces;
import dev.planpick.sns.PlaceExtractor;
import dev.planpick.sns.SourceReader;
import dev.planpick.sns.SourceText;
import dev.planpick.sns.StructuredPlaces;
import dev.planpick.weather.WeatherProvider;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 화면 흐름(만들기, 후보 모으기, 일정 짜기, 확정, 여행 중 안내)을 묶는 서비스. */
public class TripService {

    private final Map<String, TripSession> trips = new ConcurrentHashMap<>();
    /**
     * 새 여행 저장 요청 id 와 만든 여행. 여행 파일에도 요청 id 를 남겨 재시작 뒤 다시 채운다.
     * 최근 {@value #REQUEST_DAYS}일, 최대 {@value #REQUEST_LIMIT}건만 기억하고 오래된 것부터 잊는다.
     */
    private final Map<String, Created> createdByRequest = new java.util.LinkedHashMap<>();
    static final int REQUEST_DAYS = 7;
    static final int REQUEST_LIMIT = 1000;
    static final String SAVE_FAILED = "변경 내용을 저장 폴더에 쓰지 못했어요. 화면과 서버에는 남아 있지만 서버를 다시 켜면 사라질 수 있어요. "
            + "다시 저장을 누르거나 백업 파일을 받아 두세요.";

    /** 저장 요청으로 만든 여행. tripId 가 null 이면 아직 만드는 중이다. */
    private record Created(String tripId, String fingerprint, java.time.Instant at) {}
    private final PlaceProvider places;
    private final WeatherProvider weatherProvider;
    private final SourceReader reader;
    private final Supplier<PlaceExtractor> extractor;
    private final CandidateResolver resolver;
    private final CandidateLookups lookups;
    private final ManualPlanner manualPlanner;
    private final Supplier<Optional<BookingReader>> bookingReader;
    private final PlannerAgent agent;
    private final BaselinePlanner baseline;
    private final ItineraryValidator validator;
    private final TravelEstimator estimator;
    private final FactCheckService factCheck;

    public TripService(PlaceProvider places, WeatherProvider weatherProvider, SourceReader reader,
                       Supplier<PlaceExtractor> extractor, CandidateResolver resolver,
                       Supplier<Optional<BookingReader>> bookingReader, PlannerAgent agent, BaselinePlanner baseline,
                       ItineraryValidator validator, TravelEstimator estimator, FactCheckService factCheck, CandidateLookups lookups) {
        this.places = places;
        this.weatherProvider = weatherProvider;
        this.reader = reader;
        this.extractor = extractor;
        this.resolver = resolver;
        this.lookups = lookups;
        this.manualPlanner = new ManualPlanner(estimator, validator);
        this.bookingReader = bookingReader;
        this.agent = agent;
        this.baseline = baseline;
        this.validator = validator;
        this.estimator = estimator;
        this.factCheck = factCheck;
        if (lookups != null) lookups.onUpdate(this::persist);
    }

    private TripStore store;

    /** 저장소를 붙이고 저장된 여행을 불러온다. 읽지 못한 파일은 건너뛰되 지우지 않는다. */
    public int useStore(TripStore store) {
        this.store = store;
        if (store == null) return 0;
        int loaded = 0;
        for (TripSnapshot snap : store.loadAll()) {
            try {
                TripSession s = TripSession.restore(snap, places);
                TripSession current = trips.putIfAbsent(snap.id(), s);
                remember(current == null ? s : current);
                loaded++;
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(TripService.class)
                        .warn("여행 {} 을 복원하지 못했어요: {}", snap.id(), e.toString());
            }
        }
        return loaded;
    }

    public boolean persistent() {
        return store != null;
    }

    /** 호출자는 여행 잠금을 보유한다. 결과를 세션에 남겨 화면이 저장 실패를 성공처럼 보여 주지 않게 한다. */
    private TripStore.SaveResult persist(TripSession s) {
        if (store == null) return null;
        TripSnapshot snap = s.snapshot();
        TripStore.SaveResult result = store.store(snap);
        if (result == TripStore.SaveResult.WRITTEN) s.updatedAt = snap.savedAt();
        if (result == TripStore.SaveResult.CONFLICT) {
            s.saveError = "저장된 파일이 외부에서 변경되어 덮어쓰지 않았어요. 현재 여행을 백업한 뒤 서버를 다시 켜고, "
                    + "백업을 새 여행으로 가져와 두 내용을 비교해 주세요.";
            return TripStore.SaveResult.FAILED;
        }
        s.saveError = result == TripStore.SaveResult.FAILED ? SAVE_FAILED : null;
        return result;
    }

    /** 저장 실패 뒤 다시 저장한다. 실패하면 응답에도 실패로 남는다. */
    public Views.TripView retrySave(String id) {
        TripSession s = session(id);
        synchronized (s) {
            return view(s);
        }
    }

    /** 시험용: 현재 여행 상태. */
    TripSnapshot sessionSnapshot(String id) {
        TripSession s = session(id);
        synchronized (s) {
            return s.snapshot();
        }
    }

    /** 시험용: 서버 재시작처럼 메모리의 저장 요청 기록을 비운다. */
    void forgetRequestsForTest() {
        synchronized (createdByRequest) {
            createdByRequest.clear();
        }
    }

    // ---------- 저장 요청 기록 ----------

    private void remember(TripSession s) {
        TripSnapshot.CreateRequest r = s.createRequest;
        if (r == null || r.id() == null || r.at() == null) return;
        synchronized (createdByRequest) {
            if (expired(r.at())) return;
            createdByRequest.put(r.id(), new Created(s.id, r.fingerprint(), r.at()));
            trimRequests();
        }
    }

    private static boolean expired(java.time.Instant at) {
        return at.isBefore(java.time.Instant.now().minus(java.time.Duration.ofDays(REQUEST_DAYS)));
    }

    private void trimRequests() {
        createdByRequest.values().removeIf(c -> c.tripId() != null && expired(c.at()));
        var it = createdByRequest.entrySet().iterator();
        while (createdByRequest.size() > REQUEST_LIMIT && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    /** 같은 요청 id 로 다른 내용을 보냈다. 기존 여행을 고칠지, 새 여행을 만들지 사용자가 고른다. */
    public static class RequestChangedException extends RuntimeException {
        private final String existingId;

        RequestChangedException(String existingId) {
            super("응답을 받기 전에 이 저장 요청으로 여행이 이미 만들어졌어요. 그 여행에 지금 입력을 반영할지, 새 여행으로 따로 만들지 골라 주세요.");
            this.existingId = existingId;
        }

        public String existingId() {
            return existingId;
        }
    }

    // ---------- 목록 · 복사 · 백업 ----------

    public List<TripSnapshot.Summary> list() {
        return trips.values().stream().map(s -> {
                    synchronized (s) {
                        return s.snapshot().summary(s.updatedAt);
                    }
                })
                .sorted(java.util.Comparator.comparing(TripSnapshot.Summary::savedAt).reversed()).toList();
    }

    /** 원본은 그대로 두고 새 id 로 복제한다. 복사본은 확정과 여행 중 기록을 비운 상태로 시작한다. */
    public Views.TripView copy(String id) {
        TripSession source = session(id);
        TripSnapshot snap;
        synchronized (source) {
            snap = source.snapshot();
        }
        TripSession s = TripSession.restore(snap.withId(UUID.randomUUID().toString(), java.time.Instant.now()), places);
        if (s.status == TripSession.Status.CONFIRMED) s.status = TripSession.Status.PLANNED;
        s.createRequest = null;
        s.confirmedRun = null;
        s.confirmedAt = null;
        s.finished.clear();
        s.skipped.clear();
        trips.put(s.id, s);
        synchronized (s) {
            return view(s);
        }
    }

    public String export(String id) throws java.io.IOException {
        TripSession s = session(id);
        synchronized (s) {
            return (store != null ? store : new TripStore(java.nio.file.Path.of("."),
                    new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules())).write(s.snapshot());
        }
    }

    /** 백업 파일을 새 여행으로 들인다. 같은 id 가 있어도 덮어쓰지 않고 새 id 를 준다. */
    public Views.TripView importTrip(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("백업 파일 내용이 비어 있어요. PlanPick 에서 받은 .json 파일을 골라 주세요.");
        }
        TripStore parser = store != null ? store : new TripStore(java.nio.file.Path.of("."),
                new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());
        TripSnapshot snap;
        try {
            snap = parser.parse(json);
        } catch (java.io.IOException | RuntimeException e) {
            throw new IllegalArgumentException("백업 파일 형식을 읽지 못했어요. 파일이 손상됐거나 PlanPick 백업이 아니에요.");
        }
        if (snap == null || snap.request() == null || snap.destination() == null) {
            throw new IllegalArgumentException("여행 정보가 없는 백업 파일이에요.");
        }
        if (snap.version() < 0 || snap.version() > TripSnapshot.CURRENT) {
            throw new IllegalArgumentException("이 버전의 PlanPick 이 읽을 수 없는 백업 파일이에요(형식 " + snap.version()
                    + "). 앱을 최신으로 바꾼 뒤 다시 가져와 주세요.");
        }
        // 손으로 고친 백업이 저장소에 들어가 나중에 일정 계산을 깨지 않도록 기본 값을 먼저 확인한다.
        Destination d = snap.destination();
        if (d.countryCode() == null || !d.countryCode().matches("[A-Z]{2}") || d.lat() == null || d.lon() == null) {
            throw new IllegalArgumentException("백업 파일의 여행지 정보가 올바르지 않아요.");
        }
        try {
            d.zone();
            d.center();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("백업 파일의 여행지 시간대나 위치가 올바르지 않아요.");
        }
        var r = snap.request();
        if (r.startDate() == null || r.days() < 1 || r.days() > 7 || r.dayStart() == null || r.dayEnd() == null
                || !r.dayStart().isBefore(r.dayEnd())) {
            throw new IllegalArgumentException("백업 파일의 여행 날짜 정보가 올바르지 않아요.");
        }
        if (snap.status() == TripSession.Status.CONFIRMED && (snap.confirmedRun() == null || snap.confirmedRun().draft() == null)) {
            throw new IllegalArgumentException("확정된 여행인데 확정 일정이 빠진 백업 파일이에요. 원본 여행에서 백업을 다시 받아 주세요.");
        }
        if (snap.status() == TripSession.Status.PLANNED && snap.lastRun() == null) {
            throw new IllegalArgumentException("일정이 있다고 표시됐지만 일정 내용이 빠진 백업 파일이에요.");
        }
        checkImportedBase(snap);
        TripSession s;
        try {
            s = TripSession.restore(snap.withId(UUID.randomUUID().toString(), java.time.Instant.now()), places);
            s.createRequest = null;
            // 등록하기 전에 화면·요약을 미리 만들어 본다. 200 으로 받아 놓고 나중에 요약이 500 으로 깨지지 않게 한다.
            synchronized (s) {
                render(s);
                if (s.status == TripSession.Status.CONFIRMED) summaryOf(s);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("백업 파일의 일정 정보가 손상돼 불러올 수 없어요. 원본 여행에서 백업을 다시 받아 주세요.");
        }
        trips.put(s.id, s);
        synchronized (s) {
            return view(s);
        }
    }

    // ---------- 만들기 ----------

    public Views.TripView create(TripRequest request, MoveScenario scenario) {
        Destination destination = Destination.fromCatalog(request.city(), places);
        if (!request.dayStart().isBefore(request.dayEnd())) {
            throw new IllegalArgumentException("하루 종료 시각은 시작 시각보다 늦어야 해요.");
        }
        TripSession s = new TripSession(UUID.randomUUID().toString(), request,
                scenario == null ? MoveScenario.BALANCED : scenario, places, destination);
        s.weather = loadWeather(request, destination.center(), destination.zone());
        trips.put(s.id, s);
        return view(s);
    }

    public boolean usesTourApi() {
        return places instanceof TourApiPlaceProvider;
    }

    /** 도착·출발과 숙소를 한 번에 검증하고 교체한다. 실패하면 이전 예약과 일정이 남는다. */
    public Views.TripView saveReservations(String id, BookedTrip input) {
        TripRequest request = input.request();
        Destination destination = input.destination() == null
                ? Destination.fromCatalog(request.city(), places) : input.destination();
        ZoneId zone = destination.zone();
        GeoPoint point = Destination.checkedPoint(destination.center(), input.lat(), input.lon(), input.confirmDistance());
        GeoPoint finish = input.hasEnd()
                ? Destination.checkedPoint(destination.center(), input.endLat(), input.endLon(), input.confirmDistance())
                : null;
        String requestId = id == null && input.requestId() != null && !input.requestId().isBlank()
                ? input.requestId().strip() : null;
        String newId = UUID.randomUUID().toString();
        String fingerprint = requestId == null ? null : input.fingerprint();
        if (requestId != null) {
            Created prior;
            synchronized (createdByRequest) {
                prior = createdByRequest.get(requestId);
                if (prior != null && prior.tripId() != null && (expired(prior.at()) || !trips.containsKey(prior.tripId()))) {
                    createdByRequest.remove(requestId);
                    prior = null;
                }
                if (prior == null) {
                    createdByRequest.put(requestId, new Created(null, fingerprint, java.time.Instant.now()));
                    trimRequests();
                }
            }
            if (prior != null) {
                if (prior.tripId() == null) {
                    throw new IllegalStateException("같은 저장 요청을 아직 처리하고 있어요. 잠시 뒤 내 여행에서 확인해 주세요.");
                }
                if (!prior.fingerprint().equals(fingerprint)) {
                    throw new RequestChangedException(prior.tripId());
                }
                TripSession existing = trips.get(prior.tripId());
                synchronized (existing) {
                    return view(existing);
                }
            }
        }
        try {
            Views.TripView view = saveReservations(id, input, request, destination, zone, point, finish, newId,
                    requestId == null ? null : new TripSnapshot.CreateRequest(requestId, fingerprint, java.time.Instant.now()));
            if (requestId != null) {
                synchronized (createdByRequest) {
                    createdByRequest.put(requestId, new Created(newId, fingerprint, java.time.Instant.now()));
                }
            }
            return view;
        } catch (RuntimeException e) {
            if (requestId != null) {
                synchronized (createdByRequest) {
                    Created pending = createdByRequest.get(requestId);
                    if (pending != null && pending.tripId() == null) createdByRequest.remove(requestId);
                }
            }
            throw e;
        }
    }

    /** 이미 같은 요청으로 만든 여행이 있으면 그 id. 시간 초과 뒤 새로고침해도 만든 여행을 다시 열 수 있다. */
    public java.util.Optional<String> createdBy(String requestId) {
        if (requestId == null) return java.util.Optional.empty();
        Created c;
        synchronized (createdByRequest) {
            c = createdByRequest.get(requestId.strip());
        }
        return java.util.Optional.ofNullable(c == null || expired(c.at()) ? null : c.tripId()).filter(trips::containsKey);
    }

    private Views.TripView saveReservations(String id, BookedTrip input, TripRequest request, Destination destination,
                                            ZoneId zone, GeoPoint point, GeoPoint finish, String newId,
                                            TripSnapshot.CreateRequest created) {
        List<Booking> bookings = input.bookings();
        MoveScenario scenario = input.scenario() == null ? MoveScenario.BALANCED : input.scenario();
        TripSession s = id == null ? new TripSession(newId, request, scenario, places, destination) : session(id);
        long revision;
        synchronized (s) {
            s.requireEditable();
            if (!request.city().equals(s.request.city()) || !destination.countryCode().equals(s.destination.countryCode())) {
                throw new IllegalArgumentException("도시를 바꾸려면 새 여행을 시작해 주세요.");
            }
            revision = s.revision;
        }
        Map<LocalDate, WeatherDay> weather = loadWeather(request, destination.center(), zone);
        synchronized (s) {
            s.checkRevision(revision);
            s.invalidatePlan();
            s.request = request;
            s.destination = destination;
            s.places.setDestination(destination);
            s.weather = weather;
            s.scenario = scenario;
            if (!point.equals(s.lodging)) {
                // 직접 추가한 지점의 확인 상태와 다른 지점 목록은 숙소 변경 후에도 보존한다.
                s.locations.keySet().removeIf(key -> {
                    Candidate c = s.candidates.get(key);
                    return c == null || !c.resolved() || !c.placeId().startsWith("pin-");
                });
            }
            s.lodging = point;
            lookups.enqueue(s);
            s.lodgingName = input.lodgingName().strip();
            s.baseKind = input.baseKind();
            s.finish = finish;
            s.finishName = finish == null ? null : input.endName();
            s.bookings.clear();
            s.bookings.addAll(bookings);
            refreshManual(s);
            if (id == null) {
                s.createRequest = created;
                trips.put(s.id, s);
            }
            return view(s);
        }
    }

    public Views.TripView get(String id) {
        TripSession s = session(id);
        synchronized (s) {
            // 서버가 다시 켜지며 멈춘 위치 검색은 사용자가 여행을 다시 열 때 한 번 이어서 한다.
            if (s.locations.values().removeIf(l -> "INTERRUPTED".equals(l.status()))) lookups.enqueue(s);
            return view(s);
        }
    }

    public Views.TripView setScenario(String id, MoveScenario scenario) {
        TripSession s = session(id);
        synchronized (s) {
            if (s.scenario != scenario) {
                s.invalidatePlan();
                s.scenario = scenario;
                refreshManual(s);
            }
            return view(s);
        }
    }

    // ---------- 후보 모으기 ----------

    public List<Place> searchPlaces(String id, String keyword) {
        TripSession s = session(id);
        String city;
        synchronized (s) {
            city = s.request.city();
        }
        return s.places.search(new PlaceQuery(city, null, keyword, false, 20));
    }

    public Views.TripView addPlace(String id, TripPlaces.Input input) {
        TripSession s = session(id);
        synchronized (s) {
            s.requireEditable();
            Candidate source = input.candidateId() == null ? null : s.candidates.get(input.candidateId());
            boolean editing = input.editLocation();
            if (editing && (source == null || !source.resolved() || input.dayNo() != null)
                    || !editing && input.candidateId() != null && (source == null || source.resolved())) {
                throw new IllegalArgumentException("위치를 확인할 후보를 다시 선택해 주세요.");
            }
            Place pin = withPostHours(s.places.prepare(s.lodging, input, editing ? source.placeId() : null), source);
            List<Location> alternatives = searchAlternatives(s, input, pin);
            Candidate previous = s.candidates.values().stream().filter(c -> pin.id().equals(c.placeId()))
                    .findFirst().orElse(null);
            String targetId = previous != null ? previous.id() : source != null ? source.id() : "cand-" + UUID.randomUUID();

            // 초안까지 검증한 뒤 한 번에 저장한다. 실패해도 반쪽짜리 후보가 생기지 않는다.
            List<ManualPlanner.Entry> draft = s.manual == null ? new ArrayList<>() : new ArrayList<>(s.manual.entries());
            boolean onSchedule = draft.stream().anyMatch(e -> e.placeId().equals(pin.id()));
            if (input.dayNo() != null && !onSchedule) {
                draft.add(new ManualPlanner.Entry(input.dayNo(), pin.id(), null, pin.stayMinutes()));
            }
            AgentRunResult preview = null;
            boolean changed = previous != null && s.places.findById(pin.id()).filter(pin::equals).isEmpty();
            if (input.dayNo() != null || changed && onSchedule) {
                requireReservations(context(s));
                preview = manualRun(s, draft, new TripPlaces(s.places, pin));
            }
            boolean addToAuto = !editing && !input.candidateOnly() && input.dayNo() == null;
            boolean selected = addToAuto || previous != null && previous.selected();
            // 핀만 멀리 옮기면 예전 주소는 새 좌표를 설명하지 못한다. 같은 건물 안의 미세 조정(60m 이내)은
            // 층·호까지 적힌 기존 주소를 그대로 둔다. 새 주소가 없으면 '위치 확인 필요'로 남긴다.
            String address = input.address() == null ? "" : input.address().strip();
            boolean moved = editing && Distance.km(Destination.point(source.lat(), source.lon()), pin.point()) > MOVE_KEEPS_ADDRESS_KM;
            if (moved && address.equals(source.areaHint())) address = "";
            // 미확정 후보의 첫 핀에는 비교할 이전 좌표가 없다. 검색 결과를 선택하지 않았다면 원문 주소를 복원하지 않는다.
            boolean pinWithoutAddress = address.isBlank() && (moved
                    || !editing && source != null && !source.areaHint().isBlank());
            boolean review = input.needsReview() || pinWithoutAddress;
            Candidate result = choice(pin, targetId, address).withSelected(selected);
            if (previous != null) result = result.withSourcesFrom(previous);
            if (source != null && source != previous) result = result.withSourcesFrom(source);
            // 출처 정보는 이어 받되, 멀리 옮긴 핀에 예전 주소가 다시 붙지 않게 한다.
            if (pinWithoutAddress) result = result.withAreaHint("");

            if ((addToAuto && (previous == null || !previous.selected())) || (changed && selected)) s.invalidatePlan();
            else s.revision++;
            s.places.save(pin);
            if (source != null && !targetId.equals(source.id())) s.candidates.remove(source.id());
            s.candidates.put(targetId, result);
            if (pinWithoutAddress) {
                if (source != null) s.locations.remove(source.id());
                s.locations.put(targetId, new Views.Lookup("CHECK", List.of()));
            } else {
                retainLocation(s, source, targetId, pin, review, alternatives);
            }
            if (preview != null) s.manual = new Views.ManualDraft(List.copyOf(draft), planView(s, preview));
            return view(s);
        }
    }

    /** 위치 수정에서 이 거리 안의 이동은 같은 건물로 보고 기존 주소를 유지한다. */
    static final double MOVE_KEEPS_ADDRESS_KM = 0.06;

    /** 일정표에서 바로 보이도록 브레이크타임·라스트오더를 메모에 덧붙인다. */
    static String withHoursNote(String note, Place p) {
        List<String> parts = new ArrayList<>();
        if (p.breakStart() != null && p.breakEnd() != null) parts.add("브레이크 " + p.breakStart() + "~" + p.breakEnd());
        if (p.lastOrder() != null) parts.add("라스트오더 " + p.lastOrder());
        if (parts.isEmpty()) return note;
        String hours = String.join(" · ", parts) + (p.hoursSource() == null ? "" : " (" + p.hoursSource() + " 기준)");
        return note == null || note.isBlank() ? hours : note + " · " + hours;
    }

    /** 링크 후보에 적혀 있던 영업시간·브레이크타임·라스트오더·휴무일을 장소에 붙인다. 적힌 것만 쓴다. */
    static Place withPostHours(Place pin, Candidate source) {
        if (source == null) return pin;
        String reason = source.reason() == null ? "" : source.reason();
        int at = reason.indexOf("영업시간 ");
        String segment = at < 0 ? "" : reason.substring(at + 5).split(" · ", 2)[0];
        var main = dev.planpick.domain.OpeningHours.parse(segment);
        var extra = dev.planpick.domain.OpeningHours.parse(reason + "\n" + source.feature() + "\n" + source.tip());
        var merged = new dev.planpick.domain.OpeningHours(main.opens(), main.closes(),
                main.breakStart() != null ? main.breakStart() : extra.breakStart(),
                main.breakStart() != null ? main.breakEnd() : extra.breakEnd(),
                main.lastOrder() != null ? main.lastOrder() : extra.lastOrder(), extra.closedDays());
        return pin.withHours(merged, "게시물");
    }

    private static List<Location> searchAlternatives(TripSession s, TripPlaces.Input input, Place pin) {
        if (!input.needsReview() || input.alternatives() == null || input.alternatives().isEmpty()) return List.of();
        var first = input.alternatives().getFirst();
        if (first.lat() != pin.lat() || first.lon() != pin.lon()) {
            throw new IllegalArgumentException("자동 선택한 지점과 저장할 위치가 달라요. 지점을 다시 확인해 주세요.");
        }
        return input.alternatives().stream().map(a -> {
            GeoPoint point = Destination.point(a.lat(), a.lon());
            return new Location(a.name(), a.address(), point.lat(), point.lon(), s.destination.countryCode(),
                    "지도 검색", s.destination.timezone(), a.approximate(), "");
        }).toList();
    }

    private static void retainLocation(TripSession s, Candidate source, String targetId, Place pin,
                                       boolean needsReview, List<Location> alternatives) {
        // 확인 전에는 대안도 남겨 사용자가 일정 추가 후 지점을 바로 바꿀 수 있게 한다.
        Views.Lookup lookup = s.locations.remove(source == null ? targetId : source.id());
        if (source == null && lookup != null) {
            s.locations.put(targetId, lookup);
            return;
        }
        if (needsReview) {
            var matches = lookup == null || !alternatives.isEmpty() ? alternatives : lookup.matches();
            s.locations.put(targetId, new Views.Lookup("CHECK", matches));
        } else if (lookup != null) {
            lookup.matches().stream().filter(m -> m.lat() == pin.lat() && m.lon() == pin.lon()).findFirst()
                    .ifPresent(m -> s.locations.put(targetId, new Views.Lookup("FOUND", List.of(m))));
        }
    }

    public Views.TripView pickPlace(String id, String placeId) {
        TripSession s = session(id);
        synchronized (s) {
            s.requireEditable();
            Place p = s.places.findById(placeId).filter(place -> place.city().equals(s.request.city()))
                    .orElseThrow(() -> new NotFoundException("이 도시의 장소를 다시 검색해 주세요."));
            for (Candidate c : s.candidates.values()) {
                if (placeId.equals(c.placeId())) {
                    return select(id, c.id(), true);
                }
            }
            Candidate candidate = choice(p, "cand-" + UUID.randomUUID(), "");
            s.invalidatePlan();
            s.candidates.put(candidate.id(), candidate);
            return view(s);
        }
    }

    private static Candidate choice(Place p, String candidateId, String address) {
        return new Candidate(candidateId, p.name(), p.category().name(), p.id(), p.lat(), p.lon(),
                "", "", ExtractedPlaces.Stance.NEUTRAL, List.of(), 0, true, address, "", "", p.stayMinutes());
    }

    public Views.TripView addSource(String id, String url, String pastedText) {
        TripSession s = session(id);
        List<Candidate> before;
        long revision;
        String city;
        synchronized (s) {
            s.requireEditable();
            before = List.copyOf(s.candidates.values());
            revision = s.revision;
            city = s.request.city();
        }
        SourceText text;
        try {
            text = reader.read(url, pastedText);
        } catch (RuntimeException e) {
            synchronized (s) {
                s.checkRevision(revision);
                logSource(s, new Views.SourceLog(url, "", "", "", 0, "", e.getMessage()));
                return view(s);
            }
        }
        PlaceExtractor ex = extractor.get();
        ExtractedPlaces found;
        String error = null;
        try {
            found = text.text().isBlank() ? new ExtractedPlaces() : ex.extract(text, city);
        } catch (RuntimeException e) {
            found = new ExtractedPlaces();
            error = "자동 분석에 실패해 본문에 표시된 장소만 찾았어요.";
        }
        found = StructuredPlaces.combine(text, found);
        List<Candidate> merged = resolver.merge(before, found, text, city, s.places.hasCatalog());
        synchronized (s) {
            s.checkRevision(revision);
            s.revision++;
            s.candidates.clear();
            merged.forEach(c -> {
                Candidate old = before.stream().filter(x -> x.id().equals(c.id())).findFirst().orElse(null);
                if (old != null && !c.resolved() && (!old.areaHint().equals(c.areaHint())
                        || !old.sources().equals(c.sources()))) s.locations.remove(c.id());
                s.candidates.put(c.id(), c);
            });
            lookups.enqueue(s);
            String note = text.text().isBlank() ? "본문을 읽지 못했어요. 글이나 자막을 붙여넣어 주세요. " + text.note()
                    : text.note();
            logSource(s, new Views.SourceLog(text.url(), text.platform(), text.title(), ex.name(),
                    found.places.size(), note, error));
            return view(s);
        }
    }

    /** 같은 링크를 다시 넣어도 기록이 쌓이지 않게 같은 결과는 한 줄로 두고, 최근 30건만 보관한다. */
    private static void logSource(TripSession s, Views.SourceLog log) {
        s.sources.remove(log);
        s.sources.add(log);
        while (s.sources.size() > 30) {
            s.sources.removeFirst();
        }
    }

    public Map<String, Views.Lookup> locations(String id) {
        TripSession s = session(id);
        synchronized (s) {
            return Map.copyOf(s.locations);
        }
    }

    public Views.TripView select(String id, String candidateId, boolean selected) {
        TripSession s = session(id);
        synchronized (s) {
            Candidate c = s.candidates.get(candidateId);
            if (c == null) {
                throw new NotFoundException("후보를 찾을 수 없습니다.");
            }
            if (selected && !c.resolved()) {
                throw new IllegalArgumentException(c.name() + "의 위치를 먼저 지정해 주세요.");
            }
            if (c.selected() != selected) {
                s.invalidatePlan();
                s.candidates.put(candidateId, c.withSelected(selected));
                if (selected) {
                    s.markSelected(candidateId);
                }
            }
            return view(s);
        }
    }

    /** 꼭 갈 곳의 우선순위를 바꾼다. 지금 선택된 후보와 같은 목록이어야 하고, 만든 일정은 다시 만들게 한다. */
    public Views.TripView setPriority(String id, List<String> order) {
        TripSession s = session(id);
        synchronized (s) {
            if (order == null || !new java.util.HashSet<>(order).equals(new java.util.HashSet<>(s.selectionOrder()))
                    || order.size() != s.selectionOrder().size()) {
                throw new IllegalArgumentException("우선순위는 지금 선택한 장소를 한 번씩 모두 넣어 주세요.");
            }
            if (!order.equals(s.selectionOrder())) {
                s.invalidatePlan();
                s.selectionOrder.clear();
                s.selectionOrder.addAll(order);
            }
            return view(s);
        }
    }

    // ---------- 예약 ----------

    public BookingExtraction previewBooking(byte[] image, String contentType) {
        BookingReader r = bookingReader.get()
                .orElseThrow(() -> new IllegalStateException("캡처 인식을 사용할 수 없어요. 시간을 직접 입력해 주세요."));
        return r.read(image, contentType);
    }

    public Views.TripView addBookingImage(String id, byte[] image, String contentType) {
        TripSession s = session(id);
        synchronized (s) {
            s.requireEditable();
        }
        return addBooking(s, BookingMapper.toBooking(previewBooking(image, contentType), "capture"));
    }

    /** 화면에서 저장할 때와 같은 출발·귀가 지점 규칙을 백업 파일에도 적용한다. */
    private static void checkImportedBase(TripSnapshot snap) {
        TripBase base = snap.base();
        if (base == null) {
            return;
        }
        boolean sameDay = snap.request().days() == 1;
        if (base.kind() != TripBase.Kind.LODGING) {
            if (!sameDay) {
                throw new IllegalArgumentException("백업 파일의 출발 지점 정보가 올바르지 않아요. 숙소 없이 시작하는 일정은 당일치기에서만 쓸 수 있어요.");
            }
            if (snap.bookings() != null && snap.bookings().stream().anyMatch(b -> b.kind() == BookingExtraction.Kind.HOTEL)) {
                throw new IllegalArgumentException("백업 파일의 출발 지점 정보가 올바르지 않아요. 숙소 없이 시작하는 일정에 숙소 예약이 들어 있어요.");
            }
        }
        if (base.finish() != null) {
            if (!sameDay || base.finishName() == null || base.finishName().isBlank()) {
                throw new IllegalArgumentException("백업 파일의 귀가 지점 정보가 올바르지 않아요.");
            }
            try {
                Destination.checkedPoint(snap.destination().center(), base.finish().lat(), base.finish().lon(), true);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("백업 파일의 귀가 지점 정보가 올바르지 않아요.");
            }
        }
    }

    public Views.TripView addBookingManual(String id, BookingExtraction e) {
        return addBooking(session(id), BookingMapper.toBooking(e, "manual"));
    }

    private Views.TripView addBooking(TripSession s, Booking b) {
        synchronized (s) {
            if (b.kind() == BookingExtraction.Kind.OTHER
                    || b.kind().isTransport() && b.start() == null && b.end() == null
                    || b.kind() == BookingExtraction.Kind.HOTEL && b.title().isBlank()) {
                throw new IllegalArgumentException("교통편 시각이나 숙소 이름을 확인해 주세요.");
            }
            if (b.kind() == BookingExtraction.Kind.HOTEL && !s.hasLodgingBase()) {
                // 역이나 고른 위치에서 시작하는 당일치기에 숙소 예약을 끼우면 기준점이 섞인다.
                throw new IllegalArgumentException("숙소 없이 시작하는 당일치기에는 숙소 예약을 추가할 수 없어요. 숙소를 쓰려면 예약 정보 수정에서 출발 지점을 숙소로 바꿔 주세요.");
            }
            if (b.kind() == BookingExtraction.Kind.HOTEL && s.bookings.stream().anyMatch(x -> x.kind() == b.kind())) {
                throw new IllegalArgumentException("기존 숙소를 먼저 삭제해 주세요.");
            }
            if (b.kind().isTransport()) {
                List<Booking> flights = s.bookings.stream().filter(x -> x.kind().isTransport()).toList();
                if (flights.size() >= 2 || flights.stream().anyMatch(x -> x.start() == null && b.start() == null
                        || x.end() == null && b.end() == null)) {
                    throw new IllegalArgumentException("가는 편과 오는 편은 한 편씩만 입력해 주세요. 기존 예약을 먼저 삭제할 수 있어요.");
                }
            }
            s.invalidatePlan();
            s.bookings.add(b);
            return view(s);
        }
    }

    public Views.TripView removeBooking(String id, String bookingId) {
        TripSession s = session(id);
        synchronized (s) {
            Booking booking = s.bookings.stream().filter(b -> b.id().equals(bookingId)).findFirst()
                    .orElseThrow(() -> new NotFoundException("예약을 찾을 수 없습니다."));
            s.invalidatePlan();
            s.bookings.remove(booking);
            if (booking.kind() == BookingExtraction.Kind.HOTEL && s.hasLodgingBase()) {
                s.lodging = null;
                s.lodgingName = null;
            }
            return view(s);
        }
    }

    public Views.TripView setLodging(String id, double lat, double lon, String name) {
        TripSession s = session(id);
        synchronized (s) {
            GeoPoint point = Destination.checkedPoint(s.destination.center(), lat, lon, false);
            s.invalidatePlan();
            s.lodging = point;
            s.lodgingName = name == null || name.isBlank() ? "숙소" : name.strip();
            s.baseKind = TripBase.Kind.LODGING;
            return view(s);
        }
    }

    // ---------- 일정 짜기 ----------

    private static void requireReservations(PlanningContext ctx) {
        TravelConstraints c = ctx.constraints();
        if (c.arrival() == null || c.departure() == null || !c.hasLodging()) {
            throw new IllegalStateException("도착·출발 교통편과 숙소(또는 당일치기 출발 위치)를 먼저 입력해 주세요.");
        }
        if (!c.arrival().toLocalDate().equals(ctx.trip().startDate())
                || !c.departure().toLocalDate().equals(ctx.trip().endDate())
                || ctx.dates().stream().noneMatch(ctx::usable)) {
            throw new IllegalStateException("여행 기간과 교통편 시각을 확인해 주세요.");
        }
    }

    /** 편집 중인 일정은 자동 생성 결과와 별도로 보관한다. 적용할 때만 선택을 교체한다. */
    public Views.TripView manual(String id, List<ManualPlanner.Entry> entries, boolean apply) {
        TripSession s = session(id);
        synchronized (s) {
            s.requireEditable();
            requireReservations(context(s));
            if (!apply && entries.isEmpty()) {
                s.manual = null;
                return view(s);
            }
            AgentRunResult run = manualRun(s, entries);
            if (apply && !run.report().ok()) {
                throw new IllegalArgumentException(run.report().errors().getFirst().message());
            }
            if (apply) {
                Map<String, Place> chosen = new LinkedHashMap<>();
                entries.forEach(e -> chosen.put(e.placeId(), s.places.findById(e.placeId()).orElseThrow()));
                s.invalidatePlan();
                s.candidates.replaceAll((key, c) -> c.withSelected(chosen.remove(c.placeId()) != null));
                for (Place place : chosen.values()) {
                    Candidate c = choice(place, "cand-" + UUID.randomUUID(), "");
                    s.candidates.put(c.id(), c);
                }
                s.lastRun = run;
                s.status = TripSession.Status.PLANNED;
            }
            s.manual = new Views.ManualDraft(List.copyOf(entries), planView(s, run));
            return view(s);
        }
    }

    private AgentRunResult manualRun(TripSession s, List<ManualPlanner.Entry> entries) {
        return manualRun(s, entries, s.places);
    }

    private AgentRunResult manualRun(TripSession s, List<ManualPlanner.Entry> entries, PlaceProvider provider) {
        Set<String> must = entries.stream().map(ManualPlanner.Entry::placeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        PlanningContext ctx = context(s);
        return manualPlanner.plan(new PlanningContext(ctx.trip(), provider, ctx.weather(), must,
                ctx.constraints(), ctx.scenario(), ctx.domestic()), entries);
    }

    private void refreshManual(TripSession s) {
        if (s.manual == null) return;
        List<ManualPlanner.Entry> entries = s.manual.entries();
        try {
            s.manual = new Views.ManualDraft(entries, planView(s, manualRun(s, entries)));
        } catch (IllegalArgumentException e) {
            // 예약 변경으로 사라진 날짜에 배치한 항목은 편집기에서 옮기거나 삭제할 수 있다.
            s.manual = new Views.ManualDraft(entries, null);
        }
    }

    public Views.TripView plan(String id, String engine) {
        TripSession s = session(id);
        PlanningContext ctx;
        long revision;
        synchronized (s) {
            s.requireEditable();
            ctx = context(s);
            requireReservations(ctx);
            revision = s.revision;
        }
        boolean useClaude = switch (engine == null ? "auto" : engine) {
            case "claude" -> true;
            case "baseline" -> false;
            case "auto" -> agent.available();
            default -> throw new IllegalArgumentException("일정 생성 방식을 확인해 주세요.");
        };
        if (useClaude && !agent.available()) {
            throw new IllegalStateException("Claude 자격 증명이 없어 기본 플래너만 쓸 수 있어요.");
        }
        AgentRunResult run = useClaude ? agent.plan(ctx) : baseline.plan(ctx);
        synchronized (s) {
            s.checkRevision(revision);
            s.invalidatePlan();
            s.lastRun = run;
            if (run.draft() != null) {
                s.status = TripSession.Status.PLANNED;
            }
            return view(s);
        }
    }

    public Views.TripView confirm(String id) {
        TripSession s = session(id);
        synchronized (s) {
            if (s.lastRun == null || s.lastRun.draft() == null) {
                throw new IllegalStateException("먼저 일정을 만들어 주세요.");
            }
            if (s.status == TripSession.Status.CONFIRMED) {
                return view(s);
            }
            if (s.lastRun.status() != AgentRunResult.Status.SUCCEEDED || s.lastRun.report() == null
                    || !s.lastRun.report().ok() || !validator.validate(s.lastRun.draft(), context(s),
                    "manual".equals(s.lastRun.engine())).ok()) {
                throw new IllegalStateException("일정의 오류를 해결하고 다시 만들어 주세요.");
            }
            s.revision++;
            s.confirmedRun = s.lastRun;
            s.confirmedAt = LocalDateTime.now(s.destination.zone()).withNano(0);
            s.status = TripSession.Status.CONFIRMED;
            s.finished.clear();
            return view(s);
        }
    }

    public Views.TripView unconfirm(String id) {
        TripSession s = session(id);
        synchronized (s) {
            if (s.status != TripSession.Status.CONFIRMED) {
                return view(s);
            }
            s.revision++;
            s.skipped.clear();
            s.finished.clear();
            s.status = s.lastRun == null ? TripSession.Status.DRAFT : TripSession.Status.PLANNED;
            s.confirmedRun = null;
            s.confirmedAt = null;
            return view(s);
        }
    }

    // ---------- 팩트체크 ----------

    /** 고른 후보와 일정에 들어간 식당, 카페를 확인한다. */
    public Views.TripView factCheck(String id) {
        TripSession s = session(id);
        Map<String, List<LocalDate>> targets = new LinkedHashMap<>();
        Map<LocalDate, WeatherDay> weather;
        Set<String> candidates = new LinkedHashSet<>();
        long revision;
        synchronized (s) {
            revision = s.revision;
            weather = s.weather;
            AgentRunResult run = s.confirmedRun != null ? s.confirmedRun : s.lastRun;
            if (run != null && run.draft() != null) {
                for (ItineraryDraft.DayPlan d : run.draft().days()) {
                    if (safeDate(d.date()) == null) {
                        continue;
                    }
                    for (ItineraryDraft.Stop st : d.stops()) {
                        targets.computeIfAbsent(st.placeId(), k -> new ArrayList<>()).add(LocalDate.parse(d.date()));
                    }
                }
            }
            s.candidates.values().stream().filter(Candidate::resolved)
                    .forEach(c -> {
                        candidates.add(c.placeId());
                        targets.computeIfAbsent(c.placeId(), k -> new ArrayList<>());
                    });
        }
        Map<String, FactCheckResult> results = new LinkedHashMap<>();
        targets.forEach((placeId, dates) -> s.places.findById(placeId)
                .filter(p -> p.category().name().equals("FOOD") || p.category().name().equals("CAFE")
                        || candidates.contains(placeId))
                .ifPresent(p -> results.put(placeId, factCheck.check(p, dates, weather))));
        synchronized (s) {
            s.checkRevision(revision);
            s.factChecks.clear();
            s.factChecks.putAll(results);
            return view(s);
        }
    }

    // ---------- 요약표 ----------

    public Views.Summary summary(String id) {
        TripSession s = session(id);
        synchronized (s) {
            if (s.status != TripSession.Status.CONFIRMED) {
                throw new IllegalStateException("일정을 확정하면 요약표를 만들 수 있어요.");
            }
            return summaryOf(s);
        }
    }

    private Views.Summary summaryOf(TripSession s) {
        {
            Views.PlanView plan = planView(s, s.confirmedRun);
            List<Views.SummaryDay> days = new ArrayList<>();
            Views.ConstraintView flights = constraintsView(context(s));
            List<Booking> legsBooked = s.bookings.stream().filter(b -> b.kind().isTransport()).toList();
            String arrivalStation = legsBooked.stream().filter(b -> flights.arrival().equals(Objects.toString(b.end(), "")))
                    .map(Booking::to).filter(t -> !t.isBlank()).findFirst().orElse("여행지");
            String departureStation = legsBooked.stream().filter(b -> flights.departure().equals(Objects.toString(b.start(), "")))
                    .map(Booking::from).filter(t -> !t.isBlank()).findFirst().orElse("돌아가는 편");
            for (Views.DayView d : plan.days()) {
                List<Views.SummaryRow> rows = new ArrayList<>();
                List<Views.LegView> legs = new ArrayList<>();
                if (d.dayNo() == 1) {
                    rows.add(boundary(flights.arrival().substring(11, 16), arrivalStation + " 도착",
                            flights.arrivalMode().label(), "도착 후 " + flights.arrivalMode().arrivalBuffer() + "분 확보", null));
                }
                if (d.fromLodging() != null) {
                    legs.add(d.fromLodging());
                    String leave = LocalTime.parse(d.stops().getFirst().start())
                            .minusMinutes(d.fromLodging().minutes()).toString();
                    rows.add(boundary(leave, s.baseName(), s.hasLodgingBase() ? "숙소 출발" : "출발", "", d.fromLodging()));
                }
                for (Views.StopView st : d.stops()) {
                    Views.LegView leg = st.legToNext() == null ? d.toLodging() : st.legToNext();
                    if (leg != null) {
                        legs.add(leg);
                    }
                    FactCheckResult fc = s.factChecks.get(st.placeId());
                    rows.add(new Views.SummaryRow(st.start() + "~" + st.end(), st.name(), categoryLabel(st.category()),
                            st.durationMinutes(), moveLabel(leg), st.note(), fc == null ? "" : badge(fc),
                            st.placeId(), visitDetails(s, st.placeId())));
                }
                if (d.toLodging() != null) {
                    String back = LocalTime.parse(d.stops().getLast().end()).plusMinutes(d.toLodging().minutes()).toString();
                    TravelConstraints tc = context(s).constraints();
                    LocalDate day = LocalDate.parse(d.date());
                    rows.add(boundary(back, tc.returnName(day),
                            s.hasLodgingBase() && !tc.endsElsewhere(day) ? "숙소 복귀" : "도착", "", null));
                }
                if (d.dayNo() == s.request.days()) {
                    rows.add(boundary(flights.departure().substring(11, 16), departureStation + " 출발",
                            flights.departureMode().label(), "출발 전 " + flights.departureMode().departureBuffer() + "분 확보", null));
                }
                if (rows.isEmpty()) {
                    rows.add(boundary("", "자유 일정", "휴식", "", null));
                }
                String w = d.weather() == null ? "예보 없음"
                        : d.weather().summary() + " " + Math.round(d.weather().tempMin()) + "~"
                        + Math.round(d.weather().tempMax()) + "°C, 비 " + d.weather().precipitationProbability() + "%";
                int walk = legs.stream().filter(l -> l.mode().equals("도보")).mapToInt(Views.LegView::minutes).sum();
                int taxi = legs.stream().filter(l -> l.mode().equals("택시")).mapToInt(Views.LegView::fareWon).sum();
                int fare = legs.stream().mapToInt(Views.LegView::fareWon).sum() - taxi;
                days.add(new Views.SummaryDay(d.dayNo(), d.date(), d.weekday(), d.theme(), w, rows, walk, fare, taxi));
            }
            return new Views.Summary(s.id, s.request.city(), s.confirmedAt.toString(), days, flights,
                    lodgingView(s), s.destination);
        }
    }

    private static String visitDetails(TripSession s, String placeId) {
        Candidate c = s.candidates.values().stream().filter(item -> placeId.equals(item.placeId())).findFirst().orElse(null);
        if (c == null) return "";
        var details = new ArrayList<String>();
        Views.Lookup located = s.locations.get(c.id());
        if (located != null && located.status().equals("CHECK")) {
            details.add(c.areaHint().isBlank() && located.matches().isEmpty()
                    ? "위치 확인 필요 · 지도에서 고른 좌표라 주소가 없어요" : "위치 확인 필요");
        }
        if (!c.areaHint().isBlank()) details.add(c.areaHint());
        else if (located != null && located.status().equals("FOUND")) {
            String address = located.matches().getFirst().address();
            if (!address.isBlank()) details.add(address);
        }
        if (located != null && !located.matches().isEmpty()) {
            var match = located.matches().getFirst();
            if (match.source().startsWith("Geolonia") && !match.address().equals(c.areaHint())) {
                details.add(match.address() + " (" + match.source() + ")");
            }
            if (c.sources().stream().anyMatch(r -> !r.mapUrl().isBlank())
                    && !match.name().isBlank() && !match.name().equals(c.name())) details.add(match.name());
        }
        if (!c.feature().isBlank()) details.add(c.feature());
        if (!c.tip().isBlank()) details.add("팁 · " + c.tip());
        return String.join(" / ", details);
    }

    private static Views.SummaryRow boundary(String time, String label, String category, String note, Views.LegView leg) {
        return new Views.SummaryRow(time, label, category, 0, moveLabel(leg), note, "", "", "");
    }

    private static String moveLabel(Views.LegView leg) {
        return leg == null ? "" : leg.mode() + " 약 " + leg.minutes() + "분"
                + (leg.fareWon() > 0 ? ", 약 " + leg.fareWon() + "원" : "");
    }

    public String summaryCsv(String id) {
        Views.Summary sum = summary(id);
        StringBuilder sb = new StringBuilder("﻿일차,날짜,요일,시간,장소,분류,머무는 시간(분),다음 이동,메모,확인,주소와 방문 정보\n");
        for (Views.SummaryDay d : sum.days()) {
            for (Views.SummaryRow r : d.rows()) {
                sb.append(String.join(",", List.of(String.valueOf(d.dayNo()), d.date(), d.weekday(), csv(r.time()),
                        csv(r.place()), csv(r.category()), String.valueOf(r.stayMinutes()), csv(r.moveToNext()),
                        csv(r.note()), csv(r.check()), csv(r.visitDetails())))).append('\n');
            }
        }
        return sb.toString();
    }

    public String summaryMarkdown(String id) {
        Views.Summary sum = summary(id);
        StringBuilder sb = new StringBuilder("# " + md(sum.city()) + " 여행 일정\n\n확정: " + sum.confirmedAt() + " (" + sum.destination().timezone() + ")\n");
        for (Views.SummaryDay d : sum.days()) {
            sb.append("\n## ").append(d.dayNo()).append("일차 ").append(d.date()).append(" (").append(d.weekday())
                    .append(") ").append(md(d.theme())).append("\n\n날씨: ").append(d.weather())
                    .append(d.weather().equals("예보 없음") ? "\n\n"
                            : "\n날씨 출처: [Open-Meteo](https://open-meteo.com/) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))\n\n")
                    .append("| 시간 | 장소 | 분류 | 머무는 시간 | 다음 이동 | 확인 | 주소와 방문 정보 |\n|---|---|---|---|---|---|---|\n");
            for (Views.SummaryRow r : d.rows()) {
                sb.append("| ").append(r.time()).append(" | ").append(md(r.place())).append(" | ").append(r.category())
                        .append(" | ").append(r.stayMinutes() == 0 ? "–" : r.stayMinutes() + "분").append(" | ").append(md(r.moveToNext())).append(" | ")
                        .append(md(r.check())).append(" | ").append(md(r.visitDetails())).append(" |\n");
            }
            sb.append("\n도보 약 ").append(d.walkMinutes()).append("분");
            if (sum.destination().domestic()) {
                sb.append(", 대중교통 약 ").append(d.transitFareWon())
                        .append("원, 택시 약 ").append(d.taxiFareWon()).append("원 (추정)");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    // ---------- 여행 중: 다음 장소 ----------

    public Views.NextStopView next(String id, int dayNo, LocalTime now, Double lat, Double lon) {
        return next(id, dayNo, null, now, lat, lon);
    }

    public Views.NextStopView next(String id, int dayNo, LocalDate observedDate, LocalTime now, Double lat, Double lon) {
        TripSession s = session(id);
        synchronized (s) {
            if (s.status != TripSession.Status.CONFIRMED) {
                throw new IllegalStateException("일정을 확정하면 다음 장소 안내를 쓸 수 있어요.");
            }
            Views.PlanView plan = planView(s, s.confirmedRun);
            Views.DayView day = plan.days().stream().filter(d -> d.dayNo() == dayNo).findFirst()
                    .orElseThrow(() -> new NotFoundException(dayNo + "일차가 없습니다."));
            LocalDate date = LocalDate.parse(day.date());
            // 시각만 주면 해당 일차를 미리 본다. 실시간 안내는 자정을 지나도 여행지의 현재 날짜를 유지한다.
            if (observedDate != null && (now == null || observedDate.getYear() < 1 || observedDate.getYear() > 9999)) {
                throw new IllegalArgumentException("여행지의 현재 날짜와 시각을 함께 확인해 주세요.");
            }
            LocalDateTime observed = now == null ? LocalDateTime.now(s.destination.zone()).withSecond(0).withNano(0)
                    : (observedDate == null ? date : observedDate).atTime(now);
            LocalTime t = observed.toLocalTime();
            Set<String> finished = s.finishedOn(dayNo);
            Set<String> skipped = s.skipped.getOrDefault(dayNo, Set.of());
            if ((lat == null) != (lon == null) || lat != null && (!Double.isFinite(lat) || !Double.isFinite(lon)
                    || Math.abs(lat) > 90 || Math.abs(lon) > 180)) {
                throw new IllegalArgumentException("현재 위치를 확인해 주세요.");
            }
            List<Views.StopView> remaining = day.stops().stream().filter(st -> !finished.contains(st.placeId())).toList();

            GeoPoint here;
            String label;
            if (lat != null && lon != null) {
                here = new GeoPoint(lat, lon);
                label = "지금 위치";
            } else {
                Optional<Views.StopView> last = day.stops().stream().filter(st -> finished.contains(st.placeId()) && !skipped.contains(st.placeId()))
                        .reduce((a, b) -> b);
                if (last.isPresent()) {
                    here = new GeoPoint(last.get().lat(), last.get().lon());
                    label = last.get().name();
                } else if (s.lodging != null) {
                    here = s.lodging;
                    label = s.baseName();
                } else {
                    here = null;
                    label = "출발지 미정";
                }
            }
            if (remaining.isEmpty()) {
                // 방문지를 다 마쳐도 숙소나 귀가 지점에 닿기 전까지는 끝난 것이 아니다. 복귀 구간과 도착 예상을 보여 준다.
                PlanningContext endCtx = context(s);
                LocalTime from0 = endCtx.windowStart(date);
                LocalDateTime leaveAt = from0 != null && day.stops().isEmpty() && observed.isBefore(date.atTime(from0))
                        ? date.atTime(from0) : observed;
                Views.ReturnView back = here == null ? null
                        : returnTrip(s, endCtx, date, scenarioFor(s, date), label, here, leaveAt, observed);
                String tip = day.stops().isEmpty() ? "이날은 예정된 방문지가 없어요." + (back == null ? "" : " " + back.message())
                        : back == null ? "남은 방문지는 없어요. 돌아갈 곳이 정해지지 않아 귀가 시간을 계산하지 못했어요."
                        : "남은 방문지는 없고 귀가가 남았어요. " + back.message();
                return new Views.NextStopView(dayNo, day.date(), t.toString(), label,
                        here == null ? null : here.lat(), here == null ? null : here.lon(), null,
                        back == null ? null : back.leg(), back == null ? null : back.eta(), 0, List.of(), tip, true, back);
            }

            MoveScenario scenario = scenarioFor(s, date);
            List<Views.RetimedStop> retimed = new ArrayList<>();
            GeoPoint from = here;
            PlanningContext ctx = context(s);
            LocalTime earliest = ctx.windowStart(date);
            LocalDateTime clock = observed.isBefore(date.atTime(earliest)) ? date.atTime(earliest) : observed;
            Views.LegView firstLeg = null;
            OpeningHours.Visit firstVisit = null;
            String firstEta = null;
            int delay = 0;
            LocalDateTime dayEnd = date.atTime(ctx.windowEnd(date));
            for (Views.StopView st : remaining) {
                Place p = s.places.findById(st.placeId()).orElse(null);
                GeoPoint to = new GeoPoint(st.lat(), st.lon());
                int travel = 0;
                if (from != null) {
                    LegEstimate leg = estimator.estimate("here", from, st.placeId(), to, scenario);
                    travel = leg.recommended().minutes();
                    if (retimed.isEmpty()) {
                        firstLeg = legView(s, label, from, st.name(), to, leg);
                    }
                }
                LocalDateTime arrive = clock.plusMinutes(travel);
                // 계획·직접 편집과 같은 규칙(휴무, 여는 시각, 브레이크타임, 라스트오더, 마감, 자정 넘김)으로 다시 계산한다.
                OpeningHours.Visit visit = OpeningHours.visit(p, date, arrive, st.durationMinutes());
                LocalDateTime start = visit.start();
                LocalDateTime end = visit.end();
                GeoPoint home = ctx.constraints().returnPoint(date);
                int back = home == null ? 0 : estimator.estimate(st.placeId(), to, ctx.constraints().returnId(date),
                        home, scenario).recommended().minutes();
                String status = "OK";
                if (!visit.ok() && !"BREAK".equals(visit.kind())) {
                    status = visit.message();
                } else if (end.plusMinutes(back).isAfter(dayEnd)) {
                    status = s.hasLodgingBase() && !ctx.constraints().endsElsewhere(date)
                            ? "오늘 숙소 복귀 시간 초과" : "오늘 " + ctx.constraints().returnName(date) + " 도착 시간 초과";
                } else if (!visit.ok()) {
                    status = visit.message();
                }
                if (firstVisit == null) firstVisit = visit;
                if (firstEta == null) {
                    firstEta = localLabel(date, arrive);
                    delay = (int) java.time.Duration.between(date.atTime(LocalTime.parse(st.start())), start).toMinutes();
                }
                retimed.add(new Views.RetimedStop(st.placeId(), st.name(), st.start(), localLabel(date, start),
                        localLabel(date, end), status));
                from = to;
                clock = end;
            }
            Views.ReturnView back = returnTrip(s, ctx, date, scenario, remaining.get(remaining.size() - 1).name(), from, clock, observed);
            String tip = firstVisit != null && !firstVisit.ok() ? visitTip(remaining.get(0).name(), firstVisit)
                    : tip(delay, retimed, remaining);
            if (back != null && back.late() && firstVisit != null && firstVisit.ok()) {
                tip = tip + " " + back.message();
            }
            return new Views.NextStopView(dayNo, day.date(), t.toString(), label, here == null ? null : here.lat(),
                    here == null ? null : here.lon(), remaining.get(0), firstLeg, firstEta, delay, retimed,
                    tip, false, back);
        }
    }

    /** 마지막 장소에서 숙소나 귀가 지점까지 가는 구간. 출발 교통편이 있는 날이면 준비 여유와 지연을 함께 계산한다. */
    private Views.ReturnView returnTrip(TripSession s, PlanningContext ctx, LocalDate date, MoveScenario scenario,
                                        String fromName, GeoPoint from, LocalDateTime leaveAt, LocalDateTime observed) {
        TravelConstraints c = ctx.constraints();
        GeoPoint home = c.returnPoint(date);
        if (home == null || from == null) return null;
        String name = c.returnName(date);
        LegEstimate leg = estimator.estimate("here", from, c.returnId(date), home, scenario);
        LocalDateTime eta = leaveAt.plusMinutes(leg.recommended().minutes());
        Views.LegView legView = legView(s, fromName, from, name, home, leg);
        LocalDateTime departure = c.departure();
        boolean leavesToday = departure != null && date.equals(departure.toLocalDate());
        if (leavesToday) {
            int buffer = c.departureMode().departureBuffer();
            LocalDateTime deadline = departure.minusMinutes(buffer);
            int late = (int) java.time.Duration.between(deadline, eta).toMinutes();
            String mode = c.departureMode().label();
            String when = spoken(date, eta);
            String message;
            if (observed.isAfter(departure)) {
                message = mode + " 출발 예정 시각(" + spoken(date, departure) + ")이 "
                        + java.time.Duration.between(departure, observed).toMinutes() + "분 지났어요. "
                        + name + " 도착 예상은 " + when + "이에요. 교통편 변경을 확인해 주세요.";
            } else if (eta.isAfter(departure)) {
                message = name + " 도착 예상은 " + when + "이고 " + mode + " 출발 시각은 " + spoken(date, departure)
                        + "이에요. 이대로면 타야 할 교통편을 놓칠 수 있어요. 더 빠른 이동 수단을 고르거나 교통편 변경을 확인해 주세요.";
            } else if (late > 0) {
                message = name + " 도착 예상은 " + when + "이에요. " + mode + " 출발(" + spoken(date, departure)
                        + ") 전 준비 여유 " + buffer + "분을 두려면 " + spoken(date, deadline) + "까지 도착해야 해서 "
                        + late + "분 늦어요. 지금 바로 출발해 주세요.";
            } else {
                message = name + "까지 약 " + leg.recommended().minutes() + "분, " + when + " 도착 예상이에요. "
                        + mode + " 출발(" + spoken(date, departure) + ") 전 준비 여유 " + buffer + "분을 두고도 "
                        + (-late) + "분 남아요.";
            }
            return new Views.ReturnView(name, home.lat(), home.lon(), legView, localLabel(date, eta), eta.toString(),
                    localLabel(date, deadline), localLabel(date, departure), mode, buffer, Math.max(late, 0), late > 0, message);
        }
        LocalTime windowEnd = ctx.windowEnd(date);
        LocalDateTime latest = windowEnd == null ? null : date.atTime(windowEnd);
        if (latest == null) {
            String when0 = spoken(date, eta);
            return new Views.ReturnView(name, home.lat(), home.lon(), legView, localLabel(date, eta), eta.toString(), null,
                    null, null, 0, 0, false, name + "까지 약 " + leg.recommended().minutes() + "분, " + when0 + " 도착 예상이에요.");
        }
        int late = (int) java.time.Duration.between(latest, eta).toMinutes();
        String when = spoken(date, eta);
        String message = late > 0
                ? name + " 도착 예상은 " + when + "로, 정해 둔 복귀 시각 " + latest.toLocalTime() + "보다 " + late + "분 늦어요."
                : name + "까지 약 " + leg.recommended().minutes() + "분, " + when + " 도착 예상이에요.";
        return new Views.ReturnView(name, home.lat(), home.lon(), legView, localLabel(date, eta), eta.toString(),
                latest.toLocalTime().toString(),
                null, null, 0, Math.max(late, 0), late > 0, message);
    }

    /** "23:10" 또는 "다음 날(12월 19일) 00:06"처럼 날짜가 바뀌면 날짜를 함께 쓴다. */
    private static String spoken(LocalDate date, LocalDateTime at) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(date, at.toLocalDate());
        String day = at.getMonthValue() + "월 " + at.getDayOfMonth() + "일";
        return (days == 1 ? "다음 날(" + day + ") " : days > 1 ? day + " " : "") + at.toLocalTime();
    }

    private static String visitTip(String name, OpeningHours.Visit v) {
        return switch (v.kind()) {
            case "BREAK" -> name + "은(는) " + v.message().replace(" · ", "이라 ").replace("부터 입장", "부터 들어갈 수 있어요.")
                    + " 기다리거나 근처의 다른 곳을 먼저 들러 주세요.";
            case "AFTER_LAST_ORDER" -> name + "은(는) " + v.message().replace(" 지나 주문 불가", "이 지나 지금은 주문할 수 없어요.")
                    + " 건너뛰고 다른 식당을 찾아 주세요.";
            case "CLOSED_DAY" -> name + "은(는) 오늘(" + v.message() + ") 쉬는 날이에요. 건너뛰어 주세요.";
            case "CLOSED" -> name + "은(는) 도착하면 문을 닫아요. 건너뛰어 주세요.";
            default -> name + "은(는) 마감 전에 다 둘러보기 어려워요. 머무는 시간을 줄이거나 건너뛰어 주세요.";
        };
    }

    private static String localLabel(LocalDate date, LocalDateTime at) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(date, at.toLocalDate());
        return (days > 0 ? "+" + days + "일 " : "") + at.toLocalTime().toString();
    }

    public Views.NextStopView markStop(String id, int dayNo, String placeId, LocalTime now, Double lat, Double lon,
                                       boolean skipped) {
        return markStop(id, dayNo, placeId, null, now, lat, lon, skipped);
    }

    public Views.NextStopView markStop(String id, int dayNo, String placeId, LocalDate observedDate, LocalTime now, Double lat, Double lon,
                                       boolean skipped) {
        TripSession s = session(id);
        synchronized (s) {
            Views.NextStopView before = next(id, dayNo, observedDate, now, lat, lon);
            if (before.next() == null || !before.next().placeId().equals(placeId)) {
                throw new IllegalStateException("현재 안내 중인 장소만 완료하거나 건너뛸 수 있어요.");
            }
            s.finishedOn(dayNo).add(placeId);
            if (skipped) {
                s.skipped.computeIfAbsent(dayNo, key -> new LinkedHashSet<>()).add(placeId);
            }
            if (persist(s) == TripStore.SaveResult.FAILED) {
                // 기록하지 못한 진행 상황을 성공처럼 보여 주지 않는다. 같은 버튼을 다시 누르면 된다.
                s.finishedOn(dayNo).remove(placeId);
                if (skipped) s.skipped.getOrDefault(dayNo, new java.util.HashSet<>()).remove(placeId);
                throw new StorageException(SAVE_FAILED_RETRY);
            }
            return next(id, dayNo, observedDate, now, lat, lon);
        }
    }

    public Views.NextStopView resetDay(String id, int dayNo) {
        TripSession s = session(id);
        synchronized (s) {
            next(id, dayNo, null, null, null, null);
            Set<String> done = new LinkedHashSet<>(s.finishedOn(dayNo));
            Set<String> passed = s.skipped.remove(dayNo);
            s.finishedOn(dayNo).clear();
            if (persist(s) == TripStore.SaveResult.FAILED) {
                s.finishedOn(dayNo).addAll(done);
                if (passed != null) s.skipped.put(dayNo, passed);
                throw new StorageException(SAVE_FAILED_RETRY);
            }
            return next(id, dayNo, null, null, null, null);
        }
    }

    private static String tip(int delay, List<Views.RetimedStop> retimed, List<Views.StopView> remaining) {
        long trouble = retimed.stream().filter(r -> !r.status().equals("OK")).count();
        if (trouble == retimed.size()) {
            return "남은 장소를 방문하면 제시간에 돌아오기 어려워요. 숙소나 귀가 지점에 도착하는 시각과 교통편 시각을 먼저 확인해 주세요.";
        }
        if (trouble > 0) {
            Optional<Views.StopView> skippable = remaining.stream()
                    .filter(st -> !st.selectedByUser() && !st.category().equals("FOOD")).reduce((a, b) -> b);
            return "남은 일정 중 " + trouble + "곳이 시간 안에 어려워요."
                    + skippable.map(st -> " " + st.name() + " 을(를) 건너뛰면 여유가 생겨요.").orElse("");
        }
        if (delay > 20) {
            return "계획보다 " + delay + "분 늦었지만 남은 곳은 모두 갈 수 있어요.";
        }
        if (delay < -20) {
            return "계획보다 " + (-delay) + "분 여유가 있어요. 근처 후보를 들러도 좋아요.";
        }
        return "계획대로 가고 있어요.";
    }

    // ---------- 내부 ----------

    static Views.LodgingView lodgingView(TripSession s) {
        if (s.lodging == null) {
            return null;
        }
        Views.PointView end = s.finish == null ? null : new Views.PointView(s.finishName, s.finish.lat(), s.finish.lon());
        return new Views.LodgingView(s.lodgingName, s.lodging.lat(), s.lodging.lon(), s.baseKind.name(),
                TripBase.label(s.baseKind), end);
    }

    PlanningContext context(TripSession s) {
        // 고른 순서가 곧 우선순위다. 모두 넣을 수 없을 때 먼저 고른 장소를 남긴다.
        Set<String> must = s.selectionOrder().stream().map(s.candidates::get).map(Candidate::placeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        TravelConstraints constraints = BookingMapper.constraints(s.bookings, s.request.endDate(), s.lodging);
        if (s.lodgingName != null || s.finish != null) {
            constraints = new TravelConstraints(constraints.arrival(), constraints.departure(), constraints.lodging(),
                    s.lodgingName, constraints.arrivalMode(), constraints.departureMode(), s.finish, s.finishName);
        }
        return new PlanningContext(s.request, s.places, s.weather, must, constraints, s.scenario, s.destination.domestic());
    }

    private Map<LocalDate, WeatherDay> loadWeather(TripRequest r, GeoPoint center, ZoneId zone) {
        try {
            return weatherProvider.forecast(center, r.startDate(), r.endDate(), zone).stream()
                    .collect(Collectors.toMap(WeatherDay::date, w -> w, (a, b) -> a));
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private MoveScenario scenarioFor(TripSession s, LocalDate date) {
        WeatherDay w = s.weather.get(date);
        return w != null && w.rainy() ? MoveScenario.RAINY : s.scenario;
    }

    private TripSession session(String id) {
        TripSession s = trips.get(id);
        if (s == null) {
            throw new NotFoundException(store == null
                    ? "여행을 찾을 수 없습니다. 저장 폴더가 꺼져 있어 서버를 다시 켜면 여행이 사라져요."
                    : "여행을 찾을 수 없습니다. 목록에서 다시 골라 주세요.");
        }
        return s;
    }

    Views.TripView view(TripSession s) {
        persist(s);
        return render(s);
    }

    private Views.TripView render(TripSession s) {
        PlanningContext ctx = context(s);
        Views.PlanView plan = s.lastRun == null ? null : planView(s, s.lastRun);
        Views.ConstraintView cv = constraintsView(ctx);
        List<WeatherDay> weather = ctx.dates().stream().map(s.weather::get).filter(java.util.Objects::nonNull).toList();
        return new Views.TripView(s.id, s.request, s.scenario.name(), s.status.name(),
                List.copyOf(s.candidates.values()), List.copyOf(s.sources), List.copyOf(s.bookings),
                lodgingView(s), cv, weather, plan, Map.copyOf(s.factChecks), suggestions(s, plan),
                s.confirmedAt == null ? null : s.confirmedAt.toString(), s.destination, s.places.hasCatalog(),
                Map.copyOf(s.locations), s.manual, windows(ctx), s.selectionOrder(),
                store == null ? new Views.Storage("MEMORY", "저장 폴더가 꺼져 있어 서버를 다시 켜면 이 여행이 사라져요. 백업 파일을 받아 두세요.")
                        : s.saveError != null ? new Views.Storage("FAILED", s.saveError) : new Views.Storage("SAVED", null));
    }

    private static List<Views.Window> windows(PlanningContext ctx) {
        List<Views.Window> out = new ArrayList<>();
        for (LocalDate d : ctx.dates()) {
            out.add(new Views.Window(out.size() + 1, d.toString(),
                    ctx.usable(d) ? ctx.windowStart(d).toString() : null,
                    ctx.usable(d) ? ctx.windowEnd(d).toString() : null));
        }
        return out;
    }

    private Views.ConstraintView constraintsView(PlanningContext ctx) {
        TravelConstraints c = ctx.constraints();
        LocalDate first = ctx.trip().startDate();
        LocalDate last = ctx.trip().endDate();
        return new Views.ConstraintView(Objects.toString(c.arrival(), null), Objects.toString(c.departure(), null),
                ctx.usable(first) ? ctx.windowStart(first).toString() : null,
                ctx.usable(last) ? ctx.windowEnd(last).toString() : null, c.arrivalMode(), c.departureMode());
    }

    private Views.PlanView planView(TripSession s, AgentRunResult run) {
        List<Views.DayView> days = new ArrayList<>();
        Set<String> selected = s.candidates.values().stream().filter(Candidate::selected).map(Candidate::placeId)
                .collect(Collectors.toSet());
        if (run.draft() != null) {
            PlanningContext ctx = context(s);
            int dayNo = 0;
            for (LocalDate date : ctx.dates()) {
                dayNo++;
                ItineraryDraft.DayPlan d = run.draft().days().stream()
                        .filter(raw -> date.equals(safeDate(raw.date()))).findFirst()
                        .orElseGet(() -> new ItineraryDraft.DayPlan(date.toString(), "이동일", List.of()));
                MoveScenario scenario = scenarioFor(s, date);
                List<Views.StopView> stops = new ArrayList<>();
                List<ItineraryDraft.Stop> raw = d.stops();
                for (int i = 0; i < raw.size(); i++) {
                    ItineraryDraft.Stop st = raw.get(i);
                    Place p = st.placeId() == null ? null : s.places.findById(st.placeId()).orElse(null);
                    if (p == null) {
                        continue;
                    }
                    Views.LegView leg = null;
                    if (i + 1 < raw.size() && raw.get(i + 1).placeId() != null) {
                        Place nextPlace = s.places.findById(raw.get(i + 1).placeId()).orElse(null);
                        if (nextPlace != null) {
                            leg = legView(s, p.name(), p.point(), nextPlace.name(), nextPlace.point(),
                                    estimator.estimate(p.id(), p.point(), nextPlace.id(), nextPlace.point(), scenario));
                        }
                    }
                    LocalTime start = safeTime(st.startTime());
                    stops.add(new Views.StopView(i + 1, p.id(), p.name(), p.category().name(), p.lat(), p.lon(),
                            st.startTime(), start == null ? "" : start.plusMinutes(st.durationMinutes()).toString(),
                            st.durationMinutes(), withHoursNote(st.note(), p), p.indoor(), "manual".equals(run.engine()) || selected.contains(p.id()), leg));
                }
                Views.LegView out = null;
                Views.LegView back = null;
                if (s.lodging != null && !stops.isEmpty()) {
                    Views.StopView first = stops.getFirst();
                    Views.StopView last = stops.getLast();
                    GeoPoint start = new GeoPoint(first.lat(), first.lon());
                    GeoPoint end = new GeoPoint(last.lat(), last.lon());
                    TravelConstraints tc = ctx.constraints();
                    GeoPoint home = tc.returnPoint(date) == null ? s.lodging : tc.returnPoint(date);
                    out = legView(s, s.baseName(), s.lodging, first.name(), start,
                            estimator.estimate(TravelConstraints.LODGING_ID, s.lodging, first.placeId(), start, scenario));
                    back = legView(s, last.name(), end, tc.returnName(date), home,
                            estimator.estimate(last.placeId(), end, tc.returnId(date), home, scenario));
                }
                days.add(new Views.DayView(dayNo, d.date(), weekday(date.getDayOfWeek()), d.theme(),
                        s.weather.get(date), stops, out, back,
                        ctx.usable(date) ? ctx.windowStart(date).toString() : null,
                        ctx.usable(date) ? ctx.windowEnd(date).toString() : null));
            }
        }
        return new Views.PlanView(run.engine(), run.status().name(), run.message(),
                run.draft() == null ? "" : run.draft().summary(), days,
                run.report() == null ? List.of() : run.report().errors(),
                run.report() == null ? List.of() : run.report().warnings(),
                run.turns(), run.toolCalls(), run.revisions(), run.usage(), run.trace());
    }

    private static Views.LegView legView(TripSession s, String fromName, GeoPoint from, String toName, GeoPoint to, LegEstimate leg) {
        boolean domestic = s.destination.domestic();
        return new Views.LegView(leg.recommended().mode().label(), leg.recommended().minutes(),
                domestic ? leg.recommended().fareWon() : 0, leg.distanceKm(),
                domestic ? leg.options() : leg.options().stream()
                        .map(o -> new TransportOption(o.mode(), o.minutes(), 0)).toList(),
                domestic ? DeepLinks.kakao(fromName, from, toName, to) : null,
                DeepLinks.google(from, to, leg.recommended().mode() == TransportMode.TAXI ? TransportMode.TAXI
                        : leg.recommended().mode()));
    }

    /** 일정에 안 넣은 후보마다 동선이 가장 가까운 날을 알려준다. */
    private List<Views.Suggestion> suggestions(TripSession s, Views.PlanView plan) {
        if (plan == null || plan.days().isEmpty()) {
            return List.of();
        }
        Set<String> inPlan = plan.days().stream().flatMap(d -> d.stops().stream()).map(Views.StopView::placeId)
                .collect(Collectors.toSet());
        List<Views.Suggestion> out = new ArrayList<>();
        for (Candidate c : s.candidates.values()) {
            if (!c.resolved() || inPlan.contains(c.placeId())) {
                continue;
            }
            GeoPoint p = new GeoPoint(c.lat(), c.lon());
            Views.DayView best = null;
            double bestKm = Double.MAX_VALUE;
            for (Views.DayView d : plan.days()) {
                for (Views.StopView st : d.stops()) {
                    double km = Distance.km(p, new GeoPoint(st.lat(), st.lon()));
                    if (km < bestKm) {
                        bestKm = km;
                        best = d;
                    }
                }
            }
            if (best != null) {
                out.add(new Views.Suggestion(c.id(), c.name(), best.dayNo(), Math.round(bestKm * 10) / 10.0));
            }
        }
        return out;
    }

    static String badge(FactCheckResult fc) {
        return switch (fc.level()) {
            case OK -> "확인됨";
            case UNKNOWN -> "정보 부족";
            case CAUTION -> "주의";
            case PROBLEM -> "문제";
        };
    }

    static String categoryLabel(String c) {
        return switch (c) {
            case "ATTRACTION" -> "명소";
            case "CULTURE" -> "문화";
            case "NATURE" -> "자연";
            case "FOOD" -> "식당";
            case "CAFE" -> "카페";
            case "SHOPPING" -> "쇼핑";
            case "NIGHTVIEW" -> "야경";
            default -> c;
        };
    }

    static String weekday(DayOfWeek d) {
        return d.getDisplayName(TextStyle.SHORT, Locale.KOREAN);
    }

    private static LocalDate safeDate(String s) {
        try {
            return LocalDate.parse(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static LocalTime safeTime(String s) {
        try {
            return LocalTime.parse(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String csv(String s) {
        String v = s == null ? "" : s;
        if (!v.isEmpty() && "=+-@\t\r\n".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static String md(String s) {
        return s == null ? "" : s.replace("|", "/").replace("\n", " ").replace("\r", " ")
                .replace("<", "&lt;").replace(">", "&gt;").replace("[", "&#91;").replace("]", "&#93;");
    }

    static final String SAVE_FAILED_RETRY = "저장 폴더에 기록하지 못해 반영하지 않았어요. 잠시 뒤 다시 눌러 주세요.";

    /** 저장 폴더에 쓰지 못했다. 503 으로 알린다. */
    public static class StorageException extends RuntimeException {
        public StorageException(String message) {
            super(message);
        }
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String message) {
            super(message);
        }
    }
}
