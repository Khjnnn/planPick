package dev.planpick.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 게시물·영상 설명에 적힌 영업시간 글을 읽는다. 적힌 것만 읽고, 없는 값은 null 로 둔다.
 * "11:00~21:00 (브레이크타임 15:00~17:00, 라스트오더 20:30) 매주 월요일 휴무" 같은 한 줄을 다룬다.
 */
public record OpeningHours(LocalTime opens, LocalTime closes, LocalTime breakStart, LocalTime breakEnd,
                           LocalTime lastOrder, Set<DayOfWeek> closedDays) {

    private static final String T = "(\\d{1,2})\\s*(?:[:：]\\s*(\\d{2})|[시時]\\s*(?:(\\d{1,2})\\s*[분分])?)";
    private static final String SEP = "\\s*[~〜～\\-–—]\\s*";
    private static final Pattern RANGE = Pattern.compile(T + SEP + T);
    private static final Pattern BREAK = Pattern.compile(
            "(?iu)(?:브레이크\\s*타임|브레이크|break\\s*time|b\\s*/\\s*t|(?<![a-z])bt(?![a-z])|休憩(?:時間)?|中休み|준비\\s*시간)\\s*[:：]?\\s*" + T + SEP + T);
    private static final Pattern LAST_ORDER = Pattern.compile(
            "(?iu)(?:라스트\\s*오더|l\\s*\\.?\\s*o\\s*\\.?(?![a-z])|last\\s*order|주문\\s*마감|ラスト\\s*オーダー)\\s*[:：]?\\s*" + T);
    private static final Pattern KR_CLOSED = Pattern.compile(
            "(?u)(?<![0-9가-힣])(?:매주\\s*)?((?:[월화수목금토일](?:요일)?\\s*[,·/、]?\\s*)+)\\s*(?:정기\\s*)?(?:휴무|휴일|쉼|정기휴무)");
    private static final Pattern JP_CLOSED = Pattern.compile(
            "(?u)定休日\\s*[:：]?\\s*((?:[月火水木金土日](?:曜日?)?\\s*[、,・/]?\\s*)+)");
    private static final Pattern EN_CLOSED = Pattern.compile(
            "(?iu)closed\\s*(?:on\\s*)?((?:(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*\\s*[,/&]?\\s*(?:and\\s*)?)+)");
    private static final Map<Character, DayOfWeek> DAYS = Map.ofEntries(
            Map.entry('월', DayOfWeek.MONDAY), Map.entry('화', DayOfWeek.TUESDAY), Map.entry('수', DayOfWeek.WEDNESDAY),
            Map.entry('목', DayOfWeek.THURSDAY), Map.entry('금', DayOfWeek.FRIDAY), Map.entry('토', DayOfWeek.SATURDAY),
            Map.entry('일', DayOfWeek.SUNDAY), Map.entry('月', DayOfWeek.MONDAY), Map.entry('火', DayOfWeek.TUESDAY),
            Map.entry('水', DayOfWeek.WEDNESDAY), Map.entry('木', DayOfWeek.THURSDAY), Map.entry('金', DayOfWeek.FRIDAY),
            Map.entry('土', DayOfWeek.SATURDAY), Map.entry('日', DayOfWeek.SUNDAY));

    public OpeningHours {
        closedDays = closedDays == null ? Set.of() : Set.copyOf(closedDays);
    }

    public boolean empty() {
        return opens == null && breakStart == null && lastOrder == null && closedDays.isEmpty();
    }

    public static OpeningHours parse(String text) {
        if (text == null || text.isBlank()) return new OpeningHours(null, null, null, null, null, Set.of());
        // 시각 앞의 익일 표시는 심야 영업에서 닫는 시각과 마지막 주문에도 쓰인다.
        String s = text.replace(' ', ' ').replaceAll("(?:翌日?|익일|다음\\s*날|새벽)\\s*(?=\\d{1,2}[:：時시])", "");
        LocalTime bs = null, be = null, lo = null;
        Matcher b = BREAK.matcher(s);
        if (b.find()) {
            bs = time(b, 1);
            be = time(b, 4);
            s = s.substring(0, b.start()) + " ".repeat(b.end() - b.start()) + s.substring(b.end());
        }
        Matcher l = LAST_ORDER.matcher(s);
        if (l.find()) {
            lo = time(l, 1);
            s = s.substring(0, l.start()) + " ".repeat(l.end() - l.start()) + s.substring(l.end());
        }
        LocalTime opens = null, closes = null;
        Matcher r = RANGE.matcher(s);
        if (r.find()) {
            opens = time(r, 1);
            closes = time(r, 4);
            if (opens != null && opens.equals(closes)) opens = closes = null;
        }
        if (bs == null || be == null || !be.isAfter(bs)) bs = be = null;
        return new OpeningHours(opens, closes, bs, be, lo, closedDays(text));
    }

    static Set<DayOfWeek> closedDays(String text) {
        if (text.contains("연중무휴") || text.contains("年中無休") || text.contains("무휴")) return Set.of();
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (Pattern p : new Pattern[]{KR_CLOSED, JP_CLOSED}) {
            Matcher m = p.matcher(text);
            while (m.find()) {
                // "월요일"의 '일', "水曜日"의 '日'은 요일 이름이 아니다.
                for (char c : m.group(1).replaceAll("요일|曜日?", "").toCharArray()) {
                    if (DAYS.containsKey(c)) days.add(DAYS.get(c));
                }
            }
        }
        Matcher en = EN_CLOSED.matcher(text);
        while (en.find()) {
            String g = en.group(1).toLowerCase();
            String[][] names = {{"mon", "MONDAY"}, {"tue", "TUESDAY"}, {"wed", "WEDNESDAY"}, {"thu", "THURSDAY"},
                    {"fri", "FRIDAY"}, {"sat", "SATURDAY"}, {"sun", "SUNDAY"}};
            for (String[] n : names) if (g.contains(n[0])) days.add(DayOfWeek.valueOf(n[1]));
        }
        return days;
    }

    private static LocalTime time(Matcher m, int group) {
        int h = Integer.parseInt(m.group(group));
        String min = m.group(group + 1) != null ? m.group(group + 1) : m.group(group + 2);
        int mm = min == null ? 0 : Integer.parseInt(min);
        if (h == 24 && mm == 0) return LocalTime.of(23, 59);
        if (h > 29 || mm > 59) return null;
        return LocalTime.of(h % 24, mm);
    }

    /** 이 시간대 방문이 브레이크타임과 겹치는지. */
    public static boolean inBreak(Place p, LocalTime start, LocalTime end) {
        return p.breakStart() != null && p.breakEnd() != null
                && start.isBefore(p.breakEnd()) && end.isAfter(p.breakStart());
    }

    /** 음식점·카페에 라스트오더가 지난 뒤 도착하는지. 심야 영업이면 여는 시간부터 센 분으로 비교한다. */
    public static boolean afterLastOrder(Place p, LocalTime start) {
        if (p.lastOrder() == null || p.category() != PlaceCategory.FOOD && p.category() != PlaceCategory.CAFE) return false;
        if (p.opens() == null) return start.isAfter(p.lastOrder());
        return since(p.opens(), start) > since(p.opens(), p.lastOrder());
    }

    /**
     * 도착 시각에 실제로 머물기 시작하는 시각과 막히는 이유. 휴무일, 여는 시각, 브레이크타임, 라스트오더, 마감과
     * 자정 넘김을 한곳에서 판단해 계획·직접 편집·여행 중 재계산이 같은 경계를 쓴다.
     * 경계는 모두 포함한다: 브레이크 시작 시각에 끝나거나 끝나는 시각에 들어가는 방문, 라스트오더 정각 도착은 된다.
     *
     * @param kind    CLOSED_DAY, AFTER_LAST_ORDER, CLOSED, CLOSING, BREAK 중 하나. 문제가 없으면 null
     * @param message 사용자에게 보여 줄 짧은 상태 문구. 문제가 없으면 null
     */
    public record Visit(LocalDateTime start, LocalDateTime end, String kind, String message) {
        public boolean ok() {
            return kind == null;
        }
    }

    public static Visit visit(Place p, LocalDate date, LocalDateTime arrive, int minutes) {
        LocalDateTime start = arrive;
        if (p == null) return new Visit(start, start.plusMinutes(minutes), null, null);
        if (p.closedDays().contains(date.getDayOfWeek())) {
            return new Visit(start, start.plusMinutes(minutes), "CLOSED_DAY", korean(date.getDayOfWeek()) + "요일 휴무");
        }
        boolean hasHours = p.hasOpeningHours() && !p.opens().equals(p.closes());
        boolean overnight = hasHours && p.opens().isAfter(p.closes());
        boolean earlyVisit = overnight && !start.plusMinutes(minutes).isAfter(date.atTime(p.closes()));
        if (hasHours && !earlyVisit && start.isBefore(date.atTime(p.opens()))) {
            start = date.atTime(p.opens());
        }
        String kind = null, message = null;
        if (p.breakStart() != null && p.breakEnd() != null) {
            LocalDateTime bs = date.atTime(p.breakStart()), be = date.atTime(p.breakEnd());
            if (start.isBefore(be) && start.plusMinutes(minutes).isAfter(bs)) {
                start = be;
                kind = "BREAK";
                message = "브레이크타임 " + p.breakStart() + "~" + p.breakEnd() + " · " + p.breakEnd() + "부터 입장";
            }
        }
        LocalDateTime end = start.plusMinutes(minutes);
        if (start.toLocalDate().equals(date) && afterLastOrder(p, start.toLocalTime())) {
            return new Visit(start, end, "AFTER_LAST_ORDER", "라스트오더 " + p.lastOrder() + " 지나 주문 불가");
        }
        if (hasHours) {
            LocalDateTime closes = overnight && !earlyVisit ? date.plusDays(1).atTime(p.closes()) : date.atTime(p.closes());
            if (!start.isBefore(closes)) {
                return new Visit(start, end, "CLOSED", "도착하면 문을 닫아요");
            }
            if (end.isAfter(closes)) {
                return new Visit(start, end, "CLOSING", "마감 전에 다 못 봐요");
            }
        }
        return new Visit(start, end, kind, message);
    }

    public static String korean(DayOfWeek day) {
        return switch (day) {
            case MONDAY -> "월"; case TUESDAY -> "화"; case WEDNESDAY -> "수"; case THURSDAY -> "목";
            case FRIDAY -> "금"; case SATURDAY -> "토"; case SUNDAY -> "일";
        };
    }

    private static int since(LocalTime from, LocalTime t) {
        int d = t.toSecondOfDay() / 60 - from.toSecondOfDay() / 60;
        return d < 0 ? d + 24 * 60 : d;
    }
}
