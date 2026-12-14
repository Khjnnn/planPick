package dev.planpick.booking;

import java.time.LocalDateTime;

/** 세션에 저장하는 예약 한 건. 캡처에서 읽었거나 사용자가 직접 입력했다. */
public record Booking(String id, BookingExtraction.Kind kind, String title, LocalDateTime start, LocalDateTime end,
                      String from, String to, String address, String source, String uncertainty) {
}
