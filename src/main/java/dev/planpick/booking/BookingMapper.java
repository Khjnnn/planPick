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
        if (e.kind != null && e.kind.isTransport()) {
            LocalDateTime start = time(e.departureTime, null);
            LocalDateTime end = time(e.arrivalTime, null);
            String from = text(e.departureAirport);
            String to = text(e.arrivalAirport);
            // 구버전 직접 입력 화면은 현지 시각을 양쪽에 복사하고 여행지 공항만 채웠다.
            if (start != null && start.equals(end) && from.isEmpty() != to.isEmpty()) {
                if (from.isEmpty()) {
                    start = null;
                } else {
                    end = null;
                }
            }
            return new Booking(id, e.kind, (text(e.airline) + " " + text(e.flightNumber)).trim(),
                    start, end, from, to, "", source, text(e.uncertainty));
        }
        if (e.kind == BookingExtraction.Kind.HOTEL) {
            return new Booking(id, e.kind, text(e.hotelName), time(e.checkIn, LocalTime.of(15, 0)),
                    time(e.checkOut, LocalTime.of(11, 0)), "", "", text(e.hotelAddress), source, text(e.uncertainty));
        }
        return new Booking(id, BookingExtraction.Kind.OTHER, "", null, null, "", "", "", source,
                "교통편이나 숙소 예약 화면으로 보이지 않습니다.");
    }

    /**
     * 여행지 도착만, 출발만 입력한 경우에는 날짜나 입력 순서로 방향을 추측하지 않는다.
     * 양쪽 시각을 모두 읽은 교통편으로 남은 제약을 채운다. 그런 편이 한 건뿐이고 다른 단서도
     * 없을 때만 마지막 날 출발 여부로 돌아가는 편인지 판단한다.
     */
    public static TravelConstraints constraints(List<Booking> bookings, LocalDate tripEnd, GeoPoint lodging) {
        List<Booking> legs = bookings.stream().filter(b -> b.kind() != null && b.kind().isTransport()).toList();
        Booking inbound = legs.stream().filter(b -> b.start() == null && b.end() != null)
                .min(Comparator.comparing(Booking::end)).orElse(null);
        Booking outbound = legs.stream().filter(b -> b.start() != null && b.end() == null)
                .max(Comparator.comparing(Booking::start)).orElse(null);
        List<Booking> complete = legs.stream().filter(b -> b.start() != null && b.end() != null)
                .sorted(Comparator.comparing(Booking::start)).toList();
        if (complete.size() == 1 && inbound == null && outbound == null) {
            Booking leg = complete.getFirst();
            if (leg.start().toLocalDate().equals(tripEnd)) {
                outbound = leg;
            } else {
                inbound = leg;
            }
        } else if (complete.size() == 2 && inbound == null && outbound == null) {
            // 시차로 가는 편의 출발 시각이 돌아오는 편의 출발 시각보다 늦어 보일 수 있다.
            // 방향을 정할 때는 여행지 현지 시각 두 개(도착, 출발)를 비교한다.
            Booking first = complete.getFirst();
            Booking last = complete.getLast();
            boolean reversed = !first.end().isBefore(last.start()) && last.end().isBefore(first.start());
            inbound = reversed ? last : first;
            outbound = reversed ? first : last;
        } else if (!complete.isEmpty()) {
            if (inbound == null) {
                inbound = complete.getFirst();
            }
            if (outbound == null) {
                outbound = complete.getLast();
            }
        }
        String hotelName = bookings.stream().filter(b -> b.kind() == BookingExtraction.Kind.HOTEL)
                .map(Booking::title).findFirst().orElse(null);
        return new TravelConstraints(inbound == null ? null : inbound.end(), outbound == null ? null : outbound.start(),
                lodging, hotelName, inbound == null ? null : TransportType.fromKind(inbound.kind()),
                outbound == null ? null : TransportType.fromKind(outbound.kind()));
    }

    private static String text(String raw) {
        return raw == null ? "" : raw.strip();
    }

    static LocalDateTime time(String raw, LocalTime defaultTime) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim().replace(' ', 'T');
        try {
            if (s.length() == 10 && defaultTime != null) {
                return LocalDate.parse(s).atTime(defaultTime);
            }
            return LocalDateTime.parse(s);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("예약 날짜와 시간을 확인해 주세요. 예시 2027-01-04 13:00");
        }
    }
}
