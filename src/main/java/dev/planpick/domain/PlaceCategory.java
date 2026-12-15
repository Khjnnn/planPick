package dev.planpick.domain;

/** 장소 분류. 도구 스키마와 SNS 추출 결과가 같은 값을 쓴다. */
public enum PlaceCategory {
    ATTRACTION, CULTURE, NATURE, FOOD, CAFE, SHOPPING, NIGHTVIEW, HOTEL;

    public static PlaceCategory fromNullable(String value) {
        if (value == null || value.isBlank() || value.equalsIgnoreCase("ANY")) {
            return null;
        }
        return PlaceCategory.valueOf(value.trim().toUpperCase());
    }
}
