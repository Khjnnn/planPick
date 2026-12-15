package dev.planpick.geo;

/** 화면에서 사용자가 기다리지 않는 위치 검색(후보 자동 검색 등)을 표시한다. 지도 공급자 차례에서 뒤로 밀린다. */
public final class GeoPriority {
    private GeoPriority() {
    }

    public static void background(Runnable work) {
        GeoClient.inBackground(work);
    }
}
