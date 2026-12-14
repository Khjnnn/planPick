package dev.planpick.agent;

import dev.planpick.booking.Booking;
import dev.planpick.booking.BookingExtraction;
import dev.planpick.booking.BookingMapper;
import dev.planpick.booking.TransportType;
import dev.planpick.domain.GeoPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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

    @ParameterizedTest
    @CsvSource({"FLIGHT,90,150", "TRAIN,30,40", "BUS,20,30", "CAR,0,0", "SHIP,60,90", "OTHER,0,0"})
    void eachTransportUsesItsOwnArrivalAndDepartureBuffers(TransportType mode, int arrival, int departure) {
        LocalDate day = LocalDate.of(2027, 1, 4);
        TravelConstraints c = new TravelConstraints(day.atTime(10, 0), day.atTime(18, 0), null, null, mode, mode);
        assertThat(c.earliestStart(day, LocalTime.MIN)).isEqualTo(LocalTime.of(10, 0).plusMinutes(arrival));
        assertThat(c.latestEnd(day, LocalTime.MAX)).isEqualTo(LocalTime.of(18, 0).minusMinutes(departure));
    }

    @Test
    void midnightBuffersFollowTheTravelModeForEachLeg() {
        LocalDate first = LocalDate.of(2027, 1, 4);
        LocalDate last = first.plusDays(2);
        TravelConstraints c = new TravelConstraints(first.atTime(23, 50), last.atTime(1, 0), null, null,
                TransportType.TRAIN, TransportType.SHIP);
        assertThat(c.earliestStart(first, LocalTime.MIN)).isNull();
        assertThat(c.earliestStart(first.plusDays(1), LocalTime.MIN)).isEqualTo(LocalTime.of(0, 20));
        assertThat(c.latestEnd(last, LocalTime.MAX)).isNull();
        assertThat(c.latestEnd(last.minusDays(1), LocalTime.MAX)).isEqualTo(LocalTime.of(23, 30));
    }

    @Test
    void airportBuffersAlsoApplyToAdjacentCalendarDays() {
        LocalDate first = LocalDate.of(2027, 1, 4);
        LocalDate last = first.plusDays(2);
        TravelConstraints c = new TravelConstraints(first.atTime(23, 50), last.atTime(1, 0), null, null);
        assertThat(c.earliestStart(first, LocalTime.MIN)).isNull();
        assertThat(c.earliestStart(first.plusDays(1), LocalTime.MIN)).isEqualTo(LocalTime.of(1, 20));
        assertThat(c.latestEnd(last, LocalTime.MAX)).isNull();
        assertThat(c.latestEnd(last.minusDays(1), LocalTime.MAX)).isEqualTo(LocalTime.of(22, 30));
    }
}
