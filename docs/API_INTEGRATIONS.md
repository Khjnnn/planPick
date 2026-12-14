# 외부 API 연동 확인

확인일: 2026-12-14 (KST).

## TourAPI KorService2

근거: [공공데이터포털 공식 명세](https://www.data.go.kr/data/15101578/openapi.do),
해당 페이지의 [국문 활용매뉴얼 v4.4 및 활용신청방법 v3.3](https://www.data.go.kr/cmm/cmm/fileDownload.do?atchFileId=FILE_000000003603931&fileDetailSn=1).

- `areaBasedList2`, `searchKeyword2`, `detailIntro2`는 유지됩니다.
- 공통 필수 파라미터는 `serviceKey`, `MobileOS`, `MobileApp`입니다. JSON을 원하면 `_type=json`을 지정합니다.
- `areaCode`는 미사용·삭제 예정입니다. `lDongRegnCd`로 전환하며 서울은 `11`, 부산은 `26`입니다.
- `searchKeyword2`는 `keyword`가 필수이고 `contentTypeId`는 현행 요청 명세에 없습니다. 유형 필터는 응답의 `contenttypeid`로 처리합니다.
- `detailIntro2`는 `contentId`, `contentTypeId`가 모두 필수입니다.
- Decoding 키를 설정하면 서버가 UTF-8 URL 인코딩을 한 번 수행합니다. Encoding 키를 다시 인코딩하지 않습니다.
- 문서의 JSON 경로는 `response.body.items.item`이며 단건 예시도 배열입니다. 빈 문자열·단일 객체 수신은 방어적으로 지원할 뿐 실제 수신 사실로 단정하지 않습니다.
- HTTP 200이어도 `response.header.resultCode`를 검사하며 오류를 빈 검색 결과로 처리하지 않습니다.
- 개발계정은 신청방법 v3.3 기준 각 오퍼레이션별 일일 1,000회, 자동승인 후 약 10~30분 뒤 사용 가능합니다. 실제 키 발급·정상 응답은 확인 못 함입니다.

| 유형 | 시간 | 쉬는 날 |
|---|---|---|
| 관광지 12 | `usetime` | `restdate` |
| 문화시설 14 | `usetimeculture` | `restdateculture` |
| 레포츠 28 | `usetimeleports` | `restdateleports` |
| 쇼핑 38 | `opentime` | `restdateshopping` |
| 음식점 39 | `opentimefood` | `restdatefood` |

행사 15의 `usetimefestival`은 이용요금이며 영업시간이 아닙니다. 숙박 체크인과 여행코스 소요시간도 영업시간으로 사용하지 않습니다.
상세 필드는 자유 형식 원문이므로 현재 검증기의 `LocalTime` 영업시간 데이터로 자동 변환하지 않습니다.

## 유튜브

근거: [yt-dlp 공식 README](https://github.com/yt-dlp/yt-dlp#usage-and-options).

- Data API v3와 해당 키 설정을 제거하고 서버의 yt-dlp 실행 파일을 사용합니다.
- `--skip-download`로 영상·음성 다운로드를 막고 `--print "%(.{id,title,description})j"`로 필요한 메타데이터만 JSON으로 읽습니다. 전체 출력의 대용량 포맷·자막 URL 목록은 받지 않습니다.
- `--write-subs`, `--write-auto-subs`, `--sub-format json3`로 제공되는 수동·자동 자막을 읽습니다.
- JSON 출력의 모의 실행을 해제하는 `--no-simulate`를 함께 지정해 자막 파일이 실제 생성되게 합니다.
- `ko`, `ko-orig`, `en`, `en-orig` 자막을 요청하며 한국어를 우선합니다. 지원 자막이 없으면 제목·설명만 사용합니다.
- `--ignore-config`, `--no-plugin-dirs`로 사용자 전역 설정과 플러그인의 영향을 배제합니다.
- Java `ProcessBuilder`의 인수 배열을 사용하고 셸 문자열을 구성하지 않습니다. 사용자 주소 대신 검증한 영상 ID의 정규 주소를 전달합니다.
- 기본 45초 제한, JSON stdout 최대 4MiB, 자막 파일 최대 2MiB, 모델 본문 최대 20,000자입니다. stdout/stderr는 동시에 비우고 시간 초과 시 프로세스를 종료합니다.
- 자막 파일은 요청마다 전용 임시 디렉터리에 만들고 처리 후 정리합니다. 실패해도 붙여넣은 글은 사용할 수 있습니다.

검증: 전체 자동 테스트 45개 통과(외부 API 키 불필요). yt-dlp 2026.08.19로 공개 영상 `jf3nzOY-QO0`의
제목·설명·한국어 자막을 실제 수집했습니다. 자동 테스트는 로컬 HTTP 응답과 실제 자식 프로세스의
정상·부분 실패·시간 초과·대용량 출력·잘못된 자막을 검증합니다.

실제 공개 영상 추출은 영상별 자막 제공 여부, 지역·계정·IP 제한, YouTube 변경에 영향을 받습니다.
배포 시 [YouTube 이용약관](https://www.youtube.com/static?template=terms)의 자동 접근 조건도 확인해야 합니다.

## Open-Meteo

근거: [Forecast 문서](https://open-meteo.com/en/docs), [이용약관](https://open-meteo.com/en/terms),
[라이선스](https://open-meteo.com/en/licence).

- 현재 사용하는 일별 변수 4개와 `timezone=Asia/Seoul`은 유지됩니다.
- 서울 좌표의 2026-12-14~16 JSON 응답을 확인했습니다. 12월 29일은 HTTP 200, 30일은 HTTP 400으로 오늘 포함 16일 범위를 확인했습니다.
- 무료 엔드포인트는 비상업용입니다. 상업용은 고객용 도메인과 API 키가 필요합니다. 포트폴리오를 일괄 무료로 분류하지 않습니다.
- 화면과 마크다운 요약의 날씨 표시 옆에 Open-Meteo 및 CC BY 4.0 링크를 제공합니다.
