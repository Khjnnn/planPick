# PlanPick 독립 재검증 · 2026년 12월 15일

**출시 보류.** 제출한 회귀 시험은 다시 통과했다. 하지만 환경변수로만 오프라인을 켰을 때 Claude 요청이 발생했고, 자정을 넘긴 귀가 안내와 실제 지도에서 출발 위치를 정하는 과정에서 핵심 오류를 재현했다.

- [개발 제출본 435e741](https://github.com/Khjnnn/planPick/commit/435e74118144d9352e4498073daebd32ec55f6a1) · `codex/planpick-reliability`. 검증 시작 시 원격 HEAD를 별도 복제본에 고정했다.
- [이전 기준 0f242eb](https://github.com/Khjnnn/planPick/commit/0f242eb6fad81085ac2a6eaa10a2361fc2b7d418) · 인계본 55a08c0과 제품 소스가 같다. 이전 버전은 앞선 검증의 동일 소스 빌드와 고정 결과를 활용했다. 수정 후 빌드와 검증은 새로 실행했다.
- Windows · JDK 21 · Chrome 헤드리스. 실제 링크 및 지도 키를 사용한 로컬 서버와 키 없는 오프라인 서버를 분리했다. 시험한 여행은 모두 예시 데이터다. 사용자 여행과 제품 코드를 수정하지 않았다.
- 29개 항목 중 이번에 시험한 범위에서 **13개 통과, 16개 부분 실패**다. 같은 결함이 여러 기준에 걸칠 수 있다. 예컨대 A03은 전체 흐름 E04에도, E02는 설명 문서 E05에도 영향을 준다. 16개가 서로 다른 신규 버그라는 의미는 아니다. 기존 사례가 통과해도 새 입력에 명백한 반례가 있으면 부분 실패로 기록했다. 미확인 범위는 합격 근거에서 제외했다.

## 1. 출시 전 우선 조치

### 1순위 · E02 오프라인 표시 중에도 Claude 호출 발생

문서에서 권장한 두 방법을 같은 조건으로 비교했다. 가짜 Claude 키와 로컬 수신 대역을 사용해 붙여넣기 동작을 각각 두 차례 실행했다. 실제 Claude 서비스에 글을 보내거나 요금을 발생시킨 시험은 아니다.

| 실행 조건 | 지도 설정의 오프라인 표시 | Claude 활성 표시 | 로컬 대역의 요청 횟수 |
|---|---|---|---|
| JVM 속성 `-Dplanpick.offline=true` | true | false | 0/2 |
| 환경변수 `PLANPICK_OFFLINE=true`만 지정 | true | true | 2/2 |

로컬 대역에 도착한 요청 경로는 `/v1/messages`다. [공통 설정](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/config/Offline.java#L21-L24)은 환경변수와 JVM 속성을 모두 읽지만 [Claude 활성 조건](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/config/ClaudeGateway.java#L23-L31)은 JVM 속성만 검사한다. [추출기 선택](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/config/AppConfig.java#L86-L93)에서 이 차이가 실제 전송 시도로 이어진다. 기준 심각도 P3에서 P1로 상향했다.

**당장 오프라인으로 실행할 때는** 빌드한 검증 서버에 아래 JVM 속성을 사용한다. 필요하면 별도로 외부 네트워크도 차단한다.

```sh
java -Dplanpick.offline=true -jar build/libs/planpick-0.4.1.jar --server.address=127.0.0.1
```

개발 시 모든 Claude 경로에서 동일한 오프라인 판정을 사용하고, 키 유무·활성화 방법을 조합해 API 상태, 붙여넣기, 일정 생성, 예약 읽기, 팩트 확인까지 차단을 검증한다. 증거는 `storage/observe.py`, `storage/offline.log`, `storage/separate.log`에 있다.

### 2순위 · D02 이미 떠난 열차까지 1,383분 남았다고 안내

12월 17일 노포역 23:50 기차를 설정했다. 22:45에 마지막 장소를 완료하거나 건너뛰면 앱 추정 81분 뒤인 익일 00:06 도착으로 경고한다. 여기까지 정상이다. 그 후 브라우저 시계를 12월 18일 00:07로 바꾸고 노포역 모의 위치에서 ‘다음 장소’를 다시 조회했다.

- 실제 경과는 기차 출발 후 17분, 준비 마감 23:10 기준으로는 57분 지연이다.
- 앱은 준비 여유 40분을 두고도 **1,383분이 남았다**고 표시하며 `late=false`를 반환했다. 날짜를 12월 17일 00:07로 되돌려 계산했다.
- [브라우저 요청](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/resources/static/app.js#L850-L856)과 [서버의 날짜 결합](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/trip/TripService.java#L1183-L1195)을 함께 수정한다. 여행지의 현지 날짜와 시각을 한 쌍으로 전달하고 일정 날짜·예약 출발 일시와 비교한다. 다른 날짜 계획을 미리 보는 경우와 실제 여행 중인 경우를 구분한다.
- 증거는 `ui/return-done.png`, `ui/after-midnight.png`, `ui/rollover-ui.json`, `scripts/rollover-ui.cjs`다.

### 3순위 · A02·A03 핀, 이름, 주소가 서로 다른 상태로 저장됨

- **실제 카카오맵**에서 부산 당일치기 → 직접 고른 위치 → 지도 클릭으로 35.188108, 129.050297을 받았다. 처음 ‘부산 출발점’이라고 입력하자 위도·경도가 모두 비고 저장이 거절됐다. 390·1366px의 모의 지도와 위경도 개별 입력도 같았다. 통합 좌표 입력 후 적용만 통과했다. [이름 변경 처리](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/resources/static/locations.js#L381-L386)와 [지도 클릭 처리](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/resources/static/app.js#L869-L877)를 비교한다.
- **미확정 후보**에 ‘카페 파도정원 / 📍부산 수영구 광안해변로 219’를 붙이고 최초 핀만 중구 좌표 35.099,129.030으로 지정했다. 카드·재조회·확정 요약·PNG는 수영구 주소를 그대로 표시했다. 동일 좌표의 중구 가게까지 도보 0분이었다. [최초 핀 확정](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/resources/static/app.js#L661-L669)에서 원문과 선택 주소를 구분한다.
- **숙소**도 광안의 예시 검색 결과를 고르고 중구로 좌표를 바꿨을 때 주소는 이전 위치로 남았다. [숙소 좌표 변경](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/resources/static/locations.js#L340-L353)도 같은 기준으로 처리해야 한다. 이미 확정된 후보의 다른 지점 교체와 편집 중 새 후보 추가는 통과했다.
- 증거는 `live/realpin-before.png`, `live/realpin-after.png`, `ui/390-summary.png`, `ui/base.log`다.

## 2. 실제 링크와 지도

두 영상에서 한국어 자막, 두 게시물에서 공개 캡션을 읽었다. 실제 연동은 규칙 기반으로 실행했다. 아래는 후보에 대한 앱의 위치 검색 상태다.

| 게시물 | 후보 | FOUND | CHECK | NOT_FOUND |
|---|---:|---:|---:|---:|
| [부산 YouTube](https://youtu.be/sUTjcaiRtOA) | 15 | 0 | 13 | 2 |
| [김해 Instagram](https://www.instagram.com/reel/DegXGQjNdmh/) | 1 | 1 | 0 | 0 |
| [후쿠오카 YouTube](https://youtu.be/Q2VS5vryVp8) | 4 | 4 | 0 | 0 |
| [후쿠오카 Instagram](https://www.instagram.com/p/DgHLPyqE_nY/) | 5 | 4 | 1 | 0 |
| **합계** | **25** | **9** | **14** | **2** |

기준판 26개에서 허위 후보 ‘설명’이 사라졌다. 좌표를 받은 건수는 23개로 같다. 그중 하나는 블록 추정 좌표다. 좌표가 있다는 이유로 점포를 정확하게 찾았다고 볼 수 없다.

- **개선** — 김해식당이 자갈치역·아구 단서에 맞는 부산 중구 자갈치로 51-2를 첫 후보로 제시했다. 밀면식당에는 경주 구간 안내가 생겼고 김해 소재 쭈꾸미집에도 목적지 밖 표시가 있었다. 우나기노에이토 캐널시티는 Geolonia 블록 중심으로 확인 필요 상태였다.
- **C04 요약의 가게 혼동** — 가원김밥의 미역국 설명은 사라졌다. 대신 [08:58](https://youtu.be/sUTjcaiRtOA?t=538)에 동행이 빨간떡볶이로 이동했다고 잠깐 언급한 뒤 다시 대구탕집을 설명한 구간이 문제였다. [09:32의 대구 튀김](https://youtu.be/sUTjcaiRtOA?t=572)과 [10:16의 다대기 팁](https://youtu.be/sUTjcaiRtOA?t=616)이 빨간떡볶이에 들어갔다. [120초 구간 처리](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/sns/StructuredPlaces.java#L365-L400)는 다음 상호가 처음 나오면 이후 자막 전체를 이동시킨다. 뒤이어 현재 상호나 메뉴를 다시 언급하면 귀속을 되돌리거나 문장 단위로 나눠야 한다.
- **C05 지점 검색** — 기장국보미역국은 자동 미발견이지만 같은 이름의 직접 검색은 ‘국보미역 본점’ 부산 기장군 기장읍 공수1길 3을 반환했다. 원문과 동일 점포인지는 추가 확인이 필요하다. 부산 영상의 ‘원문 단서’에 ‘있었으면’, ‘생각하면’, ‘주문하면’ 등 조건 표현이 섞인다. [행정구역 표현식](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/sns/AreaNames.java#L107-L124)이 동사 어미 ‘면’까지 포함하고 [정렬 로직](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/geo/CandidateLocator.java#L69-L80)은 불일치 시 확인 필요로 바꾼다. FOUND가 이전보다 4개 감소했다. 감소 전체를 단일 원인으로 확정하지 않았다.
- **C03·C07 새 입력** — 기존 합성 캡션 10개는 기대 장소 수와 일치했다. 별도로 사전 작성한 새 글 12개 중 11개에서 기대 상호 목록과 일치했다. 기대한 13개 상호는 모두 나왔지만, 장소가 없는 영상 시간표에서 ‘오늘의 일정’, ‘1일차 이동’, ‘점심 먹기’, ‘지출 정리’를 관광지로 만들었다. 이 표본의 상호 정밀도는 13/17, 재현율은 13/13이다. ‘하루키친(春食堂)’의 주소·가격·팁은 분리했지만 관광지로 분류했다. 파크하얏트 부산은 후보 표시용 숙소 분기가 있으나 API 분류는 여전히 ATTRACTION이다.
- **지도와 이미지** — 실제 카카오와 Google 지도 SDK를 열고 각각 2곳을 직접 넣었다. 거대돼지국밥·가원김밥, 히노데 하카타점·타치노미 미노리의 선택 좌표와 일정 좌표가 0.00001도 이내로 일치했다. 각 도시의 출발점 포함 마커 3개와 경로, PNG 저장, 원래 지도 복귀와 화면 공유 종료를 확인했다. 등록된 로컬 도메인을 사용하기 위해 격리 브라우저에서 로컬 요청만 검증 서버로 전달했다. 실제 카카오·Google 서비스는 외부에 연결했고, 같은 시험 탭의 캡처를 자동 승인했다. Open-Meteo는 두 도시 모두 12월 19~22일 예보를 반환했다.

## 3. 저장과 일정에서 남은 경계 조건

| ID | 추가로 재현한 문제 | 수정 방향 |
|---|---|---|
| B01 | 쓰기 장애 시 503과 재시도는 해결됐다. 별도 시험에서 QA가 원본 파일을 옮긴 후 명시적 저장을 누르면 두 번 모두 SAVED지만 파일을 재생성하지 않았고 재시작 후 404였다. 앱이 먼저 파일을 지운 것은 아니다. | [내용 캐시 비교](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/trip/TripStore.java#L65) 전 저장 대상의 존재를 확인한다. 외부 변경과 충돌하면 복구 방법을 안내한다. |
| B03 | 기존 손상 파일 5종은 400이다. 정상 백업 뒤에 garbage, {, {}를 덧붙인 6건은 모두 200으로 등록했다. | [역직렬화](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/trip/TripStore.java#L121-L123)에서 뒤따르는 토큰까지 검사한다. |
| D01 | 20시~익일 02시 영업, 01시 주문 마감일 때 01:01~22시 일정은 당일 20시 재개장에 갈 수 있는데도 거절한다. | [심야 영업창 계산](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/agent/BaselinePlanner.java#L990-L1002)에서 전날 영업 종료와 당일 재개장을 별도로 본다. |
| D03 | 휴무일이 서로 다른 3일 여행 200건 중 시드 333109에서는 6곳 모두 가능했으나 5곳만 넣고 하루 추가를 권했다. | [날짜 비교](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/agent/BaselinePlanner.java#L470-L503)에서 후보별 휴무일을 포함한다. |
| D04 | 당일 12~16개는 기존·신규 각 50개 시드 모두 일치했다. 21·24개를 전부 넣은 일부 예에서 근사 탐색 안내가 없었다. | 결과 누락 여부와 별개로 최적화 범위를 표시한다. |
| D05 | 야경 장소가 17~22시에 쉬고 21시까지 복귀해야 하는데 저녁으로 바꾸라고 했다. | [대안 산출](https://github.com/Khjnnn/planPick/blob/435e74118144d9352e4498073daebd32ec55f6a1/src/main/java/dev/planpick/agent/ItineraryValidator.java#L297-L314)에도 실제 휴식시간과 복귀 조건을 적용한다. |

## 4. 재검증한 수치와 한계

- JUnit XML 290건 모두 통과. 실패·오류·건너뜀 0. 제출 브라우저·HTTP 15/15, 저장소 검사 10/10(이전 동일 검사 4/10)이었다. 헤더·본문·서버 저장 후 응답 유실을 실제 60초로 시험해 각각 60.4·60.5·60.2초 후 해제를 확인했다. 대기 후 입력 시각을 바꿔 재시도했을 때 기존 반영은 1건, 새 여행 선택은 총 2건이었다.
- A05 같은 모의 공급자 7회 호출에서 직접 검색 대기는 기존 순서 모드 5,756ms, 사용자 우선 모드 728ms였다. 공급자 간격 1초를 지켰다. 실제 카카오·Google 응답 시간 비교가 아니다.
- 당일 일반 관광지 1,300건, 1박 2일 일반 관광지 200건은 독립 계산 결과와 일치했다. 13개 기존 시드 50개에서 수량 부족 2건과 우선순위 열세 10건이 모두 해소됐다. 식사 선호가 있는 경우 이동 최단거리만으로 실패로 분류하지 않았다. 세부 비교는 `planner/results.md`를 참조한다.
- 고정 원문 필수 22/22, 세부 정보 48/48이다. 이 수치는 실제 링크에서 지점과 메뉴까지 모두 맞았다는 뜻이 아니다. 네 주소를 각각 한 번 등록했고 추가 지도 검색·SDK 요청이 있었다. 제공자별 실제 과금과 총 외부 요청 수는 계측하지 않았다.
- **확인 못 함** — 실제 Claude 모델·TourAPI 응답, 전 업체의 실제 영업과 정답 지점, 교통 실시간 경로와 환승, 실제 휴대폰, 브라우저 권한 창의 수동 승인, 완전한 외부 호출 수. 오프라인 시험에서 Chrome 자체의 백그라운드 시도는 앱 페이지 요청과 별도로 기록했다. Windows 환경에서 yt-dlp 실행 횟수를 모든 모드에서 독립적으로 계측하지 못했다.

**다음 승인 조건**은 환경변수 단독 사용 시에도 Claude 요청 0건, 자정 이후 경과 시간 정상 표시, 카카오맵 최초 핀과 이름의 유지, 미확정 후보·숙소 주소 일치, 서로 다른 가게의 메뉴와 팁 분리다. 각 문제의 실패 입력을 먼저 회귀 시험으로 고정하고 새로운 커밋에서 같은 조건을 재실행한다. 부록은 `matrix.csv`, `places.csv`, 실행 자료 ZIP이다. 제품 수정·커밋·푸시는 하지 않았다.
