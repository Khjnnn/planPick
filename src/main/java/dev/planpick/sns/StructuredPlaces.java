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
            + "|[가-힣]+[동리]\\s+산\\s*\\d+(?:-\\d+)?|〒\\s*[0-9０-９]|\\d+\\s*ch[oō]me(?:\\s|[-−－–ー])|\\d{3}[-−－]\\d{4}(?:$|\\s)|\\S+[都道府県].*?[市区町村].*?[番丁目0-9]|〒\\d|\\d+丁目|\\d{1,2}-\\d{1,2}-\\d{1,2}(?!\\d)|\\d+ .+ (?:road|rd|street|st|avenue|ave|boulevard|blvd|lane|ln|drive|dr|way|place|pl)\\b)");
    private static final Pattern BUILDING = Pattern.compile("([가-힣0-9·-]+[로길])\\s+(\\d+(?:-\\d+)?)\\b");
    private static final Pattern TIME_RANGE = Pattern.compile("^\\d\\d?:\\d\\d\\s*[~〜～−–—-]\\s*\\d\\d?:\\d\\d.*");
    private static final Pattern HOURS = Pattern.compile(
            "(?i)^(?:[⏰🕐-🕧]\\uFE0F?\\s*(?:영업\\s*시간|운영\\s*시간|営業時間|(?:opening )?hours)?|영업\\s*시간|운영\\s*시간|営業時間|(?:opening )?hours)\\s*[:：|]?\\s*(.+)");
    private static final Pattern GENERIC = Pattern.compile(
            "(?:intro|outro|opening|ending|highlights?|timeline|day\\d+|\\d+일차|인트로|오프닝|시작|잡담|잡설|수다|일상|"
                    + "프롤로그|에필로그|엔딩|마무리|예고|예고편|하이라이트|구독|광고|협찬|이동|도착|출발|"
                    + "숙소|호텔|객실|(?:스위트|디럭스|싱글|더블|패밀리|트윈|스탠다드)?룸(?:투어)?|체크인|체크아웃|수영장|조식|아침|점심|저녁|야식|"
                    + "맛집|식당|카페|메뉴|가격|주차|추천|후기|총평|리뷰|쇼핑|관광|산책|"
                    + "영상제목|제목|설명|영상설명|본문|자막|댓글|더보기|고정댓글|정보|위치정보|title|description|caption|"
                    + "서울|부산|대구|인천|광주|대전|울산|세종|경주|전주|여수|강릉|속초|제주도?|도쿄|오사카)");
    private static final Pattern FOOD = Pattern.compile(
            "맛집|식당|식품|레스토랑|주점|츠케멘|카이센동|야키니쿠|모츠나베|이자카야|우나기|오마카세|돈카츠|돈카스|카츠동|규카츠|우동|야키토리|국밥|곰탕|설렁탕|탕집|갈비|갈치|고기|구이|횟집|회관|수산|"
                    + "식육|김밥|죽집|팥죽|분식|떡볶이|쭈꾸미|주꾸미|냉면|밀면|국수|스시|라멘|피자|버거|"
                    + "국$|탕(?:본점)?$|食堂|居酒屋|ラーメン|うどん|焼肉|寿司|鮨|restaurant|kitchen|bistro|izakaya");
    private static final Pattern FIELD_MARKER = Pattern.compile("(?:📍|🔖|⭐\\uFE0F?|⏰|🕒|☎\\uFE0F?|📞|💰|🅿\\uFE0F?)");
    private static final Pattern HOTEL = Pattern.compile(
            "호텔|리조트|게스트하우스|호스텔|하얏트|메리어트|힐튼|쉐라톤|노보텔|hotel|resort|hostel");
    // 음식·장소 그림 문자로 시작하는 줄. 같은 구간에 주소나 지도가 있을 때만 상호 줄로 본다.
    private static final Pattern EMOJI_HEADING = Pattern.compile(
            "^(?:(?:[🍔-🍿🌮🌯🥐-🥯🧁-🧋☕🏯⛩🏖🌉🌃🗼🛍✨✅☑]|[👨👩🧑][🏻-🏿]?\\u200D🍳)\\uFE0F?\\s*)+(.{2,60})$");
    private static final Pattern NON_PLACE = Pattern.compile(
            "(?iu)^(?:[@＠🏷]|(?:추천|대표)\\s*메뉴$|.*(?:이용하기|구매하기|공략하기|먹는\\s*법|운영\\s*종료|주문\\s*(?:[&·/]|및)?\\s*결제|익힘\\s*선택|"
                    + "\\s후기|여행\\s*코스|하루\\s*코스|당일\\s*코스|(?:오늘의|여행)\\s*일정|\\d+일차\\s*이동|"
                    + "(?:아침|점심|저녁)\\s*먹기|(?:지출|경비|비용)\\s*정리|입니다[.!]?)$)");
    private static final Pattern MAP_LABEL = Pattern.compile(
            "(?iu)^(?:구글\\s*(?:맵|지도)|google\\s*maps?|지도(?:\\s*링크)?|maps?|카카오맵|네이버\\s*지도)\\s*[:：]?\\s*$");
    private static final Pattern INLINE_TIP = Pattern.compile(
            "^.{0,60}?(?:꿀팁|방문\\s*팁|주문\\s*팁)(?:은|이라면)?\\s*(?:[.…]{2,}|…|[:：])\\s*(.{4,80})$");
    // 번지까지 적은 일본 주소: "福岡市中央区天神2-3-4", "〒810-0001 ...". 상호로 읽지 않는다.
    private static final Pattern JP_ADDRESS = Pattern.compile(
            "^(?:〒?\\s*\\d{3}-?\\d{4}\\s*)?(?:[\\p{IsHan}]{1,4}[都道府県])?[\\p{IsHan}\\p{IsKatakana}ー]{1,8}[市区町村郡]"
                    + "[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー]{0,12}\\s*[0-9０-９]+(?:\\s*[-−－丁目番地号の]\\s*[0-9０-９]+)*.*$");
    // 괄호 속 현지 표기: "미소라멘 텐진점 (ミソラーメン 天神店)". 한글이 없고 일본어 가게 표기가 있을 때만.
    private static final Pattern LOCAL_NAME = Pattern.compile(
            "^(.{2,50}?)\\s*[(（]([^()（）\\p{IsHangul}]*[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}][^()（）\\p{IsHangul}]*)[)）]$");
    private static final Pattern LOCAL_STORE = Pattern.compile("[店館屋亭堂]|本舗");
    // 끝에 오는 음식 이름. 같은 가게를 소개하는 챕터 사이에서 메뉴만 적은 챕터를 가려낼 때 쓴다.
    private static final Pattern DISH_NOUN = Pattern.compile(
            "(칼국수|수제비|막국수|비빔국수|국수|물냉면|비빔냉면|냉면|밀면|돼지국밥|순대국밥|국밥|떡볶이|김밥|비빔밥|덮밥|라멘|우동|"
                    + "돈까스|돈가스|짬뽕|짜장면|만두|전골|찌개|순두부|빙수|파전|전|초밥|회|구이|갈비|보쌈|족발|수육|해장국|곰탕|"
                    + "대구탕|탕|국|죽)$");
    // "💰 900엔~", "가격: 1만 2천원" 처럼 가격만 적은 줄.
    private static final Pattern PRICE = Pattern.compile(
            "(?i)^(?:💰\\uFE0F?|💴|💵|가격|価格|price)\\s*[:：]?\\s*(.{1,40}?(?:\\d|만|천).{0,20})$");
    private static final Pattern STORE_WORD = Pattern.compile(
            "식당|가게|상회|수산|횟집|가든|회관|반점|본점|분점|직영점|\\d{1,2}호점|[가-힣]점$|집$|옥$|당$|관$");

    // 번지 없이 동네까지만 적은 위치 줄. "福岡市中央区天神", "부산 해운대구 중동" 같은 형태는 상호가 아니라 위치다.
    private static final Pattern JP_LOCALITY = Pattern.compile(
            "^(?:[\\p{IsHan}\\p{IsKatakana}ー]{1,6}[都道府県])?[\\p{IsHan}\\p{IsKatakana}ー]{1,8}[市区町郡]"
                    + "(?:[\\p{IsHan}\\p{IsKatakana}ー]{1,6}[区町村])?[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー0-9０-９]{0,10}$");
    private static final Pattern ROAD = Pattern.compile("[가-힣0-9]{1,12}(?:대로|로|길)(?:\\d{1,3}번?길)?");
    private static final Pattern KR_ADMIN = Pattern.compile("[가-힣]{1,7}(?:특별자치시|특별자치도|특별시|광역시|도|시|군|구|동|읍|면|리|가)");

    static boolean looksLikeLocality(String value) {
        String v = value == null ? "" : value.strip().replaceAll("[,、]", " ").replaceAll("\\s+", " ");
        if (v.isEmpty() || v.length() > 40) return false;
        if (JP_LOCALITY.matcher(v.replace(" ", "")).matches()) return true;
        String[] tokens = v.split(" ");
        if (tokens.length < 2 || tokens.length > 5) return false;
        int admin = 0;
        for (int i = 0; i < tokens.length; i++) {
            String t = tokens[i];
            if (KR_ADMIN.matcher(t).matches() || AreaNames.isArea(t)) admin++;
            // 번지 없는 도로명("부산 수영구 광안해변로")도 행정구역 뒤 마지막 낱말이면 주소 힌트다.
            else if (i == tokens.length - 1 && admin >= 1 && ROAD.matcher(t).matches()) admin++;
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
        body = Normalizer.normalize(body, Normalizer.Form.NFC);
        List<String> lines = body.lines().flatMap(StructuredPlaces::splitInlineFields)
                .flatMap(StructuredPlaces::splitPipes)
                .flatMap(StructuredPlaces::splitNameAddress)
                .flatMap(StructuredPlaces::splitNameDescription)
                .map(StructuredPlaces::cleanLine).filter(s -> !s.isBlank() && !s.matches("[._・…]+")).toList();
        lines = withoutComments(lines);
        List<Heading> headings = headings(lines);
        var chapterTimes = new TreeMap<Integer, Heading>();
        for (Heading heading : headings) {
            if (heading.second() >= 0) chapterTimes.putIfAbsent(heading.second(), heading);
        }
        Map<Heading, List<String>> remarks = remarksByChapter(chapterTimes, text.captions());
        Item store = null;
        boolean inMenuRun = false;
        String region = "";
        for (int i = 0; i < headings.size() && places.size() < 40; i++) {
            Heading heading = headings.get(i);
            // "26:26 경주"처럼 지역 이름만 있는 챕터 뒤의 가게는 그 지역 구간에 나온 곳이다(C06).
            String chapterArea = heading.second() >= 0 ? heading.name().strip().replaceFirst("(?:시|군)?\\s*(?:여행|가는\\s*길|도착)?$", "") : "";
            if (heading.second() >= 0 && AreaNames.isArea(chapterArea)) {
                region = chapterArea;
                store = null;
                continue;
            }
            int end = i + 1 == headings.size() ? lines.size() : headings.get(i + 1).index();
            List<String> details = new ArrayList<>(lines.subList(heading.index() + 1, end));
            details.addAll(remarks.getOrDefault(heading, List.of()));
            if (heading.second() >= 0 && store != null && details.stream().allMatch(StructuredPlaces::aside)
                    && (menuOf(store.name, heading.name(), inMenuRun) || menuChapter(store, heading.name()))) {
                // 같은 가게 챕터 뒤에 메뉴 이름만 적은 챕터는 장소가 아니라 그 가게의 메뉴다.
                addMenu(store, heading.name().strip() + "(" + heading.time() + ")");
                inMenuRun = true;
                continue;
            }
            // 한 가게만 소개하는 릴스는 본문 끝에 상호와 주소를 붙이는 경우가 많다.
            if (headings.size() == 1 && heading.second() < 0) {
                // 앞쪽에 이미 다른 주소나 운영시간이 있다면 그 장소의 정보는 소급해서 붙이지 않는다.
                var prefix = lines.subList(0, heading.index());
                if (prefix.stream().noneMatch(StructuredPlaces::locationOrHours)) details.addAll(prefix);
            }
            Item item = readSection(places, heading, lines.get(heading.index()), details, text.title());
            if (item != null && !region.isEmpty() && !item.reason.contains("구간에 나온 곳")) {
                item.reason += " · 영상의 " + region + " 구간에 나온 곳";
            }
            store = item != null && ("FOOD".equals(item.category) || "CAFE".equals(item.category))
                    && heading.second() >= 0 ? item : null;
            inMenuRun = false;
        }
        addInsideStores(places, lines);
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
        if (headings.isEmpty() && places.isEmpty()) {
            for (String name : proseNames(body)) {
                Item item = add(places, name, "", "글에 '○○에서'로 나온 이름 · 장소인지 확인 필요", name, text.title(), "");
                if (item != null) {
                    List<String> about = body.lines().filter(l -> l.contains(name) && l.length() <= 300).toList();
                    if (!about.isEmpty()) item.quote = about.getFirst().length() <= 40 ? about.getFirst() : name;
                }
            }
        }
        ExtractedPlaces result = new ExtractedPlaces();
        result.places.addAll(places.values());
        return result;
    }

    // 화살표·사각형은 상호 표시일 수도, 주소나 지도 링크 앞의 글머리표일 수도 있다.
    private static String cleanLine(String raw) {
        String line = raw.strip().replaceFirst("^(?:[-*]\\s+|[•∙・]\\s*)", "");
        if (line.length() > 300) return line;
        String value = line.replaceFirst("^[■□▶▷►●◆◇▪★☆][\\uFE0E\\uFE0F]?\\s*", "");
        if (ADDRESS_LABEL.matcher(value).matches() || HOURS.matcher(value).matches() ||
                MAP_LABEL.matcher(withoutMap(value)).matches() || value.matches("(?i)^(?:홈페이지|SNS|웹사이트)\\s*[:：].*")) return value;
        return line;
    }

    private static boolean locationOrHours(String line) {
        if (line.length() > 300) return false;
        String value = LABEL.matcher(line).replaceFirst("");
        return ADDRESS.matcher(value).find() || ADDRESS_LABEL.matcher(value).matches() ||
                JP_ADDRESS.matcher(value).matches() || HOURS.matcher(value).matches() || TIME_RANGE.matcher(value).matches();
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

    // 상호처럼 보이는 짧은 줄. 문장·안내·가격·시간·해시태그가 아니어야 한다.
    private static final Pattern NOT_NAME = Pattern.compile(
            "(?iu)[.!?。！？]$|(?:다|요|죠|네요|니다|세요|어요|해요|했다|었다)$|[은는이가을를도]\\s*$|가능|불가|필수|주의|웨이팅|예약|대기|주차"
                    + "|꿀팁|^팁|시간|https?://|#|[:：]|\\d{1,2}:\\d{2}|\\d[\\d,]*\\s*(?:원|엔|円|₩|¥)|에서|으로|하고|그리고");
    private static final Pattern PLACE_WORD = Pattern.compile(
            "(?iu)카페|커피|식당|베이커리|제과|분식|김밥|국밥|횟집|포차|주점|이자카야|가든|회관|반점|본점|[가-힣]점$|해수욕장|공원|시장"
                    + "|미술관|박물관|전망대|타워|cafe|coffee|restaurant|bakery|食堂|店|カフェ");
    private static final Pattern MONEY = Pattern.compile("\\d[\\d,.]*\\s*(?:원|엔|円|₩|¥|달러|위안)|^[₩¥$]\\s*\\d");
    private static final Pattern DESC_SEP = Pattern.compile("^(.{2,40}?)\\s+[–—]\\s+(.{2,120})$|^(.{2,40}?)\\s+-\\s+(.{2,120})$");
    private static final Pattern TIP_WORDS = Pattern.compile(
            "추천|맛집|명소|꿀팁|좋아요|좋음|필수|예약|창가|뷰|야경|일몰|노을|해질녘|웨이팅|주차|분위기|포토|사진");

    /** 상호처럼 보이는 짧은 줄인지. 장소인지는 주변 근거(주소·지도·목록)와 함께 판단한다. */
    static boolean nameLike(String text) {
        if (text == null) return false;
        String v = text.strip().replaceFirst("^[\\p{So}\\p{Sk}\\uFE0F\\s]+", "");
        if (v.length() < 2 || v.length() > 25 || v.split("\\s+").length > 4 || !v.matches(".*\\p{L}.*")) return false;
        if (text.strip().startsWith("#") || NON_PLACE.matcher(text.strip()).find() || MAP_LABEL.matcher(v).matches()
                || NOT_NAME.matcher(v).find() || ADDRESS.matcher(" " + v).find() || looksLikeLocality(v)
                || JP_ADDRESS.matcher(v).matches() || HOURS.matcher(v).matches() || PlaceHighlights.isHintLabel(v)
                || PROMPT.matcher(v).find() || BRACKETED.matcher(v).matches()) return false;
        String key = NameMatcher.normalize(v);
        return key.length() >= 2 && !GENERIC.matcher(key).matches();
    }

    /** 이 줄이 속한 번호 목록에서 이름처럼 보이는 항목 수. */
    private static int numberedNames(List<String> lines, int index) {
        int from = index, to = index;
        while (from > 0 && lines.get(from - 1).matches("^\\d{1,2}[.)、．].*")) from--;
        while (to + 1 < lines.size() && lines.get(to + 1).matches("^\\d{1,2}[.)、．].*")) to++;
        int names = 0;
        for (int i = from; i <= to; i++) {
            Matcher m = NUMBERED.matcher(lines.get(i));
            if (!m.matches()) continue;
            if (!nameLike(LABEL.matcher(m.group(1)).replaceFirst(""))) return 0;
            names++;
        }
        return names;
    }

    /** 바로 다음 줄이 주소(📍·주소: 표시 또는 주소 형태)인지. */
    private static boolean nextIsAddress(List<String> lines, int index) {
        if (index + 1 >= lines.size() || lines.get(index + 1).length() > 300) return false;
        String next = lines.get(index + 1).strip();
        String value = LABEL.matcher(next).replaceFirst("");
        return ADDRESS_LABEL.matcher(next).matches() || ADDRESS.matcher(" " + value).find() && value.length() <= 120
                || looksLikeLocality(value) || JP_ADDRESS.matcher(value).matches() || ROMAN_ADDRESS.matcher(value).find();
    }

    /**
     * "상호 | 주소 | 가격"처럼 세로선으로 나눈 한 줄을 항목별 줄로 나눈다. 오른쪽 조각이 주소나 가격일 때만 나누고,
     * 가격은 가격 줄로 표시해 검색어에 섞이지 않게 한다.
     */
    static java.util.stream.Stream<String> splitPipes(String line) {
        if (line.length() > 300 || !line.matches(".*\\s[|｜]\\s.*")) return java.util.stream.Stream.of(line);
        String[] parts = line.split("\\s+[|｜]\\s+");
        boolean useful = false;
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i].strip();
            if (MONEY.matcher(p).find() && p.length() <= 30 || ADDRESS.matcher(" " + p).find() || looksLikeLocality(p)
                    || JP_ADDRESS.matcher(p).matches() || ROMAN_ADDRESS.matcher(p).find()) useful = true;
        }
        if (!useful) return java.util.stream.Stream.of(line);
        List<String> out = new ArrayList<>();
        out.add(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i].strip();
            out.add(MONEY.matcher(p).find() && p.length() <= 30 && !ADDRESS.matcher(" " + p).find() ? "💰 " + p : p);
        }
        return out.stream();
    }

    /**
     * "상호 — 설명" 한 줄을 상호 줄과 설명 줄로 나눈다. 왼쪽이 상호처럼 보이고 상호 표시어가 있거나 번호·표시 기호가
     * 붙은 줄일 때만 나눈다. 가격이 있으면 메뉴, 방문 팁 낱말이 있으면 팁, 나머지는 특징으로 붙인다.
     */
    static java.util.stream.Stream<String> splitNameDescription(String line) {
        String text = line.strip();
        if (text.length() > 200 || BRACKETED.matcher(text).matches()) return java.util.stream.Stream.of(line);
        Matcher m = DESC_SEP.matcher(text);
        if (!m.matches()) return java.util.stream.Stream.of(line);
        String left = m.group(1) != null ? m.group(1) : m.group(3);
        String right = (m.group(2) != null ? m.group(2) : m.group(4)).strip();
        Matcher numbered = NUMBERED.matcher(left);
        boolean marked = numbered.matches() || LABEL.matcher(left).find();
        String name = numbered.matches() ? numbered.group(1) : left;
        name = LABEL.matcher(name).replaceFirst("").strip();
        if (!nameLike(name) || !marked && !PLACE_WORD.matcher(name).find() || TIME_RANGE.matcher(text).matches()
                || ADDRESS.matcher(" " + right).find() || looksLikeLocality(right)) {
            return java.util.stream.Stream.of(line);
        }
        String detail = MONEY.matcher(right).find() ? "메뉴: " + right
                : TIP_WORDS.matcher(right).find() ? "팁: " + right : "특징: " + right;
        return java.util.stream.Stream.of("📍 " + name, detail);
    }

    // 산문 속 "○○에서" 상호. 표시 기호가 하나도 없는 글에서만 쓰고, 모두 '확인 필요'로 둔다.
    private static final Pattern PROSE_PLACE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])([가-힣A-Za-z][가-힣A-Za-z0-9]{1,14}?(?:커피|카페|식당|베이커리|제과|분식|김밥|국밥|횟집|포차|주점|가든|회관|반점|본점|이네|네집|집|당|옥|관))"
                    + "(?:에서|에 가서|에 들러|에 들렀|에 갔)");

    static List<String> proseNames(String text) {
        List<String> names = new ArrayList<>();
        Matcher m = PROSE_PLACE.matcher(text == null ? "" : text);
        while (m.find() && names.size() < 20) {
            String name = m.group(1);
            String key = NameMatcher.normalize(name);
            if (GENERIC.matcher(key).matches() || AreaNames.isArea(name) || names.contains(name)
                    || name.matches("(?:우리|저희|친구|동생|언니|오빠|누나|형|엄마|아빠|할머니|이모|삼촌)(?:네|집)")) continue;
            names.add(name);
        }
        return names;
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
    private static final Pattern BOXED = Pattern.compile("^[■□▶▷►●◆◇▪★☆][\\uFE0E\\uFE0F]?\\s*(.{1,60})$");
    private static final Pattern BRACKETED = Pattern.compile("^[\\[【「『]\\s*([^\\]】」』]{1,50}?)\\s*[\\]】」』]$");

    // 다른 사람이 쓴 댓글 구역. 작성자가 고정한 댓글(고정댓글)은 챕터 목록이 많아 그대로 읽는다.
    private static final Pattern COMMENTS = Pattern.compile("^[\\[【]?\\s*(?:댓글|comments?)\\s*[\\]】]?\\s*[:：]?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SECTION = Pattern.compile("^[\\[【][^\\]】]{1,20}[\\]】]$");
    // 광고·협찬·문의·해시태그·지도 아닌 링크·가격만 있는 줄. 장소의 설명으로 보지 않는다.
    private static final Pattern ASIDE = Pattern.compile(
            "(?i)^(?:#\\S+\\s*)+$|^https?://\\S+$|광고|협찬|문의|구독|좋아요|알림\\s*설정|\\S+@\\S+\\.\\S+"
                    + "|^(?:가격|금액|price)?\\s*[:：]?\\s*\\d[\\d,.]*\\s*(?:원|엔|円|₩|¥)$");

    private static List<String> withoutComments(List<String> lines) {
        List<String> kept = new ArrayList<>();
        boolean comments = false;
        for (String line : lines) {
            if (COMMENTS.matcher(line.strip()).matches()) {
                comments = true;
                continue;
            }
            if (comments && SECTION.matcher(line.strip()).matches()) comments = false;
            if (!comments) kept.add(line);
        }
        return kept;
    }

    private static boolean aside(String line) {
        return !MAP.matcher(line).find() && ASIDE.matcher(line.strip()).find();
    }

    /** 다음 챕터 직전에 다음 가게 이야기로 넘어가는 자막은 다음 가게에 붙인다. */
    static final int TRANSITION_SECONDS = 120;

    private static Map<Heading, List<String>> remarksByChapter(TreeMap<Integer, Heading> chapters, List<SourceText.Cue> cues) {
        Map<Heading, List<SourceText.Cue>> byChapter = new LinkedHashMap<>();
        for (SourceText.Cue cue : cues) {
            var entry = chapters.floorEntry(cue.second());
            if (entry != null) byChapter.computeIfAbsent(entry.getValue(), key -> new ArrayList<>()).add(cue);
        }
        for (var entry : chapters.entrySet()) {
            var next = chapters.higherEntry(entry.getKey());
            List<SourceText.Cue> own = byChapter.get(entry.getValue());
            if (next == null || own == null) continue;
            List<String> marks = distinctive(next.getValue().name(), entry.getValue().name());
            if (marks.isEmpty()) continue;
            List<String> current = distinctive(entry.getValue().name(), next.getValue().name());
            List<SourceText.Cue> moved = new ArrayList<>();
            // 다음 매장을 잠깐 언급했다가 현재 장소로 돌아오는 경우가 있다. 자막 전체를 넘기지 않는다.
            // 다음 챕터 30초 전에는 실제 전환이 흔하다. 이보다 이른 언급은 직접 지칭한 문장만 옮긴다.
            boolean switched = false;
            var iterator = own.iterator();
            while (iterator.hasNext()) {
                SourceText.Cue cue = iterator.next();
                int untilNext = next.getKey() - cue.second();
                if (cue.second() < entry.getKey() || untilNext > TRANSITION_SECONDS) continue;
                String said = NameMatcher.normalize(cue.text());
                if (current.stream().anyMatch(said::contains)) {
                    switched = false;
                    continue;
                }
                boolean mentionsNext = marks.stream().anyMatch(said::contains);
                if (mentionsNext && untilNext <= 30) switched = true;
                if (mentionsNext || switched) {
                    moved.add(cue);
                    iterator.remove();
                }
            }
            if (moved.isEmpty()) continue;
            moved.addAll(byChapter.getOrDefault(next.getValue(), List.of()));
            byChapter.put(next.getValue(), moved);
        }
        Map<Heading, List<String>> remarks = new LinkedHashMap<>();
        byChapter.forEach((heading, list) -> remarks.put(heading, list.stream().map(SourceText.Cue::text).toList()));
        return remarks;
    }

    /** 다음 가게 이름에만 있는 세 글자 이상 조각. 지점·지역 같은 흔한 조각은 뺀다. */
    private static List<String> distinctive(String next, String current) {
        String name = NameMatcher.normalize(next.replaceAll("\\(.*?\\)", ""));
        String mine = NameMatcher.normalize(current);
        List<String> marks = new ArrayList<>();
        for (int len = Math.min(name.length(), 8); len >= 3; len--) {
            for (int i = 0; i + len <= name.length(); i++) {
                String part = name.substring(i, i + len);
                if (mine.contains(part) || part.matches(".*(?:본점|지점|직영|[가-힣]점$).*") || GENERIC.matcher(part).matches()) continue;
                marks.add(part);
            }
        }
        return marks;
    }

    /** 인트로, 객실 등 후보에서 제외한 챕터도 인접 장소의 자막 경계로 유지한다. */
    private record Heading(int index, String name, String time, int second, boolean listOnly) {
        Heading(int index, String name, String time, int second) {
            this(index, name, time, second, false);
        }
    }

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
            boolean listOnly = false;
            if (number.matches()) {
                // 일반 숫자 목록은 주소나 메뉴 등 장소임을 보여 주는 근거가 있을 때만 채택한다.
                name = LABEL.matcher(number.group(1)).replaceFirst("");
                if (line.matches("^\\d{1,2}[.)、．].*") && !nearLocation(lines, i)) {
                    // 근거 없는 번호 목록은 이름처럼 보이는 항목이 둘 이상 이어질 때만 '확인 필요' 후보로 둔다.
                    if (!nameLike(name) || numberedNames(lines, i) < 2) continue;
                    listOnly = true;
                } else if (!nearLocation(lines, i) && !nameLike(name)) {
                    // ①·1️⃣ 목록이라도 "정말 좋았어요" 같은 문장은 상호가 아니다.
                    continue;
                }
            } else if (label.find()) {
                name = label.replaceFirst("");
            } else {
                Matcher boxed = BOXED.matcher(line), bracketed = BRACKETED.matcher(line), emoji = EMOJI_HEADING.matcher(line);
                if (emoji.matches() && nearLocation(lines, i) && !PlaceHighlights.isHintLabel(emoji.group(1))
                        && !emoji.group(1).matches("^[^:：]{1,12}[:：].*")) name = emoji.group(1).strip();
                else if (boxed.matches() && nearLocation(lines, i)) name = boxed.group(1).strip();
                else if (bracketed.matches() && nearLocation(lines, i)) name = bracketed.group(1).strip();
                else if (nextIsAddress(lines, i) && (nameLike(line) || bulletName(line))) name = line.strip();
                else continue;
            }
            name = cleanHeading(name);
            if (!NON_PLACE.matcher(name).find() && !MAP_LABEL.matcher(name).matches()
                    && !PROMPT.matcher(name).find() && !ADDRESS_LABEL.matcher(name).matches() && !ADDRESS.matcher(name).find()
                    && !looksLikeLocality(name) && !JP_ADDRESS.matcher(name).matches()
                    && !HOURS.matcher(name).matches() && !PlaceHighlights.isHintLabel(name)) {
                headings.add(new Heading(i, name, "", -1, listOnly));
            }
        }
        return matchChapterLabels(headings, lines);
    }

    // 타임라인과 별도 매장 목록에 같은 장소를 한글·현지 표기 등으로 두 번 적은 경우.
    // 자체 주소가 있는 챕터와 중복 가능성이 있는 지점은 자동 병합하지 않는다.
    private static List<Heading> matchChapterLabels(List<Heading> headings, List<String> lines) {
        if (headings.stream().noneMatch(h -> h.second() >= 0)) return headings;
        Map<Integer, List<String>> variants = new LinkedHashMap<>();
        for (int i = 0; i < headings.size(); i++) {
            Heading h = headings.get(i);
            if (h.second() < 0 && nearLocation(lines, h.index())) variants.put(i, aliases(h.name()));
        }
        if (variants.isEmpty()) return headings;
        List<Heading> result = new ArrayList<>(headings);
        for (int i = 0; i < headings.size(); i++) {
            Heading chapter = headings.get(i);
            if (chapter.second() < 0) continue;
            int end = i + 1 < headings.size() ? headings.get(i + 1).index() : lines.size();
            if (lines.subList(chapter.index(), end).stream().anyMatch(line -> MAP.matcher(line).find()
                    || locationOrHours(line))) continue;
            String label = chapter.name().replaceFirst("\\s*[(（].*$", "").strip();
            String key = NameMatcher.normalize(label);
            if (key.length() < 3 || GENERIC.matcher(key).matches()) continue;
            int matched = -1;
            for (var entry : variants.entrySet()) {
                if (entry.getValue().stream().noneMatch(v -> v.equals(key)
                        || v.length() >= 4 && key.endsWith(v) && label.contains(" ")
                        || v.length() >= 7 && key.startsWith(v) && key.length() == v.length() + 1)) continue;
                if (matched != -1) { matched = -1; break; }
                matched = entry.getKey();
            }
            if (matched < 0) continue;
            Heading detail = headings.get(matched);
            String name = detail.name().split("\\s+/\\s+", 2)[0].strip();
            String primary = variants.get(matched).getFirst();
            if ((key.equals(primary) && name.matches(".*\\([a-zA-Z ]+\\)")) ||
                    (key.startsWith(primary) && key.length() == primary.length() + 1)) name = label;
            result.set(i, new Heading(chapter.index(), name, chapter.time(), chapter.second()));
            result.set(matched, new Heading(detail.index(), name, "", -1));
        }
        return result;
    }

    private static List<String> aliases(String name) {
        return java.util.Arrays.stream(name.split("\\s+/\\s+"))
                .map(s -> NameMatcher.normalize(s.replaceFirst("\\s*[(（].*$", ""))).toList();
    }

    // 한 시설의 본문에 인용부호로 구분해 소개한 내부 점포. 시설 주소는 매장 입구의 확정 위치가 아니다.
    private static final Pattern INSIDE = Pattern.compile("[<〈《]([^<>〈〉《》\\n]{2,35})[>〉》]");
    private static final Pattern FACILITY = Pattern.compile("입점|내부\\s*매장|테마파크|쇼핑몰|백화점|푸드코트|아울렛|놀이공원|복합시설");

    private static void addInsideStores(Map<String, Item> places, List<String> lines) {
        if (places.size() != 1 || places.values().iterator().next().areaHint.isBlank()) return;
        if (lines.stream().noneMatch(line -> FACILITY.matcher(line).find())) return;
        String address = places.values().iterator().next().areaHint;
        for (String line : lines) {
            if (line.length() > 400) continue;
            Matcher marked = INSIDE.matcher(line);
            while (marked.find() && places.size() < 40) {
                String name = marked.group(1).replaceAll("\\s*[:：]\\s*", " ").strip();
                String suffix = line.substring(marked.end());
                if (!name.matches(".*[가-힣ぁ-んァ-ヿ一-龯].*") || NON_PLACE.matcher(name).find() || AreaNames.isArea(name)
                        || !(suffix.startsWith("에서") || name.matches(".*(?:다이닝|카페|식당|베이커리|매장|본점|지점)$")
                        || line.substring(0, marked.start()).matches(".*입점한\\s*$"))) continue;
                Item item = add(places, name, address, "시설 내 매장 · 정확한 위치 확인 필요", marked.group(), "", "");
                if (item != null) item.category = PlaceKinds.classify(item, line, "");
            }
        }
    }

    // 한 단어 상호도 조사로 끝날 수 있다. 바로 다음 줄에 주소가 있는 경우에만 허용한다.
    private static boolean bulletName(String value) {
        return value.matches("[가-힣]{3,15}[이가을를은는]") && !NOT_NAME.matcher(value.substring(0, value.length() - 1)).find();
    }

    private static String cleanHeading(String value) {
        // 교통 설명만 달린 동네 지도는 앞 매장의 두 번째 지도로 처리하지 않는다.
        if (value.matches("^.{1,38}\\s+[-–—]\\s+.*(?:지하철역|숙소로|숙소를).*위치$")) return "위치정보";
        return value.strip().replaceFirst("\\s+(?:매장\\s*)?정보$", "")
                .replaceFirst("^.{1,22}?(?:맛집|추천|베스트|최애)\\s*[,，]\\s*", "")
                .replaceFirst("^(?:회식|점심|저녁|커피|식사|간식|디저트)[은는][.…]*\\s+", "")
                .replaceFirst("^(?:[가-힣]{1,5}구이|식당|이자카야|야키니쿠|우동|라멘|스시|편집샵|편집숍|카페)\\s+[-–—]\\s+(?=.{2,})", "")
                .replaceFirst("^(?:\\S+\\s+)?(?:이쁜|예쁜|좋은|추천)\\s+(?:카페|식당|맛집)\\s+(?=[가-힣]{3,}$)", "")
                .strip();
    }

    private static boolean nearLocation(List<String> lines, int index) {
        for (int i = index; i < Math.min(lines.size(), index + 9); i++) {
            String line = lines.get(i);
            if (line.length() > 300) continue;
            String value = LABEL.matcher(line).replaceFirst("");
            if (i > index && (NUMBERED.matcher(line).matches() || BOXED.matcher(line).matches()
                    || BRACKETED.matcher(line).matches() || EMOJI_HEADING.matcher(line).matches()
                    || CHAPTER.matcher(line).matches())) break;
            if (MAP.matcher(line).find() || ADDRESS.matcher(value).find() || i > index && looksLikeLocality(value)
                    || i > index && JP_ADDRESS.matcher(value).matches()
                    || ADDRESS_LABEL.matcher(value).matches() || line.contains("추천 메뉴")) return true;
            if (i > index && LABEL.matcher(line).find()) break;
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

    /**
     * 메뉴 챕터 판단. 가게 표시어(식당·본점·○○점 등)가 없는 음식 이름이고,
     * 바로 앞 가게 이름과 같은 음식으로 끝나거나 이미 그 가게의 메뉴 챕터가 이어지는 중일 때만 메뉴로 본다.
     */
    static boolean menuOf(String storeName, String chapter, boolean inMenuRun) {
        String dish = chapter == null ? "" : chapter.strip();
        if (!dish.matches("\\p{IsHangul}{2,12}") || STORE_WORD.matcher(dish).find()
                || HOTEL.matcher(dish).find() || GENERIC.matcher(dish).matches()) return false;
        Matcher dishNoun = DISH_NOUN.matcher(dish);
        if (!dishNoun.find() || dish.equals(dishNoun.group(1))) return false;
        if (inMenuRun) return true;
        // 앞 챕터가 지점·가게 표시어까지 적은 상호일 때만 뒤의 맨 음식 이름을 메뉴로 본다.
        // "할매국밥" 다음 "쌍둥이국밥"처럼 표시어 없는 상호가 이어지는 목록은 각각 가게로 둔다.
        if (!storeName.strip().contains(" ") && !STORE_WORD.matcher(storeName.strip()).find()) return false;
        // 지점은 splitBranch가 띄어 둔 마지막 낱말이다. "늘봄칼국수 본점" -> "늘봄칼국수".
        String trimmed = storeName.strip();
        int space = trimmed.lastIndexOf(' ');
        String base = space > 0 && trimmed.substring(space + 1).matches("\\p{IsHangul}{0,4}(?:점|본점|분점|직영점|\\d{1,2}호점)")
                ? trimmed.substring(0, space).replaceAll("\\s+", "")
                : trimmed.replaceAll("\\s+", "").replaceFirst("(?:본점|분점|직영점|\\d{1,2}호점)$", "");
        Matcher storeNoun = DISH_NOUN.matcher(base);
        return storeNoun.find() && storeNoun.group(1).length() >= 2 && storeNoun.group(1).equals(dishNoun.group(1))
                && !base.equals(dish);
    }

    // 메뉴 이름에 흔히 붙는 꾸밈말. "양념갈비", "비빔칼국수", "감자국수"처럼 꾸밈말과 음식 이름만으로 된 챕터를 가린다.
    private static final Pattern MENU_ONLY = Pattern.compile(
            "^(?:양념|비빔|물|감자|해물|들깨|바지락|김치|된장|차돌|돼지|소|생|숯불|매운|얼큰|수제|한우|닭|고기|새우|전복|굴|장어|"
                    + "고등어|갈치|해산물|모둠|모듬|특|곱창|막창|크림|토마토|로제|치즈)"
                    + "(?:칼국수|수제비|막국수|국수|냉면|밀면|국밥|떡볶이|김밥|비빔밥|덮밥|라멘|우동|돈까스|돈가스|짬뽕|만두|전골|찌개|"
                    + "빙수|파전|전|초밥|회|구이|갈비|보쌈|족발|수육|해장국|곰탕|탕|국|죽|파스타|피자|리조또|버거)$");
    private static final Pattern DRINK = Pattern.compile(
            "(?:아인슈페너|라떼|아메리카노|에스프레소|커피|에이드|스무디|케이크|크로플|휘낭시에|스콘|빙수|말차|쿠키|타르트|마카롱|"
                    + "푸딩|와플|크루아상|소금빵|베이글|밀크티|티)$");

    /** 가게 챕터 바로 뒤에 꾸밈말+음식 이름, 또는 카페 뒤에 음료·디저트 이름만 적은 챕터는 그 가게의 메뉴다. */
    static boolean menuChapter(Item store, String chapter) {
        String dish = chapter == null ? "" : chapter.strip();
        if (!dish.matches("\\p{IsHangul}{2,12}") || STORE_WORD.matcher(dish).find() || PLACE_WORD.matcher(dish).find()
                || HOTEL.matcher(dish).find()) return false;
        if ("CAFE".equals(store.category)) return DRINK.matcher(dish).find();
        return MENU_ONLY.matcher(dish).matches() && (store.name.contains(" ") || STORE_WORD.matcher(store.name).find());
    }

    private static void addMenu(Item store, String dish) {
        String feature = store.feature == null ? "" : store.feature;
        if (feature.contains(dish.replaceFirst("\\(.*$", ""))) return;
        String next = feature.startsWith("소개 메뉴 · ") ? feature + ", " + dish
                : "소개 메뉴 · " + dish + (feature.isBlank() ? "" : " · " + feature);
        if (next.length() <= 90) store.feature = next;
    }

    private static Item readSection(Map<String, Item> places, Heading heading, String sourceLine,
                                    List<String> details, String title) {
        String name = heading.name();
        String dish = "";
        String local = "";
        Matcher localName = LOCAL_NAME.matcher(name);
        if (localName.matches() && (LOCAL_STORE.matcher(localName.group(2)).find()
                || localName.group(1).matches(".*\\p{IsHangul}.*") && localName.group(2).strip().length() <= 16
                && !FOOD.matcher(localName.group(2)).find())) {
            name = localName.group(1).strip();
            local = localName.group(2).strip();
        }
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
        String price = "";
        List<String> content = new ArrayList<>();
        for (String line : details) {
            if (line.length() > 2400) continue;
            String value = LABEL.matcher(withoutMap(line)).replaceFirst("").replaceFirst("^[🔖📝💡]\\uFE0F?\\s*", "");
            if (value.isBlank() || value.length() > 300) continue;
            Matcher priced = PRICE.matcher(value);
            if (priced.matches() && price.isEmpty()) {
                price = priced.group(1).strip();
                continue;
            }
            Matcher rating = REVIEW.matcher(value);
            if (rating.matches()) {
                review = "게시물 기준 구글 평점 " + rating.group(1);
                continue;
            }
            Matcher addr = ADDRESS_LABEL.matcher(value);
            Matcher time = HOURS.matcher(value);
            if (time.matches() || TIME_RANGE.matcher(value).matches()) {
                String range = time.matches() ? time.group(1) : value;
                if (hours.isBlank()) hours = range;
                else if (TIME_RANGE.matcher(value).matches() && !hours.contains(range)) hours += " / " + range;
            } else if (addr.matches()) {
                if (address.isBlank()) address = addr.group(2);
            } else if (address.isEmpty() && (ADDRESS.matcher(value).find() && value.length() <= 180
                    || looksLikeLocality(value) || JP_ADDRESS.matcher(value).matches() && value.length() <= 160
                    || ROMAN_ADDRESS.matcher(value).find() && value.length() <= 160)) {
                address = value;
            } else {
                // ‘꿀팁은..’에서 요약이 끊기지 않도록 실제 팁을 표시형 문장으로 전달한다.
                Matcher tip = INLINE_TIP.matcher(value);
                content.add(tip.matches() ? "팁: " + tip.group(1) : value);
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
        if (item == null) return null;
        if (heading.listOnly() && PlaceCategory.ATTRACTION.name().equals(item.category) && address.isEmpty()
                && !item.reason.contains("확인 필요")) {
            item.reason += " · 목록에 이름만 있어 장소인지 확인 필요";
        }
        if (dish.isBlank() && heading.second() >= 0 && "FOOD".equals(item.category)) {
            String cuisine = name.split(" ", 2)[0];
            if (cuisine.matches("츠케멘|라멘|야키니쿠|모츠나베|야키토리|우동|스시|오마카세|돈카츠|규카츠")) dish = cuisine;
        }
        if (!dish.isBlank() && item.feature.isBlank()) item.feature = "소개 메뉴 · " + dish;
        PlaceHighlights.summarize(item, content);
        if (address.isEmpty() && item.areaHint.isBlank()) {
            // 주소가 없을 때 원문의 역·동네 이름을 근거로 남겨 같은 이름의 다른 지점과 구별한다(C05).
            List<String> clues = AreaNames.clues(String.join(" ", content));
            if (!clues.isEmpty() && !item.reason.contains("원문 단서")) {
                item.reason += " · 원문 단서 " + String.join("·", clues.subList(0, Math.min(3, clues.size())));
            }
        }
        if (!price.isEmpty() && !item.feature.contains(price)) {
            String withPrice = item.feature.isBlank() ? "가격 " + price : item.feature + " · 가격 " + price;
            if (withPrice.length() <= 90) item.feature = withPrice;
        }
        if (!local.isBlank() && !item.feature.contains(local)) {
            String withLocal = "현지 표기 " + local + (item.feature.isBlank() ? "" : " · " + item.feature);
            item.feature = withLocal.length() <= 90 ? withLocal : withLocal.substring(0, 90);
        }
        if (!dish.isBlank() || PlaceCategory.ATTRACTION.name().equals(item.category) && content.stream().anyMatch(s -> s.matches("^(?:추천\\s*메뉴|대표\\s*메뉴|메뉴|おすすめメニュー|[Mm]enu)\\s*[:：].+"))) {
            item.category = PlaceCategory.FOOD.name();
        }
        item.category = PlaceKinds.classify(item, String.join("\n", details), title);
        return item;
    }

    private static Item add(Map<String, Item> places, String raw, String address, String reason, String quote,
                            String title, String map) {
        String name = raw.strip().replaceFirst("^#\\s*", "").replaceFirst("\\s+#.*$", "");
        String key = NameMatcher.normalize(name);
        if (key.length() < 2 || name.length() > 60 || !name.matches(".*\\p{L}.*")
                || NON_PLACE.matcher(name).find() || MAP_LABEL.matcher(name).matches()
                || name.contains("://") || GENERIC.matcher(key).matches() || name.matches(".*\\s+\\S*(?:빙수|디저트|조식|조식뷔페|룸서비스)$")
                || name.matches("^\\d+:\\d+.*") || HOURS.matcher(name).matches()) {
            return null;
        }
        name = splitBranch(name);
        // 지점명이 붙어도 업종 단어가 이름 끝에 있는 것으로 본다. 예: 할매재첩국 부산본점(C07)
        PlaceCategory category = category(NameMatcher.normalize(withoutBranch(name)), title);
        if (HOTEL.matcher(key).find()) {
            reason += " · 숙박시설";
        }
        if (MENU_ONLY.matcher(key).matches()) {
            reason += " · 가게 이름이 아니라 메뉴 이름일 수 있어 확인 필요";
        } else if (DESCRIPTIVE.matcher(key).matches()) {
            // "거대돼지국밥"처럼 음식 설명만 있는 챕터 제목은 가게 이름인지 원문만으로 알 수 없다.
            reason += " · 가게 이름이 아니라 음식 설명일 수 있어 확인 필요";
        }
        int end = quote.offsetByCodePoints(0, Math.min(quote.codePointCount(0, quote.length()), 40));
        Item item = new Item(name, category.name(), address, reason, quote.substring(0, end), Stance.NEUTRAL);
        item.mapUrl = map;
        Item saved = places.computeIfAbsent(branchKey(places, key, item), ignored -> item);
        if (saved.mapUrl.isBlank()) saved.mapUrl = map;
        if (saved.areaHint.isBlank()) saved.areaHint = address;
        if (saved != item && reason.contains("게시물의 영업시간") && !saved.reason.contains("게시물의 영업시간")) {
            saved.reason += " · " + reason;
        }
        return saved;
    }

    private static final Pattern DISH_TAIL = Pattern.compile(
            "^(\\p{IsHangul}{2,}(?:대구탕|해장국|국밥|칼국수|막국수|냉면|밀면|김밥|떡볶이|순두부|곰탕|갈비|횟집|수산|식당))(\\p{IsHangul}{2,3})$");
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
            // "○○대구탕미포본점"처럼 음식 이름 뒤에 동네 이름이 붙은 경우 음식 이름까지를 상호로 본다.
            Matcher food = DISH_TAIL.matcher(rest);
            if (food.matches()) return food.group(1) + " " + food.group(2) + suffix.group(2);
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

    private static String withoutBranch(String name) {
        String[] parts = name.strip().split("\\s+");
        if (parts.length >= 2 && parts[parts.length - 1].matches("[가-힣A-Za-z0-9]{0,6}(?:본점|직영점|분점|점|店)")) {
            return String.join(" ", java.util.Arrays.copyOf(parts, parts.length - 1));
        }
        return name.replaceFirst("(?:[가-힣]{1,4})?(?:본점|직영점)$", "");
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
