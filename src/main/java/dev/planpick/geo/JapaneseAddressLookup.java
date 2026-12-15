package dev.planpick.geo;

import dev.planpick.config.Offline;

import com.fasterxml.jackson.databind.JsonNode;
import dev.planpick.geo.GeoSearchService.Location;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 일본우편 기반 madefor/postal-code-api로 소재지를 확인한 뒤 Geolonia Japanese Addresses v2
 * (일본 디지털청 주소 베이스 레지스트리 기반, CC BY 4.0)에서 번지와 호수를 직접 대조한다.
 * 외부에는 우편번호와 시구별 공개 데이터의 요청 범위만 보낸다.
 */
@Component
public class JapaneseAddressLookup {
    private static final String POSTAL = "https://madefor.github.io/postal-code-api/api/v1/";
    private static final String DATA = "https://japanese-addresses-v2.geoloniamaps.com/api/ja/";
    private static final String CREDIT = "https://github.com/geolonia/japanese-addresses-v2";
    private static final Pattern ZIP = Pattern.compile("(?<![\\d-])(?:〒\\s*)?(\\d{3})-?(\\d{4})(?![\\d-])");
    private static final Pattern STREET = Pattern.compile(
            "(?i)(?<![\\d-])(\\d{1,2})\\s*(?:-?ch[oō]me\\s*-?|丁目\\s*-?|-)"
            + "\\s*(\\d{1,4})(?:\\s*(?:-|番地?)\\s*(\\d{1,4}))?(?:番|号)?(?![\\d-])");
    private static final Pattern ACCESS = Pattern.compile(
            "(?iu)(?:[（(【\\[]|[\\s,、/｜|]+)[^()（）\\[\\]【】,、/｜|]{0,48}"
            + "(?:徒歩|歩いて|도보|\\bwalk(?:ing)?\\b|(?:駅|역|station|出口|출구)[^()（）]{0,20}\\d+\\s*(?:分|분|min))"
            + "[^()（）\\[\\]【】]*[）)】\\]]?\\s*$");
    private static final Pattern LOCALITY = Pattern.compile("[\\p{IsHan}\\p{IsKatakana}\\p{IsHiragana}ー]+$");
    private static final long TTL = Duration.ofHours(12).toNanos();
    private static final int MAX_SECTION = 512 * 1024;

    private final GeoClient client;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final LinkedHashMap<String, Cached<JsonNode>> indices = new LinkedHashMap<>();
    private final LinkedHashMap<String, Cached<String>> sections = new LinkedHashMap<>();
    private record Cached<T>(long timestamp, T value) {
        boolean fresh() { return System.nanoTime() - timestamp < TTL; }
    }

    JapaneseAddressLookup(GeoClient client) {
        this.client = client;
    }

    // 주소 뒤의 역·출구 안내는 경로 정보다. 역전 지명(예: 博多駅前)이나 건물 이름은 보존한다.
    static String withoutAccess(String text) {
        if (text.length() > 300) return text;
        var access = ACCESS.matcher(text);
        // 괄호 없이 띄어 쓴 안내문에서도 시·구와 번지 사이의 공백은 구분자로 쓰지 않는다.
        for (int start = 0; access.find(start); start = access.start() + 1) {
            String before = text.substring(0, access.start()).strip();
            if (lot(before).isPresent()) return before;
        }
        return text;
    }

    private static String normalized(String address) {
        return Normalizer.normalize(address, Normalizer.Form.NFKC)
                .replaceAll("[‐‑‒–—−﹣]", "-").replaceAll("\\s*-\\s*", "-");
    }

    /** 우편번호와 층수를 제외하고 丁目·番·号를 위치 결과와 대조한다. */
    static Optional<Lot> lot(String address) {
        String street = ZIP.matcher(normalized(address)).replaceAll(" ");
        var numbers = STREET.matcher(street);
        if (!numbers.find()) return Optional.empty();
        var town = LOCALITY.matcher(street.substring(0, numbers.start()).strip());
        String area = town.find() ? town.group().replaceFirst("^.*[市区郡]", "") : "";
        Lot lot = new Lot(area, numbers.group(1), numbers.group(2), numbers.group(3));
        return numbers.find() ? Optional.empty() : Optional.of(lot);
    }

    record Lot(String area, String chome, String block, String house) {
        boolean matches(Location point) {
            return lot(point.address()).filter(other -> chome.equals(other.chome) && block.equals(other.block)
                    && (house == null || house.equals(other.house))
                    && (area.isBlank() || other.area.isBlank() || area.equals(other.area))).isPresent();
        }
    }

    public Optional<Location> locate(String address) {
        if (address == null || address.length() > 300) return Optional.empty();
        String normalized = normalized(withoutAccess(address));
        var zip = ZIP.matcher(normalized);
        if (!zip.find()) return Optional.empty();
        String prefix = zip.group(1), rest = zip.group(2);
        if (zip.find()) return Optional.empty();
        var numbers = STREET.matcher(ZIP.matcher(normalized).replaceAll(" "));
        if (!numbers.find()) return Optional.empty();
        int chome = Integer.parseInt(numbers.group(1));
        String block = numbers.group(2), house = numbers.group(3);
        if (numbers.find()) return Optional.empty();
        try {
            JsonNode postal = index(POSTAL + prefix + "/" + rest + ".json");
            if (!postal.path("code").asText().equals(prefix + rest) || postal.path("data").size() != 1)
                return Optional.empty();
            JsonNode ja = postal.path("data").path(0).path("ja");
            String prefecture = ja.path("prefecture").asText(""), city = ja.path("address1").asText("");
            String area = ja.path("address2").asText("");
            if (prefecture.isBlank() || city.isBlank() || area.isBlank()) return Optional.empty();
            String base = DATA + encode(prefecture) + "/" + encode(city);
            for (JsonNode row : index(base + ".json").path("data")) {
                if (!area.equals(row.path("oaza_cho").asText()) || row.path("chome_n").asInt(-1) != chome) continue;
                // 영문 띄어쓰기는 지도마다 다르다. 동 이름이 우편번호와 맞지 않으면 자동 지정하지 않는다.
                String romaji = compact(row.path("oaza_cho_r").asText(""));
                if (!normalized.contains(area) && (romaji.isBlank() || !compact(normalized).contains(romaji)))
                    return Optional.empty();
                String district = area + row.path("chome").asText();
                JsonNode range = row.path("csv_ranges").path("住居表示");
                long start = range.path("start").asLong(-1);
                int length = range.path("length").asInt(-1);
                if (start < 0 || start > Integer.MAX_VALUE || length <= 0 || length > MAX_SECTION)
                    return Optional.empty();
                String csv = section(base + "-" + encode("住居表示") + ".txt", start, length);
                // 인덱스 갱신 중 잘못된 바이트 구간을 받았을 때 다른 동의 좌표를 사용하지 않는다.
                if (!csv.startsWith("住居表示," + district + "\nblk_num,rsdt_num,rsdt_num2,lng,lat\n"))
                    return Optional.empty();
                return match(csv, prefecture + city + district, block, house);
            }
        } catch (IOException | NumberFormatException ignored) {
            // 주소 자료를 못 읽어도 일반 지도 검색을 이어갈 수 있다.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }

    private static Optional<Location> match(String csv, String district, String block, String house) {
        int count = 0;
        double lat = 0, lon = 0;
        for (String line : csv.split("\n")) {
            String[] fields = line.split(",");
            if (fields.length != 5 || !block.equals(fields[0])) continue;
            if (house != null && (!house.equals(fields[1]) || !fields[2].isEmpty())) continue;
            double x = Double.parseDouble(fields[3]), y = Double.parseDouble(fields[4]);
            if (!(x >= 122 && x <= 154 && y >= 20 && y <= 46)) continue;
            lon += x;
            lat += y;
            count++;
        }
        // 호수가 아예 없는 원문만 해당 블록 내 여러 주소 좌표의 중심을 제안한다.
        if (count == 0 || house != null && count != 1) return Optional.empty();
        boolean estimate = house == null;
        String address = district + block + "番" + (estimate ? "" : house + "号");
        return Optional.of(new Location(address, address, lat / count, lon / count, "JP",
                "Geolonia · CC BY 4.0 · " + (estimate ? "블록 추정" : "번지 일치"), "Asia/Tokyo", estimate, CREDIT));
    }

    private static String compact(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private JsonNode index(String url) throws IOException, InterruptedException {
        synchronized (indices) {
            Cached<JsonNode> hit = indices.get(url);
            if (hit != null && hit.fresh()) return hit.value();
        }
        JsonNode data = client.get(url, "");
        synchronized (indices) {
            if (indices.size() >= 32) indices.pollFirstEntry();
            indices.put(url, new Cached<>(System.nanoTime(), data));
        }
        return data;
    }

    private String section(String url, long start, int length) throws IOException, InterruptedException {
        String key = url + "#" + start + ":" + length;
        synchronized (sections) {
            Cached<String> hit = sections.get(key);
            if (hit != null && hit.fresh()) return hit.value();
        }
        String text = readRange(url, start, length);
        synchronized (sections) {
            if (sections.size() >= 32) sections.pollFirstEntry();
            sections.put(key, new Cached<>(System.nanoTime(), text));
        }
        return text;
    }

    String readRange(String url, long start, int length) throws IOException, InterruptedException {
        Offline.check("일본 주소 사전");
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6))
                .header("User-Agent", "PlanPick/1.0 (https://github.com/Khjnnn/planPick)")
                .header("Range", "bytes=" + start + "-" + (start + length - 1)).build();
        var response = http.send(request, info -> info.statusCode() == 206
                ? HttpResponse.BodySubscribers.ofByteArray() : HttpResponse.BodySubscribers.replacing(new byte[0]));
        if (response.body().length != length) throw new IOException();
        return new String(response.body(), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
