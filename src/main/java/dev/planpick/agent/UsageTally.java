package dev.planpick.agent;

import com.anthropic.models.beta.messages.BetaUsage;
import dev.planpick.config.PlanPickProperties.Pricing;

/** 여러 번의 API 호출 토큰 사용량을 모아 비용을 계산한다. */
public final class UsageTally {

    private long inputTokens;
    private long outputTokens;
    private long cacheReadTokens;
    private long cacheWriteTokens;
    private int calls;

    public synchronized void add(BetaUsage usage) {
        calls++;
        inputTokens += usage.inputTokens();
        outputTokens += usage.outputTokens();
        cacheReadTokens += usage.cacheReadInputTokens().orElse(0L);
        cacheWriteTokens += usage.cacheCreationInputTokens().orElse(0L);
    }

    public synchronized void add(long input, long output, long cacheRead, long cacheWrite) {
        calls++;
        inputTokens += input;
        outputTokens += output;
        cacheReadTokens += cacheRead;
        cacheWriteTokens += cacheWrite;
    }

    public synchronized Snapshot snapshot(Pricing p) {
        double cost = (inputTokens * p.inputPerMtok() + outputTokens * p.outputPerMtok()
                + cacheReadTokens * p.cacheReadPerMtok() + cacheWriteTokens * p.cacheWritePerMtok()) / 1_000_000.0;
        return new Snapshot(calls, inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens,
                Math.round(cost * 10000) / 10000.0);
    }

    public record Snapshot(int calls, long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens,
                           double costUsd) {
        public static Snapshot empty() {
            return new Snapshot(0, 0, 0, 0, 0, 0);
        }
    }
}
