package dev.planpick.booking;

import dev.planpick.agent.TravelConstraints;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class BookingMapperTest {

    private static final LocalDate DAY = LocalDate.parse("2027-01-04");

    private static BookingExtraction flight(String departure, String arrival) {
        BookingExtraction e = new BookingExtraction();
        e.kind = BookingExtraction.Kind.FLIGHT;
        e.departureTime = departure;
        e.arrivalTime = arrival;
        return e;
    }

    @Test
    void arrivalOnlyOnSingleDayStartsAfterLanding() {
        Booking inbound = BookingMapper.toBooking(flight(null, "2027-01-04T13:00"), "manual");
        TravelConstraints c = BookingMapper.constraints(List.of(inbound), DAY, null);
        assertThat(c.earliestStart(DAY, LocalTime.of(9, 30))).isEqualTo(LocalTime.of(14, 30));
        assertThat(c.departure()).isNull();
    }

    @Test
    void departureOnlyIsExplicitEvenWhenBeforeLastDay() {
        Booking outbound = BookingMapper.toBooking(flight("2027-01-04T20:00", ""), "manual");
        TravelConstraints c = BookingMapper.constraints(List.of(outbound), DAY.plusDays(1), null);
        assertThat(c.arrival()).isNull();
        assertThat(c.latestEnd(DAY, LocalTime.of(21, 0))).isEqualTo(LocalTime.of(17, 30));
        assertThat(c.latestEnd(DAY.plusDays(1), LocalTime.of(21, 0))).isNull();
    }

    @Test
    void legacyManualTimesAreDisambiguatedByTheOnlySuppliedAirport() {
        BookingExtraction in = flight("2027-01-04T13:00", "2027-01-04T13:00");
        in.arrivalAirport = "서울";
        BookingExtraction out = flight("2027-01-04T20:00", "2027-01-04T20:00");
        out.departureAirport = "서울";
        Booking inbound = BookingMapper.toBooking(in, "manual");
        Booking outbound = BookingMapper.toBooking(out, "manual");
        assertThat(inbound.start()).isNull();
        assertThat(outbound.end()).isNull();
        TravelConstraints c = BookingMapper.constraints(List.of(outbound, inbound), DAY, null);
        assertThat(c.arrival()).isEqualTo(DAY.atTime(13, 0));
        assertThat(c.departure()).isEqualTo(DAY.atTime(20, 0));
    }

    @Test
    void aCompleteFlightSuppliesTheOtherLegOfASameDayTrip() {
        Booking manualIn = BookingMapper.toBooking(flight("", "2027-01-04T13:00"), "manual");
        Booking manualOut = BookingMapper.toBooking(flight("2027-01-04T20:00", ""), "manual");
        Booking fullIn = BookingMapper.toBooking(flight("2027-01-04T12:00", "2027-01-04T13:00"), "capture");
        Booking fullOut = BookingMapper.toBooking(flight("2027-01-04T20:00", "2027-01-04T21:00"), "capture");
        for (List<Booking> pair : List.of(List.of(manualOut, fullIn), List.of(fullOut, manualIn))) {
            TravelConstraints c = BookingMapper.constraints(pair, DAY, null);
            assertThat(c.arrival()).isEqualTo(DAY.atTime(13, 0));
            assertThat(c.departure()).isEqualTo(DAY.atTime(20, 0));
        }
    }

    @Test
    void sameDayTrainArrivalAndBusDepartureUseTheirOwnBuffers() {
        BookingExtraction train = flight("", "2027-01-04T10:00");
        train.kind = BookingExtraction.Kind.TRAIN;
        train.arrivalAirport = "부산역";
        BookingExtraction bus = flight("2027-01-04T18:00", "2027-01-04T22:00");
        bus.kind = BookingExtraction.Kind.BUS;
        bus.departureAirport = "부산종합버스터미널";
        Booking inbound = BookingMapper.toBooking(train, "manual");
        Booking outbound = BookingMapper.toBooking(bus, "capture");
        assertThat(inbound.to()).isEqualTo("부산역");
        assertThat(outbound.from()).isEqualTo("부산종합버스터미널");
        TravelConstraints c = BookingMapper.constraints(List.of(outbound, inbound), DAY, null);
        assertThat(c.arrivalMode()).isEqualTo(TransportType.TRAIN);
        assertThat(c.departureMode()).isEqualTo(TransportType.BUS);
        assertThat(c.earliestStart(DAY, LocalTime.MIN)).isEqualTo(LocalTime.of(10, 30));
        assertThat(c.latestEnd(DAY, LocalTime.MAX)).isEqualTo(LocalTime.of(17, 30));
    }

    @Test
    void twoCompleteTicketsCanCrossTheDateLine() {
        Booking inbound = BookingMapper.toBooking(flight("2027-01-04T18:00", "2027-01-04T10:00"), "capture");
        BookingExtraction returning = flight("2027-01-04T15:00", "2027-01-05T14:00");
        Booking outbound = BookingMapper.toBooking(returning, "capture");
        TravelConstraints c = BookingMapper.constraints(List.of(outbound, inbound), DAY, null);
        assertThat(c.arrival()).isEqualTo(DAY.atTime(10, 0));
        assertThat(c.departure()).isEqualTo(DAY.atTime(15, 0));
    }

    @Test
    void otherTransportationIsDistinctFromAnUnrecognizedImage() {
        for (TransportType mode : TransportType.values()) {
            assertThat(mode.kind().isTransport()).isTrue();
            assertThat(TransportType.fromKind(mode.kind())).isEqualTo(mode);
        }
        assertThat(TransportType.OTHER.kind()).isEqualTo(BookingExtraction.Kind.TRANSFER);
        assertThat(BookingExtraction.Kind.HOTEL.isTransport()).isFalse();
        assertThat(BookingExtraction.Kind.OTHER.isTransport()).isFalse();
        assertThat(TransportType.fromKind(null)).isNull();
    }

    @Test
    void reversedManualLegsRemainVisibleForValidation() {
        Booking inbound = BookingMapper.toBooking(flight("", "2027-01-04T21:00"), "manual");
        Booking outbound = BookingMapper.toBooking(flight("2027-01-04T20:00", ""), "manual");
        TravelConstraints c = BookingMapper.constraints(List.of(inbound, outbound), DAY, null);
        assertThat(c.arrival()).isAfter(c.departure());
    }

    @Test
    void onlyValidDateOnlyHotelBookingsReceiveDefaultTimes() {
        assertThat(BookingMapper.time(" ", LocalTime.NOON)).isNull();
        assertThat(BookingMapper.time("2027-01-04 13:00", null)).isEqualTo(DAY.atTime(13, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> BookingMapper.time("2027-01-04", null));
        for (String raw : List.of("2027-02-29", "2027-01-04T18:63", "2027-01-04T09:30abc", "2027-01-04T")) {
            assertThatIllegalArgumentException().isThrownBy(() -> BookingMapper.time(raw, LocalTime.NOON));
        }
    }
}
