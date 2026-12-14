package dev.planpick.trip;

import dev.planpick.domain.GeoPoint;

/**
 * 하루 일정의 출발점 종류와, 당일치기에서 출발점과 다른 곳으로 귀가할 때의 도착점.
 * 숙소를 쓰고 같은 곳으로 돌아오는 기존 여행은 저장 파일에 남기지 않는다(null).
 */
public record TripBase(Kind kind, GeoPoint finish, String finishName) {

    public enum Kind {
        /** 예약한 숙소 */
        LODGING,
        /** 도착한 역·공항·터미널 */
        STATION,
        /** 사용자가 지도에서 직접 고른 위치 */
        PLACE
    }

    public TripBase {
        kind = kind == null ? Kind.LODGING : kind;
    }

    static TripBase of(Kind kind, GeoPoint finish, String finishName) {
        if ((kind == null || kind == Kind.LODGING) && finish == null) {
            return null;
        }
        return new TripBase(kind, finish, finish == null ? null : finishName);
    }

    /** 출발점 종류에 맞춘 이름. 이름을 비워 둔 경우의 기본값이다. */
    public static String label(Kind kind) {
        return switch (kind == null ? Kind.LODGING : kind) {
            case LODGING -> "숙소";
            case STATION -> "도착역";
            case PLACE -> "출발 위치";
        };
    }
}
