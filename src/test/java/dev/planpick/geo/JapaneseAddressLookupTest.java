package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class JapaneseAddressLookupTest {
    private final Stub client = new Stub();
    private final List<String> requests = new ArrayList<>();
    private String table = """
            住居表示,博多駅前二丁目
            blk_num,rsdt_num,rsdt_num2,lng,lat
            12,15,,130.415,33.591
            12,150,,130.417,33.593
            13,15,,130.430,33.620
            """;
    private final JapaneseAddressLookup lookup = new JapaneseAddressLookup(client) {
        @Override
        String readRange(String url, long start, int length) {
            requests.add(url + "@" + start + ":" + length);
            return table;
        }
    };

    @Test
    void usesTheSameSectionForRomanizedAndJapaneseAddressesWithoutSendingThePrivateParts() {
        var a = lookup.locate("📍 103 2 Chome−12−１５ Hakata Ekimae, Hakata Ward, Fukuoka, 812-0011").orElseThrow();
        assertThat(a.approximate()).isFalse();
        assertThat(a.countryCode()).isEqualTo("JP");
        assertThat(a.address()).isEqualTo("福岡県福岡市博多区博多駅前二丁目12番15号");
        assertThat(a.source()).contains("Geolonia", "CC BY 4.0", "번지 일치");
        assertThat(a.lat()).isEqualTo(33.591);
        assertThat(a.lon()).isEqualTo(130.415);
        assertThat(lookup.locate("〒812-0011 福岡県福岡市博多区博多駅前2丁目12番15号 佐伯ビル")).contains(a);
        assertThat(lookup.locate("〒8120011 Fukuoka, Hakata Ekimae, 2-12-15 Room 107")).contains(a);
        assertThat(client.urls).hasSize(2);
        assertThat(client.urls.getFirst()).endsWith("/812/0011.json");
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst()).endsWith(".txt@12345:700").doesNotContain("103", "Hakata", "12-15");
    }

    @Test
    void onlyMissingHouseNumbersPermitABlockAverage() {
        var result = lookup.locate("〒812-0011 Fukuoka, Hakata Ekimae, 2 Chome−12 B1").orElseThrow();
        assertThat(result.approximate()).isTrue();
        assertThat(result.lat()).isCloseTo(33.592, within(0.000001));
        assertThat(result.lon()).isCloseTo(130.416, within(0.000001));
        assertThat(result.source()).contains("블록 추정");
        assertThat(lookup.locate("〒812-0011 Hakata Ekimae, 2 Chome-12-1")).isEmpty();
        assertThat(lookup.locate("〒812-0011 Hakata Ekimae, 2 Chome-11")).isEmpty();
    }

    @Test
    void rejectsAnAmbiguousOrIncompleteAddressWithoutFetchingTheTable() {
        assertThat(lookup.locate("〒812-0011")).isEmpty();
        assertThat(lookup.locate("2 Chome-12-15 Hakata Ekimae")).isEmpty();
        assertThat(lookup.locate("〒812-0011 Hakata Ekimae 2-12-15 810-0001")).isEmpty();
        assertThat(client.urls).isEmpty();
        assertThat(lookup.locate("〒812-0011 Hakata Ekimae 4-12-15")).isEmpty();
        assertThat(lookup.locate("〒812-0011 Tenjin 2-12-15")).isEmpty();
        assertThat(lookup.locate("〒812-0111 Hakata Ekimae 2-12-15")).isEmpty();
        assertThat(requests).isEmpty();
    }

    @Test
    void refusesCoordinatesFromAStaleRangeOrAnotherTown() {
        table = table.replace("博多駅前二丁目", "博多駅前三丁目");
        assertThat(lookup.locate("〒812-0011 Hakata Ekimae 2-12-15")).isEmpty();
        assertThat(requests).hasSize(1);
    }

    private static class Stub extends GeoClient {
        final List<String> urls = new ArrayList<>();
        final ObjectMapper mapper = new ObjectMapper();
        Stub() { super(new ObjectMapper()); }
        @Override
        JsonNode get(String url, String kakaoKey) throws IOException {
            urls.add(url);
            return mapper.readTree(url.contains("postal-code-api") ? """
                    {"code":"8120011","data":[{"ja":{"prefecture":"福岡県","address1":"福岡市博多区","address2":"博多駅前"}}]}
                    """ : """
                    {"data":[{"oaza_cho":"博多駅前","oaza_cho_r":"Hakataeki Mae","chome":"二丁目","chome_n":2,
                              "csv_ranges":{"住居表示":{"start":12345,"length":700}}}]}
                    """);
        }
    }
}
