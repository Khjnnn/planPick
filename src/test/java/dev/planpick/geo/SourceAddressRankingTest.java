package dev.planpick.geo;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.geo.GeoSearchService.Location;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SourceAddressRankingTest {
    private final GeoClient client = mock(GeoClient.class);
    private final GooglePlaceSearch google = mock(GooglePlaceSearch.class);
    private GeoSearchService geo;
    private CandidateLocator locator;

    @BeforeEach
    void configure() {
        when(google.configured()).thenReturn(true);
        geo = new GeoSearchService(client, "maps-test", "https://photon.example",
                google, new JapaneseAddressLookup(client), "", "test-browser");
        locator = new CandidateLocator(geo, new KoreanStores(client));
    }

    private Location point(String address, double lat) {
        return new Location(address, address, lat, 135.5, "JP", "Google Maps", "", false);
    }

    @Test
    void aSharedCoordinatesOnlyPinGetsANearbyAddressWithoutMovingThePin() throws Exception {
        var pin = new Location("", "", 48.853, 2.349, "FR", "Google 지도", "", false, "https://maps.google.com/?q=48.853,2.349");
        var map = new Location("Cafe", "12 Rue du Test", 48.8531, 2.3491, "FR", "Google Maps", "", false);
        when(google.search("Cafe", "FR", "place", pin.lat(), pin.lon())).thenReturn(List.of(map));
        var enriched = locator.refine(pin, "Cafe", "FR");
        assertThat(enriched.address()).isEqualTo(map.address());
        assertThat(enriched.lat()).isEqualTo(pin.lat());
        assertThat(enriched.lon()).isEqualTo(pin.lon());
        assertThat(enriched.approximate()).isFalse();
    }

    @Test
    void numberedAddressOutranksNearerStationAndSimilarHouseInBothManualAndAutomaticSearch() throws Exception {
        String address = "大阪市中央区道頓堀1-6-7";
        String caption = address + "（なんば駅B16出口から徒歩約3分）";
        var station = point("日本、〒542-0076 大阪府大阪市中央区難波１丁目９ なんば駅", 34.6671);
        var similar = point("日本、〒542-0071 大阪府大阪市中央区道頓堀１丁目６−７０", 34.6674);
        var shop = point("日本、〒542-0071 大阪府大阪市中央区道頓堀１丁目６−７", 34.6681);
        when(google.search(address, "JP", "address", null, null)).thenReturn(List.of(station, similar, shop));

        var auto = locator.locate("八百屋", caption, "난바역 근처", "오사카", "JP", 34.667, 135.50);
        assertThat(auto).hasSize(3).allMatch(Location::approximate);
        assertThat(auto.getFirst().address()).isEqualTo(shop.address());
        var manual = geo.search(caption, "JP", "place", null, null);
        assertThat(manual.getFirst()).isEqualTo(shop);
        assertThat(manual.subList(1, 3)).allMatch(Location::approximate);
        verify(google, times(2)).search(address, "JP", "address", null, null);
    }

    @Test
    void sameNumbersInAnotherTownCannotConfirmAShop() throws Exception {
        String address = "大阪市中央区難波1丁目3番5号";
        var other = point("大阪市中央区道頓堀1-3-5", 34.6671);
        when(google.search(address, "JP", "address", null, null)).thenReturn(List.of(other));
        assertThat(locator.locate("和食店", address, "오사카", "JP", 34.667, 135.5))
                .singleElement().matches(Location::approximate);
    }

    @Test
    void removesOnlyAccessDirectionsFollowingTheLot() {
        String lot = "福岡市博多区博多駅前2丁目12番15号";
        assertThat(JapaneseAddressLookup.withoutAccess(lot + " (하카타역 3번 출구 도보 2분)")).isEqualTo(lot);
        assertThat(JapaneseAddressLookup.withoutAccess("大阪市 中央区道頓堀1-6-7 難波駅から徒歩5分"))
                .isEqualTo("大阪市 中央区道頓堀1-6-7");
        assertThat(JapaneseAddressLookup.withoutAccess(lot + "（東ビル 2F）")).isEqualTo(lot + "（東ビル 2F）");
        assertThat(JapaneseAddressLookup.withoutAccess("博多駅（徒歩3分）")).isEqualTo("博多駅（徒歩3分）");
        assertThat(JapaneseAddressLookup.lot("2 Chome−12−１５ Hakata Ekimae, 812-0011")
                .orElseThrow().matches(point(lot, 33.5))).isTrue();
    }

    @Test
    void differentBuildingNameAtSameKakaoAddressRequiresReview() throws Exception {
        String address = "부산 해운대구 바다로 33";
        when(client.get(contains("address.json"), eq("maps-test"))).thenReturn(new ObjectMapper().readTree("""
                {"documents":[{"road_address":{"address_name":"부산 해운대구 바다로 33","building_name":"노을횟집"},
                    "x":"129.15","y":"35.16"}]}"""));
        var conflict = locator.locate("별빛횟집", address, "부산", "KR", 35.15, 129.14);
        assertThat(conflict).singleElement().satisfies(p -> {
            assertThat(p.approximate()).isTrue();
            assertThat(p.name()).isEqualTo("노을횟집");
            assertThat(p.address()).isEqualTo(address);
        });
        assertThat(locator.locate("노을횟집", address, "부산", "KR", 35.15, 129.14))
                .singleElement().matches(p -> !p.approximate());
    }

    @Test
    void localAliasRequiresBothAnIdentifyingStoreAndItsDistrict() throws Exception {
        when(client.get(contains("keyword.json"), eq("maps-test"))).thenReturn(new ObjectMapper().readTree("""
                {"documents":[
                 {"place_name":"달빛미역 본점","road_address_name":"부산 동래구 바다로 33","x":"129.15","y":"35.16"},
                 {"place_name":"달빛미역 본점","road_address_name":"부산 기장군 기장읍 예시길 7","x":"129.2","y":"35.19"}]}
                """));
        assertThat(locator.locate("기장달빛미역국", "", "부산", "KR", 35.15, 129.14))
                .singleElement().satisfies(p -> {
                    assertThat(p.approximate()).isTrue();
                    assertThat(p.address()).contains("기장군");
                });
    }
}
