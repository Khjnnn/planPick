package dev.planpick.sns;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 국내 시도·시군구 이름 목록. 상호 뒤에 붙은 지점명을 떼어 내고, 목적지 밖 주소를 표시하는 데만 쓴다.
 * 특정 가게나 링크에 맞춘 값은 넣지 않는다.
 */
public final class AreaNames {
    private static final Map<String, String> PROVINCE_OF = new HashMap<>();
    private static final Set<String> NAMES = new LinkedHashSet<>();
    private static final List<String> LONGEST_FIRST;
    private static final Map<String, String> PROVINCE_ALIASES = Map.ofEntries(
            Map.entry("경상남도", "경남"), Map.entry("경상북도", "경북"), Map.entry("전라남도", "전남"),
            Map.entry("전라북도", "전북"), Map.entry("전북특별자치도", "전북"), Map.entry("충청남도", "충남"),
            Map.entry("충청북도", "충북"), Map.entry("경기도", "경기"), Map.entry("강원도", "강원"),
            Map.entry("강원특별자치도", "강원"), Map.entry("제주특별자치도", "제주"), Map.entry("제주도", "제주"));
    private static final Pattern TOWN = Pattern.compile("(?:^|\\s)([가-힣]{2,4})(?:특별자치시|특별시|광역시|시|군)(?=\\s|$)");
    private static final Pattern PROVINCE = Pattern.compile("^\\s*([가-힣]{2,7})(?=\\s)");

    static {
        try (InputStream in = AreaNames.class.getResourceAsStream("/data/kr-areas.txt")) {
            String text = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            for (String line : text.lines().toList()) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] parts = line.split("\\|", -1);
                String province = parts[0].strip();
                NAMES.add(province);
                PROVINCE_OF.putIfAbsent(province, province);
                for (String name : parts[1].strip().split("\\s+")) {
                    if (name.isBlank()) continue;
                    NAMES.add(name);
                    // 광역시의 구는 그 광역시에, 도의 시군은 그 도에 속한다.
                    PROVINCE_OF.putIfAbsent(province + ":" + name, province);
                    if (!Set.of("서울", "부산", "대구", "인천", "광주", "대전", "울산").contains(province)) {
                        PROVINCE_OF.putIfAbsent(name, province);
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        List<String> sorted = new ArrayList<>(NAMES);
        sorted.removeIf(n -> n.length() < 2);
        sorted.sort(Comparator.comparingInt(String::length).reversed());
        LONGEST_FIRST = List.copyOf(sorted);
    }

    private AreaNames() {
    }

    /** 시도·시군구 이름 그 자체인지(접미사 없는 형태). 두 글자 이상만 본다. */
    static boolean isArea(String token) {
        return token != null && token.length() >= 2 && NAMES.contains(token);
    }

    /** 상호 끝에 붙은 행정구역 이름. 없으면 빈 문자열. 남는 상호가 두 글자 미만이면 떼지 않는다. */
    static String trailingArea(String text) {
        for (String name : LONGEST_FIRST) {
            if (text.endsWith(name) && text.length() - name.length() >= 2) return name;
        }
        return "";
    }

    /**
     * 주소가 목적지와 다른 시·군을 가리키면 그 이름을 돌려준다. 판단할 수 없으면 빈 문자열.
     * 예: 목적지 부산, 주소 "경남 김해시 ..." → "김해".
     */
    public static String outsideDestination(String city, String address) {
        if (city == null || address == null || address.isBlank()) return "";
        String area = PROVINCE_ALIASES.getOrDefault(city.strip(), city.strip());
        String dest = area.replaceFirst("(특별자치시|특별시|광역시|[시군])$", "");
        if (dest.isEmpty() || !NAMES.contains(dest)) return "";
        Matcher town = TOWN.matcher(address);
        String found = "";
        while (town.find()) {
            String name = town.group(1);
            if (NAMES.contains(name)) {
                found = name;
                break;
            }
        }
        if (found.isEmpty()) {
            Matcher province = PROVINCE.matcher(address);
            if (province.find()) {
                String p = PROVINCE_ALIASES.getOrDefault(province.group(1), province.group(1));
                if (NAMES.contains(p) && PROVINCE_OF.containsKey(p) && !p.equals(dest)
                        && !p.equals(PROVINCE_OF.getOrDefault(dest, dest))) return p;
            }
            return "";
        }
        if (found.equals(dest) || area.equals(PROVINCE_OF.get(found))
                || area.equals(dest) && PROVINCE_OF.containsKey(area + ":" + found)
                || city.endsWith("광역시") && PROVINCE_OF.containsKey(dest + ":" + found)) return "";
        return found;
    }

    private static final Pattern STATION = Pattern.compile("([가-힣]{2,6})역(?=$|[^가-힣]|에서|으로|에|앞|근처|부근|출구|쪽)");
    private static final Pattern AREA = Pattern.compile("(?:^|[^가-힣])([가-힣]{2,5}(?:동|읍|면|군|구))(?=$|[^가-힣]|에서|에|쪽|근처)");

    /** 원문에 나온 역·동네 이름. 검색어로 보내지 않고 결과 정렬과 확인 안내에만 쓴다(C05). */
    public static List<String> clues(String text) {
        List<String> found = new ArrayList<>();
        if (text == null || text.isBlank()) return found;
        Matcher station = STATION.matcher(text);
        while (station.find()) {
            String stem = station.group(1);
            if (!stem.matches(".*(?:지|구|영|무|사|이|에서)$") && !found.contains(stem + "역")) found.add(stem + "역");
        }
        Matcher area = AREA.matcher(text);
        while (area.find()) {
            String place = area.group(1);
            if (!place.matches(".*(?:입구|출구|전구|가구|친구|도구|연구|요구|운동|활동|행동|감동|이동|자동|반면|측면|정면|화면|라면|냉면|밀면|쫄면|으면|하면|되면|다면|려면|보면|가면|오면|시면|러면|꾸면|리면|정도면|원이면|우면|라구|하구)$")
                    && !found.contains(place)) found.add(place);
        }
        return found;
    }
}
