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
- `--skip-download`로 영상·음성 다운로드를 막고 `--print "%(.{id,title,description,chapters})j"`와 `--print "%(subtitles)l,%(automatic_captions)l"`로 필요한 메타데이터만 JSON으로 읽습니다. 전체 출력의 대용량 포맷·자막 URL 목록은 받지 않습니다.
- `--write-subs`, `--write-auto-subs`, `--sub-format json3`로 제공되는 수동·자동 자막을 읽습니다.
- JSON 출력의 모의 실행을 해제하는 `--no-simulate`를 함께 지정해 자막 파일이 실제 생성되게 합니다.
- 먼저 `ko`를 요청합니다. 한국어 자막이 없으면 지원되는 언어 중 `ko-orig`, `en`, `en-orig` 순서로 하나만 더 요청합니다. 지원 자막이 없으면 제목·설명만 사용합니다.
- `--ignore-config`, `--no-plugin-dirs`로 사용자 전역 설정과 플러그인의 영향을 배제합니다.
- Java `ProcessBuilder`의 인수 배열을 사용하고 셸 문자열을 구성하지 않습니다. 사용자 주소 대신 검증한 영상 ID의 정규 주소를 전달합니다.
- 기본 45초 제한, JSON stdout 최대 4MiB, 자막 파일 최대 2MiB, 모델 본문 최대 20,000자입니다. stdout/stderr는 동시에 비우고 시간 초과 시 프로세스를 종료합니다.
- 자막 파일은 요청마다 전용 임시 디렉터리에 만들고 처리 후 정리합니다. 실패해도 붙여넣은 글은 사용할 수 있습니다.

검증: 전체 자동 테스트와 화면 검증은 [검증 기록](VERIFICATION.md)에 정리했습니다. yt-dlp 2026.08.19로 공개 영상 `jf3nzOY-QO0`의
제목·설명·한국어 자막을 실제 수집했습니다. 자동 테스트는 로컬 HTTP 응답과 실제 자식 프로세스의
정상·부분 실패·시간 초과·대용량 출력·잘못된 자막을 검증합니다.

실제 공개 영상 추출은 영상별 자막 제공 여부, 지역·계정·IP 제한, YouTube 변경에 영향을 받습니다.
배포 시 [YouTube 이용약관](https://www.youtube.com/static?template=terms)의 자동 접근 조건도 확인해야 합니다.

## Open-Meteo

근거: [Forecast 문서](https://open-meteo.com/en/docs), [이용약관](https://open-meteo.com/en/terms),
[라이선스](https://open-meteo.com/en/licence).

- 일별 변수 4개와 함께 목적지의 시간대를 전달합니다. 국내는 `Asia/Seoul`을 사용합니다.
- 서울 좌표의 2026-12-14~16 JSON 응답을 확인했습니다. 12월 29일은 HTTP 200, 30일은 HTTP 400으로 오늘 포함 16일 범위를 확인했습니다.
- 무료 엔드포인트는 비상업용입니다. 상업용은 고객용 도메인과 API 키가 필요합니다. 포트폴리오를 일괄 무료로 분류하지 않습니다.
- 화면과 마크다운 요약의 날씨 표시 옆에 Open-Meteo 및 CC BY 4.0 링크를 제공합니다.

## 여행지 검색과 링크 인식

2026년 12월 14일 확인했습니다.

- [지도 키 발급 및 설정](MAPS.md). 지도 표시에는 카카오맵 Web SDK와 Maps JavaScript API를 사용합니다. 지도 키가 없는 지역은 Leaflet과 OpenStreetMap을 사용합니다. 키가 있는 지도에서 인증이 실패하면 지도 대신 검색·좌표 입력 방법을 표시합니다.
- 국내는 카카오 로컬의 키워드·주소·카테고리(AT4) 검색을 사용합니다. 해외는 [Places Text Search](https://developers.google.com/maps/documentation/places/web-service/text-search), [Nearby Search](https://developers.google.com/maps/documentation/places/web-service/nearby-search), [Geocoding v4](https://developers.google.com/maps/documentation/geocoding/geocoding)를 사용합니다. 지도 API의 과금 대상 요청이 발생할 수 있습니다.
- [Open-Meteo 도시 검색](https://open-meteo.com/en/docs/geocoding-api)에서 국가와 시간대를 가져옵니다. 결과에 시간대가 없으면 사용자가 선택합니다.
- 국내 [카카오 우편번호](https://postcode.map.kakao.com/guide)에서 도로명과 건물명을 선택합니다. 서버는 키가 있으면 [카카오 로컬](https://developers.kakao.com/docs/ko/local/dev-guide)을 우선 사용합니다. 국내 건물 번호가 맞지 않으면 도로 위치로 표시하거나 사용자가 지도에서 지정합니다.
- [Photon](https://github.com/komoot/photon#demo-server)은 OpenStreetMap 기반 검색을 제공합니다. 위치 검색과 링크 후보의 자동 조회에서 동일한 요청은 15분간 캐시합니다. 공개 데모에는 요청 간격을 1초 이상 둡니다.
- [Google Maps URL](https://developers.google.com/maps/documentation/urls/get-started)로 외부 지도 검색과 길찾기를 엽니다. 좌표가 포함된 주소나 위도·경도를 붙여넣을 수 있습니다. 숙소 입력란은 단축 URL을 직접 풀지 않습니다. 링크 후보를 분석할 때의 처리는 아래와 같습니다.
- [위키백과 GeoSearch](https://www.mediawiki.org/wiki/API:Geosearch)는 주변 명소 찾기를 누른 경우에만 숙소 좌표를 소수 셋째 자리로 반올림해 조회합니다. 추천 목록의 출처에서 장소 정보를 확인하세요.
- 유튜브 챕터와 인스타그램 공개 캡션의 상호·주소·영업시간을 읽습니다. 본문에서 찾은 영업시간은 참고용입니다. 로그인 전용 글은 직접 붙여넣어야 합니다.

## 후보 위치와 방문 정보

- [소상공인시장진흥공단 상가업소정보](https://www.data.go.kr/data/15083033/fileData.do)의 [2025년 6월 공개 사본](https://huggingface.co/datasets/ginipick/market)을 [Dataset Viewer 필터](https://huggingface.co/docs/dataset-viewer/filter)로 조회합니다. 국내 지역명과 상호 일부를 최대 16개씩 묶고 15분간 캐시합니다. 폐업·이전 가능성이 있어 카드에 자료 시점을 표시합니다.
- 후보 조회에는 행정구역, 국가, 상호 또는 원문에 나온 도로명 주소를 사용합니다. 링크 후보의 상호 검색 시 카카오·구글에 숙소 좌표를 소수 둘째 자리로 반올림해 전달합니다. 원문 핀을 대조할 때는 해당 핀을 기준으로 검색합니다. 숙소 주변 명소와 직접 검색은 기준 좌표를 소수 셋째 자리로 반올림합니다.
- 국내 도로명·번지가 있으면 그 주소부터 확인합니다. 상호는 카카오 로컬을 먼저 확인하고 상가 정보와 Photon으로 보완합니다. 해외는 원문의 지도 핀과 일본 우편번호·번지를 Google 장소와 대조합니다. 이 단서가 없으면 Google 주소·상호 검색을 사용하고, 결과가 없거나 키가 없으면 Photon으로 보완합니다. 원문의 번지를 찾지 못하고 이름만 일치하면 단일 결과도 확인이 필요합니다. 숙소 100km 내 결과를 최대 3곳 제안합니다. 여러 지점은 상호와 주소 일치도, 근사 여부와 숙소 거리를 비교해 첫 지점을 제안합니다. 여러 지점이나 도로 단위의 위치도 바로 일정에 담을 수 있으며, 지점을 확인하기 전까지 확인 필요 표시를 유지합니다. 조회 실패 시 사용자가 주소를 다시 검색하거나 지도에서 지정할 수 있습니다.
- 제목, 설명, 챕터별 자막, 공개 캡션 등에서 근거가 있는 특징과 방문 팁을 골라 표시합니다. 노출 시점과 실제 방문일 사이에 영업시간·가격·메뉴가 바뀔 수 있습니다. 대기 시간은 영상 속 경험입니다.

### 해외 게시물의 위치와 출처

- 공개 캡션의 번호 이모지와 특수 줄바꿈, 영상 설명의 챕터를 기준으로 각각 주소·메뉴·평점·팁을 연결합니다. 영상은 설명과 시간 정보가 있는 자막을 읽습니다. 화면이나 사진에만 있는 글자는 자동으로 읽지 않습니다.
- 원문에 적힌 Google 지도 링크에서 명시적인 장소 좌표를 읽습니다. 단축 주소는 HTTPS의 `goo.gl/maps/` 및 `maps.app.goo.gl/`만 대상으로 하며 이동할 때마다 주소를 검사합니다. 화면 중심이나 길찾기 경로는 사용하지 않습니다. 링크 형식이 변경되거나 차단되면 주소와 상호로 다시 검색합니다.
- 일본에서는 [일본우편 데이터를 가공한 madefor](https://github.com/madefor/postal-code-api)에서 우편번호의 소재지를 확인합니다. [Geolonia Japanese Addresses v2](https://github.com/geolonia/japanese-addresses-v2)는 일본 디지털청의 주소 베이스 레지스트리를 가공한 자료입니다([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)). PlanPick이 영문·일문 주소의 동명과 번지를 대조합니다. 원문에 블록까지만 있으면 블록 안의 좌표를 평균해 추정하고 **확인 필요**로 표시합니다. 건물명과 층·호수는 원문에 남깁니다.
- 일본 지도 핀의 좌표를 [일본 국토지리원](https://maps.gsi.go.jp/)에 보내 동네를 찾습니다. 동네만 확인되면 ‘일대’로 표시합니다. [보조 주소 자료](../src/main/resources/data/verified-addresses.json)는 2026년 12월 14일 별도로 대조한 후쿠오카 매장 4곳입니다. 현지명과 행정구역이 모두 맞을 때만 번지를 덧붙이고 카드에 근거 링크와 확인일을 표시합니다. 이 자료로 좌표를 정하지 않습니다.
