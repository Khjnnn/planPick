package dev.planpick.geo;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.planpick.domain.GeoPoint;
import dev.planpick.geo.GeoSearchService.Location;
import dev.planpick.sns.Candidate;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SourceLocationsTest {
    private final GoogleMapLinks links = mock(GoogleMapLinks.class);
    private final JapaneseAddressLookup japan = mock(JapaneseAddressLookup.class);
    private final SourceLocations locations = new SourceLocations(links, japan, new ObjectMapper());

    SourceLocationsTest() throws IOException {}

    private Location pin(String name, String area) {
        return new Location(name, area + " 일대", 33.59, 130.40, "JP", "Google 지도", "Asia/Tokyo", false);
    }

    @Test
    void enrichesOnlyExactLocalNameAndDistrictWithoutChangingCoordinates() {
        var area = "福岡県福岡市博多区 綱場町";
        var pin = pin("とまと家", area);
        var enriched = locations.withVerifiedAddress(pin);
        assertThat(enriched.address()).endsWith("綱場町3-11");
        assertThat(enriched.url()).startsWith("https://www.tnc.co.jp/");
        assertThat(enriched.lat()).isEqualTo(pin.lat());
        assertThat(enriched.lon()).isEqualTo(pin.lon());
        var unrelated = pin("とまと家", "福岡県福岡市博多区 住吉一丁目");
        var branch = pin("とまと家 博多駅店", area);
        assertThat(locations.withVerifiedAddress(unrelated)).isEqualTo(unrelated);
        assertThat(locations.withVerifiedAddress(branch)).isEqualTo(branch);
    }

    @Test
    void rejectsDistantPinsAndFallsBackToThePostedStreetAddress() {
        var ref = new Candidate.SourceRef("", "youtube", "", "https://goo.gl/maps/1234567");
        var candidate = new Candidate("a", "식당", "FOOD", null, null, null, "", "", null,
                List.of(ref), 1, false, "〒100-0001", "", "", 60);
        when(links.resolve(ref.mapUrl(), "JP")).thenReturn(Optional.of(pin("식당", "福岡県")));
        var address = new Location("도쿄", "도쿄", 35.68, 139.75, "JP", "Geolonia", "Asia/Tokyo", true);
        when(japan.locate(candidate.areaHint())).thenReturn(Optional.of(address));
        assertThat(locations.locate(candidate, "JP", new GeoPoint(35.68, 139.76))).contains(address);
    }
}
