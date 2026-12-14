# RSCode 분석: VS Code 외형 복제 방식과 IntelliJ 적용 가능성

> 대상: https://github.com/rokartur/rscode (VS Code 1.150.0을 Rust + GPUI로 다시 만든 프로젝트)
> 근거: 레포의 `ARCHITECTURE.md`, `docs/workbench.md`, `docs/testing.md`, `port/notes.md`, `port/tools/*`

---

## 1. RSCode는 어떻게 VS Code와 똑같은 외형을 만들었나

정답 화면을 눈으로 보고 따라 그린 것이 아닙니다. 실제 VS Code를 옆에 띄워 놓고 수치를 기계적으로 뽑아서 옮기고, 픽셀 단위로 비교해서 검증했습니다.

### 1.1 기준은 VS Code 소스 원본
- `upstream/`에 VS Code 1.150.0 태그를 그대로 체크아웃해 두고, 빌드할 때 읽기만 하고 수정하지 않습니다.
- Rust 모듈마다 헤더에 "이 모듈이 옮긴 upstream 파일"이 적혀 있습니다. upstream 소스가 곧 명세입니다.
- `docs/workbench.md`의 규칙:
  > "Sizes are upstream's CSS pixels, taken from the reference's CSS and checked with `port/tools/pixel-check` and `port/tools/ref-dom`. Do not tune a size by eye."
- 즉 `findWidget.css`, `dialog.css`, `iconlabel.css` 같은 CSS 파일의 px 값을 GPUI 레이아웃 값으로 그대로 옮겼습니다.

### 1.2 실행 중인 VS Code에서 DOM과 스타일을 직접 측정 (CDP)
CSS만 읽어서는 최종 값을 알기 어렵습니다. CSS 변수나 cascade가 겹치면 계산된 값이 달라지기 때문입니다. 그래서 VS Code(Electron)를 Chrome DevTools Protocol로 띄워서 값을 뽑아냅니다.

| 도구 | 역할 |
|---|---|
| `port/tools/ref-dom` | 셀렉터를 주면 해당 요소와 자식들의 박스 크기와 computed style을 덤프. `colors:`는 모든 `--vscode-*` 색 변수, `radii:`는 border-radius, 그림자, 테두리를 JSON으로 저장 |
| `ref-hover`, `ref-contextmenu`, `ref-menubar`, `ref-screenshot` | 호버, 컨텍스트 메뉴, 메뉴바처럼 특정 상태에서만 보이는 UI를 측정 |

`port/notes.md`의 측정 기록 예시:
- 찾기 위젯: "laid out from the reference's DOM (measured over CDP): 419 by 33 px … 8 px corners … `0 0 12px` shadow"
- "CDP on the reference: `::after` margin-right 8px, font-size 11px"

### 1.3 스크린샷 픽셀 diff로 검증
- **`port/tools/pixel-check`**: VS Code 창(CDP로 캡처)과 RSCode 창(Metal readback으로 캡처)을 같은 상태로 띄워 놓고, 자체 `pixeldiff` crate로 비교합니다. 빈 창, 폴더, 파일, 찾기, 분할, 패널 같은 시나리오별로, 그리고 dark, light, hc, hclight 등 테마별로 돌립니다.
- **`port/tools/ui-pair`**: 두 앱에 같은 입력(클릭, 키, 드래그, 호버)을 순서대로 보내고 각 단계의 스크린샷을 저장합니다. 드래그 중이나 다이얼로그처럼 정지 화면 한 장으로는 확인할 수 없는 상태를 비교하는 용도입니다.
- 남은 차이는 원인과 함께 기록합니다.
  - 예: "dark went from 15593 to 15126 differing pixels"
  - 예: "GPUI's wrapper breaks before a `/` where Chromium breaks after a `-`"

### 1.4 에셋은 원본 파일을 그대로 사용
- 아이콘(codicon)은 원본 `@vscode/codicons/src/icons/*.svg`를 런타임에 읽어서 그립니다. `codicon.ttf` 폰트가 아니라 SVG를 쓰는데, GPUI의 macOS 텍스트 시스템이 `m` 글리프가 없는 폰트를 건너뛰기 때문입니다.
- 테마, 키바인딩, UI 문자열(NLS), 내장 확장도 원본 파일을 그대로 읽습니다. 그래서 색과 문구는 따로 맞출 필요 없이 저절로 같아집니다.

### 1.5 정리
VS Code의 UI가 HTML/CSS라서 정답을 기계적으로 측정할 수 있었다는 점이 핵심입니다. 작업은 다음 과정의 반복이었습니다.

1. CSS 소스와 CDP로 측정한 실제 값을 GPUI 코드로 옮긴다.
2. 같은 상태에서 양쪽 스크린샷을 찍어 픽셀 diff를 낸다.
3. 차이가 나는 부분을 고친다.

README를 보면 이 작업은 AI 에이전트들이 약 3주 동안(2026-11-23 ~ 2026-12-11) 세션 1,997회를 돌려서 진행했습니다. 사람이 눈으로 맞추기는 힘든 정밀도를 측정과 diff 기반 피드백 루프로 확보한 것입니다.

---

## 2. 내부 구조에서 핵심이었던 점: 확장 호스트 재사용

- Rust 쪽은 워크벤치, 에디터, 서비스를 담당하고, GPUI로 그립니다.
- **확장은 VS Code 원본 확장 호스트(JS)를 Bun 위에서 그대로 실행합니다.** Rust 쪽과는 upstream의 RPC 프로토콜(`PersistentProtocol`, `rpcProtocol.ts`)로 통신합니다.
- 확장이 별도 프로세스에서 RPC로 통신하는 구조이기 때문에, Rust 쪽은 RPC 프로토콜만 구현하면 확장 생태계를 그대로 살릴 수 있었습니다.
- 언어 지원 대부분(TypeScript, Python, Java 등)은 확장이나 LSP 쪽에 있어서 Rust가 떠안을 필요가 없었습니다.

---

## 3. IntelliJ CE도 같은 방식으로 Rust로 만들 수 있을까?

**결론: 외형 복제는 충분히 가능합니다. 진짜 어려운 건 Java 기반이라는 점보다 내부 구조입니다.**

### 3.1 외형: Electron이 아니어도 측정할 수 있음
IntelliJ UI는 Swing(Java2D) 위에 JetBrains가 직접 만든 Look&Feel을 얹은 구조입니다. CSS는 없지만 컴포넌트 트리를 실행 중에 들여다볼 수 있어서, rscode가 CDP로 하던 일에 대응하는 수단이 있습니다.

| 수단 | 설명 | RSCode에서 대응하는 것 |
|---|---|---|
| UI Inspector | IntelliJ 내장 디버그 도구(internal mode에서 Ctrl+Alt+클릭). bounds, insets, 색, 폰트, 클래스명 표시 | `ref-dom` |
| Remote-Robot | JetBrains UI 테스트 프레임워크. 실행 중인 IDE의 Swing 트리를 HTTP와 XPath로 조회하고 클릭, 키 입력 전송 | `ref-dom` + `ui-pair` |
| Java agent / JMX | 직접 붙어서 컴포넌트 계층 덤프 | CDP |
| 원본 에셋 | 테마 `*.theme.json`(UI 키 기반), 아이콘은 SVG(New UI expui 아이콘). intellij-community는 Apache 2.0 | codicons, 테마 JSON |
| 스크린샷 픽셀 diff | 어떤 UI 프레임워크든 동일하게 가능 | `pixel-check` |

차이점은 하나입니다. 크기와 여백이 CSS 파일에 모여 있지 않고 Kotlin/Java 코드(`JBUI.insets(...)`, `JBUI.scale(...)`, LaF 기본값) 여기저기에 흩어져 있습니다. 그래서 정적으로 값을 뽑아내기가 VS Code보다 번거롭습니다. 그래도 런타임 측정과 diff로 메울 수 있는 수준입니다.

### 3.2 어려운 부분: 내부와 플러그인 구조
1. **플러그인이 같은 JVM 안에서 돕니다.** 플러그인이 플랫폼의 Java/Kotlin 클래스를 직접 호출하고 상속합니다. 경계가 되는 RPC 프로토콜이 없고, API 표면이 사실상 플랫폼 전체입니다. 플러그인을 살리려면 JVM을 내장해야 하는데, 그러면 Rust로 다시 짜는 의미가 크게 줄어듭니다.
2. **핵심 가치가 코어 안에 있습니다.** PSI, 인덱싱, 인스펙션, 리팩터링, Java 언어 지원 자체가 플랫폼 코드이고 규모가 수백만 줄입니다. VS Code는 에디터 셸과 서비스를 옮기면 됐지만, IntelliJ는 IDE의 두뇌를 통째로 다시 써야 합니다.
3. **언어 지원을 LSP로 대체하면 그건 이미 IntelliJ가 아닙니다.** IntelliJ를 쓰는 이유인 깊은 분석과 리팩터링 품질을 잃게 됩니다.

### 3.3 비교 요약
| | VS Code → Rust | IntelliJ → Rust |
|---|---|---|
| 외형 측정 | CDP, CSS | UI Inspector, Remote-Robot, 픽셀 diff (조금 더 번거로움) |
| 확장/플러그인 | 프로세스 분리와 RPC 덕분에 원본을 그대로 재사용 | 같은 JVM 안에서 돌아서 재사용 불가 |
| 코어 규모 | 셸과 서비스 위주 | PSI, 인덱스, 언어 분석까지 전부 |

### 3.4 현실적인 선택지
- **A. 외형과 UX만 IntelliJ처럼 만든 Rust 에디터.** 언어 기능은 LSP로 붙입니다. 구현은 쉽지만 IntelliJ 수준의 분석 기능은 포기해야 합니다.
- **B. 프런트엔드만 네이티브로 새로 만들고 백엔드는 기존 IntelliJ 엔진을 사용.** 분석 백엔드(JVM)를 별도 프로세스로 띄워 프로토콜로 통신합니다. JetBrains가 Fleet에서 시도한 방식과 비슷합니다. RSCode의 "UI는 네이티브, 확장 호스트는 원본" 전략을 IntelliJ에 적용한 형태에 가장 가깝습니다.

---

## 4. 외형만 가져오는 경우 (PSI, 인덱스, 플러그인, 실행 기능 모두 제외)

이 기능들을 모두 빼면 IntelliJ 코드베이스의 대부분이 사라집니다. 남는 건 **"IntelliJ처럼 생긴 텍스트 에디터 셸"**이고, 소수 인원으로도 해볼 만한 규모입니다.

| 영역 | 난이도 | 비고 |
|---|---|---|
| 메인 프레임 (툴바, 사이드 스트라이프, 상태바) | 낮음 | 박스, 아이콘, 텍스트만 맞추면 되고 측정과 diff가 쉬움 |
| 프로젝트 트리 | 낮음~중간 | 파일 시스템 읽기, 접기/펼치기, 선택 |
| 에디터 탭 | 낮음~중간 | 닫기 버튼, 드래그 정렬까지 하면 중간 |
| 툴 윈도우 도킹, 리사이즈 | 중간 | 드래그로 위치 바꾸기까지 하면 꽤 일이 많음 |
| 팝업 (Search Everywhere, 컨텍스트 메뉴) | 중간 | 모양은 쉽고, 포커스와 키보드 처리가 손이 많이 감 |
| 설정 다이얼로그 | 중간 | 껍데기만이면 쉽지만 항목이 많음 |
| **에디터 본체** | **높음** | 텍스트 버퍼, 커서, 다중 선택, undo/redo, 스크롤, 거터, 하이라이팅, 폰트 렌더링, **한글 IME** |

주의할 점:
- 아이콘과 코드는 Apache 2.0이라 써도 되지만, "IntelliJ"나 JetBrains 로고 같은 **상표는 쓰면 안 됩니다.** 이름은 따로 짓습니다.
- **Classic UI와 New UI 중 하나만** 고릅니다. 둘 다 하면 작업이 두 배입니다.
- 에셋: New UI 테마 JSON의 색 키와 SVG 아이콘은 intellij-community에서 가져옵니다. 폰트는 JetBrains Mono(OFL)와 Inter입니다.

---

## 5. RSCode의 에디터 엔진은 어떻게 만들어졌나

**gpui-component도, Zed의 에디터 crate도 쓰지 않았습니다.** 의존성은 GPUI 본체(gpui-fast, longbridge가 만든 Zed GPUI 포크로 Retained Mode 지원)뿐이고, 에디터 엔진은 VS Code의 `src/vs/editor` TypeScript 코드를 Rust로 한 파일씩 직접 옮겨서 만들었습니다.

| 요소 | RSCode 구현 | 원본 (VS Code) |
|---|---|---|
| 텍스트 버퍼 | `TextDocument.lines: Vec<String>`, 즉 그냥 줄 배열 | `textModel.ts` (원본은 piece tree) |
| 모델과 에디터 분리 | `TextModel`(버전 id, undo 스택, 편집 로그)과 `OpenEditor`(선택, 접기, 스크롤 등 뷰 상태) | `textModel.ts`, `codeEditorWidget` |
| 커서 이동/삭제 | `editor/cursor.rs` | `cursorMoveOperations.ts`, `cursorWordOperations.ts`, `cursorDeleteOperations.ts` |
| 편집 | `editor/edit.rs` (`execute_edits`). 모든 텍스트 변경이 여기를 거침 | — |
| Undo/Redo | `editor/edit_stack.rs`, `undo_redo.rs`. 파일 작업과 undo 순서를 공유 | `editStack.ts` |
| 다중 커서, 자동 닫기, 들여쓰기, 접기, 줄바꿈, 스니펫, 찾기 | `editor/` 아래 기능당 파일 하나, upstream 테스트도 함께 이식 | 각 contrib |
| 문법 하이라이팅 | 자체 `textmate` crate(Oniguruma)와 `treesitter` crate(wasm 문법) | vscode-textmate, tree-sitter |
| 화면 그리기 | `workbench/editor_view.rs` (약 4,000줄) | 에디터 view 레이어 |
| IME | GPUI의 `EntityInputHandler`로 조합 입력 처리 | — |

특징:
- `editor/` 폴더만 약 27,500줄이고, 뷰를 합치면 3만 줄이 넘습니다.
- 위치 단위가 다릅니다. 원본은 UTF-16 기준이고 1부터 세지만, RSCode는 char 기준이고 0부터 셉니다. 확장 호스트와 주고받을 때만 변환합니다.
- 성능 기준을 테스트로 걸어 두었습니다. 52,000줄 파일에서 타이핑 한 번이 p95 16ms 이하여야 하고, 에디터 스크롤 한 프레임이 8ms 이하여야 합니다.
- 에디터 모델은 대부분 GPUI를 import하지 않는 순수 Rust 코드입니다.

---

## 6. 구현 방식 비교: RSCode 방식 / gpui-component / RSCode 에디터만 추출

### 6.1 성능
| 항목 | RSCode 방식 | gpui-component |
|---|---|---|
| 텍스트 버퍼 | `Vec<String>` 줄 배열 | rope |
| 일반 파일 (~10만 줄) | 충분히 빠름 (성능 테스트로 강제) | 빠름 |
| 거대한 한 줄 (압축된 JSON 수 MB 등) | 약함. 한 글자 수정에도 긴 문자열을 다시 복사 | 강함 |
| 백그라운드 작업용 스냅샷 | 복사 비용이 있음 | rope는 복제가 싸서 유리 |
| 렌더링 | gpui-fast Retained Mode: 바뀐 뷰만 다시 그림. 유휴 CPU 0% | 상위 GPUI 기반 |

- 버퍼 자료구조는 일반적인 코드 파일에서는 체감 차이가 거의 없습니다. 에디터 성능은 대부분 **보이는 줄만 그리기, 텍스트 shaping 캐시, 증분 토큰화**에서 결정되고, 이건 양쪽 다 갖추고 있습니다.
- 렌더링은 Retained Mode 덕분에 RSCode 쪽이 유리할 가능성이 있습니다.
- 필요해지면 나중에 `Vec<String>` 버퍼를 `ropey`로 바꿀 수 있습니다.

### 6.2 RSCode 에디터 엔진만 떼어오기: 현실적임
- **라이선스는 Apache 2.0**이라 가져다 써도 됩니다. NOTICE 파일과 출처 표기만 지키면 됩니다.
- **`editor/` 폴더의 파일 중 GPUI를 import하는 건 1개뿐**입니다. 버퍼, 커서, 편집, undo, 접기, 줄바꿈 같은 핵심 로직이 UI와 분리되어 있습니다.
- 대신 내부 의존성이 있습니다: `languages`, `syntax`(textmate/tree-sitter), `brackets`, `undo_redo`, `config` crate. 또 `editor.rs` 안에 diff/merge 에디터나 에디터 그룹 같은 워크벤치 관련 코드가 섞여 있습니다. 그래서 그대로 복사하는 수준이 아니라 **필요 없는 부분을 걷어내는 작업**이 필요합니다.
- 화면 그리는 부분(`editor_view.rs`)은 IntelliJ 모양으로 새로 짜야 하므로 가져올 이유가 적습니다.
- 동작이 VS Code식이라는 점은 알아 둡니다. 단어 단위 이동, 자동 닫기 같은 세부 동작이 IntelliJ와 미묘하게 다릅니다. 외형만 가져오는 프로젝트라면 크게 문제되지 않습니다.

### 6.3 목표별 추천
| 목표 | 추천 방식 |
|---|---|
| 빨리 돌아가는 걸 보고 싶다 / GPUI 학습 | gpui-component로 전부 구현 |
| **에디터 품질도 제대로 가져가고 싶다** | **RSCode 에디터 모델 추출 + 에디터 뷰와 셸은 직접 구현** |
| 처음부터 끝까지 직접 설계하고 싶다 | 직접 구현하되 RSCode는 참고서로 활용 |

---

## 7. 결정: RSCode 에디터 모델 추출 + IntelliJ 외형의 셸 직접 구현

목적은 "내가 쓰고 싶은 에디터를 만드는 것"이고, 설계와 구현은 대부분 LLM 에이전트가 맡습니다.

### 7.1 구성
1. **에디터 모델**: RSCode의 `native/crates/app/src/editor/`를 별도 crate로 떼어냅니다. 검증된 커서와 편집 로직, upstream에서 이식한 테스트, 성능 기준이 함께 딸려옵니다.
2. **에디터 뷰와 셸(툴 윈도우, 트리, 탭, 상태바)**: GPUI로 직접 만듭니다. IntelliJ와 픽셀 단위로 맞추려면 gpui-component의 기본 스타일을 덮어쓰는 것보다 직접 그리는 쪽이 편할 때가 많습니다. 버튼, 스크롤바 같은 작은 위젯만 gpui-component에서 골라 씁니다.
3. **검증 방식**: RSCode에서 그대로 가져옵니다. 레퍼런스 앱(IntelliJ CE)에서 UI Inspector나 Remote-Robot으로 크기를 측정하고, 같은 상태의 스크린샷을 픽셀 diff하는 루프입니다.
4. **GPUI 버전**: 에디터 모델에는 GPUI가 들어 있지 않으니, 셸을 gpui-fast 위에 올릴지 상위 GPUI 위에 올릴지는 따로 정하면 됩니다.

### 7.2 LLM 주도 개발에서 이 방식이 맞는 이유
- RSCode 자체가 AI 에이전트로 만들어졌고, 그게 가능했던 건 **정답(원본)과 자동 검증 루프(테스트, 픽셀 diff)**가 있었기 때문입니다.
- 에디터 모델을 가져오면 **upstream에서 이식한 테스트가 같이 딸려옵니다.** LLM이 코드를 고쳐도 회귀를 바로 잡아낼 수 있습니다.
- 외형도 "IntelliJ 스크린샷과 diff가 0에 가까워질 때까지"라는 명확한 목표가 생겨서, LLM에게 판단을 맡기지 않고 기계적으로 수렴시킬 수 있습니다.
- 반대로 처음부터 설계하게 하면 정답도 테스트도 없어서, LLM이 그럴듯하지만 미묘하게 틀린 커서와 편집 동작을 만들기 쉽습니다.

### 7.3 MVP 범위
1. 메인 프레임, 프로젝트 트리, 에디터 탭, 상태바 (정적인 모양 맞추기)
2. 추출한 에디터 모델 위에 IntelliJ 스타일 에디터 뷰: 열기, 편집, 저장, 하이라이팅, 한글 IME
3. 테마는 하나만 (Darcula 또는 New UI Dark)
4. 그다음에 툴 윈도우 리사이즈, Search Everywhere 팝업 추가

### 7.4 다음 할 일
- RSCode `editor/`의 의존성을 따라가서 GPUI 없이 빌드되는 최소 crate로 뽑아낼 수 있는지 확인
- IntelliJ CE에서 UI Inspector / Remote-Robot으로 측정하고 스크린샷을 diff하는 도구 준비
- 프로젝트 이름 정하기 (JetBrains 상표 사용 불가)
