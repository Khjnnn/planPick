package dev.planpick.sns;

import java.util.List;

/**
 * 일정과 따로 보관하는 후보 장소. 사용자가 selected 로 고른 것만 일정에 반드시 들어간다.
 *
 * @param placeId  장소 데이터와 맞춘 id. 못 찾았으면 null(지도에 못 올리고 일정에도 못 넣는다)
 * @param mentions 몇 개의 링크에서 나왔는지
 */
public record Candidate(
        String id,
        String name,
        String category,
        String placeId,
        Double lat,
        Double lon,
        String reason,
        String quote,
        ExtractedPlaces.Stance stance,
        List<SourceRef> sources,
        int mentions,
        boolean selected) {

    public Candidate {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    public boolean resolved() {
        return placeId != null;
    }

    public Candidate withSelected(boolean value) {
        return new Candidate(id, name, category, placeId, lat, lon, reason, quote, stance, sources, mentions, value);
    }

    public record SourceRef(String url, String platform, String title) {
    }
}
