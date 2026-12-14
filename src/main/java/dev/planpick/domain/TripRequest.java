package dev.planpick.domain;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** 사용자가 입력하는 여행 조건. */
public record TripRequest(
        @NotBlank String city,
        @NotNull LocalDate startDate,
        @Min(1) @Max(7) int days,
        LocalTime dayStart,
        LocalTime dayEnd,
        Pace pace,
        List<String> interests,
        String notes) {

    public TripRequest {
        dayStart = dayStart == null ? LocalTime.of(9, 30) : dayStart;
        dayEnd = dayEnd == null ? LocalTime.of(21, 0) : dayEnd;
        pace = pace == null ? Pace.NORMAL : pace;
        interests = interests == null ? List.of() : List.copyOf(interests);
        notes = notes == null ? "" : notes;
    }

    public LocalDate endDate() {
        return startDate.plusDays(days - 1L);
    }
}
