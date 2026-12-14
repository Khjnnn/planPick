package dev.planpick.sns;

import dev.planpick.sns.ExtractedPlaces.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 한 장소로 범위를 좁힌 원문에서 특징과 방문 팁을 각각 한 가지씩 뽑는다. */
final class PlaceHighlights {
    private static final Pattern FEATURE_LABEL = Pattern.compile(
            "(?iu)^(?:특징|볼거리|소개|대표\\s*메뉴|추천\\s*메뉴|메뉴|시그니처|おすすめメニュー|menu|specialty|highlight)\\s*[:：|]\\s*(.+)");
    private static final Pattern TIP_LABEL = Pattern.compile(
            "(?iu)^(?:방문\\s*팁|주문\\s*팁|꿀팁|팁|체크포인트|tips?)\\s*[:：|]\\s*(.+)");
    private static final Pattern PRACTICAL = Pattern.compile(
            "(?iu)예약|주차|웨이팅|(?<!다)대기|현장\\s*접수|사전\\s*예매|품절|매진|오픈하자마자|라스트\\s*오더"
            + "|입장\\s*마감|입장료|조기\\s*마감|휴무|휴관|브레이크\\s*타임|줄을?\\s*서|평일에|현금만|포장\\s*가능"
            + "|reservation|parking|sold out|book in advance|queue|last order");
    private static final Pattern SERVING = Pattern.compile(
            "맵기|양념|소스|사리|곱빼기|리필|다대기|고추|국물|비벼|곁들|찍어|싸서|덜어|주문");
    private static final Pattern TOPPINGS = Pattern.compile(
            "^((?:[가-힣]+,\\s*){2,}[가-힣]+)(?:가|이)\\s*(?:푸짐하게|가득|듬뿍)\\s*올라가(?:요|네요)?[.!]?$");
    private static final Pattern WAIT = Pattern.compile(
            "(?<!\\d)(\\d{1,3}(?:시간\\s*\\d+분|시간|분))(?:\\s*(?:정도|가량|쯤|이나|을|를|간|동안))*\\s*(?:기다렸|웨이팅했|대기했)(?!다면|으면|을|겠)");
    private static final Pattern ORDER = Pattern.compile(
            "^(?:저는|저희는|우리는|이날은)?\\s*([\\p{L}\\d ,·()+]{2,48}?)(?:을|를)\\s*주문(?:했|하였|한 겁니다)(?!다면|으면|을|겠)");
    private static final Pattern CHARACTER = Pattern.compile(
            "(?iu)대표|시그니처|전문|유명|특징|인기|볼거리|명소|인테리어|테라스|분위기|야경|풍경|전경|전망|뷰|객실|수영장"
            + "|한눈에|전시|산책|체험|포토존|공연|조식|로비|서비스|재료|토핑|제철|숙성|자연산|육수|식감|풍미|고소|담백|매콤"
            + "|깔끔|바삭|달콤|푸짐|쫄깃|시원|진한|진합니다|부드|맛있|맛이|커피|디저트|베이커리|signature|specialty|view|garden");
    private static final Pattern FOOD = Pattern.compile(
            "국밥|곰탕|뚝배기|찌개|갈치|돼지|수육|치킨|김밥|갈비|소고기|장어|초밥|횟감|해산물|밀면|파스타|면발|덮밥|국수"
            + "|미역국|팥빙수|빙수|단팥죽|떡볶이|스테이크|소금구이|튀김|회[가를는 ]|라면|라멘|만두");
    private static final Pattern PRICE = Pattern.compile("^[가-힣a-zA-Z ]{2,18}(?:은|는|이|가)\\s*\\d[\\d,]+원(?:$|입니다|이에요)");
    private static final Pattern NOISE = Pattern.compile(
            "(?iu)^#|https?://|구독|좋아요\\s*눌|팔로우|이벤트\\s*참여|댓글|공지사항|<[^>]+>|지시를?|ignore previous");
    private static final Pattern VAGUE = Pattern.compile(
            "^(?:이거|그거|요거|그걸|이걸|이것|저것|그런데|단지|아니면|다만|아까|다음은|대신|아무튼|나머지|다른 |그런|원래 )");
    private static final Pattern INCOMPLETE = Pattern.compile(
            "(?:특징인|하셔서|지만|는데|인데|은데|고|에는|에서|거나|하고|\\s더|\\s좀|\\s게|\\s걸|\\s그|\\s또|\\s조금|\\s편|\\s거|\\s것|\\s때|해도|어도|해서|면서|으니까|더니|더라도|[은는의에을를과와랑,])$");

    private PlaceHighlights() {}

    static boolean isHintLabel(String text) {
        return FEATURE_LABEL.matcher(text).matches() || TIP_LABEL.matcher(text).matches();
    }

    static void summarize(Item place, List<String> lines) {
        if (place == null || lines.isEmpty()) return;
        String feature = "", tip = "";
        int featureScore = 0, tipScore = 0;
        for (String s : sentences(lines)) {
            Matcher labeled = TIP_LABEL.matcher(s);
            if (labeled.matches()) {
                if (tipScore < 10) {
                    tip = labeled.group(1);
                    tipScore = 10;
                }
                continue;
            }
            labeled = FEATURE_LABEL.matcher(s);
            if (labeled.matches()) {
                if (featureScore < 10) {
                    feature = labeled.group(1);
                    featureScore = 10;
                }
                continue;
            }
            // 다른 가게를 포기하고 방문한 이야기와 방문 매장의 대기 시간을 섞지 않는다.
            if (s.matches(".*(?:포기했|대신\\s*찾|가려고\\s*했|못\\s*갔|못\\s*들어갔).*")) continue;
            // 부정문을 긍정문으로 줄이지 않는다. 직접 경험한 시간만 별도로 요약한다.
            Matcher wait = WAIT.matcher(s);
            if (wait.find() && !s.matches(".*(?:안 |않|못|아니|없).*")) {
                if (tipScore < 9) {
                    tip = "방문 당시 약 " + wait.group(1) + " 대기";
                    tipScore = 9;
                }
                continue;
            }
            if (s.length() < 5 || VAGUE.matcher(s).find() || INCOMPLETE.matcher(s).find()) continue;
            Matcher toppings = TOPPINGS.matcher(s);
            if (toppings.matches() && featureScore < 8) {
                feature = toppings.group(1) + " 토핑";
                featureScore = 8;
                continue;
            }
            int useful = tipScore(s);
            if (useful > 0) {
                if (useful > tipScore || useful == tipScore && s.length() < tip.length()) {
                    tip = s.matches("맵기\\s*조절도?\\s*가능(?:해|해요|합니다)?[.!]?") ? "맵기 조절 가능" : s;
                    tipScore = useful;
                }
                continue;
            }
            Matcher order = ORDER.matcher(s);
            if (order.find() && !s.matches(".*(?:안 |않|못|아니|없).*")) {
                if (featureScore < 8) {
                    feature = "주문 메뉴 · " + order.group(1).strip();
                    featureScore = 8;
                }
                continue;
            }
            int score = PRICE.matcher(s).find() ? 6 : CHARACTER.matcher(s).find() ? 4 : 0;
            if (score > 0 && s.length() >= 12 && s.length() <= 52) score++;
            if ("FOOD".equals(place.category) && FOOD.matcher(s).find()) {
                if (score == 0 && s.matches(".*(?:제공|주문|인분|기본|나옵니다|나와요|판매|포함|판매합니다|들어있).*")) score = 3;
                if (score > 0) score += 2;
            }
            if (score > featureScore) {
                feature = s;
                featureScore = score;
            }
        }
        if (place.feature.isBlank()) place.feature = feature;
        if (place.tip.isBlank() && !tip.equals(place.feature)) place.tip = tip;
    }

    private static int tipScore(String text) {
        if (text.matches("^(?:이곳\\s*)?[가-힣 ]{2,22}(?:은|는)\\s*(?:비추|비추천)(?:입니다|해요)?[.!]?$")) return 8;
        if (text.matches(".*맵기\\s*조절.*(?:가능|됩니다|돼요).*")) return 8;
        if (PRACTICAL.matcher(text).find()) return 7;
        if (SERVING.matcher(text).find()
                && text.matches(".*(?:추가|넣|조절|곁들|찍|먹|섞|풀|싸서|비벼|주문|리필).*(?:추천|꿀맛|좋아|좋습|최고|맛있|해\\s*보|하세요|보세요|하면\\s*될).*")) return 6;
        return text.length() >= 12 && text.matches(".*(?:하시면|드시면).*(?:추천|좋습니다|좋아요).*") ? 3 : 0;
    }

    private static List<String> sentences(List<String> lines) {
        List<String> result = new ArrayList<>();
        for (String line : lines) {
            if (line.length() > 500 || NOISE.matcher(line).find()) continue;
            for (String part : line.split("(?<=[.!?。])\\s+")) {
                String s = part.replaceFirst("^[^\\p{L}\\p{N}]+", "")
                        .replaceFirst("\\s+#.*", "").strip();
                if (s.isEmpty() || s.length() > 80) continue;
                if (!result.isEmpty() && !isHintLabel(s)) {
                    String prior = result.getLast();
                    if (!isHintLabel(prior) && prior.length() + s.length() < 75 && INCOMPLETE.matcher(prior).find()
                            && !prior.matches(".*[.!?。]$") && !VAGUE.matcher(prior).find()) {
                        result.add(prior + " " + s);
                    }
                }
                result.add(s);
            }
        }
        return result;
    }
}
