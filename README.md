# PlanPick 여행 일정

교통편과 숙소를 이미 예약한 여행자가 국내외 여행지에서 보낼 시간을 계획하는 앱입니다.
첫 화면의 **예시로 채우기**로 바로 체험할 수 있습니다. Java 21과 Spring Boot로 실행하며,
화면은 정적 HTML, CSS, JavaScript로 구성해 프런트엔드 빌드가 필요 없습니다.
서버에서 API 키와 yt-dlp를 관리하고 일정 생성과 확정 시 같은 규칙을 검사합니다.

1. **예약 정보**에서 국내 또는 해외 도시를 고르고, 여행지 현지 시각으로 도착·출발을 입력합니다. 당일 여행부터 7일까지 지원합니다.
   가는 편과 오는 편의 교통수단이 달라도 됩니다. 공항이나 역 이름은 선택 사항입니다.
   숙소 이름을 검색하거나 국내 주소 찾기, Google 지도, 지도 핀, 위도·경도를 사용합니다.
2. **장소 선택**에서 숙소 주변 명소, 이름 검색, 링크·본문, 직접 찍은 장소 중에서 고릅니다.
   링크를 한 줄에 하나씩 붙여넣고 **후보 가져오기**를 누르면 주소와 위치를 검색합니다. 카드에서 특징, 방문 팁과 원문을 확인하세요.
   해외 링크는 챕터에 붙은 Google 지도 핀과 원문 주소를 우선합니다. 일본의 영문 주소는 현지 주소와 함께 표시하고 블록까지만 확인한 위치에는 **확인 필요**가 붙습니다. [주소 출처와 범위](docs/API_INTEGRATIONS.md#해외-게시물의-위치와-출처)를 참고하세요.
   지점이 여러 곳이면 상호와 주소 단서가 가장 잘 맞는 곳을 먼저 선택하고 **확인 필요**를 표시합니다. 후보나 일정표에서 표시를 눌러 지점과 주소를 확인하고 **이 위치로 확인**을 누르세요. 주소를 못 찾았다면 **위치 지정**에서 재검색하거나 지도 핀을 찍습니다.
3. **자동 일정**에서는 꼭 갈 곳을 넣고 일정을 만듭니다. 자동 추천이 없는 도시에서는 한 곳 이상 담으세요.
   **직접 짜기**에서는 날짜를 고른 뒤 **N일차에 넣기**를 누릅니다. 방문 순서와 날짜, 체류 시간, 시작 시각을 조정합니다.
   지도 검색 결과를 누르면 선택한 날짜에 바로 들어갑니다. 지도에서 먼저 보고 싶으면 **지도·정보**를 누르세요.
   시작 시각을 비워 두면 이동 시간을 반영합니다. 선택하지 않은 장소는 자동으로 채우지 않습니다.
4. **여행 일정**에서 날짜별 숙소 왕복 동선을 확인합니다. **＋ 후보 넣기 · 순서 편집**으로 기존 일정도 직접 고칠 수 있습니다.
   **N일차 이미지 저장**으로 날짜별 일정과 지도를 내려받을 수 있습니다. 확정하면 요약표 PNG, 인쇄, CSV·마크다운 저장과 다음 장소 안내를 사용할 수 있습니다.

후보는 기본적으로 숙소에서 가까운 순입니다. **주소별 모아보기**는 가까운 지역부터, **동선 가까운 순**은 당일 숙소 왕복 경로에 한 곳을 끼워 넣을 때 늘어나는 최소 직선거리 순입니다. 순서를 바꾸려면 일정표의 화살표를 사용하세요.
**마지막 장소 가까운 순**은 다음 방문지를 선택할 때 쓸 수 있습니다. 위치를 찾지 못한 후보는 거리 정렬에서 맨 뒤로 갑니다.

> 기본 설정의 자동 추천은 서울·부산 예시를 사용합니다. 숙소 주변 명소와 지도 검색은 외부 데이터입니다.
> 이동 시간은 직선 거리 기반 추정치입니다. 역과 공항 이름은 일정표에 표시하며 실제 교통편 운행 정보와 공항 이동 경로는 조회하지 않습니다.
> 도착 후·출발 전 여유 시간은 분 단위로 항공 90·150, 기차 30·40, 버스 20·30, 선박 60·90, 자동차·기타 0·0입니다.
> 숙소는 한 곳이며 체크인 전과 체크아웃 후에 짐을 맡길 수 있다고 가정합니다. 체크인·아웃은 참고용입니다.
> 여행은 기본적으로 `data/trips/`에 여행마다 JSON 파일로 저장되어 서버를 다시 켜도 남습니다([여행 저장 위치](#여행-저장-위치)). 저장 폴더를 빈 값으로 지정해 파일 저장을 끈 경우에만 서버 메모리에만 있고, 이때는 재시작하면 사라집니다. 새 여행을 한 번만 만들기 위한 요청 표식은 메모리에만 두므로, 저장 응답이 오기 전에 서버가 재시작되면 이 표식은 남지 않습니다.

## 기능

| 기능 | 내용 | AI 사용 |
|---|---|---|
| SNS·유튜브 후보 뽑기 | 네이버 블로그, 인스타그램, 유튜브(제목·설명·제공되는 자막), 일반 웹 글에서 장소 이름, 추천/비추천, 근거 문장 추출. 여러 글에 나온 곳은 언급 횟수로 묶음 | 영상 챕터·장소 표기·주소와 내장 사전 매칭, 선택적으로 Claude 구조화 출력 |
| 후보 선택 | 영상 챕터별 자막과 본문에서 특징과 방문 팁 추출. 위치 자동 조회, 유형 필터, 주소·숙소·동선별 정렬 | |
| 직접 짜기 | 날짜별 초안, 순서 변경, 시작 시각과 체류 시간 조정, 겹침과 이동·복귀 시간 검사 | |
| 교통편·숙소 캡처 | 예약 종류를 지정해 캡처를 Claude로 보내고 추출한 시각·숙소를 확인 후 저장. 개인정보는 업로드 전에 가려 주세요 | Claude 이미지 이해 + 구조화 출력 |
| 일정 짜기 에이전트 | 장소 검색, 날씨 조회, 동선 최적화, 일정 제출 도구를 쓰는 에이전트 루프. 제출하면 검증기가 휴무일·영업시간·이동시간·겹침을 검사해 되돌려 주고 Claude 가 고침 | Claude 도구 사용 (키 없으면 규칙 엔진) |
| 이동 시나리오 | 균형 / 아껴서 / 빠르게 / 비 오는 날. 구간마다 도보·대중교통·택시 추정 시간, Google 지도 길찾기. 국내는 원화 추정 요금과 카카오맵 링크 추가 | |
| 팩트체크 | 일정 날짜의 정기 휴무, 비 예보와 실외 여부, 운영시간 정보, (선택) 웹 검색으로 폐업·이전 여부 | Claude 웹 검색 (선택, 기본 꺼짐) |
| 계획 확정 · 요약표 | 확정하면 N일차별 표(시간·장소·머무는 시간·다음 이동·확인할 점), PNG, 인쇄, CSV, 마크다운 | |
| 다음 장소 | 현재 시각·위치로 남은 일정을 다시 계산하고 "마감 전에 다 못 봐요" 같은 경고와 팁 | |
| 지도 | 국내는 카카오맵, 해외는 Google 지도. 지도 키가 없으면 Leaflet + OpenStreetMap 로드. 선택한 일차의 숙소와 방문 순서 표시. 지도가 없어도 동네·좌표 입력과 일정 생성 가능 | |

## 일정 이미지 저장

- **일정 확정 → 요약표·저장 → 요약표 이미지 저장**을 누르면 모든 날짜의 표를 PNG 한 장으로 받습니다. 주소, 현지 상호, 특징, 방문 팁은 저장본에서 펼쳐지고 화면에서 열거나 접어 둔 상태는 유지됩니다. 너무 길어 한 장에 담기 어려운 표는 날짜별 PNG를 ZIP으로 묶습니다.
- **일정과 지도 → 날짜 선택 → N일차 이미지 저장**은 확정 전에도 가능합니다. 지도에 숙소와 방문 순번이 모두 보이면 **화면 지도 포함 PNG**를 누르고 공유 창에서 현재 PlanPick 탭을 선택하세요. PC용 Chrome 또는 Edge에서 탭의 일부만 캡처할 수 있을 때 표시됩니다. [지도 포함 저장 안내](docs/MAPS.md#5-지도-포함-저장)를 참고하세요.
- **동선 약도 포함 PNG**와 **모든 날짜 약도 ZIP**은 공유 권한 없이 숙소와 방문지 좌표를 직선으로 연결합니다. ZIP에는 방문지가 없는 날도 포함해 하루 한 장씩 들어갑니다. 약도는 도로와 대중교통 경로를 표시하지 않습니다.
- 저장 파일은 브라우저에서 만듭니다. 숙소 이름과 방문 시간이 포함되므로 다른 사람에게 보낼 때 내용을 확인하세요.

## 실행

Java 21이 필요합니다. Windows PowerShell에서 다음과 같이 실행합니다.

```powershell
.\gradlew.bat bootRun
```

[로컬 앱](http://localhost:8080)을 엽니다. `JAVA_HOME`이 다른 JDK를 가리키면 현재 셸에서 JDK 21 경로로 바꾸세요.
빌드한 파일로 실행할 때는 `java -jar build/libs/planpick-0.4.1.jar --server.address=127.0.0.1`을 사용합니다.

유튜브 링크를 자동으로 읽으려면 서버에 [yt-dlp](https://github.com/yt-dlp/yt-dlp)를 설치하고 실행 파일을 PATH에 추가합니다.
Python을 사용하는 설치 예시는 `python -m pip install -U "yt-dlp[default]"`입니다.
YouTube 추출에는 Node.js 또는 Deno 같은 JavaScript 실행기도 준비하는 것을 권장합니다.
`yt-dlp --version`으로 설치를 확인할 수 있으며, YouTube Data API v3 키는 사용하지 않습니다.

기본 플래너와 공개 글의 상호·주소, 영상 챕터 추출은 Claude 키 없이 사용할 수 있습니다. Claude를 설정하면 예약 캡처 인식과
후보 추출이 활성화되고 일정 생성 방식에서도 선택할 수 있습니다. 외부 API 사용에 따라 요금이 발생할 수 있습니다.

### 여행 저장 위치

여행은 `data/trips/`에 여행마다 JSON 파일 하나로 저장되어 서버를 다시 켜도 남습니다. 덮어쓰기 전 이전 파일을 `backups/`에 여행당 5개까지 보관하며, 읽지 못한 파일은 지우지 않고 건너뜁니다.
다른 폴더를 쓰려면 `PLANPICK_DATA_DIR` 환경 변수나 `-Dplanpick.store.dir=경로`를 지정합니다. 빈 값을 주면 저장하지 않습니다.
이 앱은 한 사람이 자기 컴퓨터에서 쓰는 것을 전제로 하며 로그인과 접근 제어가 없습니다. 외부에 열 때는 `--server.address=127.0.0.1`로 묶거나 앞단에 인증을 두세요.

### 지도 연결과 환경 변수

[카카오·Google 지도 키 발급과 연결 방법](docs/MAPS.md)에 따라 [.env.example](.env.example)을 프로젝트 루트의 `.env`로 복사해 사용하세요. 네 키를 설정하고 서버를 다시 실행하면 숙소, 장소 검색, 주변 명소, 링크 후보 위치와 일정 지도에 적용됩니다. 도움말에서 키 설정 여부를 볼 수 있습니다.

| 변수 | 용도 |
|---|---|
| `ANTHROPIC_API_KEY` | Claude 캡처·장소 추출과 선택적 AI 일정 생성 |
| `TOUR_API_KEY` | 한국관광공사 TourAPI **Decoding** 키. 넣고 `PLACES_SOURCE=tourapi`로 두면 실제 관광 정보를 씀. 서버가 URL 인코딩을 한 번 수행 |
| `KAKAO_JS_KEY` | 카카오맵 Web SDK 브라우저 키 |
| `GOOGLE_MAPS_JS_KEY` | Google Maps JavaScript API 브라우저 키 |
| `GOOGLE_MAPS_SERVER_KEY` | 해외 장소·명소 검색과 주소 변환용 Places API (New), Geocoding API 서버 키. 별도의 구글 브라우저 키도 필요 |
| `KAKAO_REST_API_KEY` | 국내 상호·주소 좌표를 카카오 로컬에서 먼저 조회. 카카오 우편번호 검색창은 별도 키 없이 사용 |
| `PHOTON_BASE_URL` | 장소 검색 서버 주소. 기본값은 공개 데모 `https://photon.komoot.io`이며 배포 전 사용 규모에 맞는 서버를 준비 |
| `YT_DLP_PATH` | yt-dlp 실행 파일 경로. 기본값 `yt-dlp`. 공백이 있는 절대 경로도 가능 |
| `YT_DLP_TIMEOUT_SECONDS` | 유튜브 수집 제한 시간(기본 45초, 최대 120초) |
| `FACT_CHECK_WEB_SEARCH=true` | 맛집 폐업·이전 여부를 웹 검색으로 확인 (검색 요금 추가) |

유튜브에서는 영상·음성을 받지 않고 제목·설명과 한국어/영어 JSON3 자막만 읽습니다.
수동 자막과 자동 생성 자막을 지원하며 한국어를 우선합니다. 자막이 없으면 제목·설명만 사용하고,
도구 미설치·시간 초과·접근 제한 시에도 글이나 자막을 붙여넣어 진행할 수 있습니다.
서버 전역의 yt-dlp 설정과 플러그인은 사용하지 않습니다.

TourAPI 지역 검색은 법정동 시도 코드(`lDongRegnCd`: 서울 `11`, 부산 `26`)를 사용합니다.
키워드 검색에는 현행 명세에 없는 `contentTypeId`를 보내지 않고 응답 유형으로 필터링합니다.
필터링으로 부족한 결과는 최대 5페이지까지 조회합니다. 운영시간·쉬는 날은 유형별 `detailIntro2` 원문을 표시하며,
이 원문을 영업시간 규칙으로 자동 해석하지는 않습니다.

Open-Meteo 무료 엔드포인트는 비상업용이며 데이터 표시에는 출처와 CC BY 4.0 표시가 필요합니다.
상업 서비스는 고객용 엔드포인트와 API 키를 사용해야 합니다. 포트폴리오도 이용 목적에 따라
[약관](https://open-meteo.com/en/terms)의 상업·비상업 구분을 확인해야 합니다.
API 확인 자료와 유튜브 수집 제약은 [docs/API_INTEGRATIONS.md](docs/API_INTEGRATIONS.md)에 정리했습니다.

## 테스트와 평가

```bash
./gradlew test                                              # 외부 API 키와 yt-dlp 설치 없이 동작
./gradlew bootRun --args='--spring.profiles.active=eval'    # eval-results.md 생성
```

평가는 같은 시나리오 6개를 규칙 엔진과 Claude 에이전트에 돌려 검증 통과율, 첫 제출 통과, 수정 횟수, 도구 호출, 토큰, 비용을 표로 냅니다.
후보 뽑기는 예시 글 4개(프롬프트 주입 글 포함)로 찾은 것, 놓친 것, 나오면 안 되는 것을 봅니다.
[최근 평가](eval-results.md)에서 기본 플래너는 일정 시나리오 6개를 모두 통과했습니다.
사전 매칭은 부정적인 언급이나 방문하지 못한 곳도 후보로 찾습니다. 글을 읽고 꼭 갈 곳을 직접 선택하세요.
[검증 기록](docs/VERIFICATION.md)에 브라우저 흐름과 주의점을 정리했습니다.
링크 추출 정확도는 `./gradlew test` 실행 후 `build/reports/extraction-accuracy.md`에 기록됩니다(정답셋: `src/test/resources/accuracy/`).
이동 시간 계산과 길찾기 API 비용은 [이동 시간 비용 검토](docs/TRAVEL_TIME_COST.md)를 참고하세요.

## API

| 메서드 | 경로 | 설명 |
|---|---|---|
| GET | `/api/maps/config` | 브라우저 지도 키와 장소 검색 설정 여부. 서버 키는 제외 |
| GET | `/api/geo/search?q=&kind=&country=&lat=&lon=` | 도시(city), 주소(address), 장소(place) 검색. 국내 KR, 해외 WORLD 또는 국가 코드. 기준 좌표는 선택 사항 |
| GET | `/api/geo/nearby?lat=&lon=&country=` | 숙소 5km 안의 카카오·Google 명소, 검색할 수 없으면 위키백과 |
| GET | `/api/status` | Claude 설정 여부, 실제 장소 출처, 여행 파일 저장 여부(`saved`) |
| GET | `/api/trips` | 저장된 여행 목록(최근 수정순) |
| POST | `/api/trips/{id}/copy` | 여행 복사. 확정 상태와 여행 중 진행은 비우고 새 ID 발급 |
| GET | `/api/trips/{id}/backup.json` | 여행 백업 파일 내려받기 |
| POST | `/api/trips/import` | 백업 파일로 새 여행 만들기. 기존 여행은 바꾸지 않음 |
| POST | `/api/trips/booked` | 왕복 교통편 시각과 숙소를 한 번에 저장 |
| PUT | `/api/trips/{id}/reservations` | 같은 도시의 예약·여행 조건 교체. 선택 유지, 이전 일정 무효화 |
| POST | `/api/bookings/preview` | 예약 캡처에서 입력값 미리 읽기 |
| GET | `/api/trips/{id}/places?keyword=` | 도시 안의 장소 검색 |
| POST | `/api/trips/{id}/places/{placeId}` | 검색 결과에서 꼭 갈 곳 지정 |
| POST | `/api/trips/{id}/places` | 직접 지정한 장소와 체류 시간 추가. `candidateId`를 주면 링크 후보와 연결. `dayNo`로 날짜별 초안까지 함께 저장. `needsReview`로 확인 필요 표시, `alternatives`로 다른 지점 저장. `editLocation`으로 기존 핀 수정 |
| POST | `/api/trips` | 개별 예약 입력용 초안 생성. 일정 생성 전 왕복 교통편 시각과 숙소 위치 필수 |
| GET | `/api/trips/{id}` | 여행 전체 상태 |
| PUT | `/api/trips/{id}/scenario` | 이동 시나리오 바꾸기 |
| POST | `/api/trips/{id}/sources` | 링크나 글 넣기 `{url, pastedText}` |
| GET | `/api/trips/{id}/locations` | 후보별 검색 상태와 위치 제안. 링크 자동 검색 최대 3개, 직접 검색 대안 최대 10개 |
| PUT | `/api/trips/{id}/manual` | `{entries:[{placeId, dayNo, start, minutes}], apply}` 순서대로 배치. start는 HH:mm 또는 null. apply가 false면 초안, true면 일정에 적용 |
| PUT | `/api/trips/{id}/candidates/{cid}/selection` | 후보 고르기 `{selected}` |
| POST | `/api/trips/{id}/bookings/image` | 교통편·숙소 캡처 올리기 (multipart, 5MB) |
| POST / DELETE | `/api/trips/{id}/bookings` | 예약 직접 입력 / 지우기 |
| PUT | `/api/trips/{id}/lodging` | 숙소 위치 |
| POST | `/api/trips/{id}/plan?engine=auto\|claude\|baseline` | 일정 짜기 |
| POST | `/api/trips/{id}/fact-check` | 팩트체크 |
| POST / DELETE | `/api/trips/{id}/confirm` | 확정 / 확정 풀기 |
| GET | `/api/trips/{id}/summary` `.csv` `.md` | 요약표 |
| GET | `/api/trips/{id}/days/{n}/next?now&lat&lon` | 다음 장소 |
| POST | `/api/trips/{id}/days/{n}/stops/{placeId}/done` | 다녀온 곳 표시. 건너뛰기는 본문에 `{"skipped":true}` |

예약 정보 요청 예시

```json
{
  "destination": {"countryCode": "KR", "timezone": "Asia/Seoul", "lat": 37.5665, "lon": 126.978},
  "arrivalMode": "TRAIN", "arrivalStation": "서울역",
  "departureMode": "FLIGHT", "departureStation": "김포공항",
  "city": "서울", "arrival": "2027-01-04T13:00", "departure": "2027-01-06T19:30",
  "lodgingName": "명동 예시 호텔", "area": "명동", "lat": 37.561, "lon": 126.985,
  "dayStart": "09:30", "dayEnd": "21:00", "pace": "NORMAL", "scenario": "BALANCED"
}
```

도시 중심 좌표는 `destination`에, 숙소 좌표는 최상위 `lat`, `lon`에 넣습니다.
도시 중심과 숙소 또는 숙소와 직접 추가할 방문지가 100km 넘게 떨어진 경우 위치를 확인한 뒤 `confirmDistance: true`를 보냅니다.
여행지를 바꾸면 기존 여행에 장소가 섞이지 않도록 새로운 여행을 만듭니다.

## 기술

Java 21, Spring Boot 3.5, Anthropic Java SDK 3.21 (`claude-opus-5-5`), Jsoup, Leaflet. 설계와 AI 활용 방식은 [docs/DESIGN.md](docs/DESIGN.md) 에 있습니다.
