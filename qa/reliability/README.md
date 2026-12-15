# PlanPick 개발·독립 검증 인계

이 브랜치는 [검증한 제품 0f242eb](https://github.com/Khjnnn/planPick/commit/0f242eb6fad81085ac2a6eaa10a2361fc2b7d418)과 재현 자료를 함께 제공한다. 제품 결함 수정은 다음 개발 작업이다. 기본 브랜치는 더 오래된 버전일 수 있으므로 복제할 때 아래 브랜치를 지정한다.

```sh
git clone --branch codex/planpick-qa-handoff https://github.com/Khjnnn/planPick.git planpick-check
cd planpick-check
git fetch origin --prune
git rev-parse HEAD
```

## 역할 선택

- **개발 담당**은 [01 고도화 개발](./01-PlanPick-implementation.ko.md)만 작업 지시로 읽는다. 전용 브랜치에서 변경하고 원격에 푸시한 최종 SHA를 검증 담당에게 넘긴다.
- **검증 담당**은 [02 독립 검증](./02-PlanPick-independent-QA.ko.md)만 작업 지시로 읽는다. 별도 복제본에서 전달받은 개발 커밋을 확인하고 고정한다. 개발 결과가 제출되기 전에는 이 브랜치로 수정 전 현상을 재현할 수 있다. 수정 전 결과를 개발 완료 판정에 사용하지 않는다.
- [29개 항목 결과표](./matrix-template.csv)를 각자 복사하고 [이전 관찰 기록](./baseline.md)과 비교한다. 이 폴더는 단독으로 압축해 전달할 필요가 없다.

## 재현 도구

JDK 21을 사용한다. 저장소 루트에서 실행한다. Windows PowerShell에서는 `./gradlew` 대신 `.\gradlew.bat`를 쓴다. 첫 실행은 Gradle 의존성을 내려받는다.

```sh
./gradlew test bootJar --rerun-tasks
./gradlew -I qa/reliability/planner/check.init.gradle runProbe runScaleCorrect
```

두 번째 명령은 시간 재계산, 1박 2일 배치, 4~7곳 400건 및 12·13곳 각 50건의 비교 결과를 출력한다. Gradle 작업 성공과 일정 품질 판정은 별개다. 13곳의 기준판에서는 fewer=2, lower priority=10이 관측됐다. 검증 담당은 별도 신규 입력도 만든다.

### 저장·복구와 HTTP

위에서 만든 실행 JAR과 Python 3.10 이상을 사용한다. HTTP와 브라우저용 스크립트에는 Node.js 20 이상도 필요하다. 복수 JAR이 있으면 `--jar`에 복제본의 실행 JAR 경로를 지정한다.

```sh
python -X utf8 qa/reliability/storage/check.py
python -X utf8 qa/reliability/run_local.py real-flow caption-check
```

- 저장 검사는 임시 폴더에만 쓰기 실패를 유도하며 자체 서버를 재시작한다. 종료 코드 0은 검사 통과, 1은 실패 발견, 2는 실행 환경 또는 예상 밖 API 응답이다. 수정 전에는 백업 두 사례·쓰기 실패 안내·위치 복원·요청 조회·중복 생성 총 6개 FAIL이 관측됐다.
- run_local.py는 케이스마다 임시 저장 폴더와 사용 가능한 로컬 포트를 쓴다. 별도 서버 기동은 필요 없다. 서버에 실제 키를 물려주지 않고 날씨를 끈다. 외부 요청을 차단한 실행은 E02의 외부 시도 횟수 증거를 대신하지 않는다. 실연결은 별도의 시험 서버에서만 수행한다.
- HTTP 결과는 `build/qa-reliability/flow-results.json`과 `caption-results.json`에 생성된다. 스크립트가 출력하는 각 관찰값을 공통 기준과 비교한다. 다음 실행에서 파일이 바뀌므로 버전별로 따로 보존한다.

### 브라우저

Chrome과 Node.js에서 불러올 수 있는 Playwright가 필요하다. 없다면 복제본의 무시되는 build 폴더에 Playwright를 설치할 수 있다. 아래 설치 명령을 실행했다면 POSIX 셸은 `export NODE_PATH="$PWD/build/qa-deps/node_modules"`, PowerShell은 `$env:NODE_PATH=(Resolve-Path build/qa-deps/node_modules).Path`로 지정한다.

```sh
npm install --prefix build/qa-deps --no-save --package-lock=false playwright
```

```sh
python -X utf8 qa/reliability/run_local.py priority ui-repro coords branch sort station stale
```

화면 너비 1366px, 390px에서 예시 여행과 모의 지도 응답을 사용한다. priority는 요청 수와 순서를 단언한다. 나머지 조작 도구의 출력과 캡처는 실제 관찰 자료이므로 종료 코드 하나로 합격 판정을 내리지 않는다. 캡처는 `build/qa-reliability/`에 저장된다. 날짜가 과거가 되면 임시 검증용 사본에서 날짜를 조정한다. 기존 저장소의 `src/test/browser/` 시험과 새 독립 시험도 수행한다.

기준 커밋 자체에는 이 폴더가 없다. 같은 제품 코드가 들어 있는 인계 브랜치에서 실행하거나 기준판의 별도 테스트 복제본에 이 폴더만 복사한다. 전후 제품 코드가 일치하는지는 `git diff 0f242eb HEAD -- src build.gradle settings.gradle`로 확인할 수 있다. 제출본에서는 변경 사항을 별도로 검토한다.
