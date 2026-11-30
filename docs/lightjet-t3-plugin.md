# LightJet T3 Code 패널 플러그인 계획

상태: 초안 (2026-11-29). 기준 태그 `lightjet-r8`.

## 목표

LightJet 안에 "T3 Code" 도구 창을 두고, 그 안에 T3 Code 화면을 띄워 현재 프로젝트의 스레드를 보고 쓰게 합니다.
첨부 계획의 "2-2. 에이전트 패널: T3 Code JCEF 임베드"를 구체화한 것입니다.

## 코드로 확인한 사실

| 항목 | 확인한 내용 | 판단 |
| --- | --- | --- |
| JCEF | LightJet 앱에 `plugins/jcef-plugin/jcef/Frameworks/Chromium Embedded Framework.framework`가 들어 있습니다. API는 `platform/ui.jcef`(`JBCefBrowser`)이고, Markdown 미리보기가 `com.intellij.modules.jcef` 의존성으로 같은 방식을 씁니다 (`plugins/markdown/jcef/resources/intellij.markdown.jcef.xml`). | 가능 |
| T3 서버 | T3 Code 데스크톱 앱이 로컬 서버 하나를 띄워 둡니다. 주소는 `~/.t3/userdata/server-runtime.json`의 `host`, `port`, `pid`에 있습니다 (지금 `127.0.0.1:3773`). `/`는 웹 화면 HTML(200)을 주고, API는 인증 없이 401입니다. | 가능. 프로젝트마다 서버를 새로 띄울 필요가 없습니다. |
| 인증 | `t3 pair --ttl 5m --label LightJet`이 한 번 쓰는 페어링 URL을 출력합니다 (`Pairing URL: …`). 이 URL을 JCEF에서 한 번 열면 세션이 생깁니다. JCEF는 쿠키와 저장소를 IDE system 폴더의 캐시에 계속 보관합니다. | 가능. 세션이 재시작 뒤에도 남는지는 스파이크에서 확인합니다. |
| CLI | `~/.t3/bin/t3`: `app <path>`(데스크톱 앱에서 프로젝트 열기), `project add/remove/rename`, `thread list/start/send/show --json`. `thread list --json`은 약 0.5초 걸리고 `threadId`, `status`, `title`, `link`를 줍니다. | 화면 없이 할 일(선택 영역 보내기, 상태 표시)에 쓸 수 있습니다. |
| 파일 반영 | 에이전트가 고친 파일은 IDE 파일 감시(fsnotifier)가 잡습니다. | 대부분 자동입니다. 패널에서 포커스가 나갈 때 비동기 새로고침만 더합니다. |
| 번들 방법 | 새 플러그인 모듈을 `IdeaCommunityProperties.kt`의 `bundledPluginModules`에 더합니다. | 지금까지 쓴 방식 그대로입니다. |
| 백그라운드 서비스 | `t3 service install`은 launchd plist(RunAtLoad, KeepAlive)를 만들어 로그인할 때 `t3 serve`를 띄웁니다. 이 headless 서버는 `server-runtime.json`에 `host` 없이 `origin`만 씁니다(데스크톱 앱은 `host`를 씁니다). `t3 service status`는 `  Status: installed · t3@…`처럼 들여쓴 줄을 출력합니다. | `T3Server.discover()`는 `origin`으로도 주소를 찾고, 상태 줄은 trim해서 읽습니다. 서비스를 설치하거나 지우면 T3 데스크톱 서버가 바뀌므로, T3 안에서 돌고 있는 에이전트 세션은 직접 설치/삭제하지 않습니다. |

## 아직 모르는 것 (스파이크에서 확인)

- 웹 화면에서 특정 프로젝트나 스레드로 바로 가는 URL. 스레드 `link`는 `https://app.t3.codes/threads/<환경 id>/<스레드 id>` 모양이라, 로컬에서는 `http://127.0.0.1:3773/threads/…`일 가능성이 큽니다.
- JCEF(오프스크린 렌더링) 안에서 한글 입력기가 잘 되는지. 가장 큰 위험입니다.
- 데스크톱 앱 전용 기능(파일 끌어다 놓기, 알림, 미리보기 창)이 웹 화면에서 빠지는 정도.
- 패널을 열었을 때 늘어나는 메모리. Chromium 프로세스 때문에 200–400MB 정도로 예상합니다.
- 브라우저가 IDE 단축키(Cmd+K, Cmd+Shift+A 등)를 가로채는지.

## 구현 단계

0. **스파이크 (관문).** 임시 도구 창에서 `JBCefBrowser`로 `http://127.0.0.1:3773`을 엽니다. 페어링, 한글 입력, WebSocket, 재시작 뒤 세션 유지, 메모리를 확인합니다. 한글 입력이 안 되면 여기서 멈추고 대안을 정합니다.
1. **모듈 뼈대.** `plugins/lightjet-t3code/`에 `.iml`, `plugin.xml`, 문자열 `.properties`를 만듭니다. `com.intellij.modules.jcef`와 `intellij.platform.ui.jcef`에 의존합니다. `./build/jpsModelToBazel.cmd`로 BUILD 파일을 만들고 번들 목록에 넣습니다.
2. **서버 찾기.** `T3CODE_HOME`(없으면 `~/.t3`)의 `userdata/server-runtime.json`을 읽고, pid가 살아 있는지와 `/` 응답을 봅니다. 상태는 "설치 안 됨", "실행 안 됨", "준비됨" 세 가지이고, 실행 안 됨이면 "T3 Code 열기" 버튼을 보여 줍니다.
3. **페어링.** 인증이 안 된 상태면 `t3 pair`를 실행해 페어링 URL을 읽고 그 URL을 엽니다. 토큰은 로그에 남기지 않습니다.
4. **도구 창.** 오른쪽에 둡니다. 처음 열 때만 브라우저를 만들고, 프로젝트를 닫으면 정리합니다. 패널을 열지 않으면 Chromium이 뜨지 않게 해서 가벼움을 유지합니다.
5. **프로젝트 연결.** 현재 프로젝트가 T3에 없으면 `t3 project add <경로>`로 추가하고, 그 프로젝트 화면으로 이동합니다.
6. **동기화.** 패널에서 포커스가 나갈 때 VFS를 비동기로 새로고침합니다. (선택) 패널 안 파일 경로 링크를 가로채서 에디터에서 엽니다.
7. **(선택) 에디터 연동.** "선택 영역을 T3 스레드로 보내기" 같은 동작을 `t3 thread start/send`로 만듭니다.
8. **확인.** 빌드, 설치, 빠른 실행 확인을 한 뒤 사용자 체크리스트(`docs/lightjet-checklists/t3code.md`)를 만듭니다.

## 대안 (스파이크가 실패하면)

- **네이티브 패널.** `t3 thread list/show/send --json`이나 서버 HTTP API로 Swing 화면을 직접 만듭니다. 한글 입력과 메모리 문제는 없지만, 대화 표시와 승인 처리를 다 만들어야 해서 일이 몇 배 큽니다.
- **외부 창 연동만.** 패널 없이 "T3 Code에서 이 프로젝트 열기"(`t3 app <경로>`)와 상태 표시줄의 스레드 상태만 넣습니다. 가장 가볍고 하루 안에 끝납니다.

## 다음 단계: 디바이스 화면을 에디터 탭으로

T3 Code 웹 화면에서 확인한 내용:
- 디바이스 화면(시뮬레이터, 에뮬레이터)은 T3 오른쪽 패널 안의 웹 화면 요소(`DevicePanel`)입니다. 데스크톱 앱만의 기능이 아니라서 LightJet 패널 안에서도 보입니다.
- 화면 데이터와 조작은 T3 서버의 `/api/device-hub`를 거칩니다 (`/api/device-hub/vendor/serve-sim`, `serve-emu`). 웹 화면과 같은 인증을 씁니다.
- 디바이스 화면만 따로 여는 주소는 없습니다. 웹 화면의 주소는 `/projects/…`, `/threads/…`, `/settings/…`, `/pair`뿐입니다.

할 일:
1. **탭 껍데기.** `LightVirtualFile` + `FileEditorProvider`로 "Device" 에디터 탭을 만들고, 탭 안에 JCEF 브라우저를 하나 더 둡니다. 탭을 닫으면 브라우저도 정리합니다.
2. **화면 내용.** 먼저 시험해서 정합니다.
   - (가) `serve-sim`/`serve-emu` 자체 화면을 device-hub 경로로 바로 엽니다. 되면 가장 깔끔합니다.
   - (나) 안 되면 T3 웹 화면에서 같은 스레드를 열고, 스크립트로 디바이스 패널만 크게 보이게 합니다. T3 업데이트에 약합니다.
3. **조작 주인.** 같은 디바이스를 두 화면에서 열면 T3가 "다른 사용자가 조작 중"으로 막습니다. 탭을 여는 동안에는 패널 쪽 디바이스 화면을 닫습니다.
