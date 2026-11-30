# LightJet T3 Code 플러그인

상태: **마무리 (2026-11-30, `lightjet/2026.11`에 포함).** 큰 기능 개발은 여기서 멈춥니다. 앞으로는 버그 수정이나 T3 업데이트에 맞추는 일만 합니다.
처음 계획은 `lightjet-r8`에서 시작했고, 기능은 `lightjet-r9`와 `lightjet/2026.11` 사이에 들어갔습니다.
모듈: `plugins/lightjet-t3code/` (`com.lightjet.t3code`). 번들 목록은 `IdeaCommunityProperties.kt`의 `bundledPluginModules`입니다.
사용자 체크리스트: `docs/lightjet-checklists/t3code.md`.

## 만든 것

| 기능 | 내용 |
| --- | --- |
| T3 Code 도구 창 | 왼쪽 막대에서 Project 바로 아래에 있습니다. 웹 화면이 아니라 Swing으로 만든 **스레드 목록**입니다. 목록은 `t3 thread list --json --project <경로>`로 10초마다 새로 읽습니다. 상태 아이콘, 고정(pin) 스레드, 맨 아래로 접히는 Settled 줄, 하위 폴더 프로젝트별 머리줄이 있습니다. 프로젝트를 처음 열 때 한 번 열린 채로 시작합니다. |
| 툴바 | **+ (New Thread)**와 **⋮**(Reload, Open T3 Code, T3 Settings, Pair again)가 있습니다. |
| 스레드 메뉴 | New thread, Pin, Settle, Rename, Regenerate title, Mark unread, Copy ID/link, Archive, Delete가 있습니다. 서버 RPC(`T3Commands`)를 씁니다. 동작마다 짧게 쓰는 로컬 WebSocket을 열고, `t3 auth session issue --ttl 12h`로 받은 세션은 메모리에만 둡니다. 실패하면 오른쪽 아래 알림으로 이유를 보여 줍니다. |
| 스레드 에디터 탭 | `T3ThreadEditor`는 스레드 하나를 에디터 탭 하나에 JCEF로 엽니다. 탭 이름은 스레드 제목을 따라가고, 이미 열린 스레드는 그 탭으로 갑니다. T3 사이드바와 머리줄은 숨기고, 색은 IDE 테마에 맞춥니다(`T3PageStyle`). 양옆에는 24px 여백을 둡니다. T3 화면의 터미널 버튼은 LightJet Terminal 도구 창을 엽니다. 마이크도 허용합니다. |
| 새 스레드 | 프로젝트를 고르는 창 없이 이 프로젝트의 새 스레드를 엽니다. 스레드가 하나도 없는 프로젝트는 `t3 project add`로 등록한 뒤, 서버에서 기본 모델을 찾아 첫 스레드를 만듭니다. |
| 에디터 연동 | 대화 속 파일 링크를 클릭하면 LightJet 에디터에서 그 파일(과 그 줄)이 열립니다. **Add to T3 Code**(Cmd+Opt+K, 에디터·Project 뷰·탭 오른쪽 클릭 메뉴)는 마지막으로 본 스레드 탭 입력창에 `[파일](경로#L시작-끝)` 멘션을 넣습니다. |
| 페어링 | 세션이 없거나 만료되면 `t3 pair --ttl 5m`의 URL을 잠깐 열어 자동으로 페어링한 뒤 원래 스레드로 돌아갑니다. 토큰은 로그에 남기지 않습니다. |
| 앱 없이 쓰기 | 서버를 찾지 못하면 `t3 serve --no-browser`를 직접 띄웁니다(`T3ServeProcess`, 설정에서 끌 수 있음). Open T3 Code, 서비스 설치, IDE 종료 때는 이 서버를 먼저 내립니다. |
| 설정 화면 | Settings > Tools > T3 Code: 서버 자동 시작 체크박스, 백그라운드 서비스 상태, 서비스 설치/삭제 버튼이 있습니다. |
| 복구 | 강제 종료 뒤 T3 IndexedDB가 막혀 화면이 뜨지 않으면, 한 번 비우고 다시 불러옵니다(`T3CodeBrowser`). |

## 파일 지도

| 파일 | 역할 |
| --- | --- |
| `T3Server.kt` | `~/.t3/userdata/server-runtime.json`으로 서버를 찾고(`host` 또는 `origin`), 인증을 확인하고, 서비스가 설치됐는지 봅니다. |
| `T3Cli.kt` | `t3` CLI 호출: `app`, `project add`, `pair`, `thread list`, `service`. |
| `T3Commands.kt` | 서버 WebSocket RPC: 스레드 메뉴 동작과 첫 스레드 만들기. |
| `T3ServeProcess.kt` | LightJet이 직접 띄운 headless 서버를 관리합니다. |
| `T3CodePanel.kt`, `T3CodeToolWindowFactory.kt`, `T3CodeToolWindowPlacement.kt` | 도구 창과 스레드 목록, 처음 위치를 맡습니다. |
| `T3ThreadEditor.kt`, `T3CodeBrowser.kt`, `T3PageStyle.kt` | 스레드 탭, JCEF 브라우저, 페이지 CSS/JS를 맡습니다. |
| `T3CodeEditorIntegration.kt` | 파일 링크와 Add to T3 Code를 맡습니다. |
| `T3CodeSettings.kt`, `T3CodeConfigurable.kt` | 설정 값과 설정 화면입니다. |

## 확인한 사실과 결정

| 항목 | 내용 |
| --- | --- |
| JCEF 모드 | 레지스트리 `ide.browser.jcef.out-of-process.enabled=false`(`platform/util/resources/misc/registry.properties`). 프로세스 밖 모드는 오프스크린 렌더링을 강제해서, 한글 입력, 커서, 팝업이 깨졌습니다. 그래서 프로세스 안에서 실제 화면에 그리는 view(`setOffScreenRendering(false)`)를 씁니다. |
| 서버 주소 | 데스크톱 앱은 `server-runtime.json`에 `host`/`port`를 씁니다. headless 서버(`t3 serve`, 서비스)는 `origin`만 씁니다. 둘 다 읽어야 합니다. |
| 백그라운드 서비스 | `t3 service install`은 launchd plist(RunAtLoad, KeepAlive)를 만듭니다. 서비스가 도는 동안에는 T3 데스크톱 앱이 열리지 않습니다. `t3 service status`의 `  Status: …` 줄은 들여쓰기가 있어서 trim해서 읽습니다. 설치와 삭제는 몇 분 걸릴 수 있어서 `boot-service.log`를 보며 기다립니다. |
| 세션 안전 | 서비스를 설치하거나 지우면 T3 서버가 바뀝니다. 그래서 **T3 안에서 도는 에이전트 세션은 서비스를 직접 설치하거나 지우지 않습니다.** 시험은 `t3 serve --base-dir <임시 폴더> --port 3999` 같은 따로 띄운 서버로 합니다. |
| 웹 주소 | T3 웹 화면의 경로는 `/projects/…`, `/threads/<환경 id>/<스레드 id>`, `/settings/…`, `/pair`뿐입니다. |
| 파일 반영 | 에이전트가 고친 파일은 IDE 파일 감시가 잡아서 따로 할 일이 없습니다. |

## 하지 않은 것

- **디바이스 화면을 에디터 탭으로.** T3에는 디바이스 화면만 여는 주소가 없고, 같은 디바이스를 두 화면에서 열면 한쪽이 막힙니다. 그래서 탭 안의 T3 디바이스 패널과 그 패널의 "메인 화면에서 열기"로 대신합니다. 다시 하려면 `/api/device-hub/vendor/serve-sim`, `serve-emu`를 직접 여는 방법부터 시험합니다.
- **네이티브 대화 화면.** 대화는 T3 웹 화면을 그대로 씁니다. LightJet이 직접 그리는 것은 스레드 목록뿐입니다.
- 메모리 사용량은 따로 재지 않았습니다(예상: 스레드 탭이 열려 있을 때 200–400MB).

## 다시 손볼 때

- T3를 업데이트한 뒤 깨지기 쉬운 곳:
  - `T3PageStyle`의 CSS 선택자와 변수(`--app-theme-*`, `[data-sidebar-control]` 등)
  - `server-runtime.json`의 필드
  - `t3 thread list --json`의 필드
  - RPC 메시지 형식(`T3Commands`)
- 고친 뒤에는 Dev 빌드를 설치하고, 체크리스트에서 해당 칸만 사용자에게 확인받습니다. 빌드와 설치 방법은 `docs/lightjet-build-and-install.md`에 있습니다.
- 사용자에게 보이는 문자열은 `resources/messages/T3CodeBundle.properties`에 둡니다.
