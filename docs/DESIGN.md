# PlanPick 설계

## 한 줄 요약

LLM 에게 일정을 "생성"만 시키지 않고, **도구로 조사하고 → 제출하고 → 코드 검증기가 틀린 곳을 돌려주면 → 고치는** 에이전트 루프로 만들었습니다.
정답 여부는 모델이 아니라 결정적인 코드(`ItineraryValidator`)가 판단합니다.

## 예약과 일정의 관계

- `Destination`에 국가·도시 중심·시간대를 보관합니다. `BookedTrip`은 여행지 현지 날짜 수를 계산하고 `TransportType`의 도착·출발 여유 시간을 각각 적용합니다. 숙소에 짐을 둘 수 있다고 가정하고 체크인·아웃은 참고용으로 표시합니다.
- 선택한 동네 또는 직접 지정한 위치에서 매일 출발하고 복귀합니다. 이름이 비슷한 관광지를 숙소로 간주하지 않습니다.
- 기본 플래너는 가능한 날짜가 적은 필수 장소를 먼저 배치하고 식사와 관심사, 주변 명소를 더합니다. 이동을 과도하게 늘리는 추가 추천은 피합니다. 첫 장소를 넣은 뒤에는 추가 이동 시간이 하루 활동 시간의 1/6과 60분 중 작은 값을 넘지 않도록 합니다. 전역 최적해를 보장하지 않습니다.
- `TripPlaces`는 직접 지정한 장소를 여행별로 분리합니다. 국내 카탈로그가 없는 도시는 지도에서 선택한 장소로 계획합니다. `StructuredPlaces`가 영상 챕터·상호·주소를 읽고, 시간이 표시된 자막은 각 챕터 구간에 배정합니다. `PlaceHighlights`가 원문에서 특징과 방문 팁을 고릅니다.
- `CandidateLookups`는 여행 상태를 잠근 채 외부 요청을 기다리지 않습니다. 조회 도중 직접 지정하거나 숙소를 변경하면 이전 조회 결과를 폐기합니다. `CandidateLocator`는 지역·상호와 명시된 도로명·번지를 비교합니다.
- `ManualPlanner`는 날짜별 입력 순서와 고정 시각을 보존합니다. 빈 시각만 이동과 알려진 영업시간에 맞춰 계산하며 같은 장소의 중복 배치를 막습니다. 체류 시간은 15~480분입니다. 초안은 자동 일정과 따로 보관하고 적용할 때 선택 목록을 교체합니다. 예약 변경 시 다시 계산합니다.
- 동선 정렬은 숙소 출발부터 복귀까지 각 인접 구간 A→B에 후보 P를 넣었을 때의 직선거리 차이 d(A,P) + d(P,B) − d(A,B) 중 최솟값을 사용합니다. 자동 일정 생성 전에는 선택 목록을 기준으로 비교합니다. 이 작업으로 방문 순서가 바뀌지는 않습니다.
- 예약·후보 선택·이동 방식 변경 시 기존 일정과 검토 결과를 비웁니다. 외부 호출 중 여행 정보가 바뀌면 이전 응답을 적용하지 않습니다. 검증을 통과해야 확정할 수 있고 확정 후에는 해제해야 수정할 수 있습니다.
- 브라우저는 탭 세션에 여행 ID만 보관합니다. 인증과 영구 저장 기능이 없는 로컬 데모입니다.
- 방문 완료와 건너뛰기를 구분합니다. 자정을 넘기면 날짜 차이를 표시하고 숙소에 제때 돌아올 수 없는 구간을 알려줍니다.

## 구조

```
web/TripController ── trip/TripService (여행 상태, 화면용 View 조립)
                         ├─ sns/      SourceReader (유튜브: YtDlpYoutubeReader) → PlaceExtractor(Claude|사전) → CandidateResolver
                         ├─ booking/  BookingReader(Claude 비전) → BookingMapper → TravelConstraints
                         ├─ agent/    PlannerAgent(Claude 도구 루프) | BaselinePlanner(규칙)
                         │              └─ PlannerTools: search_places, get_weather, optimize_route, submit_itinerary
                         │              └─ ItineraryValidator (오류/경고 코드)
                         ├─ route/    RouteOptimizer(최근접+2-opt), TravelEstimator(도보·대중교통·택시), DeepLinks
                         ├─ factcheck/ FactCheckService (+ WebFactChecker: Claude 웹 검색)
                         └─ weather/  Open-Meteo
eval/EvalRunner  같은 시나리오로 baseline vs Claude 비교
```

## Claude 를 쓰는 4곳

| 곳 | 방식 | 설정 |
|---|---|---|
| 일정 짜기 | 직접 쓴 도구 루프. 도구 4개는 모두 `strict: true`. `submit_itinerary` 가 검증 실패하면 `is_error` 로 오류 목록을 돌려줘 스스로 고치게 함. 수정은 최대 2번, 넘으면 사람 확인(NEEDS_REVIEW) | effort `medium`, 최대 16턴 |
| 후보 뽑기 | 구조화 출력(`ExtractedPlaces`). 장소명, 분류, 추천/중립/비추천, 근거 문장 | effort `low`, 도구 없음 |
| 캡처 읽기 | 이미지 + 구조화 출력(`BookingExtraction`). 개인정보 필드 자체가 없음 | effort `low` |
| 폐업 확인 | 서버 웹 검색 도구(`web_search_20260318`, 장소당 검색 횟수 제한) + 구조화 출력 | 기본 꺼짐 |

공통 설정
- 모델 `claude-opus-5-5`. 이 모델은 생각(thinking)이 항상 켜져 있어 `thinking` 값은 보내지 않고 effort 로 깊이를 조절합니다.
- 이 모델은 강제 `tool_choice` 를 받지 않아서, 도구는 auto 로 두고 프롬프트로 "마지막엔 반드시 submit_itinerary" 를 지시하고 도구 호출이 없으면 한 번 다시 요청합니다.
- **서버 측 대체 모델(fallbacks)을 켰습니다.** 안전 분류기가 요청을 거절하면 서버가 다른 모델로 자동 재시도합니다(`server-side-fallback-2026-07-01`, `fallbacks: default`). Claude 를 부르는 네 클래스(`PlannerAgent`, `ClaudePlaceExtractor`, `BookingReader`, `WebFactChecker`)에 각각 들어 있고, 원하지 않으면 `.addBeta(...)` 와 `.fallbacksDefault()` 두 줄을 빼면 됩니다. 그래도 거절되면 일정은 `REFUSED` 상태로 화면에 알리고, 후보 뽑기는 빈 목록을 돌려줍니다.
- 응답을 대화에 그대로 붙이고(생각 블록 보존), 요청 전체에 프롬프트 캐시를 켭니다.
- 호출마다 토큰과 비용을 `UsageTally` 로 모아 화면과 평가표에 보여 줍니다.

## 안전장치

- **SSRF 방어** (`UrlGuard`, `SafeFetcher`): http/https 와 80/443 포트만, 사용자 정보가 든 주소 거부, DNS 를 직접 풀어 사설·루프백·링크로컬·메타데이터(169.254.169.254)·CGNAT 주소 차단, 리다이렉트는 매번 다시 검사(최대 3번), 2MB·10초 제한.
- **프롬프트 주입 방어**: 남의 글은 `<source_content>` 안에 넣고 닫는 태그는 이스케이프. 추출 호출에는 도구를 주지 않아 글이 "어디로 보내라"고 해도 할 수 있는 일이 없음. 메모 칸도 `<user_note>` 로 감쌈. 평가용 예시에 주입 글이 들어 있음.
- **개인정보**: 캡처에서 이름·예약번호·결제정보는 읽는 필드 자체가 없고, 원본 이미지는 저장하지 않음.
- **유튜브 수집**: 검증한 영상 ID로 만든 youtube.com 주소만 yt-dlp에 전달. 셸 없이 프로세스를 실행하고, 전역 설정·플러그인·영상 다운로드를 끔. stdout/stderr 동시 소비, 크기·시간 제한, 전용 임시 자막 파일 정리.
- **검증은 코드가**: 휴무일, 영업시간, 이동시간, 겹침, 고른 장소 누락은 모두 결정적 규칙. 모델이 "괜찮다"고 해도 검증기를 통과해야 확정 가능.

## 검증 규칙 (ItineraryValidator)

오류: `CLOSED_DAY`, `OUTSIDE_OPENING_HOURS`, `OUTSIDE_DAY_WINDOW`(도착 90분 후부터, 출발 150분 전까지), `OVERLAP`, `NOT_ENOUGH_TRAVEL_TIME`, `NOT_ENOUGH_RETURN_TIME`(숙소 복귀 불가), `EMPTY_ITINERARY`, `STAY_MISMATCH`, `MISSING_SELECTED`, `DUPLICATE_PLACE`, `UNKNOWN_PLACE` 등
경고: `RAIN_OUTDOOR`, `NO_LUNCH`, `NO_DINNER`, `TOO_MANY_STOPS`, `FREE_DAY`

## 이동 시간 추정

직선거리 × 1.3(도로 우회). 도보 4.5km/h, 대중교통 22km/h + 대기 12분(기본요금 1,550원), 택시 25km/h + 5분(기본 4,800원). 실제 길찾기는 구간마다 카카오맵·구글맵 링크로 넘깁니다. 대략값이라는 점을 화면에도 적었습니다.

## 확인하지 못한 것

외부 연동 명세는 2026-12-14에 다시 확인했습니다([확인 자료](API_INTEGRATIONS.md)). 다음은 아직 실제 호출로 확인하지 못했습니다.
- Claude 실제 호출 (자격 증명 없음). SDK 타입은 컴파일로 확인했고, 키 없는 경로는 테스트로 확인했습니다.
- 한국관광공사 TourAPI 정상 응답(키 없음). 지역·키워드·상세 요청은 로컬 HTTP 서버로 검증했습니다.
- 웹 검색 팩트체크

Open-Meteo는 서울 3일 실제 응답과 오늘 포함 16일 범위를 확인했습니다. 유튜브 수집은 외부 사이트 상태에 따라
실패할 수 있어 제목·설명만 사용하는 경로와 붙여넣기 대체 경로를 유지합니다.

## 다른 선택지

일정 짜기는 Anthropic 이 루프와 실행 환경을 대신 운영하는 Managed Agents 로도 만들 수 있습니다. 여기서는 검증기를 도구 안에 두고 수정 횟수와 비용을 직접 재는 게 포트폴리오의 핵심이라 Messages API 로 루프를 직접 짰습니다.
