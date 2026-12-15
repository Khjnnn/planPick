package dev.planpick.trip;

import dev.planpick.agent.TravelConstraints;
import dev.planpick.booking.Booking;
import dev.planpick.booking.BookingExtraction;
import dev.planpick.booking.BookingMapper;
import dev.planpick.booking.TransportType;
import jakarta.validation.Valid;
import dev.planpick.domain.Pace;
import dev.planpick.domain.TripRequest;
import dev.planpick.route.MoveScenario;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** 여행지 현지 시각 기준 교통편과 사용자가 확인한 숙소 기준점 한 곳. */
public record BookedTrip(@NotBlank @Size(max = 100) String city, @NotNull LocalDateTime arrival, @NotNull LocalDateTime departure,
                         @NotBlank @Size(max = 100) String lodgingName, @Size(max = 300) String area,
                         @NotNull Double lat, @NotNull Double lon, LocalTime dayStart, LocalTime dayEnd,
                         Pace pace, MoveScenario scenario, @Size(max = 5) List<@NotBlank @Size(max = 50) String> interests,
                         @Size(max = 1000) String notes, LocalDateTime checkIn, LocalDateTime checkOut,
                         @Valid Destination destination, TransportType arrivalMode, TransportType departureMode,
                         @Size(max = 100) String arrivalStation, @Size(max = 100) String departureStation,
                         boolean confirmDistance, TripBase.Kind baseKind, @Size(max = 100) String endName,
                         Double endLat, Double endLon,
                         // 같은 저장 요청을 두 번 보내도(시간 초과 뒤 다시 누르기, 빠른 연속 클릭) 여행을 한 번만 만든다.
                         @Size(max = 64) String requestId) {

    public BookedTrip {
        arrivalMode = arrivalMode == null ? TransportType.FLIGHT : arrivalMode;
        departureMode = departureMode == null ? TransportType.FLIGHT : departureMode;
        baseKind = baseKind == null ? TripBase.Kind.LODGING : baseKind;
        endName = endName == null || endName.isBlank() ? null : endName.strip();
    }

    /** 저장 요청 id 를 뺀 입력 지문. 같은 요청 id 로 다른 내용을 보내면 조용히 무시하지 않고 구분한다. */
    String fingerprint() {
        String text = toString();
        if (requestId != null) text = text.replace("requestId=" + requestId, "requestId=");
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash, 0, 16);
        } catch (java.security.NoSuchAlgorithmException e) {
            return Integer.toHexString(text.hashCode());
        }
    }

    boolean sameDay() {
        return arrival.toLocalDate().equals(departure.toLocalDate());
    }

    boolean hasEnd() {
        return endName != null || endLat != null || endLon != null;
    }

    /** 당일치기 기준점과 다른 귀가 지점을 확인한다. 숙소 예약 없이 숙소를 만들어 내지 않는다. */
    void checkBase() {
        if (baseKind != TripBase.Kind.LODGING && !sameDay()) {
            throw new IllegalArgumentException("숙소 없이 시작하는 일정은 당일치기에서만 쓸 수 있어요. 하룻밤 이상 머물면 숙소를 입력해 주세요.");
        }
        if (baseKind != TripBase.Kind.LODGING && (checkIn != null || checkOut != null)) {
            throw new IllegalArgumentException("숙소를 이용하지 않는 일정에는 체크인·체크아웃을 넣지 않아요. 숙소를 쓰려면 기준점을 숙소로 바꿔 주세요.");
        }
        if (hasEnd()) {
            if (!sameDay()) {
                throw new IllegalArgumentException("다른 곳으로 귀가하는 지점은 당일치기에서만 정할 수 있어요.");
            }
            if (endName == null || endLat == null || endLon == null) {
                throw new IllegalArgumentException("귀가 지점은 검색 결과에서 정확한 위치를 골라 주세요.");
            }
        }
    }

    TripRequest request() {
        long days = ChronoUnit.DAYS.between(arrival.toLocalDate(), departure.toLocalDate()) + 1;
        if (!departure.isAfter(arrival) || days > 7) {
            throw new IllegalArgumentException("돌아가는 편은 도착 이후로, 여행 기간은 최대 7일로 정해 주세요.");
        }
        checkBase();
        TripRequest trip = new TripRequest(city.strip(), arrival.toLocalDate(), (int) days, dayStart, dayEnd, pace, interests, notes);
        if (!trip.dayStart().isBefore(trip.dayEnd())) {
            throw new IllegalArgumentException("하루 종료 시각은 시작 시각보다 늦어야 해요.");
        }
        if (checkIn != null && checkOut != null && !checkOut.isAfter(checkIn)) {
            throw new IllegalArgumentException("체크아웃은 체크인 이후로 입력해 주세요.");
        }
        // 다른 날짜의 예약을 붙여 넣은 경우를 막는다. 전날 밤 체크인처럼 일부만 겹치는 숙박은 허용한다.
        if ((checkIn != null && checkIn.toLocalDate().isAfter(departure.toLocalDate()))
                || (checkOut != null && checkOut.toLocalDate().isBefore(arrival.toLocalDate()))) {
            throw new IllegalArgumentException("숙소 체크인·체크아웃 날짜가 여행 기간과 겹치지 않아요. 숙소 예약 날짜를 확인해 주세요.");
        }
        TravelConstraints bounds = new TravelConstraints(arrival, departure, null, lodgingName, arrivalMode, departureMode);
        boolean usable = trip.startDate().datesUntil(trip.endDate().plusDays(1)).anyMatch(date -> {
            LocalTime start = bounds.earliestStart(date, trip.dayStart());
            LocalTime end = bounds.latestEnd(date, trip.dayEnd());
            return start != null && end != null && start.isBefore(end);
        });
        if (!usable) {
            throw new IllegalArgumentException("도착 후 " + arrivalMode.arrivalBuffer() + "분과 출발 전 "
                    + departureMode.departureBuffer() + "분을 제외하면 활동 시간이 없어요. 교통편과 하루 시작·종료 시각을 확인해 주세요.");
        }
        return trip;
    }

    List<Booking> bookings() {
        BookingExtraction inbound = new BookingExtraction();
        inbound.kind = arrivalMode.kind();
        inbound.arrivalAirport = arrivalStation == null ? "" : arrivalStation.strip();
        inbound.arrivalTime = arrival.toString();
        BookingExtraction outbound = new BookingExtraction();
        outbound.kind = departureMode.kind();
        outbound.departureAirport = departureStation == null ? "" : departureStation.strip();
        outbound.departureTime = departure.toString();
        if (baseKind != TripBase.Kind.LODGING) {
            // 역이나 직접 고른 위치에서 시작하는 당일치기에는 숙소 예약을 만들지 않는다.
            return List.of(BookingMapper.toBooking(inbound, "manual"), BookingMapper.toBooking(outbound, "manual"));
        }
        BookingExtraction hotel = new BookingExtraction();
        hotel.kind = BookingExtraction.Kind.HOTEL;
        hotel.hotelName = lodgingName.strip();
        hotel.hotelAddress = area;
        hotel.checkIn = checkIn == null ? "" : checkIn.toString();
        hotel.checkOut = checkOut == null ? "" : checkOut.toString();
        return List.of(BookingMapper.toBooking(inbound, "manual"), BookingMapper.toBooking(outbound, "manual"),
                BookingMapper.toBooking(hotel, "manual"));
    }
}
