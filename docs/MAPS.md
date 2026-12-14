# PlanPick 지도 키 연결

2026년 12월 14일 공식 문서 확인. 아래 예시는 이 PC에서 키를 설정한 서버를 **http://127.0.0.1:8086** 으로 열 때의 설정입니다. 다른 포트나 호스트를 쓰면 두 개발자 콘솔에도 같은 주소를 등록하세요. `localhost`와 `127.0.0.1`은 서로 다른 호스트입니다.

| 사용 위치 | 브라우저에서 지도를 그리는 키 | 서버에서 상호와 주소를 찾는 키 |
|---|---|---|
| 국내 | `KAKAO_JS_KEY` | `KAKAO_REST_API_KEY` |
| 해외 | `GOOGLE_MAPS_JS_KEY` | `GOOGLE_MAPS_SERVER_KEY` |

키마다 사용처가 다릅니다. 브라우저 키는 웹사이트 주소로 제한하고, 서버 키는 API와 서버의 외부 통신 IP로 제한하세요. 키 값은 채팅, 소스 코드, 스크린샷, Git에 남기지 마세요.

## 1. 카카오맵과 카카오 로컬

1. [카카오디벨로퍼스](https://developers.kakao.com/)에 로그인하고 앱을 만들거나 기존 앱을 선택합니다.
2. 앱 관리에서 **카카오맵 → 사용 설정 → 상태 ON**을 선택합니다. 계정에서 처음 활성화한 앱에 무료 쿼터가 제공됩니다. 다른 앱이나 초과 사용에 필요한 과금 설정은 [카카오맵 이용 안내](https://developers.kakao.com/docs/ko/kakaomap/common)를 확인하세요.
3. **앱 → 플랫폼 키 → JavaScript 키**에서 키를 복사해 `KAKAO_JS_KEY`에 넣습니다. 해당 키의 **JavaScript SDK 도메인**에 `http://127.0.0.1:8086`을 등록합니다.
4. 같은 앱의 **플랫폼 키 → REST API 키**를 `KAKAO_REST_API_KEY`에 넣습니다. 클라이언트 시크릿과 어드민 키는 사용하지 않습니다. 허용 IP를 설정하는 경우 카카오가 보는 서버의 공인 외부 IP를 등록하세요. [앱과 플랫폼 키](https://developers.kakao.com/docs/ko/app-setting/app) · [카카오 로컬 API](https://developers.kakao.com/docs/ko/local/dev-guide)

## 2. Google 지도와 장소 검색

1. [Google Cloud Console](https://console.cloud.google.com/)에서 프로젝트를 만들거나 선택하고 결제 계정을 연결합니다. 사용량에 따라 비용이 발생할 수 있습니다. [요금 안내](https://developers.google.com/maps/documentation/places/web-service/usage-and-billing)를 참고해 API별 할당량을 설정하세요. 특히 링크 하나에 장소가 여러 곳이면 여러 건의 요청이 생깁니다.
2. [API 및 서비스 → 라이브러리](https://console.cloud.google.com/apis/library)에서 **Maps JavaScript API**, **Places API (New)**, **Geocoding API**를 각각 사용 설정합니다. Places는 새 버전을 사용합니다.
3. [사용자 인증 정보](https://console.cloud.google.com/apis/credentials)에서 **사용자 인증 정보 만들기 → API 키**를 두 번 실행합니다.
4. 브라우저용 키의 애플리케이션 제한을 **웹사이트**로 설정하고 `http://127.0.0.1:8086/*`을 허용합니다. API 제한은 **Maps JavaScript API**만 선택하고 `GOOGLE_MAPS_JS_KEY`에 넣습니다.
5. 서버용 키의 API 제한은 **Places API (New)**와 **Geocoding API**만 선택하고 `GOOGLE_MAPS_SERVER_KEY`에 넣습니다. 서버 IP를 제한할 때는 구글에 보이는 공인 IP를 사용하세요. 공인 IP가 바뀌면 등록 정보도 갱신해야 합니다. [키 만들기](https://developers.google.com/maps/documentation/javascript/get-api-key) · [키 제한 안내](https://developers.google.com/maps/api-security-best-practices) · [Geocoding v4 설정](https://developers.google.com/maps/documentation/geocoding/get-api-key-v4)

## 3. 로컬 설정과 실행

프로젝트 루트의 `.env`에 네 값을 따옴표 없이 한 줄에 하나씩 적으세요. 파일이 없으면 [예시 파일](../.env.example)을 복사하세요. 이 파일은 Git에서 제외됩니다. 같은 이름의 운영체제 환경 변수가 있으면 환경 변수 값이 우선합니다.

```dotenv
KAKAO_JS_KEY=
KAKAO_REST_API_KEY=
GOOGLE_MAPS_JS_KEY=
GOOGLE_MAPS_SERVER_KEY=
```

PowerShell에서 다음 명령으로 실행합니다. JDK 21과 빌드된 JAR이 필요합니다. JAR이 없으면 먼저 프로젝트 폴더에서 `.\gradlew.bat bootJar`를 실행하세요.

```powershell
Set-Location -LiteralPath 'C:\dev\planpick'
java -jar .\build\libs\planpick-0.4.1.jar --server.address=127.0.0.1 --server.port=8086
```

[키를 설정한 PlanPick 열기](http://127.0.0.1:8086/). 서버는 시작할 때 설정을 읽습니다. 다시 실행하려면 해당 PowerShell 창에서 Ctrl+C로 종료한 뒤 같은 명령을 실행하세요. 여행 데이터는 각 서버 메모리에만 있으므로 종료 전 필요한 일정은 내려받으세요.

## 4. 연결 확인

- **도움말 → 지도와 장소 검색 설정**에서 국내 카카오맵 / 카카오 로컬, 해외 Google 지도 / Google Places를 확인합니다. 이 표시는 키의 설정 여부입니다. 실제 인증은 지도와 검색 결과에서 확인하세요.
- 국내 여행은 부산의 해운대해수욕장, 해외는 후쿠오카의 하카타역처럼 명확한 장소로 검색합니다. **지도에서 장소 추가** 또는 **지도·정보**를 열어 지도가 보이고 핀을 움직일 수 있는지 확인합니다.
- 링크 후보는 상호, 주소, 현지명과 원문 핀을 함께 비교합니다. 원문 핀과 거리가 먼 지점은 채택하지 않습니다. 여러 지점 또는 근사 위치는 **확인 필요**에서 수정할 수 있습니다.
- 지도 키가 없으면 OpenStreetMap을 씁니다. [Google Places의 지도 표시 정책](https://developers.google.com/maps/documentation/places/web-service/policies)에 맞춰 해외 검색에는 구글 키 두 개가 모두 필요합니다. 서버 키와 브라우저 키를 같은 값으로 입력하면 그 브라우저 키는 내보내지 않습니다.
- 키가 거부되면 호스트와 포트, 서비스 활성화, 결제, IP와 할당량을 확인하세요. 검색 결과가 없거나 서버 호출이 실패하면 공개 검색이 이어집니다. 지도 SDK가 차단되면 검색·좌표 입력·외부 길찾기를 사용할 수 있습니다.
- 외부 공개 전에는 인증, 사용량 제한, 개인정보 안내, 지도 공급자의 표시·보관 정책을 별도로 검토하세요. 이 예시 서버는 로컬 전용입니다.

## 5. 지도 포함 저장

- PC용 Chrome이나 Edge에서 HTTPS 또는 로컬 주소로 엽니다. 지도 그림과 출처가 모두 보이는지 확인하고 저장할 때마다 현재 PlanPick 탭을 선택합니다. [영역 캡처](https://developer.chrome.com/docs/web-platform/region-capture)로 지도만 한 번 읽은 뒤 공유를 종료합니다. 전체 화면이나 다른 탭을 선택하면 저장하지 않습니다.
- 지도 이미지에는 화면의 로고, 저작권과 출처 표기를 유지하세요. [카카오맵 캡처 안내](https://devtalk.kakao.com/t/topic/152815)와 [Google 지도 사용 가이드](https://about.google/brand-resource-center/products-and-services/geo-guidelines/)를 참고하세요.
- SDK 화면은 날짜별로 직접 저장합니다. 여러 날짜를 한꺼번에 받는 ZIP에는 각 날짜의 일정과 좌표로 그린 약도가 들어갑니다. 저장용 타일 수집이나 별도 정적 지도 API 요청은 없습니다.
