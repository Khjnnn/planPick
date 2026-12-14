package dev.planpick.place;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.planpick.domain.Place;
import dev.planpick.domain.PlaceCategory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TourApiPlaceProviderTest {
    private HttpServer server;
    private TourApiPlaceProvider provider;
    private String path;
    private Map<String, String> params;
    private Function<Map<String, String>, String> respond;
    private final AtomicInteger calls = new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        respond = query -> response("[" + item("123", "39") + "]", 1);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            path = exchange.getRequestURI().getPath();
            params = new LinkedHashMap<>();
            for (String part : exchange.getRequestURI().getRawQuery().split("&")) {
                String[] kv = part.split("=", 2);
                params.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
            byte[] body = respond.apply(params).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        provider = new TourApiPlaceProvider(new ObjectMapper(),
                "http://127.0.0.1:" + server.getAddress().getPort(), "test+/=");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void areaListUsesLegalDistrictCodesAndEncodesDecodedKeyOnce() {
        for (var city : Map.of("서울", "11", "부산", "26").entrySet()) {
            var found = provider.search(new PlaceQuery(city.getKey(), PlaceCategory.FOOD, "", false, 1));
            assertThat(path).isEqualTo("/areaBasedList2");
            assertThat(params).containsEntry("lDongRegnCd", city.getValue()).containsEntry("contentTypeId", "39")
                    .containsEntry("serviceKey", "test+/=").containsEntry("MobileOS", "ETC")
                    .containsEntry("MobileApp", "PlanPick").containsEntry("_type", "json")
                    .doesNotContainKey("areaCode");
            Place place = found.getFirst();
            assertThat(place.lat()).isEqualTo(37.57);
            assertThat(place.lon()).isEqualTo(126.98);
            assertThat(provider.findById(place.id())).contains(place);
        }
    }

    @Test
    void keywordSearchFiltersTypesLocallyAndContinuesToNextPage() {
        respond = query -> {
            if (query.get("pageNo").equals("1")) {
                List<String> items = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    items.add(item("culture-" + i, "14"));
                }
                return response("[" + String.join(",", items) + "]", 21);
            }
            return response("[" + item("food", "39") + "]", 21);
        };
        var found = provider.search(new PlaceQuery("부산", PlaceCategory.FOOD, "맛집 + 식당", false, 1));
        assertThat(found).extracting(Place::id).containsExactly("tour-food");
        assertThat(calls.get()).isEqualTo(2);
        assertThat(path).isEqualTo("/searchKeyword2");
        assertThat(params).containsEntry("keyword", "맛집 + 식당").containsEntry("lDongRegnCd", "26")
                .containsEntry("pageNo", "2").doesNotContainKeys("contentTypeId", "areaCode");
    }

    @Test
    void detailsUseExactFieldsForEachSupportedType() {
        String[][] types = {{"12", "usetime", "restdate"}, {"14", "usetimeculture", "restdateculture"},
                {"28", "usetimeleports", "restdateleports"}, {"38", "opentime", "restdateshopping"},
                {"39", "opentimefood", "restdatefood"}};
        for (String[] type : types) {
            respond = query -> response("[" + item(type[0], type[0]) + "]", 1);
            Place place = provider.search(new PlaceQuery("서울", null, "장소", false, 1)).getFirst();
            respond = query -> response("[{\"" + type[1] + "\":\"09:00<br/>18:00\",\""
                    + type[2] + "\":\"월요일\"}]", 1);
            PlaceDetail detail = provider.detail(place).orElseThrow();
            assertThat(path).isEqualTo("/detailIntro2");
            assertThat(params).containsEntry("contentId", type[0]).containsEntry("contentTypeId", type[0]);
            assertThat(detail.hoursText()).isEqualTo("09:00 18:00");
            assertThat(detail.restDaysText()).isEqualTo("월요일");
        }
    }

    @Test
    void festivalUsesOriginalTypeAndNeverTreatsFeeAsOpeningHours() {
        respond = query -> response("[" + item("festival", "15") + "]", 1);
        Place place = provider.search(new PlaceQuery("서울", null, "축제", false, 1)).getFirst();
        respond = query -> response("[{\"usetimefestival\":\"10000원\"}]", 1);
        assertThat(provider.detail(place).orElseThrow().hoursText()).isEmpty();
        assertThat(params).containsEntry("contentTypeId", "15");
    }

    @Test
    void acceptsSingleObjectsAndEmptyValuesDefensively() {
        respond = query -> response(item("one", "39"), 1);
        assertThat(provider.search(new PlaceQuery("서울", null, "", false, 10))).hasSize(1);
        respond = query -> "{\"response\":{\"header\":{\"resultCode\":\"0000\"},"
                + "\"body\":{\"items\":\"\",\"totalCount\":0}}}";
        assertThat(provider.search(new PlaceQuery("서울", null, "", false, 10))).isEmpty();
    }

    @Test
    void apiErrorsDoNotMasqueradeAsEmptyResults() {
        respond = query -> "{\"response\":{\"header\":{\"resultCode\":\"30\",\"resultMsg\":\"bad key\"}}}";
        assertThatThrownBy(() -> provider.search(new PlaceQuery("서울", null, "", false, 10)))
                .isInstanceOf(PlaceSourceException.class).hasMessageContaining("30");
    }

    @Test
    void skipsMissingCoordinatesAndRejectsUnknownRegion() {
        respond = query -> response("[{\"contentid\":\"bad\",\"mapy\":\"37.5\"}]", 1);
        assertThat(provider.search(new PlaceQuery("서울", null, "", false, 10))).isEmpty();
        assertThatThrownBy(() -> provider.search(new PlaceQuery("미지원도시", null, "", false, 10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls.get()).isEqualTo(1);
    }

    private static String item(String id, String type) {
        return "{\"contentid\":\"" + id + "\",\"contenttypeid\":\"" + type
                + "\",\"title\":\"장소\",\"mapx\":\"126.98\",\"mapy\":\"37.57\",\"addr1\":\"주소\"}";
    }

    private static String response(String items, int total) {
        return "{\"response\":{\"header\":{\"resultCode\":\"0000\",\"resultMsg\":\"OK\"},"
                + "\"body\":{\"items\":{\"item\":" + items + "},\"totalCount\":" + total + "}}}";
    }
}
