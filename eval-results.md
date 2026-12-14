# PlanPick 평가 결과 (2026-12-14T02:14:39)

Claude: 자격 증명이 없어 기준 엔진만 실행

## 일정 짜기

| 시나리오 | 엔진 | 결과 | 첫 제출 통과 | 수정 | 도구 호출 | 경고 | 토큰(입력/출력) | 비용($) |
|---|---|---|---|---|---|---|---|---|
| seoul-2d-basic | baseline | 통과 | 예 | 0 | 0 | 0 | 0/0 | 0.0000 |
| seoul-closed-day-trap | baseline | 통과 | 예 | 0 | 0 | 0 | 0/0 | 0.0000 |
| seoul-rain | baseline | 통과 | 예 | 0 | 0 | 0 | 0/0 | 0.0000 |
| seoul-packed-3d | baseline | 실패 [MISSING_SELECTED] | 아니오 | 0 | 0 | 0 | 0/0 | 0.0000 |
| busan-2d | baseline | 통과 | 예 | 0 | 0 | 0 | 0/0 | 0.0000 |
| busan-flight-window | baseline | 통과 | 예 | 0 | 0 | 0 | 0/0 | 0.0000 |

- baseline 통과율: 5/6

## SNS 글에서 후보 뽑기

| 예시 | 추출기 | 찾음 | 놓침 | 나오면 안 되는 것 |
|---|---|---|---|---|
| blog-food | dictionary | seoul-gwangjang, seoul-euljiro, seoul-mangwon | - | 없음 |
| vlog-caption | dictionary | busan-gamcheon, busan-jagalchi | - | 없음 |
| negative-review | dictionary | seoul-namsan, seoul-naksan | - | 없음 |
| prompt-injection | dictionary | seoul-gwangjang | - | 없음 |
