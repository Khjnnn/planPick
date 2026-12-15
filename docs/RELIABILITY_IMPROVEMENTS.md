# PlanPick 신뢰성 개선 보고서 · 2026년 12월 15일

| 항목 | 값 |
|---|---|
| 저장소 | https://github.com/Khjnnn/planPick |
| 검증 기준(QA_BASE) | `0f242eb6fad81085ac2a6eaa10a2361fc2b7d418` |
| 작업 시작(START, 인계 브랜치 `codex/planpick-qa-handoff`) | `55a08c091a0c518a926e6042a72d624aeee4efd3` |
| 작업 브랜치 | `codex/planpick-reliability` |
| 작업 지시 | [qa/reliability/01-PlanPick-implementation.ko.md](../qa/reliability/01-PlanPick-implementation.ko.md) |
| 결과표 | [qa/reliability/results/matrix.csv](../qa/reliability/results/matrix.csv) |

최종 커밋 SHA는 이 문서에 적지 않는다(자기 SHA를 담을 수 없음). 원격 브랜치 끝의 SHA가 검증 대상이다.

## 1. 판정 요약

29개 ID 모두 코드 수정 또는 보호 시험을 넣었고, 로컬 판정 시험은 전부 통과했다.
다만 **실제 공개 링크·지도 API·Claude·실물 휴대폰 확인은 이 환경에서 하지 못했다**(아래 6절). 그래서 전체 판정은 **부분 완료**다.
실제 링크로만 확인할 수 있는 C03~C06의 부산·후쿠오카 원문 사례는 같은 구조를 가진 고정 원문(합성 입력)으로만 확인했다.

구분 표기

- **로컬 실제 서버**: 이 브랜치에서 빌드한 jar를 임시 저장 폴더·무작위 포트로 띄우고 HTTP·브라우저로 조작.
- **고정 원문**: 저장소에 넣은 합성 글·자막·캡션. 실제 게시물을 다시 읽지 않음.
- **모의 응답**: 지도 검색·위치 찾기·전송 계층을 시험 대역으로 바꿈.
- **코드 검토**: 실행 없이 코드로만 확인.
- **실제 연동**: 이번 작업에서는 0건(6절).

## 2. 최종 재실행 결과 (제품·시험 코드가 원격 끝과 같은 상태)

| 시험 | 명령 | 결과 |
|---|---|---|
| Gradle 단위·통합 | `./gradlew test bootJar --rerun-tasks` | XML 51개, **시험 290건, 실패 0, 오류 0, 건너뜀 0**(수정 전 39개 파일 239건) |
| 일정 탐색 독립 비교 | `./gradlew -I qa/reliability/planner/check.init.gradle runProbe runScaleCorrect` | 12~16곳 각 50건: 방문 수 부족 0, 우선순위 열세 0, 이동 증가 0, 불가 0. 가장 느린 경우 75ms. 14~24곳 강제 포함 전부 SUCCEEDED |
| 저장·재시작·백업 | `python3 -X utf8 qa/reliability/storage/check.py` | **10/10 PASS**(수정 전 6건 FAIL) |
| 오프라인 외부 시도 | `python3 -X utf8 qa/reliability/offline/check.py --jar build/libs/planpick-0.4.1.jar` | 오프라인: 서버 0건, 브라우저 0건, yt-dlp 0회 **PASS**. 대조 실행: 18건·2건·1회(관측 방법 유효) |
| 브라우저·HTTP 판정 | `python3 -X utf8 qa/reliability/run_local.py --all --jar build/libs/planpick-0.4.1.jar` | **15/15 통과** |
| 관찰 도구 | `run_local.py real-flow` | 정상 종료, 관찰값 기록(판정 대상 아님) |
| 이미지 파일 | `SAVE_DIR=… image-export.cjs` | 일차 PNG 2080×3356, ZIP 안 PNG 3장(2080×3356·2724·1980), 요약표 PNG 2080×3352를 직접 열어 확인 |

브라우저 시험 환경: Chrome headless shell, Playwright, Node 22. 화면 폭 360·390·768·1366·1920(실물 기기 아님).
위 Gradle 실행 중 오프라인 스위치를 켜지 않는 일부 기존 단위 시험이 photon·Hugging Face 접속을 시도했고 이 환경 프록시가 403으로 막았다. 응답은 받지 않았다.

## 3. ID별 전후 결과

수정 전 관찰은 [qa/reliability/baseline.md](../qa/reliability/baseline.md)와 START 커밋 jar로 다시 재현한 결과다.

### A. 위치·주소·출발점

| ID | 수정 전 | 수정 후 | 판정·구분 | 커밋·시험 |
|---|---|---|---|---|
| A01 | 카페 위치 수정 중 위쪽 검색의 ‘＋ 1일차에 넣기’가 같은 후보 ID를 바꿔 카페 좌표를 덮고 카페 분류가 남음 | 위쪽 카탈로그·지도 검색은 항상 새 장소로 추가. 교체는 따로 있는 ‘위치를 여기로 바꾸기’와 확인을 거쳐야 함 | 통과 · 로컬 실제 서버 + 모의 지도 | 0404a14 · `ui/a01.cjs`(직접 입력·카탈로그·지도·위치 없는 링크 후보·명시적 교체), `LocationEditFlowTest.addingAnotherPlaceKeepsEarlierPlaceAndGivesNewId`. 수정 전 프런트로 빌드하면 a01이 ‘카페 좌표 유지’에서 실패 |
| A02 | 핀은 해운대, 주소는 남포. 더 짧은 새 주소를 골라도 예전 주소가 남음 | 60m 넘게 옮긴 핀은 예전 주소를 버리고 ‘위치 확인 필요’. 같은 건물 미세 조정은 층·호 주소 유지. 새로 고른 주소는 짧아도 사용 | 통과 · 로컬 실제 서버 | f963083 · `LocationEditFlowTest.farPinMoveDropsOldAddressButNearbyNudgeKeepsFloor`, `ui/a02.cjs`(후보·초안·일정·요약 JSON·Markdown·새로고침) |
| A03 | 이름 없는 출발점에 좌표를 넣은 뒤 처음 이름을 입력하면 좌표가 지워짐 | 첫 이름 입력에서는 좌표 유지. 이름을 확정한 뒤 다른 곳으로 바꾸면 좌표를 지움 | 통과 · 로컬 실제 서버 | 4b6342b · `ui/a03.cjs` |
| A04 | 방문지가 없는 날 ‘동선 가까운 순’이 귀가점을 빼고 정렬 | 방문지 없이도 출발점과 귀가점 사이 우회거리로 정렬하고 안내 문구에 표시 | 통과 · 로컬 실제 서버 | 4b6342b · `ui/a04.cjs`(분류 필터·지역 묶음·기존 방문지 포함) |
| A05 | 자동 위치 찾기 6건 뒤에 사용자의 지도 검색이 5,781ms 대기 | 사용자 검색이 대기열 앞으로. 진행 중 호출은 끝까지, 1초 간격 유지, 같은 주소는 캐시 재사용 | 통과 · 모의 응답(같은 지연·순서) | 937818c · `GeoPriorityTest`: 5,781ms → 777ms, 호출 7건, 최소 간격 1,000ms 동일 |

### B. 저장·재시작·백업·응답 지연

| ID | 수정 전 | 수정 후 | 판정·구분 | 커밋·시험 |
|---|---|---|---|---|
| B01 | 쓰기 실패 유도 후 09:00→10:15 변경이 HTTP 200, 재시작하면 09:00 | 변경 요청은 503과 한국어 안내, 응답 본문에 메모리의 여행 포함. 화면은 ‘저장 안 됨’과 다시 저장·백업 버튼. 마지막 정상 파일 보존, 장애 해소 뒤 다시 저장하면 10:15 기록. 저장 상태 SAVED·MEMORY·FAILED 구분 | 통과 · 로컬 실제 서버 | 0130f1a · `StorageReliabilityTest.failedWriteIsReported…`, `memoryModeSaysTheTripIsNotKept`, storage/check.py |
| B02 | 조회에서 FOUND가 됐어도 추가 저장 없이 재시작하면 SEARCHING | 검색 결과가 바뀔 때 저장. 재시작 시 멈춘 SEARCHING은 재시도 상태로 바꾸고 여행을 다시 열 때 한 번 이어서 검색. 복사·가져오기 뒤에도 고착 없음. 사용자가 먼저 위치를 고르면 뒤늦은 검색 결과는 버림 | 통과 · 로컬 실제 서버 + 모의 응답 | 0130f1a · `StorageReliabilityTest.searchingLookupsDoNotStayStuck…`, storage/check.py ‘completed location survives restart’. 8288c7d · `LookupRaceTest`(검색을 멈춘 채 직접 선택 → 결과 덮어쓰기 없음. 대기 표식 확인을 빼면 실패함을 확인) |
| B03 | 확정본 누락 백업과 버전 928을 받아들임. 전자는 요약에서 500 | 빈 본문, JSON null, 손상, 지원 안 하는 버전, CONFIRMED인데 확정본 없음 모두 한국어 400, 등록 수 불변. 등록 전에 화면·요약을 미리 만들어 봄. 버전 0~1 허용, 가져오기는 항상 새 여행 | 통과 · 로컬 실제 서버 | 0130f1a · `StorageReliabilityTest.brokenBackupsAreRejected…`, `LegacyTripFileTest`, storage/check.py 두 사례 |
| B04 | 재시작 후 같은 요청 ID 조회 404, 재전송하면 여행 새로 생성 | 요청 ID를 여행 파일에 남겨 재시작 뒤에도 7일·1,000건 기억. 같은 내용 재전송은 기존 여행 반환, 내용이 바뀌면 기존 수정과 새 여행 중 선택(409) | 통과 · 로컬 실제 서버 | 0130f1a · `StorageReliabilityTest.oneCreateRequestMakesOneTrip…`, storage/check.py ‘request lookup after restart’, ‘no duplicate after restart’ |
| B05 | 60초 제한 뒤 잠금은 풀지만 입력이 남아 있는데도 새로고침을 권함 | 헤더 전 정지·본문 중단·응답 유실 모두 같은 버튼으로 다시 시도하라는 안내, 잠금 해제, 입력(09:40) 유지, 다시 저장 시 여행 1건. 400은 서버 문구 그대로 | 통과 · 로컬 실제 서버(실제 60초 포함) | 99aac61 · `api-stall.cjs`. 빠른 모드 3.4초, `REAL=1` 60.4~60.5초 통과, 수정 전 app.js는 3갈래 실패([results/B05.md](../qa/reliability/results/B05.md)) |

### C. 링크·글에서 후보 뽑기

| ID | 수정 전 | 수정 후 | 판정·구분 | 커밋·시험 |
|---|---|---|---|---|
| C01 | 번호 목록·대시 설명·주소 앞 이름 형식 캡션에서 각 0건. 0건일 때 다음 방법 안내 없음 | 번호 이름, 대시 설명, 주소 앞 줄, 파이프 구분, 구획 표시, 산문 언급을 읽고 근거가 약하면 ‘확인 필요’. 0건이면 붙여넣은 글 유지, 형식 예시, 줄별 후보 버튼, 직접 검색 바로가기 | 통과 · 고정 원문 + 로컬 실제 서버 | 00ed9e0 · `CaptionFormatsTest`(9), `http/caption-check.cjs`(기대 후보 10건 일치), `ui/zero.cjs`(1366·390) |
| C02 | 번지 없는 도로명과 음식명을 장소로 인식, 다국어 상호와 가격이 섞임 | 번지 없는 도로명은 주소 단서로만, 파이프 줄을 이름·현지 이름·주소·가격·팁으로 분리 | 통과 · 고정 원문 | 00ed9e0 · `CaptionFormatsTest.roadWithoutBuildingNumber…`, `pipeSeparatedLine…` |
| C03 | 메뉴 챕터(양념갈비·아인슈페너)와 [설명]·광고·댓글이 장소가 됨, 지도 링크가 이웃 가게로 넘어감 | 챕터 메뉴는 앞 가게의 메뉴로, 광고·댓글·가격·URL·구획 표시는 후보 제외, 각 가게는 자기 지도 링크 유지. 상호가 음식명인 대조군은 유지 | 통과 · 고정 원문 | 83fa80d · `ChapterEvidenceTest.adsCommentsPrices…`, `eachStoreKeepsItsOwnMapLink`, `CaptionFormatsTest.chapterMenusStayWithTheirStore` |
| C04 | 다음 가게로 넘어가는 자막 문장이 앞 가게 설명에 섞임 | 다음 가게 이름이 나오는 전환 자막은 다음 가게에 붙임 | 통과 · 고정 원문 | 83fa80d · `ChapterEvidenceTest.transitionToTheNextStore…`. 실제 부산 영상(가원김밥 13:34)은 **확인 못 함**(6절) |
| C05 | 원문의 역·동네 단서와 무관한 같은 이름 지점을 추천 | 원문 단서(역·동네)로 같은 이름 지점을 정렬하고, 단서와 어긋나면 ‘확인 필요’. 단서는 외부 검색어에 넣지 않음 | 통과 · 고정 원문 + 모의 응답 | ed665bf · `CandidateLocatorTest.sourceClueLikeAStation…`, `ChapterEvidenceTest.stationAndAreaClues…`. 실제 김해식당 검색은 **확인 못 함** |
| C06 | 다른 지역 구간의 가게를 여행지 안 같은 이름 가게로 확정 | 다른 지역 챕터 뒤의 가게는 그 구간으로 표시하고, 여행지 안 동명 가게로 확정하지 않고 근사 위치로 둠 | 통과 · 고정 원문 + 모의 응답 | 4b3589d · `ChapterEvidenceTest.storesAfterAnotherRegionChapter…`, `WorldTripTest.sameNameStoreInsideTheDestinationIsNotConfirmed…`. 후쿠오카 Geolonia 블록 좌표 실제 사례는 **확인 못 함** |
| C07 | 지점명이 붙은 식당이 관광지로 분류 | 지점 접미사가 있어도 업종 분류 유지. 숙박 언급은 예약 숙소를 바꾸지 않음 | 통과 · 고정 원문 | 4977eea · `CaptionFormatsTest.branchSuffixDoesNotHideTheKindOfStore`, 기존 숙소 시험 |
| C08 | yt-dlp 오류 원문을 그대로 보여 주거나 원인 구분 없음 | 로봇 확인, 요청 과다, 로그인 필요, 연결 차단, 삭제·지역 제한, 도구 없음, 원인 미상으로 나누고 모두 붙여넣기 대안과 재시도 안내. 원문 오류는 숨김 | 통과 · 모의 응답(가짜 stderr) | 0a78227 · `YtDlpYoutubeReaderTest.failuresAreExplainedByCause…`. 실제 차단 화면별 문구는 **확인 못 함** |

### D. 일정 계산

| ID | 수정 전 | 수정 후 | 판정·구분 | 커밋·시험 |
|---|---|---|---|---|
| D01 | 15:30 브레이크 중, 19:20 주문 마감 뒤에도 ‘OK’. ‘BT15:00-16:30’ 미인식 | 계획·직접 편집·여행 중 안내가 같은 방문 규칙(휴무·개점·브레이크 경계·라스트오더·마감·자정 넘김) 사용. BT 표기 인식 | 통과 · 로컬 실제 서버 + 단위 | 9bf3e2f · `OpeningHoursTest`(6), `OpeningRulesFlowTest.breakAndLastOrder…`, `btShorthand…` |
| D02 | 마지막 장소 완료·건너뛰기 뒤 귀가 지연 안내 없음 | 귀가 구간, 도착 날짜·시각, 출발 여유, 지연 경고를 응답에 포함. 숙박일은 교통편 마감 없이 숙소 복귀 | 통과 · 로컬 실제 서버 | 9bf3e2f · `OpeningRulesFlowTest.lastVisitDoneOrSkipped…`, `lodgingNightReturns…` |
| D03 | 1박 2일 같은 조건에서 자동 4곳, 직접 5곳 확정 가능 | 여러 날 장소 배분을 모두 비교하고 날마다 정확 탐색 → 자동 5곳 | 통과 · 단위(지시서 좌표·시각) | 7376906 · `SelectionOracleTest.twoDayTripSplitsPlacesSoAllFiveFit`, real-flow 관찰 auto 5곳 |
| D04 | 13곳 50건 중 방문 수 부족 2건, 우선순위 열세 10건 | 하루 상한을 12곳에서 상태 수 예산(최대 20곳, 40만 상태)으로. 예산을 넘겨 빠진 곳이 있으면 ‘빠른 계산 결과’ 안내 | 통과 · 단위 + 독립 계산기 | 7376906 · `SelectionOracleTest.thirteenPlacesStillGetTheBestCount`, `searchLimitIsToldOnly…`, ScaleCorrect n=12~16 모두 0건 |
| D05 | 후쿠오카타워 야경을 14:35 낮에 넣고 경고 없음 | 17:30 전에 잡히면 다른 날 저녁을 먼저 찾고, 없으면 낮 방문·선택 해제·귀가 늦추기를 안내. 여러 날 나눔에서 식당·야경 시간대를 이동 시간보다 우선 | 통과 · 단위 + 로컬 실제 서버 관찰 | 1f18975 · `PlanTimingTest.nightView…`(2). real-flow night 경고 문구 확인 |
| D06 | 플래너 저녁 18:00·안내 17:30 불일치, 개점 대기를 식사 탓으로만 설명, 이동 시간을 대기에 포함해 출발 시각과 모순 | 식사는 선호(11:30·18:00) 먼저, 안 되면 허용 범위의 이른 시각(11:00·17:30). 첫 장소 앞 공백은 출발 전 여유로 화면 출발 시각과 일치. 개점과 식사 시간 두 원인을 함께 씀 | 통과 · 단위 | 1f18975 · `PlanTimingTest.waitBeforeLeaving…`, `dinnerPrefersSix…`, Probe D06 출력 |

### E. 이미지·오프라인·시험 도구·화면·문서

| ID | 수정 전 | 수정 후 | 판정·구분 | 커밋·시험 |
|---|---|---|---|---|
| E01 | 이미지에 ‘아래 후보를 직접 넣으세요’ 같은 화면 조작 안내가 남음 | 이미지에는 사실 문장만, 약도 설명·긴 주소·빈 날 처리. 일차 PNG, ZIP 3장, 요약표 PNG | 통과 · 로컬 실제 서버 + 파일 열람 | 030f6ef · `image-export.cjs`. 2절 이미지 3종 직접 확인. 실지도(카카오) 캡처는 취소 경로만 시험 |
| E02 | `planpick.offline=true`인데 서버 15건·브라우저 2건 외부 시도, yt-dlp 1회 | 0건·0건·0회. 지도 SDK·주소 검색도 부르지 않고 오프라인 안내와 붙여넣기·좌표 입력 길 표시 | 통과 · 로컬 실제 서버 + 집계 프록시 | 0a2db16 · offline/check.py, `OfflineGuardTest`(4), `OfflineReadTest`(2), [results/E02.md](../qa/reliability/results/E02.md) |
| E03 | 출력만 하고 판정하지 않는 브라우저 스크립트 다수 | 판정형으로 정리: 저장·추출 5연타 각 1건, 연결 끊김 뒤 오류·잠금 해제·입력 유지·재시도, 새로고침 복원, 잘못된 우선순위·직접 일정 400, 확정 뒤 변경 409. 출력용은 `ui/repro/`로 이동 | 통과 · 로컬 실제 서버 | 81821bc · `qa-clicks.cjs`, `ui/guards.cjs`, `caption-check.cjs`, `ui/priority.cjs`, `reservation-edit.cjs` |
| E04 | 전체 흐름·야간 교통편·동시 요청 회귀 시험 없음 | 390·1366 전체 흐름(예약→위치→후보→수동·자동 일정→PNG→확정→다음 장소→백업→복원), 5개 폭 화면 점검, 야간 항공·기차, 같은 링크 재등록, 예약 저장·일정 생성 경쟁 | 통과 · 로컬 실제 서버 | 31356c2, 9727908 · `ui/flow.cjs`, `viewports.cjs`, `E04RegressionTest`(4), `E04StalePlanTest`(결정적, checkRevision을 빼면 실패), [results/E04.md](../qa/reliability/results/E04.md) |
| E05 | README가 요청 표식을 ‘메모리에만’이라고 설명, 백업·오프라인·비용·한계 설명 부족 | README에 백업 규칙, 오프라인 실행, 외부 호출과 비용표, 추정과 한계, 신뢰성 시험 명령. QA README와 run_local `--all` | 통과 · 코드 검토 + 실행 | 09fa266 |

## 4. 작업 중 새로 찾아 고친 문제

- 웹 시험이 JVM 전역 `planpick.offline` 값을 남겨, 뒤에 도는 OpenMeteo 단위 시험 3건이 빈 결과로 실패했다. 오프라인을 켜는 시험 클래스마다 `@AfterAll`로 지운다(9727908).
- 반복 동시 시험이 ‘생성이 먼저 끝나 저장이 정당하게 409’인 경우를 실패로 봤다. 고친 뒤 확인해 보니 이 반복 시험은 `checkRevision` 제거를 두 번 다 잡지 못했다. 그래서 계산 중간에 멈추는 결정적 시험을 추가했고, 이 시험은 제거를 매번 잡는다.
- offline/check.py가 Playwright·Chrome이 없을 때도 제품 실패처럼 보고했다. 환경 오류(종료 코드 2)로 구분한다(8288c7d).

## 5. 외부 호출

| 구분 | 횟수 |
|---|---|
| 실제 외부 API 성공 응답(YouTube·Instagram·카카오·Google·TourAPI·Open-Meteo·Claude·유료 길찾기) | **0건** |
| yt-dlp 실제 다운로드 | 0회(대조 실행의 yt-dlp는 실행 기록만 남기는 대역) |
| 대조 실행의 시도 | 서버 18건·브라우저 2건. 모두 스크립트 안의 집계 프록시가 받아 403으로 끊음. 가짜 키만 사용 |
| Gradle 중 기존 단위 시험의 시도 | photon·Hugging Face. 이 환경 프록시가 403으로 차단 |

유료 API 호출, 결제 설정 변경, 실제 키 사용은 없었다. `.env`는 읽지도 커밋하지도 않았다.

## 6. 확인 못 한 항목과 이유

- **실제 공개 링크**(부산·김해·후쿠오카 YouTube·Instagram): 이 환경의 네트워크가 youtube.com·instagram.com을 막는다. C03~C06의 실제 사례(가원김밥 자막 섞임, 김해식당 자갈치 단서, 후쿠오카 블록 좌표)는 같은 구조의 고정 원문으로만 확인했다.
- **카카오·Google·TourAPI·Open-Meteo·photon 실응답**: 키가 없고 호스트가 막혀 있다. 위치 정렬·근사 판정은 모의 응답으로만 확인했다.
- **Claude 에이전트 일정**: 자격 증명이 없어 기본 플래너만 시험했다.
- **실제 길찾기 소요 시간**: 앱은 직선 1.3배 추정만 쓴다(README 추정과 한계).
- **실물 휴대폰**: headless Chrome의 화면 폭 에뮬레이션만 했다. 터치·키보드·OS 공유창은 확인 못 함.
- **실지도 화면 캡처 PNG**: 카카오 SDK를 불러올 수 없어 캡처 취소 경로만 시험했다. 동선 약도 PNG는 확인했다.
- **C08 실제 차단 화면**: 가짜 stderr로 원인 분류만 확인했다.

## 7. 남은 문제

- 자동 일정의 하루 정확 탐색은 20곳·상태 40만 개까지다. 넘으면 빠른 방법을 쓰고 화면에 알린다(D04).
- 이동 시간은 추정이다. 산·강·다리·환승 구간은 짧게 나올 수 있다.
- 요청 표식은 7일·1,000건만 기억한다. 그보다 오래된 요청을 다시 보내면 새 여행이 생긴다(B04, README에 명시).

## 8. 재현 방법

```sh
git clone -b codex/planpick-reliability https://github.com/Khjnnn/planPick.git
cd planPick
./gradlew test bootJar --rerun-tasks
./gradlew -I qa/reliability/planner/check.init.gradle runProbe runScaleCorrect
python3 -X utf8 qa/reliability/storage/check.py
# 브라우저 시험: Node 20+, Playwright(NODE_PATH), Chrome(CHROME_PATH)
python3 -X utf8 qa/reliability/offline/check.py --jar build/libs/planpick-0.4.1.jar
python3 -X utf8 qa/reliability/run_local.py --all --jar build/libs/planpick-0.4.1.jar
python3 -X utf8 qa/reliability/run_local.py real-flow --jar build/libs/planpick-0.4.1.jar
SAVE_DIR=/tmp/img node src/test/browser/image-export.cjs   # 서버 PORT 지정 필요, 결과 PNG·ZIP 저장
```

수정 전 비교: START 커밋을 따로 받아 `./gradlew bootJar` 한 뒤 같은 스크립트에 `--jar`로 그 jar를 준다. B05는 `OLD_APP=1`, E02는 수정 전 jar로 비교했다.
