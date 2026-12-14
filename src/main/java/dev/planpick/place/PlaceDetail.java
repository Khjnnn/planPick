package dev.planpick.place;

/** 출처가 주는 운영 정보 원문. 형식이 제각각이라 그대로 들고 다니다가 팩트체크 단계에서 해석한다. */
public record PlaceDetail(String placeId, String hoursText, String restDaysText, String source) {
}
