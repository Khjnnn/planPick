package dev.planpick.agent;

import java.util.List;

/**
 * 일정 생성 한 번의 결과.
 *
 * @param engine    claude(에이전트) 또는 baseline(오프라인 규칙 기반)
 * @param trace     화면과 평가에 보여줄 도구 호출 기록
 */
public record AgentRunResult(
        Status status,
        String engine,
        ItineraryDraft draft,
        ValidationReport report,
        int turns,
        int toolCalls,
        int revisions,
        boolean firstSubmitPassed,
        UsageTally.Snapshot usage,
        List<String> trace,
        String message) {

    public enum Status {
        /** 검증 통과. */
        SUCCEEDED,
        /** 고칠 기회를 다 썼는데 오류가 남았다. 사람이 봐야 한다. */
        NEEDS_REVIEW,
        /** 안전 분류기가 요청을 거절했다. */
        REFUSED,
        FAILED
    }
}
