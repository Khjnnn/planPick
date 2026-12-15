# 수정 전 관찰 기록 · 2026년 12월 15일

검증 기준은 [0f242eb](https://github.com/Khjnnn/planPick/commit/0f242eb6fad81085ac2a6eaa10a2361fc2b7d418)이다. 이 문서는 재현을 위한 과거 기록이다. 새 검증에서는 각 결과를 직접 확인한다. 공개 저장소에는 합성 입력과 재현 도구를 포함했다. 키, 로컬 여행, 자막 전문, 지도 원본 응답, 브라우저 세션 자료는 제외했다.

## 서로 다른 시험이 잡은 문제

| 구분 | 수정 전 관찰 | 검증 위치 |
|---|---|---|
| 기본 자동 시험 | JUnit XML 39개, 시험 239개, 실패·오류·건너뜀 0 | Gradle test |
| A01 | 기존 카페의 위치 수정 중 ‘해운대해수욕장 ＋ 1일차에 넣기’를 누르면 같은 후보 ID가 변경되고 카페 분류가 남음 | ui/repro/ui-repro.cjs |
| A02 | 핀은 해운대, 주소는 남포. 더 짧은 새 주소를 직접 선택해도 이전 주소가 남음 | ui/repro/coords.cjs, ui/repro/branch.cjs |
| A03·A04 | 출발지 최초 이름 입력 시 좌표 삭제. 방문지가 없는 날의 동선 정렬에서 귀가점 누락 | ui/repro/station.cjs, ui/repro/sort.cjs |
| B01 | 쓰기 실패를 유도한 뒤 도착을 09:00에서 10:15로 변경하면 HTTP 200. 재시작하면 09:00 | storage/check.py |
| B02 | 조회에서는 FOUND가 됐지만 추가 저장 없이 재시작하면 SEARCHING | storage/check.py |
| B03 | 확정본 누락과 버전 928을 허용. 전자는 요약에서 500 | storage/check.py |
| B04 | 재시작 후 같은 요청 ID로 조회하면 404, 재전송하면 새 여행 생성 | storage/check.py |
| C01~C03 | 캡션 셋에서 각 0건. 번지 없는 도로명과 음식명, 영상의 [설명]을 장소로 오인 | http/caption-check.cjs |
| D01·D02 | 15:30 휴식 중, 19:20 주문 마감 후에도 OK. BT 표기 미인식. 마지막 장소 완료 시 귀가 지연 안내 없음 | http/real-flow.cjs, planner/Probe.java |
| D03·D05 | 1박 2일 자동 4곳, 동일 조건 직접 5곳 확정. 후쿠오카타워 야경을 14:35에 배치하고 경고 없음 | http/real-flow.cjs |
| D04 | 당일 4~7곳 400건과 12곳 50건은 비교 차이 없음. 13곳 50건은 2건 방문 수 부족, 10건 우선순위 열세 | planner/Probe.java, planner/ScaleCorrect.java |
| E03 | 1366·390px에서 ↑↓ 후 새로고침, 일정 생성 후 순서 변경 취소·승인 통과 | ui/priority.cjs |

## 실제 연동 관찰

공개 링크에서 읽은 규칙 기반 추출 결과다. 각 열은 앱이 당시 부여한 위치 상태다. FOUND는 실제 지점이 맞는다는 보장이 없다.

| 게시물 | 후보 수 | FOUND | CHECK | NOT_FOUND |
|---|---:|---:|---:|---:|
| [부산 YouTube](https://youtu.be/sUTjcaiRtOA) | 15 | 4 | 9 | 2 |
| [김해 Instagram](https://www.instagram.com/reel/DegXGQjNdmh/) | 1 | 1 | 0 | 0 |
| [후쿠오카 YouTube](https://youtu.be/Q2VS5vryVp8) | 5 | 4 | 0 | 1 |
| [후쿠오카 Instagram](https://www.instagram.com/p/DgHLPyqE_nY/) | 5 | 4 | 1 | 0 |

- 두 영상 모두 한국어 자막과 두 게시물의 공개 캡션을 읽었다. 후쿠오카 영상의 ‘설명’은 허위 후보였다. 부산에서는 가원김밥에 다음 미역국집 설명이 섞였다. 김해식당 자동 3곳은 자갈치 단서와 어긋났다. 검토할 다른 지점과 대조 방법은 C04~C06에 있다.
- 부산 2곳과 후쿠오카 2곳은 선택한 결과와 일정 좌표 차이가 0.00001도 이내였다. 두 도시의 실지도 일별 PNG, 펼친 요약 PNG, 약도 ZIP 3장, Open-Meteo 예보 각각 4일분을 확인했다. 모든 장소를 실제 지점과 대조한 것은 아니다.
- 당시 확인 못 한 범위는 Claude, TourAPI 실서버, 실제 길찾기 소요 시간, 실물 휴대폰, 전체 영상 화면과 전 지점의 영업 여부였다. 이전 다른 환경의 프록시 차단 기록과 구분한다.

원문 기준 정답은 먼저 작성하고 공개 내용이나 검색 결과가 바뀐 경우 변화 자체를 기록한다. 새 프로필과 전용 저장소를 사용한다.
