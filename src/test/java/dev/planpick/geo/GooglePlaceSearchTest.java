package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GooglePlaceSearchTest {
    private static final String KEY = "test-server-key";
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpRequest request;
    private int status = 200;
    private String response = "{}";
    private final GooglePlaceSearch google = new GooglePlaceSearch(KEY, mapper, this::respond);

    @SuppressWarnings("unchecked")
    private HttpResponse<byte[]> respond(HttpRequest request) {
        this.request = request;
        HttpResponse<byte[]> result = mock(HttpResponse.class);
        when(result.statusCode()).thenReturn(status);
        when(result.body()).thenReturn(response.getBytes(StandardCharsets.UTF_8));
        return result;
    }

    private JsonNode body() throws IOException {
        var bytes = new ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer buffer) {
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.writeBytes(chunk);
            }
            public void onComplete() {}
            public void onError(Throwable error) { throw new AssertionError(error); }
        });
        return mapper.readTree(bytes.toByteArray());
    }

    @Test
    void textSearchBiasesWithRoundedCenterAndFiltersOtherCountriesClosedStoresAndDuplicates() throws Exception {
        response = """
                {"places":[
                  {"id":"abc","displayName":{"text":"하늘 식당"},"formattedAddress":"博多区1-1",
                    "location":{"latitude":33.59,"longitude":130.42},"postalAddress":{"regionCode":"JP"}},
                  {"id":"abc","displayName":{"text":"중복"},"location":{"latitude":33.59,"longitude":130.42},
                    "postalAddress":{"regionCode":"JP"}},
                  {"displayName":{"text":"다른 나라"},"location":{"latitude":37,"longitude":127},
                    "postalAddress":{"regionCode":"KR"}},
                  {"displayName":{"text":"좌표 오류"},"postalAddress":{"regionCode":"JP"}},
                  {"displayName":{"text":"폐업"},"businessStatus":"CLOSED_PERMANENTLY",
                    "location":{"latitude":33.59,"longitude":130.42},"postalAddress":{"regionCode":"JP"}}
                ]}""";
        var items = google.search("하늘 식당", "JP", "place", 33.58992, 130.42011);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri().toString()).isEqualTo("https://places.googleapis.com/v1/places:searchText");
        assertThat(request.headers().firstValue("X-Goog-Api-Key")).contains(KEY);
        assertThat(request.headers().firstValue("X-Goog-FieldMask").orElseThrow())
                .contains("places.displayName", "places.postalAddress.regionCode").doesNotContain("*", "rating");
        var body = body();
        assertThat(body.path("textQuery").asText()).isEqualTo("하늘 식당");
        assertThat(body.at("/locationBias/circle/center/latitude").asDouble()).isEqualTo(33.59);
        assertThat(body.at("/locationBias/circle/center/longitude").asDouble()).isEqualTo(130.42);
        assertThat(items).hasSize(1);
        var place = items.getFirst();
        assertThat(place.name()).isEqualTo("하늘 식당");
        assertThat(place.address()).isEqualTo("博多区1-1");
        assertThat(place.source()).isEqualTo("Google Maps");
        assertThat(place.url()).contains("query_place_id=abc").doesNotContain(KEY);
        assertThat(place.approximate()).isFalse();
    }

    @Test
    void geocodingKeepsServerKeyOutOfUriAndDistinguishesRooftopFromEstimatedResults() throws Exception {
        response = """
                {"results":[
                  {"placeId":"ab","formattedAddress":"15 Main Street","granularity":"ROOFTOP",
                    "location":{"latitude":40.7,"longitude":-73.9},"postalAddress":{"regionCode":"US"}},
                  {"formattedAddress":"Main Street","granularity":"RANGE_INTERPOLATED",
                    "location":{"latitude":40.8,"longitude":-73.9},"postalAddress":{"regionCode":"US"}}
                ]}""";
        var results = google.search("15 Main Street, Unit 123", "US", "address", null, null);
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.uri().toString())
                .isEqualTo("https://geocode.googleapis.com/v4/geocode/address/15%20Main%20Street?regionCode=US");
        assertThat(request.headers().firstValue("X-Goog-Api-Key")).contains(KEY);
        assertThat(results).extracting(GeoSearchService.Location::approximate).containsExactly(false, true);
        assertThat(results.getFirst().url()).contains("query_place_id=ab");
    }

    @Test
    void nearbyRestrictsLandmarksToFiveKilometers() throws Exception {
        assertThat(google.nearby(33.59002, 130.41985, "JP")).isEmpty();
        assertThat(request.uri().toString()).isEqualTo("https://places.googleapis.com/v1/places:searchNearby");
        var body = body();
        assertThat(body.at("/locationRestriction/circle/radius").asInt()).isEqualTo(5000);
        assertThat(body.path("rankPreference").asText()).isEqualTo("DISTANCE");
        assertThat(body.path("includedTypes").toString()).contains("tourist_attraction");
    }

    @Test
    void noRequestsForDomesticTripsOrMissingKeys() throws Exception {
        var missing = new GooglePlaceSearch("  ", mapper, this::respond);
        assertThat(missing.configured()).isFalse();
        assertThat(google.matchesKey(KEY)).isTrue();
        assertThat(missing.search("shop", "JP", "place", null, null)).isEmpty();
        assertThat(google.search("식당", "KR", "place", null, null)).isEmpty();
        assertThat(google.nearby(37, 127, "KR")).isEmpty();
        assertThat(request).isNull();
    }

    @Test
    void quotaAndRedirectErrorsAreSanitized() {
        response = KEY + " private details";
        for (int code : new int[]{302, 429, 403}) {
            status = code;
            assertThatThrownBy(() -> google.search("private", "JP", "address", null, null))
                    .isInstanceOf(IOException.class).hasMessageNotContaining(KEY).hasMessageNotContaining("private");
        }
    }

    @Test
    void repeatedSameSearchIsNotSentTwice() throws Exception {
        response = "{\"places\":[]}";
        google.search("가상 라멘", "JP", "place", 33.59, 130.40);
        google.search("가상 라멘", "JP", "place", 33.59, 130.40);
        assertThat(google.calls()).isEqualTo(1);
        google.search("가상 카페", "JP", "place", 33.59, 130.40);
        assertThat(google.calls()).isEqualTo(2);
    }

    @Test
    void failedSearchIsNotRemembered() {
        status = 500;
        for (int i = 0; i < 2; i++) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> google.search("가상 식당", "JP", "place", null, null))
                    .isInstanceOf(IOException.class);
        }
        assertThat(google.calls()).isEqualTo(2);
    }
}
