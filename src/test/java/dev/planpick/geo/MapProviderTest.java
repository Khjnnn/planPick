package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.geo.GeoSearchService.Location;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "planpick.weather.enabled=false", "planpick.places.source=sample", "KAKAO_JS_KEY=kakao-public",
        "KAKAO_REST_API_KEY=kakao-private", "GOOGLE_MAPS_JS_KEY=google-public", "GOOGLE_MAPS_SERVER_KEY=google-private"
})
@AutoConfigureMockMvc
class MapProviderTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired GooglePlaceSearch google;
    @Autowired CandidateLocator locator;
    @MockitoBean GeoClient client;
    @MockitoBean GoogleMapLinks links;

    @TestConfiguration
    static class SearchDoubles {
        @Primary
        @Bean
        GooglePlaceSearch configuredSearch() {
            var google = mock(GooglePlaceSearch.class);
            when(google.configured()).thenReturn(true);
            when(google.matchesKey("google-private")).thenReturn(true);
            return google;
        }
    }

    private JsonNode call(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode lookup(String city, String code, double lat, double lon, String text) throws Exception {
        var booking = json.createObjectNode().put("city", city).put("arrival","2027-01-04T10:00")
                .put("departure","2027-01-04T22:00").put("lodgingName","테스트 숙소")
                .put("lat",lat).put("lon",lon);
        booking.putObject("destination").put("countryCode", code).put("lat",lat).put("lon",lon)
                .put("timezone", code.equals("JP") ? "Asia/Tokyo" : "Asia/Seoul");
        String trip = "/api/trips/" + call(post("/api/trips/booked").contentType(MediaType.APPLICATION_JSON)
                .content(booking.toString())).path("id").asText();
        var sources = call(post(trip+"/sources").contentType(MediaType.APPLICATION_JSON)
                .content(json.createObjectNode().put("pastedText", text).toString()));
        String id = sources.at("/candidates/0/id").asText();
        assertThat(id).isNotBlank();
        return await().atMost(4, TimeUnit.SECONDS).until(() -> call(get(trip+"/locations")).path(id),
                value -> !value.path("status").asText().equals("SEARCHING"));
    }

    @Test
    void sendsOnlyPublicKeysAndDisablesGoogleSearchIfSecretsAreReused() throws Exception {
        JsonNode config = call(get("/api/maps/config"));
        assertThat(config.toString()).contains("kakao-public", "google-public").doesNotContain("private");
        assertThat(config.path("googleSearch").asBoolean()).isTrue();
        assertThat(config.path("kakaoSearch").asBoolean()).isTrue();
        var wrong = new GeoSearchService(client,"kakao-private","", google, new JapaneseAddressLookup(client),
                "kakao-private","google-private");
        assertThat(wrong.mapConfig().googleJsKey()).isEmpty();
        assertThat(wrong.mapConfig().kakaoJsKey()).isEmpty();
        assertThat(wrong.usesProvider("JP")).isFalse();
    }

    @Test
    void domesticChapterUsesKakaoFirstAndNearbyUsesAttractions() throws Exception {
        when(client.get(startsWith("https://dapi.kakao.com/"), eq("kakao-private"))).thenReturn(json.readTree("""
                {"documents":[{"id":"12345","place_name":"별가람정원","road_address_name":"부산 해운대구 새로 5",
                  "x":"129.16","y":"35.16"}]}"""));
        var found = lookup("부산","KR",35.16321,129.16325,"00:15 별가람정원");
        assertThat(found.path("status").asText()).isEqualTo("FOUND");
        assertThat(found.at("/matches/0/source").asText()).isEqualTo("Kakao");
        assertThat(found.at("/matches/0/url").asText()).endsWith("/12345");
        verify(client).get(contains("keyword.json"),eq("kakao-private"));
        var nearby = call(get("/api/geo/nearby?lat=35.16&lon=129.16&country=KR"));
        assertThat(nearby.at("/0/source").asText()).isEqualTo("Kakao");
        verify(client).get(contains("category_group_code=AT4"),eq("kakao-private"));
        verify(client,never()).photon(anyString());
    }

    private Location place(String name, double lat) {
        return new Location(name, "東京都中央区1-1", lat, 139.76, "JP", "Google Maps","",false);
    }

    @Test
    void googleMatchesAcrossScriptsNeedReviewAndOnlyNearbyBranchesAreSuggested() throws Exception {
        var items = List.of(place("和食堂",35.685),place("和食堂 東店",35.73),place("和食堂 大阪店",34.6));
        when(google.search("와쇼쿠 식당","JP","place",35.68,139.76)).thenReturn(items);
        var result = lookup("도쿄","JP",35.68129,139.76178,"📍와쇼쿠 식당\n추천 메뉴: 튀김");
        assertThat(result.path("status").asText()).isEqualTo("CHECK");
        assertThat(result.path("matches").size()).isEqualTo(2);
        assertThat(result.at("/matches/0/source").asText()).isEqualTo("Google Maps");
        assertThat(result.at("/matches/0/name").asText()).isEqualTo("和食堂");
    }

    @Test
    void googleSearchCannotMoveASharedMapPinToAnotherBranch() throws Exception {
        var pin = new Location("日光本店","東京都中央区 일대",35.683,139.76,"JP","Google 지도","",false);
        when(links.resolve("https://goo.gl/maps/ABCD1234","JP")).thenReturn(java.util.Optional.of(pin));
        when(google.search(pin.name(),"JP","place",pin.lat(),pin.lon())).thenReturn(List.of(
                place("日光本店",35.86),place("日光本店",35.6831)));
        var result = lookup("도쿄","JP",35.681,139.76,"00:05 닛코식당\nhttps://goo.gl/maps/ABCD1234");
        assertThat(result.path("status").asText()).isEqualTo("FOUND");
        assertThat(result.at("/matches/0/lat").asDouble()).isEqualTo(pin.lat());
        assertThat(result.at("/matches/0/address").asText()).isEqualTo("東京都中央区1-1");
        when(google.search(pin.name(),"JP","place",pin.lat(),pin.lon())).thenReturn(List.of(place("日光本店",35.86)));
        assertThat(locator.refine(pin,"닛코식당","JP")).isEqualTo(pin);
    }

    @Test
    void overseasAddressAndNearbyAreRoutedToGoogleAndQuotaFailureUsesPublicSearch() throws Exception {
        when(google.search("1 Sample Road","JP","address",null,null)).thenReturn(List.of(place("建物",35.68)));
        var address = call(get("/api/geo/search").param("q","1 Sample Road").param("country","JP").param("kind","address"));
        assertThat(address.at("/0/source").asText()).isEqualTo("Google Maps");
        when(google.nearby(35.68,139.76,"JP")).thenReturn(List.of(place("中央公園",35.68)));
        assertThat(call(get("/api/geo/nearby?lat=35.68&lon=139.76&country=JP")).at("/0/name").asText())
                .isEqualTo("中央公園");
        when(google.search("Sample","JP","place",null,null)).thenThrow(new IOException("quota"));
        when(client.photon(anyString())).thenReturn(json.readTree("""
                {"features":[{"properties":{"countrycode":"JP","name":"Sample"},"geometry":{"coordinates":[139.76,35.68]}}]}"""));
        assertThat(call(get("/api/geo/search?q=Sample&country=JP")).at("/0/source").asText()).isEqualTo("Photon");
    }
}
