package dev.planpick.config;

import java.io.IOException;
import java.util.Locale;

/**
 * 완전 오프라인 실행 스위치. {@code -Dplanpick.offline=true} 또는 환경 변수 {@code PLANPICK_OFFLINE=true}
 * 이면 서버는 Claude, 위치 검색(Photon·카카오·Google·Wikipedia·일본 주소 사전), 날씨, TourAPI,
 * 링크 읽기, yt-dlp 실행을 모두 시도하지 않는다. 브라우저에는 /api/maps/config 의 offline 값으로 알려
 * 지도 SDK, 지도 타일, 주소 검색 스크립트도 불러오지 않게 한다.
 *
 * <p>Claude만 끄려면 이 스위치 대신 Claude 자격 증명을 비워 두면 된다(그때는 다른 외부 호출은 그대로 한다).
 *
 * <p>각 호출 지점은 소켓을 열기 전에 {@link #check(String)} 을 부른다. 접속 실패를 기다리지 않고 시도 자체를 하지 않는다.
 */
public final class Offline {

    public static final String PROPERTY = "planpick.offline";

    private Offline() {}

    public static boolean on() {
        return truthy(System.getProperty(PROPERTY)) || truthy(System.getenv("PLANPICK_OFFLINE"));
    }

    /** 오프라인이면 외부 접속을 시작하지 않고 바로 실패시킨다. */
    public static void check(String service) throws OfflineException {
        if (on()) throw new OfflineException(service);
    }

    private static boolean truthy(String value) {
        if (value == null) return false;
        String v = value.strip().toLowerCase(Locale.ROOT);
        return v.equals("true") || v.equals("1") || v.equals("yes") || v.equals("on");
    }

    /** IOException 이라서 기존의 접속 실패 처리 경로(대체 검색, 빈 날씨 등)를 그대로 탄다. */
    public static final class OfflineException extends IOException {
        public OfflineException(String service) {
            super("오프라인 모드라 " + service + "에 접속하지 않았어요.");
        }
    }
}
