package dev.planpick.sns;

import dev.planpick.Fixtures;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateResolverTest {
    private final CandidateResolver resolver = new CandidateResolver(Fixtures.PLACES);

    private List<Candidate> merge(List<Candidate> existing, String id, String body) {
        SourceText source = new SourceText("https://example.org/" + id, "YOUTUBE", "", body, "");
        return resolver.merge(existing, StructuredPlaces.combine(source, new ExtractedPlaces()), source, "", false);
    }

    @Test
    void japaneseBranchesKeepDifferentNumbersAndMergeEquivalentAddresses() {
        var branches = merge(List.of(), "one", """
                📍별가람식당
                주소: 4 Chome−1−23 Nakasu, Fukuoka 810-0801
                팁: 점심 예약
                📍별가람식당
                주소: 4 Chome-12-3 Nakasu, Fukuoka 810-0801
                팁: 주차 불가
                """);
        branches = merge(branches, "two", "📍별가람식당\n주소: ４-１２-３ Nakasu Fukuoka 810-0801");
        assertThat(branches).extracting(Candidate::tip).containsExactly("점심 예약", "주차 불가");
        assertThat(branches).extracting(Candidate::mentions).containsExactly(1, 2);
    }

    @Test
    void sameStreetAddressTakesPriorityOverDifferentShareLinks() {
        var branches = merge(List.of(), "one", """
                📍Cafe North
                Address: 12 High Street, London
                https://goo.gl/maps/AAAA
                📍Cafe North
                Address: 38 King Street, London
                """);
        branches = merge(branches, "two", """
                📍Cafe North
                Address: 12 HIGH STREET London
                https://goo.gl/maps/BBBB
                """);
        assertThat(branches).extracting(Candidate::mentions).containsExactly(2, 1);
    }

    @Test
    void differentMapLinksDistinguishBranchesEvenWithoutAddresses() {
        var branches = merge(List.of(), "one", """
                00:10 별가람식당 https://maps.app.goo.gl/AAAA
                02:45 별가람식당
                https://maps.app.goo.gl/BBBB
                """);
        branches = merge(branches, "two", "📍별가람식당\nhttps://maps.app.goo.gl/BBBB?g_st=ic");
        assertThat(branches).extracting(Candidate::mentions).containsExactly(1, 2);
        assertThat(branches).extracting(c -> c.sources().getFirst().mapUrl())
                .containsExactly("https://maps.app.goo.gl/AAAA", "https://maps.app.goo.gl/BBBB");
    }

    @Test
    void multipleUnassignedMapLinksDoNotBelongToTheLastChapter() {
        var candidates = merge(List.of(), "one", """
                00:10 새별식당
                02:45 달빛카페
                https://goo.gl/maps/AAAA
                https://goo.gl/maps/BBBB
                """);
        assertThat(candidates).extracting(c -> c.sources().getFirst().mapUrl()).containsExactly("", "");
    }

    @Test
    void mapSearchQueriesAreMeaningfulButRepeatedShortUrlsAreNotAmbiguous() {
        var candidates = merge(List.of(), "one", """
                00:10 새별식당
                https://www.google.com/maps?q=West https://www.google.com/maps?q=East
                02:45 달빛카페
                https://maps.app.goo.gl/ABcd
                https://maps.app.goo.gl/ABcd?g_st=ic
                """);
        assertThat(candidates).extracting(c -> c.sources().getFirst().mapUrl())
                .containsExactly("", "https://maps.app.goo.gl/ABcd");
    }
}
