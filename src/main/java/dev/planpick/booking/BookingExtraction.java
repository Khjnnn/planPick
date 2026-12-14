package dev.planpick.booking;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 예약 캡처에서 읽는 값. 일정 짜는 데 필요한 것만 담는다.
 * 탑승객 이름, 예약 번호, 결제 정보 같은 개인 정보는 스키마에 칸이 없어서 애초에 받지 않는다.
 */
public class BookingExtraction {

    public enum Kind {
        FLIGHT, TRAIN, BUS, CAR, SHIP, TRANSFER, HOTEL, OTHER;

        public boolean isTransport() {
            return TransportType.fromKind(this) != null;
        }
    }

    @JsonPropertyDescription("항공 FLIGHT, 기차 TRAIN, 버스 BUS, 자동차 CAR, 선박 SHIP, 기타 이동 TRANSFER, 숙소 HOTEL, 판독 불가 OTHER")
    public Kind kind;

    @JsonPropertyDescription("교통편의 운송사 이름. 모르면 빈 문자열")
    public String airline = "";

    @JsonPropertyDescription("항공편명, 열차 번호 또는 운행 편명. 예약 번호는 제외")
    public String flightNumber = "";

    @JsonPropertyDescription("출발 공항, 역, 터미널, 항구 또는 도시")
    public String departureAirport = "";

    @JsonPropertyDescription("도착 공항, 역, 터미널, 항구 또는 도시")
    public String arrivalAirport = "";

    @JsonPropertyDescription("출발 현지 시각 yyyy-MM-ddTHH:mm. 모르면 빈 문자열")
    public String departureTime = "";

    @JsonPropertyDescription("도착 현지 시각 yyyy-MM-ddTHH:mm. 모르면 빈 문자열")
    public String arrivalTime = "";

    @JsonPropertyDescription("숙소 이름")
    public String hotelName = "";

    @JsonPropertyDescription("숙소 주소. 화면에 있으면 그대로")
    public String hotelAddress = "";

    @JsonPropertyDescription("체크인 yyyy-MM-ddTHH:mm 또는 yyyy-MM-dd")
    public String checkIn = "";

    @JsonPropertyDescription("체크아웃 yyyy-MM-ddTHH:mm 또는 yyyy-MM-dd")
    public String checkOut = "";

    @JsonPropertyDescription("읽기 어려웠던 부분이 있으면 한 문장으로")
    public String uncertainty = "";
}
