package dev.planpick.agent;

import dev.planpick.booking.Booking;
import dev.planpick.booking.BookingExtraction;
import dev.planpick.booking.BookingMapper;
import dev.planpick.domain.GeoPoint;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TravelConstraintsTest {

    private static BookingExtraction flight(String dep, String arr) {
        BookingExtraction e = new BookingExtraction();
        e.kind = BookingExtraction.Kind.FLIGHT;
        e.airline = "데모항공";
        e.flightNumber = "DM101";
        e.departureTime = dep;
        e.arrivalTime = arr;
        return e;
    }

    @Test
    void twoFlightsBecomeArrivalAndDeparture() {
        List<Booking> bookings = List.of(
                BookingMapper.toBooking(flight("2027-01-04 08:00", "2027-01-04 10:30"), "test"),
                BookingMapper.toBooking(flight("2027-01-06 19:00", "2027-01-06 21:00"), "test"));
        TravelConstraints c = BookingMapper.constraints(bookings, LocalDate.of(2027, 1, 6), new GeoPoint(37.56, 126.98));
        assertThat(c.arrival()).hasToString("2027-01-04T10:30");
        assertThat(c.departure()).hasToString("2027-01-06T19:00");
        // 도착 10:30 + 90분 = 12:00 부터, 출발 19:00 - 150분 = 16:30 까지
        assertThat(c.earliestStart(LocalDate.of(2027, 1, 4), LocalTime.of(9, 30))).isEqualTo(LocalTime.of(12, 0));
        assertThat(c.latestEnd(LocalDate.of(2027, 1, 6), LocalTime.of(21, 0))).isEqualTo(LocalTime.of(16, 30));
        assertThat(c.earliestStart(LocalDate.of(2027, 1, 5), LocalTime.of(9, 30))).isEqualTo(LocalTime.of(9, 30));
    }

    @Test
    void singleFlightOnLastDayIsTheReturn() {
        List<Booking> bookings = List.of(BookingMapper.toBooking(flight("2027-01-06 19:00", "2027-01-06 21:00"), "t"));
        TravelConstraints c = BookingMapper.constraints(bookings, LocalDate.of(2027, 1, 6), null);
        assertThat(c.arrival()).isNull();
        assertThat(c.departure()).isNotNull();
    }

    @Test
    void hotelDateWithoutTimeGetsDefaultCheckIn() {
        BookingExtraction e = new BookingExtraction();
        e.kind = BookingExtraction.Kind.HOTEL;
        e.hotelName = "데모 호텔";
        e.checkIn = "2027-01-04";
        e.checkOut = "2027-01-06";
        Booking b = BookingMapper.toBooking(e, "t");
        assertThat(b.start()).hasToString("2027-01-04T15:00");
        assertThat(b.end()).hasToString("2027-01-06T11:00");
    }
}
