package dev.planpick.trip;

import dev.planpick.agent.AgentRunResult;
import dev.planpick.agent.BaselinePlanner;
import dev.planpick.agent.ItineraryDraft;
import dev.planpick.agent.ItineraryValidator;
import dev.planpick.agent.PlannerAgent;
import dev.planpick.agent.PlanningContext;
import dev.planpick.agent.TravelConstraints;
import dev.planpick.booking.Booking;
import dev.planpick.booking.BookingExtraction;
import dev.planpick.booking.BookingMapper;
import dev.planpick.booking.BookingReader;
import dev.planpick.domain.GeoPoint;
import dev.planpick.domain.Place;
import dev.planpick.domain.TripRequest;
import dev.planpick.domain.WeatherDay;
import dev.planpick.factcheck.FactCheckResult;
import dev.planpick.factcheck.FactCheckService;
import dev.planpick.place.PlaceProvider;
import dev.planpick.route.DeepLinks;
import dev.planpick.route.Distance;
import dev.planpick.route.LegEstimate;
import dev.planpick.route.MoveScenario;
import dev.planpick.route.TransportMode;
import dev.planpick.route.TravelEstimator;
import dev.planpick.sns.Candidate;
import dev.planpick.sns.CandidateResolver;
import dev.planpick.sns.ExtractedPlaces;
import dev.planpick.sns.PlaceExtractor;
import dev.planpick.sns.SourceReader;
import dev.planpick.sns.SourceText;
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
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 화면 흐름(만들기, 후보 모으기, 일정 짜기, 확정, 여행 중 안내)을 묶는 서비스. */
public class TripService {

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final Map<String, TripSession> trips = new ConcurrentHashMap<>();
    private final PlaceProvider places;
    private final WeatherProvider weatherProvider;
    private final SourceReader reader;
    private final Supplier<PlaceExtractor> extractor;
    private final CandidateResolver resolver;
    private final Supplier<Optional<BookingReader>> bookingReader;
    private final PlannerAgent agent;
    private final BaselinePlanner baseline;
    private final ItineraryValidator validator;
    private final TravelEstimator estimator;
    private final FactCheckService factCheck;

    public TripService(PlaceProvider places, WeatherProvider weatherProvider, SourceReader reader,
                       Supplier<PlaceExtractor> extractor, CandidateResolver resolver,
                       Supplier<Optional<BookingReader>> bookingReader, PlannerAgent agent, BaselinePlanner baseline,
                       ItineraryValidator validator, TravelEstimator estimator, FactCheckService factCheck) {
        this.places = places;
        this.weatherProvider = weatherProvider;
        this.reader = reader;
        this.extractor = extractor;
        this.resolver = resolver;
        this.bookingReader = bookingReader;
        this.agent = agent;
        this.baseline = baseline;
        this.validator = validator;
        this.estimator = estimator;
        this.factCheck = factCheck;
    }

    // ---------- 만들기 ----------

    public Views.TripView create(TripRequest request, MoveScenario scenario) {
        if (places.cityCenter(request.city()).isEmpty()) {
            throw new IllegalArgumentException("지원하지 않는 도시입니다. 데모 데이터는 서울, 부산만 있어요.");
        }
        TripSession s = new TripSession(UUID.randomUUID().toString().substring(0, 8), request,
                scenario == null ? MoveScenario.BALANCED : scenario);
        s.weather = loadWeather(request);
        trips.put(s.id, s);
        return view(s);
    }

    public Views.TripView get(String id) {
        return view(session(id));
    }

    public Views.TripView setScenario(String id, MoveScenario scenario) {
        TripSession s = session(id);
        synchronized (s) {
            s.scenario = scenario;
            return view(s);
        }
    }

    // ---------- 후보 모으기 ----------

    public Views.TripView addSource(String id, String url, String pastedText) {
        TripSession s = session(id);
        SourceText text;
        try {
            text = reader.read(url, pastedText);
        } catch (RuntimeException e) {
            synchronized (s) {
                s.sources.add(new Views.SourceLog(url, "", "", "", 0, "", e.getMessage()));
                return view(s);
            }
        }
        PlaceExtractor ex = extractor.get();
        ExtractedPlaces found;
        String error = null;
        try {
            found = text.text().isBlank() ? new ExtractedPlaces() : ex.extract(text, s.request.city());
        } catch (RuntimeException e) {
            found = new ExtractedPlaces();
            error = "장소를 뽑지 못했습니다: " + e.getClass().getSimpleName();
        }
        synchronized (s) {
            List<Candidate> merged = resolver.merge(s.candidates.values(), found, text, s.request.city());
            s.candidates.clear();
            merged.forEach(c -> s.candidates.put(c.id(), c));
            String note = text.text().isBlank() ? "본문을 읽지 못했어요. 글이나 자막을 붙여넣어 주세요. " + text.note()
                    : text.note();
            s.sources.add(new Views.SourceLog(text.url(), text.platform(), text.title(), ex.name(),
                    found.places.size(), note, error));
            return view(s);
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
                throw new IllegalArgumentException(c.name() + " 은(는) 장소 데이터에서 찾지 못해 일정에 넣을 수 없어요.");
            }
            s.candidates.put(candidateId, c.withSelected(selected));
            return view(s);
        }
    }

    // ---------- 예약 ----------

    public Views.TripView addBookingImage(String id, byte[] image, String contentType) {
        TripSession s = session(id);
        BookingReader r = bookingReader.get()
                .orElseThrow(() -> new IllegalStateException("캡처를 읽으려면 Claude 자격 증명이 필요해요. 시간은 직접 입력할 수 있어요."));
        BookingExtraction e = r.read(image, contentType);
        synchronized (s) {
            s.bookings.add(BookingMapper.toBooking(e, "capture"));
            matchLodging(s);
            return view(s);
        }
    }

    public Views.TripView addBookingManual(String id, BookingExtraction e) {
        TripSession s = session(id);
        synchronized (s) {
            s.bookings.add(BookingMapper.toBooking(e, "manual"));
            matchLodging(s);
            return view(s);
        }
    }

    public Views.TripView removeBooking(String id, String bookingId) {
        TripSession s = session(id);
        synchronized (s) {
            s.bookings.removeIf(b -> b.id().equals(bookingId));
            return view(s);
        }
    }

    public Views.TripView setLodging(String id, double lat, double lon, String name) {
        TripSession s = session(id);
        synchronized (s) {
            s.lodging = new GeoPoint(lat, lon);
            s.lodgingName = name == null || name.isBlank() ? "숙소" : name;
            return view(s);
        }
    }

    /** 숙소 이름이 장소 데이터에 있으면 좌표를 자동으로 채운다. 없으면 지도에서 찍게 한다. */
    private void matchLodging(TripSession s) {
        if (s.lodging != null) {
            return;
        }
        s.bookings.stream().filter(b -> b.kind() == BookingExtraction.Kind.HOTEL && !b.title().isBlank())
                .findFirst()
                .flatMap(b -> resolver.match(b.title(), s.request.city()))
                .ifPresent(p -> {
                    s.lodging = p.point();
                    s.lodgingName = p.name();
                });
    }

    // ---------- 일정 짜기 ----------

    public Views.TripView plan(String id, String engine) {
        TripSession s = session(id);
        PlanningContext ctx;
        synchronized (s) {
            ctx = context(s);
        }
        boolean useClaude = switch (engine == null ? "auto" : engine) {
            case "claude" -> true;
            case "baseline" -> false;
            default -> agent.available();
        };
        if (useClaude && !agent.available()) {
            throw new IllegalStateException("Claude 자격 증명이 없어 기본 플래너만 쓸 수 있어요.");
        }
        AgentRunResult run = useClaude ? agent.plan(ctx) : baseline.plan(ctx);
        synchronized (s) {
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
            s.confirmedRun = s.lastRun;
            s.confirmedAt = LocalDateTime.now(SEOUL).withNano(0);
            s.status = TripSession.Status.CONFIRMED;
            s.finished.clear();
            return view(s);
        }
    }

    public Views.TripView unconfirm(String id) {
        TripSession s = session(id);
        synchronized (s) {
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
        synchronized (s) {
            weather = s.weather;
            AgentRunResult run = s.confirmedRun != null ? s.confirmedRun : s.lastRun;
            if (run != null && run.draft() != null) {
                for (ItineraryDraft.DayPlan d : run.draft().days()) {
                    for (ItineraryDraft.Stop st : d.stops()) {
                        targets.computeIfAbsent(st.placeId(), k -> new ArrayList<>()).add(LocalDate.parse(d.date()));
                    }
                }
            }
            s.candidates.values().stream().filter(Candidate::resolved)
                    .forEach(c -> targets.computeIfAbsent(c.placeId(), k -> new ArrayList<>()));
        }
        Map<String, FactCheckResult> results = new LinkedHashMap<>();
        targets.forEach((placeId, dates) -> places.findById(placeId)
                .filter(p -> p.category().name().equals("FOOD") || p.category().name().equals("CAFE")
                        || isCandidate(s, placeId))
                .ifPresent(p -> results.put(placeId, factCheck.check(p, dates, weather))));
        synchronized (s) {
            s.factChecks.clear();
            s.factChecks.putAll(results);
            return view(s);
        }
    }

    private static boolean isCandidate(TripSession s, String placeId) {
        return s.candidates.values().stream().anyMatch(c -> placeId.equals(c.placeId()));
    }

    // ---------- 요약표 ----------

    public Views.Summary summary(String id) {
        TripSession s = session(id);
        synchronized (s) {
            if (s.status != TripSession.Status.CONFIRMED) {
                throw new IllegalStateException("일정을 확정하면 요약표를 만들 수 있어요.");
            }
            Views.PlanView plan = planView(s, s.confirmedRun);
            List<Views.SummaryDay> days = new ArrayList<>();
            for (Views.DayView d : plan.days()) {
                List<Views.SummaryRow> rows = new ArrayList<>();
                int walk = 0;
                int fare = 0;
                int taxi = 0;
                for (Views.StopView st : d.stops()) {
                    String move = "";
                    if (st.legToNext() != null) {
                        Views.LegView l = st.legToNext();
                        move = l.mode() + " 약 " + l.minutes() + "분" + (l.fareWon() > 0 ? ", 약 " + l.fareWon() + "원" : "");
                        switch (l.mode()) {
                            case "도보" -> walk += l.minutes();
                            case "택시" -> taxi += l.fareWon();
                            default -> fare += l.fareWon();
                        }
                    }
                    FactCheckResult fc = s.factChecks.get(st.placeId());
                    rows.add(new Views.SummaryRow(st.start() + "~" + st.end(), st.name(), categoryLabel(st.category()),
                            st.durationMinutes(), move, st.note(), fc == null ? "" : badge(fc)));
                }
                String w = d.weather() == null ? "예보 없음"
                        : d.weather().summary() + " " + Math.round(d.weather().tempMin()) + "~"
                        + Math.round(d.weather().tempMax()) + "°C, 비 " + d.weather().precipitationProbability() + "%";
                days.add(new Views.SummaryDay(d.dayNo(), d.date(), d.weekday(), d.theme(), w, rows, walk, fare, taxi));
            }
            return new Views.Summary(s.id, s.request.city(), s.confirmedAt.toString(), days);
        }
    }

    public String summaryCsv(String id) {
        Views.Summary sum = summary(id);
        StringBuilder sb = new StringBuilder("﻿일차,날짜,요일,시간,장소,분류,머무는 시간(분),다음 이동,메모,확인\n");
        for (Views.SummaryDay d : sum.days()) {
            for (Views.SummaryRow r : d.rows()) {
                sb.append(String.join(",", List.of(String.valueOf(d.dayNo()), d.date(), d.weekday(), csv(r.time()),
                        csv(r.place()), csv(r.category()), String.valueOf(r.stayMinutes()), csv(r.moveToNext()),
                        csv(r.note()), csv(r.check())))).append('\n');
            }
        }
        return sb.toString();
    }

    public String summaryMarkdown(String id) {
        Views.Summary sum = summary(id);
        StringBuilder sb = new StringBuilder("# " + sum.city() + " 여행 일정\n\n확정: " + sum.confirmedAt() + "\n");
        for (Views.SummaryDay d : sum.days()) {
            sb.append("\n## ").append(d.dayNo()).append("일차 ").append(d.date()).append(" (").append(d.weekday())
                    .append(") ").append(d.theme()).append("\n\n날씨: ").append(d.weather())
                    .append(d.weather().equals("예보 없음") ? "\n\n"
                            : "\n날씨 출처: [Open-Meteo](https://open-meteo.com/) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))\n\n")
                    .append("| 시간 | 장소 | 분류 | 머무는 시간 | 다음 이동 | 확인 |\n|---|---|---|---|---|---|\n");
            for (Views.SummaryRow r : d.rows()) {
                sb.append("| ").append(r.time()).append(" | ").append(md(r.place())).append(" | ").append(r.category())
                        .append(" | ").append(r.stayMinutes()).append("분 | ").append(md(r.moveToNext())).append(" | ")
                        .append(md(r.check())).append(" |\n");
            }
            sb.append("\n도보 약 ").append(d.walkMinutes()).append("분, 대중교통 약 ").append(d.transitFareWon())
                    .append("원, 택시 약 ").append(d.taxiFareWon()).append("원 (추정)\n");
        }
        return sb.toString();
    }

    // ---------- 여행 중: 다음 장소 ----------

    public Views.NextStopView next(String id, int dayNo, LocalTime now, Double lat, Double lon) {
        TripSession s = session(id);
        synchronized (s) {
            if (s.status != TripSession.Status.CONFIRMED) {
                throw new IllegalStateException("일정을 확정하면 다음 장소 안내를 쓸 수 있어요.");
            }
            Views.PlanView plan = planView(s, s.confirmedRun);
            Views.DayView day = plan.days().stream().filter(d -> d.dayNo() == dayNo).findFirst()
                    .orElseThrow(() -> new NotFoundException(dayNo + "일차가 없습니다."));
            LocalDate date = LocalDate.parse(day.date());
            LocalTime t = now == null ? LocalTime.now(SEOUL).withSecond(0).withNano(0) : now;
            Set<String> finished = s.finishedOn(dayNo);
            List<Views.StopView> remaining = day.stops().stream().filter(st -> !finished.contains(st.placeId())).toList();

            GeoPoint here;
            String label;
            if (lat != null && lon != null) {
                here = new GeoPoint(lat, lon);
                label = "지금 위치";
            } else {
                Optional<Views.StopView> last = day.stops().stream().filter(st -> finished.contains(st.placeId()))
                        .reduce((a, b) -> b);
                if (last.isPresent()) {
                    here = new GeoPoint(last.get().lat(), last.get().lon());
                    label = last.get().name();
                } else if (s.lodging != null) {
                    here = s.lodging;
                    label = s.lodgingName;
                } else {
                    here = null;
                    label = "출발지 미정";
                }
            }
            if (remaining.isEmpty()) {
                return new Views.NextStopView(dayNo, day.date(), t.toString(), label, lat, lon, null, null, null, 0,
                        List.of(), "오늘 일정을 모두 마쳤어요.", true);
            }

            MoveScenario scenario = scenarioFor(s, date);
            List<Views.RetimedStop> retimed = new ArrayList<>();
            GeoPoint from = here;
            LocalTime clock = t;
            Views.LegView firstLeg = null;
            String firstEta = null;
            int delay = 0;
            LocalTime dayEnd = context(s).windowEnd(date);
            for (Views.StopView st : remaining) {
                Place p = places.findById(st.placeId()).orElse(null);
                GeoPoint to = new GeoPoint(st.lat(), st.lon());
                int travel = 0;
                if (from != null) {
                    LegEstimate leg = estimator.estimate("here", from, st.placeId(), to, scenario);
                    travel = leg.recommended().minutes();
                    if (firstLeg == null) {
                        firstLeg = legView(label, from, st.name(), to, leg);
                    }
                }
                LocalTime arrive = clock.plusMinutes(travel);
                LocalTime start = arrive;
                if (p != null && p.hasOpeningHours() && p.opens().isBefore(p.closes()) && start.isBefore(p.opens())) {
                    start = p.opens();
                }
                LocalTime end = start.plusMinutes(st.durationMinutes());
                String status = "OK";
                if (p != null && p.hasOpeningHours() && p.opens().isBefore(p.closes()) && end.isAfter(p.closes())) {
                    status = start.isBefore(p.closes()) ? "마감 전에 다 못 봐요" : "도착하면 문을 닫아요";
                } else if (end.isAfter(dayEnd) || end.isBefore(start)) {
                    status = "오늘 안에 어려워요";
                }
                if (firstEta == null) {
                    firstEta = arrive.toString();
                    delay = (int) java.time.Duration.between(LocalTime.parse(st.start()), start).toMinutes();
                }
                retimed.add(new Views.RetimedStop(st.placeId(), st.name(), st.start(), start.toString(),
                        end.toString(), status));
                from = to;
                clock = end;
            }
            return new Views.NextStopView(dayNo, day.date(), t.toString(), label, here == null ? null : here.lat(),
                    here == null ? null : here.lon(), remaining.get(0), firstLeg, firstEta, delay, retimed,
                    tip(delay, retimed, remaining), false);
        }
    }

    public Views.NextStopView markStop(String id, int dayNo, String placeId, LocalTime now, Double lat, Double lon) {
        TripSession s = session(id);
        synchronized (s) {
            s.finishedOn(dayNo).add(placeId);
        }
        return next(id, dayNo, now, lat, lon);
    }

    public Views.NextStopView resetDay(String id, int dayNo) {
        TripSession s = session(id);
        synchronized (s) {
            s.finishedOn(dayNo).clear();
        }
        return next(id, dayNo, null, null, null);
    }

    private static String tip(int delay, List<Views.RetimedStop> retimed, List<Views.StopView> remaining) {
        long trouble = retimed.stream().filter(r -> !r.status().equals("OK")).count();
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

    PlanningContext context(TripSession s) {
        Set<String> must = s.candidates.values().stream().filter(Candidate::selected).map(Candidate::placeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        TravelConstraints constraints = BookingMapper.constraints(s.bookings, s.request.endDate(), s.lodging);
        if (constraints.lodgingName() == null && s.lodgingName != null) {
            constraints = new TravelConstraints(constraints.arrival(), constraints.departure(), constraints.lodging(),
                    s.lodgingName);
        }
        return new PlanningContext(s.request, places, s.weather, must, constraints, s.scenario);
    }

    private Map<LocalDate, WeatherDay> loadWeather(TripRequest r) {
        GeoPoint center = places.cityCenter(r.city()).orElse(null);
        if (center == null) {
            return Map.of();
        }
        try {
            return weatherProvider.forecast(center, r.startDate(), r.endDate()).stream()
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
            throw new NotFoundException("여행을 찾을 수 없습니다. 서버를 다시 켜면 메모리 데이터가 사라져요.");
        }
        return s;
    }

    Views.TripView view(TripSession s) {
        PlanningContext ctx = context(s);
        Views.PlanView plan = s.lastRun == null ? null : planView(s, s.lastRun);
        TravelConstraints c = ctx.constraints();
        Views.ConstraintView cv = new Views.ConstraintView(
                c.arrival() == null ? null : c.arrival().toString(),
                c.departure() == null ? null : c.departure().toString(),
                String.valueOf(ctx.windowStart(s.request.startDate())),
                String.valueOf(ctx.windowEnd(s.request.endDate())));
        List<WeatherDay> weather = ctx.dates().stream().map(s.weather::get).filter(java.util.Objects::nonNull).toList();
        return new Views.TripView(s.id, s.request, s.scenario.name(), s.status.name(),
                List.copyOf(s.candidates.values()), List.copyOf(s.sources), List.copyOf(s.bookings),
                s.lodging == null ? null : new Views.LodgingView(s.lodgingName, s.lodging.lat(), s.lodging.lon()),
                cv, weather, plan, Map.copyOf(s.factChecks), suggestions(s, plan),
                s.confirmedAt == null ? null : s.confirmedAt.toString());
    }

    private Views.PlanView planView(TripSession s, AgentRunResult run) {
        List<Views.DayView> days = new ArrayList<>();
        Set<String> selected = s.candidates.values().stream().filter(Candidate::selected).map(Candidate::placeId)
                .collect(Collectors.toSet());
        if (run.draft() != null) {
            int dayNo = 0;
            for (ItineraryDraft.DayPlan d : run.draft().days()) {
                dayNo++;
                LocalDate date = safeDate(d.date());
                MoveScenario scenario = date == null ? s.scenario : scenarioFor(s, date);
                List<Views.StopView> stops = new ArrayList<>();
                List<ItineraryDraft.Stop> raw = d.stops();
                for (int i = 0; i < raw.size(); i++) {
                    ItineraryDraft.Stop st = raw.get(i);
                    Place p = places.findById(st.placeId()).orElse(null);
                    if (p == null) {
                        continue;
                    }
                    Views.LegView leg = null;
                    if (i + 1 < raw.size()) {
                        Place nextPlace = places.findById(raw.get(i + 1).placeId()).orElse(null);
                        if (nextPlace != null) {
                            leg = legView(p.name(), p.point(), nextPlace.name(), nextPlace.point(),
                                    estimator.estimate(p.id(), p.point(), nextPlace.id(), nextPlace.point(), scenario));
                        }
                    }
                    LocalTime start = safeTime(st.startTime());
                    stops.add(new Views.StopView(i + 1, p.id(), p.name(), p.category().name(), p.lat(), p.lon(),
                            st.startTime(), start == null ? "" : start.plusMinutes(st.durationMinutes()).toString(),
                            st.durationMinutes(), st.note(), p.indoor(), selected.contains(p.id()), leg));
                }
                days.add(new Views.DayView(dayNo, d.date(), date == null ? "" : weekday(date.getDayOfWeek()),
                        d.theme(), date == null ? null : s.weather.get(date), stops));
            }
        }
        return new Views.PlanView(run.engine(), run.status().name(), run.message(),
                run.draft() == null ? "" : run.draft().summary(), days,
                run.report() == null ? List.of() : run.report().errors(),
                run.report() == null ? List.of() : run.report().warnings(),
                run.turns(), run.toolCalls(), run.revisions(), run.usage(), run.trace());
    }

    private static Views.LegView legView(String fromName, GeoPoint from, String toName, GeoPoint to, LegEstimate leg) {
        return new Views.LegView(leg.recommended().mode().label(), leg.recommended().minutes(),
                leg.recommended().fareWon(), leg.distanceKm(), leg.options(),
                DeepLinks.kakao(fromName, from, toName, to),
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
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static String md(String s) {
        return s == null ? "" : s.replace("|", "/");
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String message) {
            super(message);
        }
    }
}
