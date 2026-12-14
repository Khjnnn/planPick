package dev.planpick.agent;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Claude 가 submit_itinerary 도구로 내는 일정 초안. 도구 입력 JSON 과 같은 모양(snake_case)이다.
 */
public record ItineraryDraft(String summary, List<DayPlan> days) {

    public ItineraryDraft {
        summary = summary == null ? "" : summary;
        days = days == null ? List.of() : List.copyOf(days);
    }

    public record DayPlan(String date, String theme, List<Stop> stops) {
        public DayPlan {
            theme = theme == null ? "" : theme;
            stops = stops == null ? List.of() : List.copyOf(stops);
        }
    }

    public record Stop(
            @JsonProperty("place_id") String placeId,
            @JsonProperty("start_time") String startTime,
            @JsonProperty("duration_minutes") int durationMinutes,
            String note) {
        public Stop {
            note = note == null ? "" : note;
        }
    }
}
