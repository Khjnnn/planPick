package dev.planpick.route;

/**
 * 한 구간을 한 가지 방법으로 갈 때의 추정치.
 *
 * @param fareWon 1인 기준 대략 요금(원). 도보는 0.
 */
public record TransportOption(TransportMode mode, int minutes, int fareWon) {
}
