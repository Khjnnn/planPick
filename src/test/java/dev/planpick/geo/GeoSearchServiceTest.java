package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.web.ApiErrors;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GeoSearchServiceTest {
    private final JapaneseAddressLookup japan = org.mockito.Mockito.mock(JapaneseAddressLookup.class);
    private final StubClient client = new StubClient();
    private final GeoSearchService service = withKey("");

    private GeoSearchService withKey(String key) {
        return new GeoSearchService(client, key, "https://photon.example/",
                new GooglePlaceSearch("", new ObjectMapper()), japan, "", "");
    }

    @Test
    void japaneseAddressCanAlsoBeUsedWhenManuallySearchingForAPin() throws Exception {
        String query = "〒810-0001 Fukuoka, Chuo Ward, Tenjin, 3 Chome−3−26";
        var pin = new GeoSearchService.Location("天神", "天神三丁目3番26号", 33.59, 130.40, "JP",
                "Geolonia", "Asia/Tokyo", false);
        org.mockito.Mockito.when(japan.locate(query)).thenReturn(java.util.Optional.of(pin));
        MockMvcBuilders.standaloneSetup(new GeoController(service)).build()
                .perform(get("/api/geo/search").param("q", query).param("country", "JP"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].address").value(pin.address()));
        assertThat(client.urls).isEmpty();
    }

    @Test
    void citySearchKeepsTheTimezoneAndExcludesAirportsAndDomesticResults() throws Exception {
        client.meteo = """
                {"results":[
                  {"name":"도쿄","latitude":35.6895,"longitude":139.69171,"feature_code":"PPLC",
                   "country_code":"JP","timezone":"Asia/Tokyo","country":"일본","admin1":"도쿄 도"},
                  {"name":"공항","latitude":34.78,"longitude":135.43,"feature_code":"AIRP","country_code":"JP"},
                  {"name":"서울","latitude":37.56,"longitude":126.97,"feature_code":"PPLC","country_code":"KR"}
                ]}""";
        MockMvcBuilders.standaloneSetup(new GeoController(service)).build()
                .perform(get("/api/geo/search").param("q", "도쿄").param("country", "WORLD").param("kind", "city"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("도쿄"))
                .andExpect(jsonPath("$[0].timezone").value("Asia/Tokyo"))
                .andExpect(jsonPath("$[0].countryCode").value("JP"));
        assertThat(client.urls).hasSize(1);
    }

    @Test
    void triesCitySuffixForTwoSyllableKoreanNamesAbroad() {
        client.noFirstHit = true;
        client.meteo = """
                {"results":[{"name":"교토 시","latitude":35.01,"longitude":135.77,"country_code":"JP",
                            "feature_code":"PPLA","timezone":"Asia/Tokyo"}]}""";
        var cities = service.search("교토", "WORLD", "city", null, null);
        assertThat(cities).extracting(GeoSearchService.Location::name).containsExactly("교토 시");
        assertThat(URLDecoder.decode(client.urls.getLast(), StandardCharsets.UTF_8)).contains("name=교토 시");
    }

    @Test
    void exactBuildingWinsOverStreetAndWrongHouseNumbers() {
        client.photon = """
                {"features":[
                 {"properties":{"name":"마린시티1로","type":"street","countrycode":"KR"},
                  "geometry":{"coordinates":[129.141,35.156]}},
                 {"properties":{"street":"마린시티1로","housenumber":"52","countrycode":"KR"},
                  "geometry":{"coordinates":[129.141,35.156]}},
                 {"properties":{"name":"Park Hyatt Hotel Busan","street":"마린시티1로","housenumber":"51",
                   "countrycode":"KR","city":"부산광역시"},"geometry":{"coordinates":[129.1418521,35.1565227]}}
                ]}""";
        var results = service.search("부산광역시 해운대구 마린시티1로 51", "KR", "address", null, null);
        assertThat(results).hasSize(1);
        var result = results.getFirst();
        assertThat(result.address()).contains("마린시티1로 51");
        assertThat(result.name()).isEqualTo("Park Hyatt Hotel Busan");
        assertThat(result.lat()).isEqualTo(35.1565227);
        assertThat(result.lon()).isEqualTo(129.1418521);
        assertThat(result.approximate()).isFalse();
    }

    @Test
    void streetOnlyIsClearlyMarkedAndUnrelatedResultsAreExcluded() {
        client.photon = """
                {"features":[
                 {"properties":{"name":"가야로181번길","type":"street","countrycode":"KR","city":"김해시"},
                  "geometry":{"coordinates":[128.8725788,35.2619725]}},
                 {"properties":{"name":"다른 건물","type":"house","countrycode":"KR","street":"월산로"},
                  "geometry":{"coordinates":[128.80,35.20]}}
                ]}""";
        client.noFirstHit = true;
        var results = service.search("경남 김해시 가야로181번길 5-6 1층", "KR", "address", null, null);
        assertThat(results).hasSize(1);
        assertThat(results.getFirst().approximate()).isTrue();
        assertThat(results.getFirst().name()).contains("도로 위치");
        assertThat(results.getFirst().address()).doesNotContain("5-6");
        assertThat(URLDecoder.decode(client.urls.getFirst(), StandardCharsets.UTF_8))
                .contains("경상남도 김해시 가야로181번길 5-6").contains("countrycode=KR").doesNotContain("1층");
        assertThat(client.urls).hasSize(2);
        assertThat(URLDecoder.decode(client.urls.getLast(), StandardCharsets.UTF_8))
                .contains("경상남도 김해시 가야로181번길&").doesNotContain("5-6");
    }

    @Test
    void overseasHotelSearchIsBiasedCachedAndRejectsInvalidCoordinates() {
        client.photon = """
                {"features":[
                 {"properties":{"name":"Hotel Gracery Shinjuku","city":"Tokyo","countrycode":"JP"},
                  "geometry":{"coordinates":[139.7022767,35.6955627]}},
                 {"properties":{"name":"Outside","countrycode":"JP"},"geometry":{"coordinates":[0,91]}},
                 {"properties":{"name":"Missing","countrycode":"JP"},"geometry":{"coordinates":[]}}
                ]}""";
        String q = "Hotel Gracery Shinjuku";
        var hotels = service.search(q, "JP", "place", 35.6895, 139.69171);
        assertThat(hotels).hasSize(1);
        assertThat(hotels.getFirst().name()).isEqualTo(q);
        assertThat(service.search(q, "JP", "place", 35.6895, 139.69171)).isEqualTo(hotels);
        assertThat(client.urls).hasSize(1);
        assertThat(client.urls.getFirst()).contains("Hotel%20Gracery%20Shinjuku", "lat=35.6895&lon=139.69171", "countrycode=JP");
    }

    @Test
    void kakaoAddressAndKeywordHaveSeparateEndpointsAndKeysStayOffUrls() {
        var keyed = withKey("test-only");
        client.kakao = """
                {"documents":[{"road_address":{"address_name":"서울 중구 세종대로 110","building_name":"서울시청"},
                  "x":"126.978","y":"37.566"}]}""";
        var address = keyed.search("서울 중구 세종대로 110", "KR", "address", null, null).getFirst();
        assertThat(address.name()).isEqualTo("서울시청");
        assertThat(address.lon()).isEqualTo(126.978);
        client.kakao = """
                {"documents":[{"place_name":"호텔","road_address_name":"호텔로 1","x":"126.97","y":"37.56"}]}""";
        var hotel = keyed.search("호텔", "KR", "place", 37.5, 126.9).getFirst();
        assertThat(hotel.address()).isEqualTo("호텔로 1");
        assertThat(client.urls.get(0)).contains("address.json");
        assertThat(client.urls.get(1)).contains("keyword.json", "x=126.9&y=37.5");
        assertThat(client.urls).allSatisfy(url -> assertThat(url).doesNotContain("test-only"));
    }

    @Test
    void failedKakaoRequestFallsBackWithoutSendingCredentialsToPhoton() {
        var keyed = withKey("test-only");
        client.photon = "{\"features\":[]}";
        assertThat(keyed.search("호텔", "KR", "place", null, null)).isEmpty();
        assertThat(client.urls).hasSize(2);
    }

    @Test
    void invalidInputDoesNotCallProvidersAndAnOutageIsDifferentFromNoResults() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new GeoController(service))
                .setControllerAdvice(new ApiErrors()).build();
        mvc.perform(get("/api/geo/search").param("q", " ")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/geo/search").param("q", "호텔").param("lat", "35")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/geo/search").param("q", "호텔").param("lat", "NaN").param("lon", "110"))
                .andExpect(status().isBadRequest());
        assertThat(client.urls).isEmpty();
        mvc.perform(get("/api/geo/search").param("q", "호텔")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").isString());
    }

    @Test
    void nearbyFiltersEventsAndOutOfRangePagesAndRoundsCoordinatesBeforeLookup() throws Exception {
        client.wikiKo = """
                {"query":{"pages":[
                  {"title":"미술관 화재","pageid":1,"coordinates":[{"lat":35.6956,"lon":139.7023}]},
                  {"title":"신주쿠 중앙공원","pageid":2,"coordinates":[{"lat":35.69,"lon":139.69}]},
                  {"title":"신주쿠교엔마에역","pageid":3,"coordinates":[{"lat":35.6958,"lon":139.7026}]},
                  {"title":"먼 미술관","pageid":4,"coordinates":[{"lat":34.69,"lon":135.50}]},
                  {"title":"가부키초","description":"도쿄의 번화가","pageid":5,"coordinates":[{"lat":35.694,"lon":139.702}]}
                ]}}""";
        client.wikiEn = """
                {"query":{"pages":[
                  {"title":"Shinjuku Central Park","pageid":6,"coordinates":[{"lat":35.69,"lon":139.69}]},
                  {"title":"Hanazono Shrine","pageid":7,"coordinates":[{"lat":35.693,"lon":139.705}]}
                ]}}""";
        MockMvcBuilders.standaloneSetup(new GeoController(service)).build()
                .perform(get("/api/geo/nearby").param("lat", "35.6955627").param("lon", "139.7022767")
                        .param("country", "JP"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].name").value("가부키초"))
                .andExpect(jsonPath("$[0].url").value("https://ko.wikipedia.org/?curid=5"))
                .andExpect(jsonPath("$[1].name").value("Hanazono Shrine"))
                .andExpect(jsonPath("$[1].source").value("Wikipedia"))
                .andExpect(jsonPath("$[2].name").value("신주쿠 중앙공원"));
        assertThat(client.urls).hasSize(2).allSatisfy(url -> assertThat(url)
                .contains("ggscoord=35.696%7C139.702").doesNotContain("35.6955627", "139.7022767"));
    }

    @Test
    void placeSearchPrefersTheFullNameAndThenDistanceAmongEquivalentBranches() {
        client.photon = """
                {"features":[
                   {"properties":{"name":"Museum Cafe Annex","city":"Tokyo","countrycode":"JP"},
                    "geometry":{"coordinates":[139.70,35.6801]}},
                   {"properties":{"name":"Museum Cafe","city":"Tokyo","countrycode":"JP"},
                    "geometry":{"coordinates":[139.70,35.72]}},
                   {"properties":{"name":"Museum Cafe","city":"Tokyo","countrycode":"JP"},
                    "geometry":{"coordinates":[139.70,35.695]}}
                ]}""";
        var matches = service.search("Museum Cafe", "JP", "place", 35.68, 139.70);
        assertThat(matches).extracting(GeoSearchService.Location::lat).containsExactly(35.695, 35.72, 35.6801);
        // 같은 검색어의 순위는 현재 숙소에서 계산한다.
        assertThat(service.search("Museum Cafe", "JP", "place", 35.72, 139.70).getFirst().lat()).isEqualTo(35.72);
    }

    @Test
    void kakaoDistrictEvidenceWinsOverCloserHouseWithSameStreetName() {
        var keyed = withKey("test-only");
        client.kakao = """
                {"documents":[
                   {"road_address":{"address_name":"서울특별시 동작구 중앙로 12","building_name":"카페"},
                    "x":"126.978","y":"37.566"},
                   {"road_address":{"address_name":"서울특별시 강남구 중앙로 12-1","building_name":"카페"},
                    "x":"126.978","y":"37.566"},
                   {"road_address":{"address_name":"서울특별시 강남구 중앙로 12","building_name":"카페"},
                    "x":"127.043","y":"37.51"}
                ]}""";
        var matches = keyed.search("서울 강남구 중앙로 12", "KR", "address", 37.566, 126.978);
        assertThat(matches).hasSize(3);
        assertThat(matches.getFirst().address()).endsWith("강남구 중앙로 12");
    }

    private static class StubClient extends GeoClient {
        final List<String> urls = new ArrayList<>();
        boolean noFirstHit;
        String meteo;
        String photon;
        String kakao;
        String wikiKo;
        String wikiEn;

        StubClient() {
            super(new ObjectMapper());
        }

        @Override JsonNode get(String url, String kakaoKey) throws IOException {
            urls.add(url);
            if (noFirstHit && urls.size() == 1) return new ObjectMapper().readTree("{\"features\":[]}");
            boolean local = url.startsWith("https://dapi.kakao.com/");
            assertThat(kakaoKey).isEqualTo(local ? "test-only" : "");
            String data = local ? kakao : url.contains("open-meteo.com/") ? meteo : photon;
            if (url.startsWith("https://ko.wikipedia.org/")) data = wikiKo;
            if (url.startsWith("https://en.wikipedia.org/")) data = wikiEn;
            if (data == null) throw new IOException();
            return new ObjectMapper().readTree(data);
        }
    }
}
