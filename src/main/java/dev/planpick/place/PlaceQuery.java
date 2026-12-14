package dev.planpick.place;

import dev.planpick.domain.PlaceCategory;

/** 장소 검색 조건. category, keyword 는 비어 있을 수 있다. */
public record PlaceQuery(String city, PlaceCategory category, String keyword, boolean indoorOnly, int limit) {

    public PlaceQuery {
        keyword = keyword == null ? "" : keyword.trim();
        limit = limit <= 0 ? 10 : Math.min(limit, 20);
    }
}
