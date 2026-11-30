# LightJet LaTeX 플러그인 계획

상태: **계획 확정 (2026-11-30).** 아직 구현하지 않았습니다. 다음은 단계 1입니다.
모듈: `plugins/lightjet-latex/` (`com.lightjet.latex`). T3 플러그인(`plugins/lightjet-t3code/`)처럼 `IdeaCommunityProperties.kt`의 `bundledPluginModules`에 넣습니다.

## 목표

- 내 Mac에 설치된 TeX로 컴파일해서 Overleaf보다 빠르게 합니다.
- Settings에서 쓸 컴파일러를 고릅니다.
- PDF는 LightJet 안에서 JCEF로 봅니다.
- 폴더 하나(루트) 안에 PDF 프로젝트를 여러 개 둡니다.
- 에디터와 PDF를 더블클릭으로 오갑니다(SyncTeX).
- 에디터에서 수식을 편집하면 커서 위에 바로 그려지고, 오류에는 빨간 밑줄이 그어집니다.
- 입력하는 동안 미리보기가 바뀌는 live rendering을 붙입니다.
- CPU와 메모리를 적게 씁니다.

## 이 Mac의 환경 (2026-11-30)

| 항목 | 내용 |
| --- | --- |
| TeX Live 2026 (MacTeX Basic) | `/Library/TeX/texbin`에 `pdflatex`, `xelatex`, `lualatex`, `latexmk`, `synctex`, `bibtex`, `biber`가 있습니다. 이 폴더는 PATH에 없고 GUI 앱은 PATH를 물려받지 않으므로, 플러그인이 직접 찾습니다. |
| Tectonic 0.17.0 | `/opt/homebrew/bin/tectonic` |
| 문법 색상 | TextMate의 `latex` 번들(`plugins/textmate/lib/bundles/latex`)을 씁니다. |
| JCEF | T3 플러그인과 같은 모드(프로세스 안, `setOffScreenRendering(false)`)를 씁니다. |

## 1. 컴파일러

| 설정 값 | 명령 |
| --- | --- |
| `tectonic` (기본값) | `tectonic -X compile --synctex -k -o <out> <main>` |
| `latexmk-pdflatex` | `latexmk -pdf -synctex=1 -interaction=nonstopmode -file-line-error -outdir=<out> <main>` |
| `latexmk-xelatex` | `latexmk -xelatex …` (나머지 옵션 같음) |
| `latexmk-lualatex` | `latexmk -lualatex …` (나머지 옵션 같음) |

- 찾는 순서: 설정에 직접 적은 경로 → `/Library/TeX/texbin` → `/opt/homebrew/bin` → `/usr/local/bin` → 로그인 셸의 PATH.
- 고르는 순서: 메인 파일의 `% !TEX program = …` 주석 → 프로젝트 설정(`latex.json`) → 앱 기본값.
- **Settings > Tools > LaTeX**(앱 전체): 기본 컴파일러, 찾은 도구와 버전, 도구 경로 직접 지정, 저장할 때 컴파일(기본 켬), 더블클릭 동기화(기본 켬), live rendering(기본 끔), 다크 테마 페이지 색 뒤집기(기본 끔), 추가 인자.
- Run Configuration은 쓰지 않습니다. `GeneralCommandLine` + `OSProcessHandler`로 직접 실행합니다. 로그는 LaTeX 도구 창에, 오류(파일:줄)는 Problems와 에디터 밑줄로 보냅니다.
- 프로젝트당 컴파일은 한 번에 하나입니다. 컴파일 중에 새 요청이 오면 돌던 것을 취소하고 새로 시작합니다.

## 2. 프로젝트 구조

루트 폴더 하나에 PDF 프로젝트가 여러 개 있습니다. 자동으로 찾고, 설정으로 고칩니다.

```
papers/                      ← LightJet으로 여는 폴더 (루트)
  .lightjet/latex.json       ← 고친 것만 저장
  thesis/
    main.tex                 ← \documentclass  → 프로젝트 "thesis"
    chapters/intro.tex       ← main.tex가 \input
  cv/cv.tex                  ← 프로젝트 "cv"
  slides/2026-ml.tex         ← 프로젝트 "2026-ml"
  shared/macros.tex          ← 여러 프로젝트가 \input
```

- **메인 파일:** `\documentclass`가 있는 `.tex`입니다. 메인 파일 하나가 PDF 프로젝트 하나입니다. 이름은 파일 이름, 메인 파일이 `main.tex`이면 폴더 이름입니다.
- **포함 관계:** 메인 파일에서 `\input`, `\include`, `\subfile`, `\includegraphics`, `\bibliography`, `\addbibresource`를 따라가 어떤 파일이 어떤 프로젝트에 쓰이는지 그래프를 만듭니다. 자식 파일의 `% !TEX root = …` 주석도 읽습니다.
- **subfiles:** 다른 메인 파일이 `\subfile`로 부르는 파일은 `\documentclass`가 있어도 자식으로 봅니다.
- **공유 파일:** 여러 프로젝트가 쓰는 파일을 저장하면, 그중 마지막으로 미리보기를 본 프로젝트를 컴파일합니다.
- **고치기:** LaTeX 도구 창과 Settings의 프로젝트 목록에서 이름 바꾸기, 컴파일러 바꾸기, 숨기기, 메인 파일 직접 추가를 합니다. 고친 프로젝트만 `latex.json`에 저장하고, 나머지는 계속 자동으로 찾습니다.
- **다시 찾기:** 프로젝트를 열 때 한 번 전체를 훑습니다. 그 뒤로는 VFS 변경 이벤트로 바뀐 `.tex`만 다시 읽습니다. IntelliJ 인덱스는 쓰지 않습니다.
- **출력 폴더:** `<메인 파일 폴더>/out/`. `.aux`, `.log`, `.synctex.gz`, PDF가 여기에 생깁니다.

`<루트>/.lightjet/latex.json` (폴더와 함께 Git에 넣습니다):

```json
{
  "projects": [
    { "main": "thesis/main.tex", "name": "Thesis", "compiler": "latexmk-xelatex" },
    { "main": "scratch/test.tex", "ignore": true }
  ]
}
```

## 3. 화면

### LaTeX 도구 창

왼쪽 막대에 둡니다. T3 도구 창의 스레드 목록과 같은 Swing 목록입니다.
줄마다 프로젝트 이름, 마지막 컴파일 결과(성공 / 오류 개수 / 걸린 시간)가 있고, 컴파일, 미리보기 열기, 로그 보기 동작이 있습니다.

### PDF 미리보기 탭

- PDF 프로젝트마다 에디터 탭 하나입니다(`Thesis.pdf` 같은 가상 파일). 어떤 챕터 파일을 편집해도 그 파일이 속한 프로젝트의 탭으로 갑니다.
- "Open Preview to the Side"는 에디터를 오른쪽으로 나누고 그곳에 미리보기 탭을 엽니다.
- 탭 안은 JCEF + **pdf.js**(플러그인에 넣음, Apache 2.0)입니다. PDF 바이트는 JCEF 리소스 핸들러로 `lightjet-latex://<프로젝트>/<버전>.pdf` 주소에서 줍니다.
- 다크 테마 페이지 색 뒤집기는 설정에 두고, 기본은 끕니다(PDF를 원래 색으로 보여 줌).

### 컴파일과 화면을 나누는 구조

```
트리거 (수동 / 저장 / 입력 멈춤)
   → 컴파일 큐 (프로젝트당 하나, 새 요청이 오면 이전 것 취소)
   → 결과 { pdf, log, synctex, 버전 번호 }
   → 미리보기.show(pdf, 버전)       → 오류는 Problems와 에디터 밑줄로
```

미리보기는 "새 PDF가 왔다"만 압니다. 저장 때문인지 입력 중 컴파일 때문인지는 모릅니다. 그래서 live rendering은 트리거 하나를 더하는 일입니다.

pdf.js 쪽이 처음부터 갖출 것:

1. **두 겹 교체:** 새 PDF의 보이는 페이지를 보이지 않는 층에 먼저 그리고, 다 그려지면 바꿉니다. 바꾼 뒤 이전 문서는 `destroy()`합니다.
2. **보던 위치 유지:** 페이지, 페이지 안 위치, 배율을 기억해서 새 PDF에서 그대로 돌아갑니다.
3. **오래된 결과 버리기:** 버전 번호가 지금보다 작은 결과는 그리지 않습니다.
4. **Kotlin ↔ JS 메시지(`JBCefJSQuery`):** `show(pdf, 버전)`, `scrollTo(page, box)`, `doubleClicked(page, x, y, word)`, `theme`.
5. **겹쳐 그리는 층:** SyncTeX 위치 표시를 PDF 위에 그립니다.

## 4. 더블클릭 동기화 (SyncTeX)

**에디터 → PDF.** `.tex`에서 텍스트를 더블클릭하면 PDF에서 그 줄이 있는 곳으로 스크롤하고, 그 자리를 1초쯤 표시합니다.

- 프로젝트에 속한 `.tex` 에디터에 `EditorMouseListener`를 붙여 `clickCount == 2`일 때 동작합니다. 단어 선택은 원래대로 됩니다.
- `synctex view -i 줄:열:파일 -o 파일.pdf`를 EDT 밖에서 돌리고, 결과의 페이지와 상자로 `scrollTo`를 보냅니다.
- 미리보기 탭이 닫혀 있으면 오른쪽에 나눠서 엽니다. 포커스는 에디터에 남습니다.
- PDF가 아직 없으면 먼저 컴파일하고, 끝나면 스크롤합니다.

**PDF → 에디터.** PDF의 텍스트를 더블클릭하면 그 텍스트가 나온 소스 파일의 그 줄로 갑니다.

- pdf.js가 `dblclick` 좌표를 PDF 좌표(페이지 왼쪽 위 기준, bp)로 바꾸고, 선택된 단어와 함께 보냅니다.
- `synctex edit -o 페이지:x:y:파일.pdf`로 파일과 줄을 얻고, 그 줄에서 단어를 찾아 커서를 둡니다. 못 찾으면 줄 맨 앞에 둡니다.
- 파일이 닫혀 있으면 엽니다. 미리보기가 없는 쪽 분할 창에 열어서 PDF를 가리지 않습니다. 줄은 화면 가운데로 오고 잠깐 강조됩니다.
- 루트 밖의 파일(TeX 배포판의 `.sty`, `.cls`)이면 이동하지 않고 상태 표시줄에 알립니다.

**그 밖에**

- 더블클릭과 같은 일을 하는 "Show in PDF" / "Show in Source" 동작을 둡니다(단축키는 Keymap에서).
- 위치는 마지막 컴파일 기준입니다. 저장하지 않고 많이 고쳤다면 줄이 조금 어긋날 수 있습니다. live rendering을 켜면 거의 없어집니다.
- `synctex` 명령은 TeX Live 것을 씁니다. TeX Live 없이 Tectonic만 있는 Mac을 위해 `.synctex.gz`를 직접 읽는 파서를 둡니다. 단계 4를 시작할 때 Tectonic이 synctex에 쓰는 파일 경로 형식부터 확인합니다.

## 5. live rendering

지금 있는 컴파일러로 합니다. 컴파일러를 새로 만들지 않습니다.

- 입력이 0.5초 멈추면, 저장하지 않은 에디터 내용을 `out/live/`에 쓰고 TeX를 **한 번만** 돌립니다. 참고문헌과 목차는 마지막 전체 컴파일의 `.aux`를 씁니다.
  - Tectonic: `tectonic -X compile --synctex -r 0 -k -o out/live <main>`
  - TeX Live: 프리앰블을 미리 구운 `.fmt`(`mylatexformat`)와 함께 엔진 한 번. 프리앰블이 바뀌면 `.fmt`를 다시 굽습니다.
- 저장할 때는 전과 같이 전체 컴파일을 합니다.
- 입력 중 오류가 나면 미리보기는 마지막으로 성공한 PDF를 그대로 두고, 오류만 표시합니다.
- LightJet 창이 포커스를 잃으면 멈춥니다.

### 측정 (2026-11-30, 60개 절 + 수식 + TikZ가 있는 샘플, 두 번째 실행부터)

| 방법 | 시간 |
| --- | --- |
| Tectonic 전체 컴파일 | 0.9–1.0초 |
| Tectonic 한 번만 (`-r 0 -k`) | 0.40초 |
| pdfLaTeX 한 번 | 0.45–0.50초 |
| pdfLaTeX 한 번 + 미리 구운 프리앰블 | 0.23초 |
| XeLaTeX 한 번 | 0.51초 |

- 짧은 문서는 0.5초 멈춤 + 0.2–0.4초 컴파일로 1초 안에 미리보기가 바뀝니다.
- TeX는 매번 문서 전체를 다시 조판하므로, 시간은 문서 길이에 비례합니다. 단계 5에서 100쪽 이상 문서로 다시 잽니다.
- 긴 문서가 느리면 live 컴파일에 지금 편집 중인 챕터만 `\includeonly`로 넣습니다(쪽 번호는 마지막 전체 컴파일 기준).
- **TeXpresso 방식은 나중에.** TeX 엔진을 중간 지점에서 멈춰 두고 바뀐 곳부터 다시 돌리는 방식입니다. 개발이 다 끝난 뒤 사용자가 live rendering을 써 보고 느리다고 하면 그때 다시 논의합니다. 그 전에는 만들지 않습니다.
- TeX와 맞는 컴파일러를 처음부터 새로 만드는 일은 하지 않습니다. LaTeX 패키지는 TeX 엔진의 동작에 그대로 기대고 있어서, 새로 만들면 패키지 호환이 깨집니다.

## 5-1. 에디터 수식 미리보기 (사용자 요청, 2026-11-30)

Overleaf처럼, 에디터에서 수식을 편집하는 동안 커서 위에 수식이 바로 그려집니다. 수식에 오류가 있으면 빨간 밑줄을 긋고 이유를 보여 줍니다.

- **그리는 것:** KaTeX(MIT, 플러그인에 넣음). 앱 전체에서 작은 JCEF 브라우저 **하나**를 같이 씁니다. 처음 수식에 들어갈 때 만들고, LaTeX 파일 에디터가 하나도 없으면 dispose합니다.
  - 이 브라우저에는 입력이 없으므로 오프스크린 렌더링(OSR)을 씁니다. 그래야 팝업 안에서 겹침 순서 문제가 없습니다. 한글 입력 문제는 입력을 받는 화면에서만 생깁니다.
- **수식 영역:** `$…$`, `$$…$$`, `\(…\)`, `\[…\]`, 그리고 `equation`, `align`, `gather`, `multline`, `eqnarray`, `math`, `displaymath` 환경(별표 포함). `\$`와 `%` 주석은 건너뜁니다. 파일 전체가 아니라 커서가 있는 문단부터 훑습니다.
- **팝업:** 커서가 수식 안에 있으면 그 줄 위에 뜹니다. 입력할 때마다 다시 그립니다(문서 변경 이벤트에 짧은 디바운스, 도는 타이머 없음). 커서가 수식을 나가거나 Esc를 누르거나 에디터가 포커스를 잃으면 닫힙니다. 포커스를 가져가지 않습니다. 색은 에디터 글자색과 배경을 따릅니다. Settings에서 끌 수 있습니다(기본 켬).
- **매크로:** 프로젝트 파일의 `\newcommand`, `\renewcommand`, `\def`, `\DeclareMathOperator`를 모아 KaTeX `macros`로 넘깁니다.
- **오류 표시:** 열린 파일의 수식 영역을 KaTeX로 검사합니다(바뀐 수식만).
  - 괄호 짝, 잘못된 `^`/`_`, 닫히지 않은 환경 같은 확실한 문법 오류는 KaTeX가 알려 준 위치에 **빨간 물결 밑줄**을 긋습니다. 마우스를 올리거나 팝업 아래쪽에서 이유를 봅니다.
  - KaTeX가 모르는 명령(`Undefined control sequence`)은 패키지가 정의했을 수 있으므로 오류로 보지 않고, 팝업에만 "미리보기 불가: \명령"으로 알립니다.
  - 실제 컴파일에서 난 오류는 지금처럼 Problems와 에디터 밑줄로 따로 나옵니다.

## 6. CPU와 메모리

| 원인 | 막는 방법 |
| --- | --- |
| 입력할 때마다 컴파일 | 컴파일은 프로젝트당 하나, 새 요청이 오면 이전 것 취소. live rendering은 기본으로 끄고, 창이 포커스를 잃으면 멈춥니다. |
| 브라우저 여러 개 | 미리보기 탭 하나에 브라우저 하나. 탭을 닫으면 바로 dispose합니다. 미리 띄워 두는 브라우저는 없습니다. |
| PDF 전체 그리기 | 보이는 페이지와 앞뒤 한 장만 그리고, 멀어진 페이지의 canvas는 지웁니다. canvas 크기에 상한(`maxCanvasPixels`)을 둡니다. |
| 두 겹 교체 | 새 PDF는 보이는 페이지만 미리 그리고, 바꾼 뒤 이전 문서를 놓아 줍니다. |
| 폴더 다시 훑기 | 처음 한 번만 전체를 보고, 그 뒤로는 바뀐 `.tex`만 읽습니다. |
| 큰 로그 | 줄 단위로 읽고, 화면에는 마지막 몇천 줄만 둡니다. |
| 가만히 있어도 도는 작업 | 타이머가 없습니다. 저장, 입력, 클릭이 있을 때만 일합니다. |

목표(단계 3과 5가 끝날 때 Activity Monitor로 LightJet, JCEF helper, TeX 프로세스를 잽니다):

- 미리보기를 연 채로 가만히 있을 때 CPU 거의 0%.
- 미리보기 탭 하나가 더하는 메모리 300MB 이하.
- 컴파일 중 CPU는 TeX 프로세스가 쓰고, 끝나면 내려옵니다.

목표를 넘으면 다음 단계로 가지 않고 먼저 고칩니다. 잰 값은 이 문서에 적습니다.

## 7. 단계

| 단계 | 내용 | 확인 |
| --- | --- | --- |
| 1 | 모듈, 컴파일러 찾기, Settings > Tools > LaTeX, 메인 파일 하나를 수동으로 컴파일하고 로그 보기 | TeX Live와 Tectonic을 둘 다 찾고, 샘플이 컴파일됨 |
| 2 | 프로젝트 자동 감지, `latex.json`, LaTeX 도구 창, 저장할 때 컴파일, 오류를 Problems에 | 프로젝트 3개와 공유 파일 1개가 있는 샘플 폴더 |
| 3 | pdf.js 미리보기 탭, 두 겹 교체, 위치 유지, 다크 테마 색 뒤집기(기본 끔) | 저장하면 깜빡임 없이 바뀌고 보던 곳에 머묾. CPU/메모리 측정 |
| 4 | 더블클릭 동기화 양방향, 닫힌 파일과 미리보기 열기 | 챕터 파일 더블클릭 → PDF 위치. PDF 더블클릭 → 닫혀 있던 챕터 파일이 열리고 그 줄로 감 |
| 5 | live rendering | 짧은 문서는 1초 안에 바뀜. 100쪽 이상 문서의 시간 측정. CPU/메모리 측정 |
| 6 | 에디터 수식 미리보기와 수식 오류 밑줄 | `$…$`에서 입력하면 커서 위에 바로 그려짐. `\frac{a}{` 같은 오류에 빨간 밑줄과 이유. 수식 브라우저가 더하는 메모리 측정 |

- 각 단계가 끝나면 Dev 빌드를 설치하고, `docs/lightjet-checklists/latex.md`의 해당 칸을 사용자가 확인합니다.
- 사용자에게 보이는 문자열은 `resources/messages/LatexBundle.properties`에 둡니다.

## 8. 작업 나누기

구현은 Codex 하위 세션이 하고, 리드(Claude)가 나누고, 검토하고, 병합하고, 빌드와 설치를 합니다. LaTeX 작업은 기능 브랜치 `lightjet-latex/dev`(`lightjet-dev`에서 땀)에서 합니다. 하위 세션마다 worktree 하나와 `lightjet-latex/dev`에서 딴 브랜치 `lightjet-latex/<작업 id>`(예: `lightjet-latex/l1`)를 쓰고, 리드가 `lightjet-latex/dev`에 병합합니다. 기능이 끝나면 `lightjet-latex/dev`를 `lightjet-dev`에 병합합니다.
같은 파일을 두 세션이 동시에 고치지 않습니다. `plugin.xml`은 한 번에 한 세션만 고치고, 다른 세션은 넣을 내용을 보고에 적어 리드가 병합할 때 넣습니다.

| 작업 | 내용 | 먼저 끝나야 하는 것 |
| --- | --- | --- |
| L1 | 모듈 뼈대와 번들 등록, 컴파일러 찾기, Settings > Tools > LaTeX, 수동 컴파일과 로그 (단계 1) | 없음 |
| L2 | pdf.js 뷰어 웹 페이지만(HTML/JS, Kotlin 없음): 두 겹 교체, 위치 유지, 메시지 규약, 더블클릭 좌표, 겹쳐 그리는 층 | 없음 (L1과 병렬) |
| L3 | 프로젝트 감지, `latex.json`, LaTeX 도구 창, 저장할 때 컴파일, Problems (단계 2) | L1 |
| L4 | 미리보기 에디터 탭(JCEF + 리소스 핸들러)에 L2 뷰어 붙이기 (단계 3) | L1, L2 (L3과 병렬) |
| L5 | SyncTeX 더블클릭 양방향과 `.synctex.gz` 파서 (단계 4) | L3, L4 |
| L6 | live rendering (단계 5) | L5 |
| L7 | KaTeX 수식 페이지만(HTML/JS): 그리기, 크기 보고, 오류 위치, 여러 수식 한 번에 검사 | 없음 (지금 병렬) |
| L8 | 수식 영역 찾기, 팝업, 오류 밑줄, 매크로 모으기 (단계 6) | L1, L7 (L3과 병렬, 매크로 모으기는 L3의 그래프를 씀) |
