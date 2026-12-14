# PlanPick: SNS 맛집 후보에서 확정 일정까지, 여행 일정 에이전트

블로그·인스타·유튜브 브이로그 링크를 넣으면 거기 나온 식당과 장소를 **후보 목록**으로 뽑아 주고,
내가 고른 후보와 항공·호텔 캡처를 반영해 **N일 일정**을 짜는 Spring Boot 앱입니다.
일정은 지도에 그려지고, 이동 방법을 추천하고, 확정하면 날짜별 **요약표**가 생깁니다.
여행 중에는 "다음에 어디 가지?"를 누르면 지금 시각과 위치로 남은 일정을 다시 계산합니다. 계획은 계획일 뿐이니까요.

> 포트폴리오용 데모입니다. 장소 데이터는 지어낸 예시(좌표는 대략값)이고, 회사 코드나 내부 데이터는 쓰지 않았습니다.

## 기능

| 기능 | 내용 | AI 사용 |
|---|---|---|
| SNS·유튜브 후보 뽑기 | 네이버 블로그, 인스타그램, 유튜브(제목·설명·붙여넣은 자막), 일반 웹 글에서 장소 이름, 추천/비추천, 근거 문장 추출. 여러 글에 나온 곳은 언급 횟수로 묶음 | Claude 구조화 출력 (키 없으면 사전 매칭) |
| 후보 선택 | 체크한 후보만 "반드시 포함"으로 일정에 들어감. 안 고른 후보는 가까운 날짜를 추천 | |
| 항공·호텔 캡처 | 예매 화면 캡처를 올리면 편명·시간·호텔·체크인을 읽어 첫날 시작, 마지막 날 끝 시간을 조정. 이름·예약번호는 읽지 않음 | Claude 이미지 이해 + 구조화 출력 |
| 일정 짜기 에이전트 | 장소 검색, 날씨 조회, 동선 최적화, 일정 제출 도구를 쓰는 에이전트 루프. 제출하면 검증기가 휴무일·영업시간·이동시간·겹침을 검사해 되돌려 주고 Claude 가 고침 | Claude 도구 사용 (키 없으면 규칙 엔진) |
| 이동 시나리오 | 균형 / 아껴서 / 빠르게 / 비 오는 날. 구간마다 도보·대중교통·택시 시간과 요금, 카카오맵·구글맵 길찾기 링크 | |
| 팩트체크 | 일정 날짜의 정기 휴무, 비 예보와 실외 여부, 운영시간 정보, (선택) 웹 검색으로 폐업·이전 여부 | Claude 웹 검색 (선택, 기본 꺼짐) |
| 계획 확정 · 요약표 | 확정하면 N일차별 표(시간·장소·머무는 시간·다음 이동·확인할 점), 인쇄, CSV, 마크다운 | |
| 다음 장소 | 현재 시각·위치로 남은 일정을 다시 계산하고 "마감 전에 다 못 봐요" 같은 경고와 팁 | |
| 지도 | Leaflet + OpenStreetMap. 날짜별 색 번호 마커, 동선 선, 후보 원 | |

## 실행

Java 21 이 필요합니다.

```bash
ant auth login   # or set ANTHROPIC_API_KEY
./gradlew bootRun
# http://localhost:8080
```

자격 증명이 없어도 실행됩니다. 그때는 규칙 엔진(일정)과 사전 매칭(후보 뽑기)으로 돌고, 캡처 읽기와 웹 팩트체크는 꺼집니다.
화면 위쪽에 지금 어느 엔진으로 도는지 표시됩니다.

선택 환경 변수

| 변수 | 용도 |
|---|---|
| `TOUR_API_KEY` | 한국관광공사 TourAPI 키. 넣고 `PLACES_SOURCE=tourapi` 로 두면 예시 데이터 대신 실제 관광 정보를 씀 |
| `YOUTUBE_API_KEY` | YouTube Data API 키. 영상 제목·설명을 정확히 읽음 (다른 사람 영상 자막은 공식 API 로 못 받아서 붙여넣기 칸 제공) |
| `FACT_CHECK_WEB_SEARCH=true` | 맛집 폐업·이전 여부를 웹 검색으로 확인 (검색 요금 추가) |

## 테스트와 평가

```bash
./gradlew test                                              # 27개, 키 없이 동작
./gradlew bootRun --args='--spring.profiles.active=eval'    # eval-results.md 생성
```

평가는 같은 시나리오 6개를 규칙 엔진과 Claude 에이전트에 돌려 검증 통과율, 첫 제출 통과, 수정 횟수, 도구 호출, 토큰, 비용을 표로 냅니다.
후보 뽑기는 예시 글 4개(프롬프트 주입 글 포함)로 찾은 것, 놓친 것, 나오면 안 되는 것을 봅니다.
키 없이 돌린 결과는 `eval-results.md` 에 있습니다. 규칙 엔진은 3일 빡빡한 일정에서 고른 장소를 다 못 넣고(5/6),
사전 매칭은 "비추"라고 쓴 곳과 "못 갔다"고 쓴 곳까지 후보로 올립니다. 이 두 군데가 Claude 를 쓰는 이유입니다.

## API

| 메서드 | 경로 | 설명 |
|---|---|---|
| GET | `/api/status` | Claude 사용 가능 여부 |
| POST | `/api/trips` | 여행 만들기 `{trip:{city,startDate,days,pace}, scenario}` |
| GET | `/api/trips/{id}` | 여행 전체 상태 |
| PUT | `/api/trips/{id}/scenario` | 이동 시나리오 바꾸기 |
| POST | `/api/trips/{id}/sources` | 링크나 글 넣기 `{url, pastedText}` |
| PUT | `/api/trips/{id}/candidates/{cid}/selection` | 후보 고르기 `{selected}` |
| POST | `/api/trips/{id}/bookings/image` | 항공·호텔 캡처 올리기 (multipart, 5MB) |
| POST / DELETE | `/api/trips/{id}/bookings` | 예약 직접 입력 / 지우기 |
| PUT | `/api/trips/{id}/lodging` | 숙소 위치 |
| POST | `/api/trips/{id}/plan?engine=auto\|claude\|baseline` | 일정 짜기 |
| POST | `/api/trips/{id}/fact-check` | 팩트체크 |
| POST / DELETE | `/api/trips/{id}/confirm` | 확정 / 확정 풀기 |
| GET | `/api/trips/{id}/summary` `.csv` `.md` | 요약표 |
| GET | `/api/trips/{id}/days/{n}/next?now&lat&lon` | 다음 장소 |
| POST | `/api/trips/{id}/days/{n}/stops/{placeId}/done` | 다녀온 곳 표시 |

## 기술

Java 21, Spring Boot 3.5, Anthropic Java SDK 3.21 (`claude-opus-5-5`), Jsoup, Leaflet. 설계와 AI 활용 방식은 [docs/DESIGN.md](docs/DESIGN.md) 에 있습니다.
