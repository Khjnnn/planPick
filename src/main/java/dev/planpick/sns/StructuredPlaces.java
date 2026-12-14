package dev.planpick.sns;

import dev.planpick.domain.PlaceCategory;
import dev.planpick.place.NameMatcher;
import dev.planpick.sns.ExtractedPlaces.Item;
import dev.planpick.sns.ExtractedPlaces.Stance;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 영상의 시간표와 캡션의 장소 표기를 읽는다. 이름만으로 좌표나 추천 여부를 추측하지 않는다. */
public final class StructuredPlaces {
    private static final Pattern CHAPTER = Pattern.compile(
            "^[\\[(]?((?:\\d{1,2}:)?\\d{1,3}:[0-5]\\d)[\\])]?\\s*[-–—|.:·]?\\s*(.+)$");
    private static final Pattern NUMBERED = Pattern.compile(
            "^(?:[🥢🍜🍣🍽🍱🥩🍙☕🍴📍📌⭐✨✅✔🔸🔹🏠🌟🏪🚩]\\uFE0F?\\s*)*"
            + "(?:\\d{1,2}\\uFE0F?\\u20E3|[①-⑳🔟]|\\d{1,2}[.)、．]\\s+)\\s*(.+)$");
    private static final Pattern MAP = Pattern.compile(
            "(?i)https://(?:goo\\.gl/maps/|maps\\.app\\.goo\\.gl/|(?:www\\.)?google\\.(?:com|co\\.jp|co\\.kr)/maps[/?]|maps\\.google\\.com/)[^\\s\\p{Z}<>\"'📍]+");
    private static final Pattern PROMPT = Pattern.compile(
            "(?iu)저장\\s*(?:필수|해|하고|하세요|하자)|공유해|구독|팔로우|댓글|더보기|여행\\s*준비|친구\\s*태그|save this|follow me");
    private static final Pattern REVIEW = Pattern.compile(
            "(?iu)^(?:⭐\\uFE0F?|🌟)?\\s*(?:구글\\s*(?:리뷰|평점|별점)|google\\s*(?:rating|review))\\s*[:：]?\\s*([0-4](?:[.]\\d)?|5(?:[.]0)?)\\b.*");
    private static final Pattern DISH = Pattern.compile(
            "^(.{2,50}?)\\s*[(（]([^()（）]{1,22})[)）]$");
    private static final Pattern LABEL = Pattern.compile(
            "(?i)^(?:[🚩📍📌🏠🏪🍽]\\uFE0F?\\s*)?(?:상호명?|가게명?|店名|店舗名|장소명?|식당명|매장명|위치|name|location)\\s*[:：|]\\s*"
                    + "|^[🚩📍📌🏠🏪🍽]\\uFE0F?\\s*");
    private static final Pattern ADDRESS_LABEL = Pattern.compile("(?i)^(주소|도로명주소|住所|所在地|address)\\s*[:：|]?\\s*(.+)");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?iu)(?:^|\\s)(?:(?:[가-힣A-Z0-9·.]+(?:로|길|동)|[가-힣]+\\d+가)\\s*\\d+(?:-\\d+)?(?=$|\\s|\\(|,(?!\\d))"
            + "|〒\\s*[0-9０-９]|\\d+\\s*ch[oō]me(?:\\s|[-−－–ー])|\\d{3}[-−－]\\d{4}(?:$|\\s)|\\S+[都道府県].*?[市区町村].*?[番丁目0-9]|〒\\d|\\d+丁目|\\d{1,2}-\\d{1,2}-\\d{1,2}(?!\\d)|\\d+ .+ (?:road|rd|street|st|avenue|ave|boulevard|blvd|lane|ln|drive|dr|way|place|pl)\\b)");
    private static final Pattern BUILDING = Pattern.compile("([가-힣0-9·-]+[로길])\\s+(\\d+(?:-\\d+)?)\\b");
    private static final Pattern TIME_RANGE = Pattern.compile("^\\d\\d?:\\d\\d\\s*[~-–—]\\s*\\d\\d?:\\d\\d.*");
    private static final Pattern HOURS = Pattern.compile(
            "(?i)^(?:(?:⏰|🕒)\\uFE0F?\\s*(?:영업\\s*시간|운영\\s*시간|営業時間|(?:opening )?hours)?|영업\\s*시간|운영\\s*시간|営業時間|(?:opening )?hours)\\s*[:：|]?\\s*(.+)");
    private static final Pattern GENERIC = Pattern.compile(
            "(?:intro|outro|opening|ending|day\\d+|\\d+일차|인트로|오프닝|시작|잡담|잡설|수다|일상|"
                    + "프롤로그|에필로그|엔딩|마무리|예고|예고편|하이라이트|구독|광고|협찬|이동|도착|출발|"
                    + "숙소|호텔|객실|(?:스위트|디럭스|싱글|더블|패밀리|트윈|스탠다드)?룸(?:투어)?|체크인|체크아웃|수영장|조식|아침|점심|저녁|야식|"
                    + "맛집|식당|카페|메뉴|가격|주차|추천|후기|총평|리뷰|쇼핑|관광|산책|"
                    + "서울|부산|대구|인천|광주|대전|울산|세종|경주|전주|여수|강릉|속초|제주도?|도쿄|오사카)");
    private static final Pattern FOOD = Pattern.compile(
            "맛집|식당|식품|레스토랑|주점|츠케멘|카이센동|야키니쿠|모츠나베|이자카야|우나기|오마카세|돈카츠|돈카스|카츠동|규카츠|우동|야키토리|국밥|곰탕|설렁탕|탕집|갈비|갈치|고기|구이|횟집|회관|수산|"
                    + "식육|김밥|죽집|팥죽|분식|떡볶이|쭈꾸미|주꾸미|냉면|밀면|국수|스시|라멘|피자|버거|"
                    + "국$|탕(?:본점)?$|食堂|居酒屋|ラーメン|うどん|焼肉|寿司|鮨|restaurant|kitchen|bistro|izakaya");
    private static final Pattern FIELD_MARKER = Pattern.compile("(?:📍|🔖|⭐\\uFE0F?|⏰|🕒|☎\\uFE0F?|📞|💰|🅿\\uFE0F?)");
    private static final Pattern HOTEL = Pattern.compile(
            "호텔|리조트|게스트하우스|호스텔|하얏트|메리어트|힐튼|쉐라톤|노보텔|hotel|resort|hostel");

    // 번지 없이 동네까지만 적은 위치 줄. "福岡市中央区天神", "부산 해운대구 중동" 같은 형태는 상호가 아니라 위치다.
    private static final Pattern JP_LOCALITY = Pattern.compile(
            "^(?:[\\p{IsHan}\\p{IsKatakana}ー]{1,6}[都道府県])?[\\p{IsHan}\\p{IsKatakana}ー]{1,8}[市区町郡]"
                    + "(?:[\\p{IsHan}\\p{IsKatakana}ー]{1,6}[区町村])?[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー0-9０-９]{0,10}$");
    private static final Pattern KR_ADMIN = Pattern.compile("[가-힣]{1,7}(?:특별자치시|특별자치도|특별시|광역시|도|시|군|구|동|읍|면|리|가)");

    static boolean looksLikeLocality(String value) {
        String v = value == null ? "" : value.strip().replaceAll("[,、]", " ").replaceAll("\\s+", " ");
        if (v.isEmpty() || v.length() > 40) return false;
        if (JP_LOCALITY.matcher(v.replace(" ", "")).matches()) return true;
        String[] tokens = v.split(" ");
        if (tokens.length < 2 || tokens.length > 5) return false;
        int admin = 0;
        for (String t : tokens) {
            if (KR_ADMIN.matcher(t).matches() || AreaNames.isArea(t)) admin++;
            else return false;
        }
        return admin >= 2;
    }

    private StructuredPlaces() {
    }

    public static ExtractedPlaces combine(SourceText text, ExtractedPlaces found) {
        Map<String, Item> places = new LinkedHashMap<>();
        // 자막은 별도 시간 정보로만 합친다. 본문의 마지막 장소가 나머지 영상 전체를 가져가지 않게 한다.
        String body = text.captions().isEmpty() ? text.text() : text.text().split("\\n\\[자막]\\n", 2)[0];
        List<String> lines = body.lines().flatMap(StructuredPlaces::splitInlineFields)
                .flatMap(StructuredPlaces::splitNameAddress)
                .map(s -> s.strip().replaceFirst("^[-•∙・]\\s+", "")).filter(s -> !s.isBlank()).toList();
        List<Heading> headings = headings(lines);
        var chapterTimes = new TreeMap<Integer, Heading>();
        for (Heading heading : headings) {
            if (heading.second() >= 0) chapterTimes.putIfAbsent(heading.second(), heading);
        }
        Map<Heading, List<String>> remarks = new LinkedHashMap<>();
        for (SourceText.Cue cue : text.captions()) {
            var entry = chapterTimes.floorEntry(cue.second());
            if (entry != null) remarks.computeIfAbsent(entry.getValue(), key -> new ArrayList<>()).add(cue.text());
        }
        for (int i = 0; i < headings.size() && places.size() < 40; i++) {
            Heading heading = headings.get(i);
            int end = i + 1 == headings.size() ? lines.size() : headings.get(i + 1).index();
            List<String> details = new ArrayList<>(lines.subList(heading.index() + 1, end));
            details.addAll(remarks.getOrDefault(heading, List.of()));
            // 한 가게만 소개하는 릴스는 본문 끝에 상호와 주소를 붙이는 경우가 많다.
            if (headings.size() == 1 && heading.second() < 0) details.addAll(lines.subList(0, heading.index()));
            readSection(places, heading, lines.get(heading.index()), details, text.title());
        }
        for (Item item : found.places) {
            String key = NameMatcher.normalize(item.name);
            if (!key.isBlank()) {
                places.merge(branchKey(places, key, item), item, StructuredPlaces::withEvidence);
            }
        }
        if (headings.isEmpty()) {
            // 일반 글에서는 상호가 하나만 명시된 문장만 해당 장소에 귀속한다.
            for (String line : text.text().lines().toList()) {
                if (line.length() > 500) continue;
                String key = NameMatcher.normalize(line);
                var matches = places.entrySet().stream().filter(e -> key.contains(e.getKey())).limit(2).toList();
                if (matches.size() == 1) PlaceHighlights.summarize(matches.getFirst().getValue(), List.of(line));
            }
        }
        ExtractedPlaces result = new ExtractedPlaces();
        result.places.addAll(places.values());
        return result;
    }

    /**
     * 복사 과정에서 줄바꿈이 사라져 "1️⃣상호 📍주소 🔖메뉴 ⭐평점"처럼 한 줄로 붙은 캡션을 항목별 줄로 나눈다.
     * 표시 기호가 두 개 이상 있을 때만 나누므로 일반 문장은 그대로 둔다.
     */
    static java.util.stream.Stream<String> splitInlineFields(String line) {
        Matcher marker = FIELD_MARKER.matcher(line);
        List<Integer> cuts = new ArrayList<>();
        while (marker.find()) if (marker.start() > 0) cuts.add(marker.start());
        if (cuts.size() < 2 || line.length() > 2400) return java.util.stream.Stream.of(line);
        List<String> parts = new ArrayList<>();
        int from = 0;
        for (int cut : cuts) {
            parts.add(line.substring(from, cut));
            from = cut;
        }
        parts.add(line.substring(from));
        return parts.stream();
    }

    // 로마자로 적은 한국·일본 주소: "12 Insadong-gil", "Jongno-gu", "Chuo-ku".
    private static final Pattern ROMAN_ADDRESS = Pattern.compile(
            "(?i)\\b\\d+(?:-\\d+)*\\s+[a-z]+-?(?:gil|ro|daero)\\b|\\b[a-z]+-(?:gu|ku|shi|si|gun|cho|machi)\\b");
    private static final Pattern NAME_ADDRESS = Pattern.compile("^(.{2,60}?)\\s+[-–—|]\\s+(.{4,160})$");

    /** "상호 - 주소" 한 줄을 상호 줄과 주소 줄로 나눈다. 오른쪽이 주소처럼 보일 때만 나눈다. */
    static java.util.stream.Stream<String> splitNameAddress(String line) {
        Matcher m = NAME_ADDRESS.matcher(line.strip());
        if (line.length() > 240 || !m.matches()) return java.util.stream.Stream.of(line);
        String left = m.group(1), right = m.group(2);
        String leftValue = LABEL.matcher(left).replaceFirst("");
        if (leftValue.isBlank() || ADDRESS.matcher(leftValue).find() || TIME_RANGE.matcher(line.strip()).matches()) {
            return java.util.stream.Stream.of(line);
        }
        if (!ADDRESS.matcher(" " + right).find() && !looksLikeLocality(right) && !ROMAN_ADDRESS.matcher(right).find()) {
            return java.util.stream.Stream.of(line);
        }
        return java.util.stream.Stream.of(left, right);
    }

    // "■ 상호", "[상호]", "【상호】" 처럼 목록 기호나 괄호로 감싼 줄. 근처에 주소·지도가 있을 때만 장소로 본다.
    private static final Pattern BOXED = Pattern.compile("^[■□▶▷►●◆◇▪★☆]\\uFE0F?\\s*(.{1,60})$");
    private static final Pattern BRACKETED = Pattern.compile("^[\\[【「『]\\s*([^\\]】」』]{1,50}?)\\s*[\\]】」』]$");

    /** 인트로, 객실 등 후보에서 제외한 챕터도 인접 장소의 자막 경계로 유지한다. */
    private record Heading(int index, String name, String time, int second) {}

    private static List<Heading> headings(List<String> lines) {
        List<Heading> headings = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.length() > 2400 || TIME_RANGE.matcher(line).matches()) continue;
            line = withoutMap(line);
            if (line.length() > 300) continue;
            Matcher chapter = CHAPTER.matcher(line);
            if (chapter.matches()) {
                int seconds = 0;
                for (String part : chapter.group(1).split(":")) seconds = seconds * 60 + Integer.parseInt(part);
                headings.add(new Heading(i, chapter.group(2), chapter.group(1), seconds));
                continue;
            }
            Matcher label = LABEL.matcher(line);
            Matcher number = NUMBERED.matcher(line);
            String name;
            if (number.matches()) {
                // 일반 숫자 목록은 주소나 메뉴 등 장소임을 보여 주는 근거가 있을 때만 채택한다.
                if (line.matches("^\\d{1,2}[.)、．].*") && !nearLocation(lines, i)) continue;
                name = LABEL.matcher(number.group(1)).replaceFirst("");
            } else if (label.find()) {
                name = label.replaceFirst("");
            } else {
                Matcher boxed = BOXED.matcher(line), bracketed = BRACKETED.matcher(line);
                if (boxed.matches() && nearLocation(lines, i)) name = boxed.group(1).strip();
                else if (bracketed.matches() && nearLocation(lines, i)) name = bracketed.group(1).strip();
                else continue;
            }
            if (!PROMPT.matcher(name).find() && !ADDRESS_LABEL.matcher(name).matches() && !ADDRESS.matcher(name).find()
                    && !looksLikeLocality(name)
                    && !HOURS.matcher(name).matches() && !PlaceHighlights.isHintLabel(name)) {
                headings.add(new Heading(i, name, "", -1));
            }
        }
        return headings;
    }

    private static boolean nearLocation(List<String> lines, int index) {
        for (int i = index; i < Math.min(lines.size(), index + 4); i++) {
            String line = lines.get(i);
            if (i > index && (NUMBERED.matcher(line).matches() || BOXED.matcher(line).matches()
                    || BRACKETED.matcher(line).matches())) break;
            String value = LABEL.matcher(line).replaceFirst("");
            if (MAP.matcher(line).find() || ADDRESS.matcher(value).find() || i > index && looksLikeLocality(value)
                    || ADDRESS_LABEL.matcher(line).matches() || line.contains("추천 메뉴")) return true;
        }
        return false;
    }

    private static String withoutMap(String line) {
        return MAP.matcher(line).replaceAll("").replaceFirst("\\s*[-·|:🔗]+\\s*$", "").strip();
    }

    private static String mapKey(String url) {
        // 단축 링크의 공유 옵션은 무시하되 일반 지도 검색의 q, place_id 등은 유지한다.
        if (url.matches("(?i)https://(?:goo\\.gl/maps/|maps\\.app\\.goo\\.gl/).*")) {
            return url.split("[?#]", 2)[0].replaceFirst("/$", "");
        }
        return url;
    }

    // 글 마지막에 여러 가게의 지도를 모은 경우 첫 링크를 마지막 장소에 붙이지 않는다.
    private static String sectionMap(String sourceLine, List<String> details) {
        String url = "";
        for (int i = -1; i < details.size(); i++) {
            Matcher match = MAP.matcher(i < 0 ? sourceLine : details.get(i));
            while (match.find()) {
                String next = match.group().replaceFirst("[.,;!?）)\\]]+$", "");
                if (next.length() > 2048 || !url.isEmpty() && !mapKey(url).equals(mapKey(next))) return "";
                if (url.isEmpty()) url = next;
            }
        }
        return url;
    }

    private static void readSection(Map<String, Item> places, Heading heading, String sourceLine,
                                    List<String> details, String title) {
        String name = heading.name();
        String dish = "";
        Matcher namedDish = DISH.matcher(name);
        if (namedDish.matches() && (FOOD.matcher(namedDish.group(2)).find()
                || namedDish.group(2).matches(".*(?:해산물|생선|장어|돼지고기|소고기|덮밥|면요리|정식|빙수|튀김|초밥|조개구이).*"))) {
            name = namedDish.group(1).strip();
            dish = namedDish.group(2).strip();
        }
        String address = "";
        String review = "";
        String map = sectionMap(sourceLine, details);
        String hours = "";
        List<String> content = new ArrayList<>();
        for (String line : details) {
            if (line.length() > 2400) continue;
            String value = LABEL.matcher(withoutMap(line)).replaceFirst("").replaceFirst("^[🔖📝💡]\\uFE0F?\\s*", "");
            if (value.isBlank() || value.length() > 300) continue;
            Matcher rating = REVIEW.matcher(value);
            if (rating.matches()) {
                review = "게시물 기준 구글 평점 " + rating.group(1);
                continue;
            }
            Matcher addr = ADDRESS_LABEL.matcher(value);
            Matcher time = HOURS.matcher(value);
            if (time.matches()) {
                hours = time.group(1);
            } else if (addr.matches()) {
                address = addr.group(2);
            } else if (address.isEmpty() && (ADDRESS.matcher(value).find() && value.length() <= 180
                    || looksLikeLocality(value) || ROMAN_ADDRESS.matcher(value).find() && value.length() <= 160)) {
                address = value;
            } else {
                content.add(value);
            }
        }
        // "지역 + 상호"에서 주소에도 나타나는 행정구역만 따로 떼어 낸다.
        String[] parts = name.split("\\s+", 2);
        if (parts.length == 2 && parts[0].length() >= 2
                && address.matches(".*" + Pattern.quote(parts[0]) + "(?:특별시|광역시|[시군구동읍면])?\\s+.*")) {
            name = parts[1];
        }
        String quote = address.isEmpty() || heading.second() >= 0 ? sourceLine : address;
        if (!hours.isEmpty()) {
            // 인용문에는 기본 시간만 넣고 브레이크타임 등 부가 정보는 reason에 온전히 남긴다.
            String mainHours = hours.split("[(（]", 2)[0].strip();
            if (!mainHours.isEmpty() && quote.length() + 1 + mainHours.length() <= 40) {
                quote += "\n" + mainHours;
            }
        }
        String reason = heading.second() >= 0 ? "영상 " + heading.time() : "본문에 표시된 장소";
        if (!hours.isEmpty()) reason = (heading.second() >= 0 ? reason + " · " : "") + "게시물의 영업시간 " + hours;
        if (!review.isBlank()) reason = reason.equals("본문에 표시된 장소") ? review : reason + " · " + review;
        Item item = add(places, name, address, reason, quote, title, map);
        if (item == null) return;
        if (dish.isBlank() && heading.second() >= 0 && "FOOD".equals(item.category)) {
            String cuisine = name.split(" ", 2)[0];
            if (cuisine.matches("츠케멘|라멘|야키니쿠|모츠나베|야키토리|우동|스시|오마카세|돈카츠|규카츠")) dish = cuisine;
        }
        if (!dish.isBlank() && item.feature.isBlank()) item.feature = "소개 메뉴 · " + dish;
        if (!dish.isBlank() || PlaceCategory.ATTRACTION.name().equals(item.category) && content.stream().anyMatch(s -> s.matches("^(?:추천\\s*메뉴|대표\\s*메뉴|메뉴|おすすめメニュー|[Mm]enu)\\s*[:：].+"))) {
            item.category = PlaceCategory.FOOD.name();
        }
        PlaceHighlights.summarize(item, content);
    }

    private static Item add(Map<String, Item> places, String raw, String address, String reason, String quote,
                            String title, String map) {
        String name = raw.strip().replaceFirst("^#\\s*", "").replaceFirst("\\s+#.*$", "");
        String key = NameMatcher.normalize(name);
        if (key.length() < 2 || name.length() > 60 || !name.matches(".*\\p{L}.*")
                || name.contains("://") || GENERIC.matcher(key).matches() || name.matches(".*\\s+\\S*(?:빙수|디저트|조식|조식뷔페|룸서비스)$")
                || name.matches("^\\d+:\\d+.*") || HOURS.matcher(name).matches()) {
            return null;
        }
        name = splitBranch(name);
        PlaceCategory category = category(key, title);
        if (HOTEL.matcher(key).find()) {
            reason += " · 숙박시설";
        }
        if (DESCRIPTIVE.matcher(key).matches()) {
            // "거대돼지국밥"처럼 음식 설명만 있는 챕터 제목은 가게 이름인지 원문만으로 알 수 없다.
            reason += " · 가게 이름이 아니라 음식 설명일 수 있어 확인 필요";
        }
        int end = quote.offsetByCodePoints(0, Math.min(quote.codePointCount(0, quote.length()), 40));
        Item item = new Item(name, category.name(), address, reason, quote.substring(0, end), Stance.NEUTRAL);
        item.mapUrl = map;
        Item saved = places.computeIfAbsent(branchKey(places, key, item), ignored -> item);
        if (saved.mapUrl.isBlank()) saved.mapUrl = map;
        if (saved.areaHint.isBlank()) saved.areaHint = address;
        return saved;
    }

    private static final Pattern BRANCH_SUFFIX = Pattern.compile("^(\\p{IsHangul}{2,}?)(본점|직영점|분점|\\d{1,2}호점)$");
    private static final Pattern DESCRIPTIVE = Pattern.compile(
            "^(?:거대|대왕|왕|초대형|대형|역대급|인생|전설의|미친|엄청난|존맛|jmt)\\p{IsHangul}{0,4}"
                    + "(?:국밥|국수|냉면|밀면|돈까스|돈가스|짜장면|짬뽕|떡볶이|김밥|칼국수|버거|피자|빙수|갈비|삼겹살|초밥|라멘|우동)$");

    /**
     * 붙어 쓴 "상호+지점"을 "상호 지점"으로 띄운다. 이미 띄어 쓴 이름이나 한글이 아닌 이름은 그대로 둔다.
     * 지점어(본점·직영점·분점·N호점)나 행정구역 이름이 끝에 올 때만 나눈다.
     */
    static String splitBranch(String name) {
        if (name == null || name.isBlank() || name.matches(".*\\s.*") || !name.matches("\\p{IsHangul}+(?:\\d{1,2}호점)?")) return name;
        Matcher suffix = BRANCH_SUFFIX.matcher(name);
        if (suffix.matches()) {
            String rest = suffix.group(1);
            String area = AreaNames.trailingArea(rest);
            if (!area.isEmpty() && rest.length() - area.length() >= 2) {
                return rest.substring(0, rest.length() - area.length()) + " " + area + suffix.group(2);
            }
            return rest + " " + suffix.group(2);
        }
        if (name.endsWith("점")) {
            String rest = name.substring(0, name.length() - 1);
            String area = AreaNames.trailingArea(rest);
            if (!area.isEmpty() && rest.length() - area.length() >= 2) {
                return rest.substring(0, rest.length() - area.length()) + " " + area + "점";
            }
            return name;
        }
        String area = AreaNames.trailingArea(name);
        if (!area.isEmpty() && name.length() - area.length() >= 3) {
            return name.substring(0, name.length() - area.length()) + " " + area;
        }
        return name;
    }

    // 같은 상호라도 서로 다른 도로명·번지가 명시된 경우 지점별로 유지한다.
    static String building(String address) {
        if (address == null || address.isBlank()) return "";
        String text = Normalizer.normalize(address, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[‐‑‒–—−﹣]", "-");
        Matcher match = BUILDING.matcher(text);
        if (match.find()) return match.group(1) + " " + match.group(2);
        // 해외 주소는 건물번호 구분자를 보존한다. 1-23과 12-3은 다른 번지다.
        if (!text.matches(".*\\d.*") || !text.matches(".*\\p{L}.*")) return "";
        return text.replaceAll("(\\d+)\\s*(?:ch[oō]me\\s*-?|丁目|番地?|号)", "$1-")
                .replaceAll("[\\s,〒.、]+", "").replaceFirst("-$", "");
    }

    static boolean sameBranch(String a, String mapA, String b, String mapB) {
        if (!a.isBlank() && !b.isBlank()) return a.equals(b);
        return mapA.isBlank() || mapB.isBlank() || mapKey(mapA).equals(mapKey(mapB));
    }

    private static String branchKey(Map<String, Item> items, String key, Item item) {
        if (!items.containsKey(key)) return key;
        String address = building(item.areaHint);
        for (var entry : items.entrySet()) {
            if (!entry.getKey().equals(key) && !entry.getKey().startsWith(key + "|")) continue;
            Item old = entry.getValue();
            if (sameBranch(address, item.mapUrl, building(old.areaHint), old.mapUrl)) return entry.getKey();
        }
        return key + "|" + items.size();
    }

    private static PlaceCategory category(String key, String title) {
        if (HOTEL.matcher(key).find()) return PlaceCategory.ATTRACTION;
        if (key.matches(".*(?:카페|커피|カフェ|喫茶店|珈琲|베이커리|제과|다방|디저트|café|cafe|coffee|bakery).*")) return PlaceCategory.CAFE;
        if (key.matches(".*(?:미술관|박물관|美術館|博物館|공연장|전시관|궁궐|museum|gallery).*")) return PlaceCategory.CULTURE;
        if (key.matches(".*(?:해수욕장|공원|公園|海岸|계곡|수목원|폭포|호수|해변|beach|park).*")) return PlaceCategory.NATURE;
        if (key.matches(".*(?:시장|市場|百貨店|백화점|아울렛|쇼핑몰|market|mall).*")) return PlaceCategory.SHOPPING;
        if (key.matches(".*(?:야경|전망대).*")) return PlaceCategory.NIGHTVIEW;
        return FOOD.matcher(key).find() || title.matches(".*(?:맛집|먹방|음식점).*")
                ? PlaceCategory.FOOD : PlaceCategory.ATTRACTION;
    }

    private static Item withEvidence(Item evidence, Item extracted) {
        Item merged = new Item(extracted.name, extracted.category == null ? evidence.category : extracted.category,
                evidence.areaHint.isEmpty() ? extracted.areaHint : evidence.areaHint,
                extracted.reason == null || extracted.reason.isBlank() ? evidence.reason : extracted.reason,
                evidence.quote, extracted.stance);
        merged.mapUrl = evidence.mapUrl;
        merged.feature = extracted.feature == null || extracted.feature.isBlank() ? evidence.feature : extracted.feature;
        merged.tip = extracted.tip == null || extracted.tip.isBlank() ? evidence.tip : extracted.tip;
        return merged;
    }
}
