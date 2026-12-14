package dev.planpick.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.place.NameMatcher;
import dev.planpick.sns.AreaNames;
import dev.planpick.sns.ExtractedPlaces;
import dev.planpick.sns.SourceText;
import dev.planpick.sns.StructuredPlaces;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 공개 링크 4개의 원문(제목·설명·챕터·캡션)으로 만든 정답 데이터셋에 대해 규칙 기반 추출을 채점한다.
 * 네트워크와 API 키 없이 돈다. 원문은 2026-12-14 로그아웃 상태 공개 페이지에서 옮겨 적었다.
 * 결과는 build/reports/extraction-accuracy.md 에 남긴다.
 */
class ExtractionAccuracyTest {

    record Score(String file, int expected, int found, int extracted, int falsePositives,
                 int fieldsChecked, int fieldsOk, List<String> notes) {}

    @Test
    void measuresPrecisionRecallAndFieldAccuracyAgainstGroundTruth() throws IOException {
        JsonNode root = new ObjectMapper().readTree(resource("expected.json"));
        List<Score> scores = new ArrayList<>();
        for (JsonNode source : root.get("sources")) scores.add(score(source));

        int expected = 0, found = 0, extracted = 0, fp = 0, checked = 0, ok = 0;
        StringBuilder report = new StringBuilder("# 링크 추출 정확도 (규칙 기반, 오프라인)\n\n")
                .append("| 원문 | 필수 장소 | 찾음 | 추출 총수 | 잘못 뽑음 | 세부 항목 |\n|---|---|---|---|---|---|\n");
        for (Score s : scores) {
            expected += s.expected(); found += s.found(); extracted += s.extracted(); fp += s.falsePositives();
            checked += s.fieldsChecked(); ok += s.fieldsOk();
            report.append("| ").append(s.file()).append(" | ").append(s.expected()).append(" | ").append(s.found())
                    .append(" | ").append(s.extracted()).append(" | ").append(s.falsePositives()).append(" | ")
                    .append(s.fieldsOk()).append('/').append(s.fieldsChecked()).append(" |\n");
        }
        double recall = expected == 0 ? 1 : (double) found / expected;
        double precision = extracted == 0 ? 1 : (double) (extracted - fp) / extracted;
        double fieldRate = checked == 0 ? 1 : (double) ok / checked;
        report.append(String.format(Locale.ROOT, "\n- 재현율(필수 장소 중 찾은 비율): %.1f%% (누락률 %.1f%%)\n- 정밀도(잘못 뽑지 않은 비율): %.1f%%\n- 세부 정보 정확도(지점·주소·메뉴·시간·팁·지도·시각): %.1f%%\n",
                recall * 100, (1 - recall) * 100, precision * 100, fieldRate * 100));
        report.append("\n## 세부 메모\n");
        scores.forEach(s -> s.notes().forEach(n -> report.append("- ").append(s.file()).append(": ").append(n).append('\n')));
        Path out = Path.of("build", "reports", "extraction-accuracy.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report.toString());
        System.out.println(report);

        // 회귀 방지 기준선. 개선하면 올린다.
        assertThat(recall).isGreaterThanOrEqualTo(1.0);
        assertThat(fp).isZero();
        assertThat(fieldRate).isGreaterThanOrEqualTo(0.95);
    }

    private Score score(JsonNode source) throws IOException {
        String file = source.get("file").asText();
        String raw = resource(file);
        String title = "";
        StringBuilder body = new StringBuilder();
        for (String line : raw.lines().toList()) {
            if (line.startsWith("#")) {
                if (line.startsWith("# title:") || line.startsWith("# title(ko):")) title = line.substring(line.indexOf(':') + 1).strip();
                continue;
            }
            body.append(line).append('\n');
        }
        SourceText text = new SourceText(source.get("url").asText(), source.get("platform").asText(), title, body.toString(), "");
        List<ExtractedPlaces.Item> items = StructuredPlaces.combine(text, new ExtractedPlaces()).places;
        List<String> notes = new ArrayList<>();
        List<ExtractedPlaces.Item> matched = new ArrayList<>();
        int expected = 0, found = 0, checked = 0, ok = 0;
        for (JsonNode place : source.get("places")) {
            boolean required = !place.has("required") || place.get("required").asBoolean();
            String name = place.get("name").asText();
            ExtractedPlaces.Item item = items.stream().filter(i -> sameName(i, name)).findFirst().orElse(null);
            if (item != null) matched.add(item);
            if (!required) continue;
            expected++;
            if (item == null) {
                notes.add("누락: " + name);
                continue;
            }
            found++;
            String all = String.join(" ", item.name, nz(item.areaHint), nz(item.reason), nz(item.quote), nz(item.feature), nz(item.tip));
            for (String field : List.of("branch", "address", "menu", "hours", "breakTime", "time", "tip")) {
                if (!place.has(field)) continue;
                checked++;
                String want = place.get(field).asText();
                String where = switch (field) {
                    // 상호와 지점이 띄어져 있어야 맞은 것으로 본다. 붙어 있으면 지도 검색에서 지점을 못 가린다.
                    case "branch" -> item.name.endsWith(" " + want) ? want : item.name;
                    case "address" -> nz(item.areaHint);
                    case "menu" -> nz(item.feature) + " " + nz(item.reason);
                    case "tip" -> nz(item.tip) + " " + nz(item.feature);
                    default -> all;
                };
                boolean hit = field.equals("branch") ? where.equals(want) : compact(where).contains(compact(want));
                if (hit) ok++;
                else notes.add(name + " 의 " + field + " 불일치: 기대 '" + want + "', 결과 '" + where.strip() + "'");
            }
            if (!nz(item.areaHint).isBlank()) {
                checked++;
                boolean wantOutside = place.has("outsideCity") && place.get("outsideCity").asBoolean();
                boolean flagged = !AreaNames.outsideDestination(source.get("city").asText(), item.areaHint).isEmpty();
                if (wantOutside == flagged) ok++;
                else notes.add(name + " 목적지 밖 표시 불일치: 기대 " + wantOutside + ", 결과 " + flagged);
            }
            if (place.has("map")) {
                checked++;
                if (!nz(item.mapUrl).isBlank()) ok++; else notes.add(name + " 지도 링크 없음");
            }
        }
        int fp = 0;
        for (ExtractedPlaces.Item item : items) {
            if (matched.contains(item)) continue;
            fp++;
            notes.add("원문에 없는 후보 또는 장소가 아닌 항목: " + item.name);
        }
        for (JsonNode bad : source.get("forbidden")) {
            if (items.stream().anyMatch(i -> compact(i.name).equals(compact(bad.asText())))) {
                notes.add("뽑으면 안 되는 항목을 뽑음: " + bad.asText());
            }
        }
        for (ExtractedPlaces.Item item : items) {
            notes.add("결과 | " + item.name + " | " + item.category + " | 주소=" + nz(item.areaHint) + " | 근거=" + nz(item.reason)
                    + " | 특징=" + nz(item.feature) + " | 팁=" + nz(item.tip) + " | 지도=" + (nz(item.mapUrl).isBlank() ? "-" : "있음"));
        }
        return new Score(file, expected, found, items.size(), fp, checked, ok, notes);
    }

    private static boolean sameName(ExtractedPlaces.Item item, String expected) {
        String a = NameMatcher.normalize(item.name);
        String b = NameMatcher.normalize(expected);
        return !a.isBlank() && (a.equals(b) || a.startsWith(b) || b.startsWith(a) && a.length() >= 2);
    }

    private static String compact(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\-−–~:]", "").toLowerCase(Locale.ROOT);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = ExtractionAccuracyTest.class.getResourceAsStream("/accuracy/" + name)) {
            if (in == null) throw new IOException("missing fixture " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
