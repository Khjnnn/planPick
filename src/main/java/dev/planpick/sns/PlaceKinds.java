package dev.planpick.sns;

import dev.planpick.place.NameMatcher;
import java.util.regex.Pattern;

/** 한 장소의 이름과 그 구간 안에 있는 업종 정보가 여행 전체 제목보다 우선한다. */
final class PlaceKinds {
    private PlaceKinds() {}

    private static final Pattern CAFE = Pattern.compile(
            "카페|커피|제과점|베이커리|빵집|식빵|크루[아와]상|디저트|喫茶|カフェ|珈琲|ケーキ|パン屋|bakery|coffee|caf[eé]", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEAL = Pattern.compile(
            "키친|다이닝|이자카야|야키니쿠|원시구이|오코노미야키|곱창|타코|돈까스|족발|레스토랑|샤브샤브|스테이크|오리곰탕|수제버거|대표메뉴|식당|덮밥|定食|ステーキ|グルメ|"
            + "会席|海鮮|お好み焼|たこ[焼や]|たこ家|ずわい|かに|カニ|蟹|ふぐ|てっちり|鍋|刺身|食堂|寿司|鮨|焼き鳥|居酒屋|焼肉|ラーメン|うどん|天ぷら|ランチ|拉麺|restaurant|bistro",Pattern.CASE_INSENSITIVE);
    private static final Pattern SIGHT = Pattern.compile(
            "(?:정거장|공항|역사관|기념관|기념비|유적지|문화재|회의장|컨벤션센터|전시장|테마파크|전망대|해수욕장|사원|신사|공원|대교|문화회관|섬|水族館|神社|展望台|遊園地|[a-z]{2,}하우스)$");
    private static final Pattern SHOP = Pattern.compile("편집[숍샵]|백화점|기념품[숍샵]|雑貨|百貨店|ショッピング|소품[숍샵]");
    private static final Pattern RETAIL_LABEL = Pattern.compile("(?im)^\\s*(?:🏷\\uFE0F?|업종\\s*[:：]|분류\\s*[:：])\\s*(카페|베이커리|음식점|식당|쇼핑|테마파크)");

    static String classify(ExtractedPlaces.Item item, String details, String title) {
        String key = NameMatcher.normalize(item.name);
        String kind = item.category == null ? "ATTRACTION" : item.category;
        if (item.reason != null && item.reason.contains("숙박시설")) return kind;
        if (SIGHT.matcher(key).find()) return kind.equals("FOOD") ? "ATTRACTION" : kind;
        if (SHOP.matcher(key).find()) return "SHOPPING";
        if (key.matches(".*(?:테마파크|놀이공원|어드벤처)(?:[가-힣]{2,4})?$")) return "ATTRACTION";
        if (item.feature != null && SHOP.matcher(item.feature).find()) return "SHOPPING";
        if (CAFE.matcher(key).find()) return "CAFE";
        if (MEAL.matcher(key).find()) return "FOOD";
        if (!kind.equals("ATTRACTION") && !kind.equals("FOOD")) return kind;
        var label = RETAIL_LABEL.matcher(details);
        if (label.find()) return switch (label.group(1)) {
            case "카페", "베이커리" -> "CAFE";
            case "쇼핑" -> "SHOPPING";
            case "테마파크" -> "ATTRACTION";
            default -> "FOOD";
        };
        if (SHOP.matcher(details).find() && !MEAL.matcher(details).find()) return "SHOPPING";
        if (MEAL.matcher(details).find()) return "FOOD";
        if (CAFE.matcher(title).find() && title.matches("(?i).*(?:빵집|베이커리|제과점|bakery).*")
                && !title.matches(".*(?:코스|모음|여행기).*") && !MEAL.matcher(title).find()) return "CAFE";
        if (CAFE.matcher(details).find() && !details.contains("식당")) return "CAFE";
        return kind;
    }
}
