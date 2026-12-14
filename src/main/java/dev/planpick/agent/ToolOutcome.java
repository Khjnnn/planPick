package dev.planpick.agent;

/**
 * 도구 한 번 실행한 결과.
 *
 * @param content  Claude 에게 돌려줄 JSON 문자열
 * @param error    true 면 is_error tool_result 로 보낸다
 * @param accepted submit_itinerary 가 검증을 통과했을 때의 초안
 * @param report   submit_itinerary 의 검증 결과
 */
public record ToolOutcome(String content, boolean error, ItineraryDraft accepted, ValidationReport report) {

    public static ToolOutcome ok(String content) {
        return new ToolOutcome(content, false, null, null);
    }

    public static ToolOutcome fail(String content) {
        return new ToolOutcome(content, true, null, null);
    }
}
