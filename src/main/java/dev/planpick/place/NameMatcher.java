package dev.planpick.place;

import java.text.Normalizer;
import java.util.Locale;

/** 장소 이름 비교용 정규화. 공백, 기호, 대소문자 차이를 없앤다. */
public final class NameMatcher {

    private NameMatcher() {
    }

    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String n = Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return n.replaceAll("[\\s\\p{Punct}·ㆍ\\-_()\\[\\]]", "");
    }

    /** 0~1 사이 유사도. 한쪽이 다른 쪽을 포함하면 높게, 아니면 공통 바이그램 비율로 본다. */
    public static double similarity(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        if (x.equals(y)) {
            return 1.0;
        }
        if (x.contains(y) || y.contains(x)) {
            return 0.85 * Math.min(x.length(), y.length()) / Math.max(x.length(), y.length()) + 0.15;
        }
        return dice(x, y);
    }

    private static double dice(String x, String y) {
        if (x.length() < 2 || y.length() < 2) {
            return 0;
        }
        java.util.Map<String, Integer> grams = new java.util.HashMap<>();
        for (int i = 0; i < x.length() - 1; i++) {
            grams.merge(x.substring(i, i + 2), 1, Integer::sum);
        }
        int common = 0;
        for (int i = 0; i < y.length() - 1; i++) {
            String g = y.substring(i, i + 2);
            Integer c = grams.get(g);
            if (c != null && c > 0) {
                common++;
                grams.put(g, c - 1);
            }
        }
        return 2.0 * common / ((x.length() - 1) + (y.length() - 1));
    }
}
