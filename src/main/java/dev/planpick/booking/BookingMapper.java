package dev.planpick.booking;

import dev.planpick.agent.TravelConstraints;
import dev.planpick.domain.GeoPoint;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** 읽은 예약 값을 세션용 Booking 으로, 여러 Booking 을 일정 제약으로 바꾼다. */
public final class BookingMapper {

    private BookingMapper() {
    }

    public static Booking toBooking(BookingExtraction e, String source) {
        String id = "bk-" + UUID.randomUUID().toString().substring(0, 8);
        if (e.kind == BookingExtraction.Kind.FLIGHT) {
            return new Booking(id, e.kind, (e.airline + " " + e.flightNumber).trim(),
                    time(e.departureTime, null), time(e.arrivalTime, null),
                    e.departureAirport, e.arrivalAirport, "", source, e.uncertainty);
        }
        if (e.kind == BookingExtraction.Kind.HOTEL) {
            return new Booking(id, e.kind, e.hotelName, time(e.checkIn, LocalTime.of(15, 0)),
                    time(e.checkOut, LocalTime.of(11, 0)), "", "", e.hotelAddress, source, e.uncertainty);
        }
        return new Booking(id, BookingExtraction.Kind.OTHER, "", null, null, "", "", "", source,
                "항공권이나 숙소 예약 화면으로 보이지 않습니다.");
    }

    /**
     * 항공편이 둘 이상이면 가장 이른 편의 도착을 여행 시작으로, 가장 늦은 편의 출발을 여행 끝으로 본다.
     * 한 편뿐이면 여행 마지막 날 출발이면 귀국편, 아니면 가는 편으로 본다.
     */
    public static TravelConstraints constraints(List<Booking> bookings, LocalDate tripEnd, GeoPoint lodging) {
        List<Booking> flights = bookings.stream()
                .filter(b -> b.kind() == BookingExtraction.Kind.FLIGHT && b.start() != null)
                .sorted(Comparator.comparing(Booking::start)).toList();
        LocalDateTime arrival = null;
        LocalDateTime departure = null;
        if (flights.size() >= 2) {
            arrival = flights.get(0).end();
            departure = flights.get(flights.size() - 1).start();
        } else if (flights.size() == 1) {
            Booking f = flights.get(0);
            if (f.start().toLocalDate().equals(tripEnd)) {
                departure = f.start();
            } else {
                arrival = f.end();
            }
        }
        String hotelName = bookings.stream().filter(b -> b.kind() == BookingExtraction.Kind.HOTEL)
                .map(Booking::title).findFirst().orElse(null);
        return new TravelConstraints(arrival, departure, lodging, hotelName);
    }

    static LocalDateTime time(String raw, LocalTime defaultTime) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim().replace(' ', 'T');
        try {
            return LocalDateTime.parse(s.length() > 16 ? s.substring(0, 16) : s);
        } catch (DateTimeParseException e) {
            try {
                LocalDate d = LocalDate.parse(s.substring(0, Math.min(10, s.length())));
                return defaultTime == null ? null : d.atTime(defaultTime);
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }
}
