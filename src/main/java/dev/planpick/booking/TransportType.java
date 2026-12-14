package dev.planpick.booking;

import dev.planpick.booking.BookingExtraction.Kind;

/** 여행지 도착 후와 출발 전 일정에서 비워 두는 기본 시간(분). */
public enum TransportType {
    FLIGHT(Kind.FLIGHT, "항공", 90, 150),
    TRAIN(Kind.TRAIN, "기차", 30, 40),
    BUS(Kind.BUS, "버스", 20, 30),
    CAR(Kind.CAR, "자동차", 0, 0),
    SHIP(Kind.SHIP, "선박", 60, 90),
    OTHER(Kind.TRANSFER, "기타", 0, 0);

    private final Kind kind;
    private final String label;
    private final int arrivalBuffer;
    private final int departureBuffer;

    TransportType(Kind kind, String label, int arrivalBuffer, int departureBuffer) {
        this.kind = kind;
        this.label = label;
        this.arrivalBuffer = arrivalBuffer;
        this.departureBuffer = departureBuffer;
    }

    public Kind kind() {
        return kind;
    }

    public String label() {
        return label;
    }

    public int arrivalBuffer() {
        return arrivalBuffer;
    }

    public int departureBuffer() {
        return departureBuffer;
    }

    /** 숙소와 판독 불가(Kind.OTHER)는 이동 예약이 아니므로 null을 반환한다. */
    public static TransportType fromKind(Kind kind) {
        for (TransportType mode : values()) {
            if (mode.kind == kind) {
                return mode;
            }
        }
        return null;
    }
}
