package dev.planpick.booking;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 예약 캡처에서 읽는 값. 일정 짜는 데 필요한 것만 담는다.
 * 탑승객 이름, 예약 번호, 결제 정보 같은 개인 정보는 스키마에 칸이 없어서 애초에 받지 않는다.
 */
public class BookingExtraction {

    public enum Kind {
        FLIGHT, HOTEL, OTHER
    }

    @JsonPropertyDescription("항공권이면 FLIGHT, 숙소 예약이면 HOTEL, 둘 다 아니면 OTHER")
    public Kind kind;

    @JsonPropertyDescription("항공사 이름. 항공권이 아니면 빈 문자열")
    public String airline = "";

    @JsonPropertyDescription("편명. 예: KE1203")
    public String flightNumber = "";

    @JsonPropertyDescription("출발 공항 또는 도시")
    public String departureAirport = "";

    @JsonPropertyDescription("도착 공항 또는 도시")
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
