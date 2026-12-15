package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateLocatorTest {
    private final Stub client = new Stub();
    private final CandidateLocator locator = new CandidateLocator(
            new GeoSearchService(client, "", "https://photon.example",
                    new GooglePlaceSearch("", new ObjectMapper()), new JapaneseAddressLookup(client), "", ""),
            new KoreanStores(client));

    @Test
    void warmBatchesPublicNamesAndNeverIncludesLodgingOrPrivateInformation() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"해변칼국수","도로명주소":"부산광역시 수영구 별빛로 17","위도":35.15,"경도":129.12}},
                  {"row":{"상호명":"연꽃서점","도로명주소":"부산광역시 동구 구름로 23","위도":35.11,"경도":129.04}},
                  {"row":{"상호명":"연꽃서점","도로명주소":"서울특별시 관악구 별빛로 23","위도":37.45,"경도":126.88}}
                ]}""";
        locator.warm(List.of("해변칼국수", "연꽃서점", "연꽃서점", "010-0000-0000", "주소='연락처'", "https://test.invalid"), "부산", "KR");
        var first = lookup("해변칼국수");
        assertThat(first).hasSize(1);
        assertThat(first.getFirst().approximate()).isFalse();
        assertThat(first.getFirst().address()).isEqualTo("부산광역시 수영구 별빛로 17");
        assertThat(first.getFirst().source()).contains("2025.06");
        assertThat(lookup("연꽃서점")).hasSize(1);
        assertThat(client.urls).hasSize(1);
        assertThat(client.urls.getFirst()).contains("부산", "해변칼국수", "연꽃서점")
                .doesNotContain("010", "연락처", "35.156", "129.142", "test.invalid");
    }

    @Test
    void sameNameBranchesAreApproximateSortedAndCappedAtThree() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"노을횟집","도로명주소":"부산광역시 동구 별빛로 11","위도":35.13,"경도":129.142}},
                  {"row":{"상호명":"노을횟집","도로명주소":"부산광역시 동구 별빛로 12","위도":35.14,"경도":129.142}},
                  {"row":{"상호명":"노을횟집","도로명주소":"부산광역시 동구 별빛로 13","위도":35.15,"경도":129.142}},
                  {"row":{"상호명":"노을횟집","도로명주소":"부산광역시 동구 별빛로 14","위도":35.16,"경도":129.142}}
                ]}""";
        var matches = lookup("노을횟집");
        assertThat(matches).hasSize(3).allMatch(GeoSearchService.Location::approximate);
        assertThat(matches).extracting(GeoSearchService.Location::lat).containsExactly(35.16, 35.15, 35.14);
    }

    @Test
    void sourceClueLikeAStationPutsTheMatchingBranchFirstButStillAsksToCheck() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"바다식당","도로명주소":"부산광역시 동래구 별빛로 11","위도":35.20,"경도":129.08}},
                  {"row":{"상호명":"바다식당","도로명주소":"부산광역시 기장군 기장읍 구름길 3","위도":35.24,"경도":129.22}},
                  {"row":{"상호명":"바다식당","도로명주소":"부산광역시 중구 자갈치로 51-2","위도":35.097,"경도":129.030}},
                  {"row":{"상호명":"바다식당","도로명주소":"부산광역시 동구 달빛로 5","위도":35.13,"경도":129.04}}
                ]}""";
        var plain = locator.locate("바다식당", "", "", "부산", "KR", 35.156, 129.142);
        assertThat(plain.getFirst().address()).doesNotContain("자갈치로");
        var clued = locator.locate("바다식당", "", "영상 25:20 · 원문 단서 자갈치역 · 아구찜이 맛있어요", "부산", "KR", 35.156, 129.142);
        assertThat(clued.getFirst().address()).contains("자갈치로 51-2");
        assertThat(clued).allMatch(GeoSearchService.Location::approximate);
        // 단서는 검색어로 보내지 않는다.
        assertThat(client.urls).noneMatch(u -> u.contains("자갈치") || u.contains("아구"));
        // 단서와 맞는 결과가 없으면 하나뿐이어도 확정하지 않는다.
        client.catalog = """
                {"rows":[{"row":{"상호명":"노을분식","도로명주소":"부산광역시 기장군 기장읍 구름길 7","위도":35.24,"경도":129.22}}]}""";
        assertThat(locator.locate("노을분식", "", "", "부산", "KR", 35.156, 129.142))
                .singleElement().matches(p -> !p.approximate());
        assertThat(locator.locate("노을분식", "", "서면역 근처", "부산", "KR", 35.156, 129.142))
                .singleElement().matches(GeoSearchService.Location::approximate);
    }

    @Test
    void explicitRoadAddressWinsOverAPublicRecordForAnotherBranch() {
        client.catalog = """
                {"rows":[{"row":{"상호명":"바다식당","도로명주소":"부산광역시 서구 달빛길 77","위도":35.15,"경도":129.12}}]}""";
        client.map = """
                {"features":[
                  {"properties":{"type":"street","countrycode":"KR","city":"김해시","name":"별빛길"},
                   "geometry":{"coordinates":[128.87,35.26]}},
                  {"properties":{"type":"street","countrycode":"KR","city":"창원시","name":"별빛길"},
                   "geometry":{"coordinates":[128.65,35.25]}}
                ]}""";
        var items = locator.locate("바다식당", "경남 김해시 별빛길 5-6 1층", "부산", "KR", 35.156, 129.142);
        assertThat(items).hasSize(1);
        assertThat(items.getFirst().approximate()).isTrue();
        assertThat(items.getFirst().address()).contains("김해시").doesNotContain("달빛길");
        assertThat(client.urls).singleElement().asString().contains("김해시 별빛길 5-6").doesNotContain("1층");
    }

    @Test
    void unavailableCatalogFallsBackToMatchingNamesNearTheDestination() {
        client.catalog = null;
        client.map = """
                {"features":[
                  {"properties":{"type":"house","countrycode":"KR","city":"부산광역시","name":"바다 서점"},
                   "geometry":{"coordinates":[129.14,35.16]}},
                  {"properties":{"type":"house","countrycode":"KR","city":"부산광역시","name":"바다서점 옆 카페"},
                   "geometry":{"coordinates":[129.15,35.16]}},
                  {"properties":{"type":"house","countrycode":"KR","city":"창원시","name":"바다서점"},
                   "geometry":{"coordinates":[128.66,35.22]}}
                ]}""";
        assertThat(lookup("바다서점")).singleElement()
                .extracting(GeoSearchService.Location::name).isEqualTo("바다 서점");
        assertThat(client.urls).hasSize(2).allMatch(url -> !url.contains("35.156") && !url.contains("129.142"));
    }

    @Test
    void foreignTripsSkipTheDomesticCatalogAndExcludeDistantMatches() {
        client.map = """
                {"features":[
                  {"properties":{"countrycode":"JP","city":"Tokyo","name":"Example Garden"},
                   "geometry":{"coordinates":[139.7,35.7]}},
                  {"properties":{"countrycode":"JP","city":"Kyoto","name":"Example Garden"},
                   "geometry":{"coordinates":[135.8,35.0]}}
                ]}""";
        locator.warm(List.of("일본 정원"), "도쿄", "JP");
        var items = locator.locate("Example Garden", "", "도쿄", "JP", 35.681, 139.767);
        assertThat(items).singleElement().extracting(GeoSearchService.Location::address).isEqualTo("Tokyo");
        assertThat(client.urls).singleElement().asString().startsWith("https://photon.example");
    }

    @Test
    void similarNamesRequireConfirmationAndContradictoryBranchesAreRejected() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"별빛국수","지점명":"중앙점","도로명주소":"부산광역시 동구 중앙로 5","위도":35.13,"경도":129.142}},
                  {"row":{"상호명":"별빛국수","도로명주소":"부산광역시 동구 구름로 11","위도":35.14,"경도":129.142}}
                ]}""";
        var matches = lookup("별빛국수본점");
        assertThat(matches).hasSize(1);
        assertThat(matches.getFirst().approximate()).isTrue();
        assertThat(matches.getFirst().address()).contains("구름로");
    }

    @Test
    void matchingCityLabelsDoNotMergeTwoDistinctAddresses() {
        client.map = """
                {"features":[
                  {"properties":{"countrycode":"JP","city":"Tokyo","name":"Example Cafe"},
                   "geometry":{"coordinates":[139.70,35.70]}},
                  {"properties":{"countrycode":"JP","city":"Tokyo","name":"Example Cafe"},
                   "geometry":{"coordinates":[139.75,35.65]}}
                ]}""";
        assertThat(locator.locate("Example Cafe", "", "도쿄", "JP", 35.681, 139.767))
                .hasSize(2).allMatch(GeoSearchService.Location::approximate);
    }

    @Test
    void branchHintBeatsNearbyUnqualifiedStoreAndAllAlternativesRequireReview() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"별빛국수","도로명주소":"부산광역시 동구 중앙로 5","위도":35.1561,"경도":129.142}},
                  {"row":{"상호명":"별빛국수","지점명":"수영점","도로명주소":"부산광역시 수영구 동백로 18","위도":35.13,"경도":129.113}}
                ]}""";
        var choices = locator.locate("별빛국수", "수영구", "부산", "KR", 35.156, 129.142);
        assertThat(choices).hasSize(2).allMatch(GeoSearchService.Location::approximate);
        assertThat(choices.getFirst().name()).isEqualTo("별빛국수 수영점");
        assertThat(lookup("별빛국수").getFirst().name()).isEqualTo("별빛국수");
    }

    @Test
    void explicitlyNamedBranchUsesSeparateBranchColumnAndExcludesWrongBranch() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"별빛국수","지점명":"중앙점","도로명주소":"부산광역시 동구 중앙로 5","위도":35.156,"경도":129.142}},
                  {"row":{"상호명":"별빛국수","지점명":"해운대점","도로명주소":"부산광역시 해운대구 해변로 18","위도":35.13,"경도":129.142}}
                ]}""";
        var choices = lookup("별빛국수 해운대점");
        assertThat(choices).singleElement().extracting(GeoSearchService.Location::name).isEqualTo("별빛국수 해운대점");
        assertThat(client.urls.getFirst()).contains("별빛국수").doesNotContain("별빛국수해");
    }

    @Test
    void matchingStreetAndNumberInAnotherDistrictDoNotOverrideExplicitAddress() {
        client.map = """
                {"features":[
                  {"properties":{"type":"house","name":"카페","countrycode":"KR","city":"부산광역시","district":"동구",
                     "street":"노을길","housenumber":"5"},"geometry":{"coordinates":[129.142,35.156]}},
                  {"properties":{"type":"house","name":"카페","countrycode":"KR","city":"부산광역시","district":"수영구",
                     "street":"노을길","housenumber":"5"},"geometry":{"coordinates":[129.113,35.13]}}
                ]}""";
        var choices = locator.locate("카페", "부산광역시 수영구 노을길 5", "부산", "KR", 35.156, 129.142);
        assertThat(choices).singleElement().extracting(GeoSearchService.Location::address)
                .isEqualTo("부산광역시 수영구 노을길 5");
    }

    private List<GeoSearchService.Location> lookup(String name) {
        return locator.locate(name, "", "부산", "KR", 35.156, 129.142);
    }

    private static class Stub extends GeoClient {
        final List<String> urls = new ArrayList<>();
        String catalog = "{\"rows\":[]}";
        String map = "{\"features\":[]}";

        Stub() {
            super(new ObjectMapper());
        }

        @Override JsonNode get(String url, String kakaoKey) throws IOException {
            urls.add(URLDecoder.decode(url, StandardCharsets.UTF_8));
            String data = url.startsWith("https://photon.example") ? map : catalog;
            if (data == null) throw new IOException("provider unavailable");
            return new ObjectMapper().readTree(data);
        }
    }

    @Test
    void usesExplicitOverseasStreetAndNumberBeforeTranslatedShopName() {
        client.map = """
                {"features":[
                  {"properties":{"countrycode":"US","name":"One","street":"Main Street","housenumber":"151","city":"Sample"},
                   "geometry":{"coordinates":[-73.98,40.72]}},
                  {"properties":{"countrycode":"US","name":"Two","street":"Main Street","housenumber":"15","city":"Sample"},
                   "geometry":{"coordinates":[-73.97,40.71]}}
                ]}""";
        var locations = locator.locate("한국어 상호", "15 Main St, Sample", "뉴욕", "US", 40.72, -73.98);
        assertThat(locations).hasSize(1);
        assertThat(locations.getFirst().name()).isEqualTo("Two");
        assertThat(locations.getFirst().approximate()).isFalse();
    }

    @Test
    void matchingNameAloneCannotConfirmAnotherBranchWhenAddressMissingFromIndex() {
        client.map = """
                {"features":[{"properties":{"countrycode":"US","name":"Sample Cafe","street":"King Street","housenumber":"38"},
                    "geometry":{"coordinates":[-73.98,40.72]}}]}""";
        var locations = locator.locate("Sample Cafe", "11 High Street", "뉴욕", "US", 40.72, -73.98);
        assertThat(locations).hasSize(1);
        assertThat(locations.getFirst().approximate()).isTrue();
    }

    @Test
    void splitBranchNamesMatchTheCatalogBranchColumnAndRejectOtherBranches() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"솔바람국수","지점명":"미포본점","도로명주소":"부산광역시 해운대구 달맞이길 1","위도":35.158,"경도":129.17}},
                  {"row":{"상호명":"솔바람국수","지점명":"서면점","도로명주소":"부산광역시 부산진구 중앙대로 2","위도":35.157,"경도":129.06}}
                ]}""";
        assertThat(lookup("솔바람국수 미포본점")).singleElement()
                .satisfies(p -> assertThat(p.address()).contains("달맞이길 1"));
        assertThat(lookup("솔바람국수 서면")).singleElement()
                .satisfies(p -> assertThat(p.address()).contains("중앙대로 2"));
    }

    @Test
    void sameNameInAnotherCityIsNeverOffered() {
        client.catalog = """
                {"rows":[
                  {"row":{"상호명":"달빛밀면","도로명주소":"경상남도 김해시 가야로 3","위도":35.23,"경도":128.88}},
                  {"row":{"상호명":"달빛밀면","도로명주소":"서울특별시 중구 을지로 3","위도":37.56,"경도":126.99}}
                ]}""";
        assertThat(lookup("달빛밀면")).isEmpty();
    }

    @Test
    void addressOutsideTheDestinationIsStillLocatedByItsOwnRoadAddress() {
        client.map = """
                {"features":[{"properties":{"countrycode":"KR","name":"","street":"가야로181번길","housenumber":"5-6",
                    "city":"김해시","state":"경상남도"},"geometry":{"coordinates":[128.88,35.23]}}]}""";
        var found = locator.locate("가상쭈꾸미", "경남 김해시 가야로181번길 5-6 1층", "부산", "KR", 35.156, 129.142);
        assertThat(found).isNotEmpty();
        assertThat(found.getFirst().lat()).isEqualTo(35.23);
    }
}
