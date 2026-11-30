# LaTeX 플러그인 확인 목록

계획: `docs/lightjet-latex-plugin.md`. 각 단계는 LightJet Dev에서 확인합니다.

## 단계 1: 모듈, 컴파일러, 설정, 수동 컴파일 (2026-11-30 설치)

준비: `.tex` 파일이 있는 폴더를 LightJet Dev로 엽니다. 없으면 아무 폴더에 `test.tex`를 만듭니다.

```tex
\documentclass{article}
\begin{document}
Hello $x^2$.
\end{document}
```

- [ ] **Settings > Tools > LaTeX**가 있습니다.
  - [ ] 기본 컴파일러가 Tectonic입니다. 목록에 pdfLaTeX / XeLaTeX / LuaLaTeX (latexmk)가 있습니다.
  - [ ] Tectonic과 latexmk가 찾은 경로와 버전과 함께 나옵니다(`/opt/homebrew/bin/tectonic` 0.17.0, `/Library/TeX/texbin/latexmk`).
  - [ ] "Detect again"을 눌러도 멈추지 않습니다.
  - [ ] 저장할 때 컴파일, 더블클릭 동기화는 켜져 있고, live rendering, 다크 테마 색 뒤집기는 꺼져 있습니다. (아직 동작은 없습니다. 이후 단계에서 붙습니다.)
- [ ] `test.tex` 에디터에서 오른쪽 클릭 → **Compile LaTeX**.
  - [ ] 왼쪽 막대의 **LaTeX** 도구 창에 로그가 나오고, 끝에 "Compiled test.tex in … s"가 나옵니다.
  - [ ] `test.tex` 옆에 `out/test.pdf`와 `out/test.synctex.gz`가 생깁니다.
- [ ] 첫 줄에 `% !TEX program = xelatex`를 넣고 다시 컴파일하면 로그에 latexmk/xelatex가 보입니다.
- [ ] `\end{document}`를 지우고 컴파일하면 실패 알림이 뜨고, "Open LaTeX Log"로 도구 창이 열립니다.
- [ ] 컴파일 버튼을 빠르게 여러 번 눌러도 컴파일이 하나만 돌고, 끝나면 CPU가 다시 0% 근처로 내려옵니다(활동 모니터).

아직 없는 것: 프로젝트 목록, 저장할 때 컴파일, Problems의 오류, PDF 미리보기, 수식 미리보기. 다음 단계에서 들어옵니다.

## 단계 2: 프로젝트, 저장할 때 컴파일, 오류 표시, 수식 미리보기 (2026-11-30 설치)

준비: 폴더 하나에 문서를 두 개 이상 둡니다. 예:

```
papers/
  thesis/main.tex          ← \documentclass, \input{chapters/intro}
  thesis/chapters/intro.tex
  cv/cv.tex                ← \documentclass
```

**프로젝트**
- [ ] LaTeX 도구 창에 "thesis"와 "cv" 두 줄이 나옵니다. `intro.tex`는 프로젝트로 나오지 않습니다.
- [ ] 줄에서 이름 바꾸기, 컴파일러 바꾸기, 숨기기를 하면 `papers/.lightjet/latex.json`이 생기고 바꾼 것만 들어갑니다. "Show Hidden"으로 숨긴 것을 다시 볼 수 있습니다.
- [ ] "Add Main File..."로 `\documentclass` 없는 파일도 추가됩니다.
- [ ] Settings > Tools > LaTeX > **Projects**에 같은 목록이 표로 나옵니다.
- [ ] 새 `.tex`(`\documentclass` 있음)를 만들면 몇 초 안에 목록에 생깁니다. 지우면 사라집니다.

**저장할 때 컴파일**
- [ ] `intro.tex`를 고치고 저장(Cmd+S)하면 thesis가 컴파일됩니다. 줄에 결과와 걸린 시간이 나옵니다.
- [ ] Settings에서 "Compile on save"를 끄면 저장해도 컴파일하지 않습니다.

**컴파일 오류**
- [ ] `intro.tex`에 `\foo`를 넣고 저장하면 그 줄에 빨간 밑줄, 마우스를 올리면 이유가 나옵니다.
- [ ] Problems 창과 도구 창에 오류가 나오고, 더블클릭하면 그 파일 그 줄로 갑니다.
- [ ] 고치고 다시 저장하면 밑줄과 오류가 사라집니다.

**수식 미리보기**
- [ ] `$x^2 + \alpha$` 안에 커서를 두면 그 줄 위에 수식이 그려진 작은 창이 뜹니다. 입력하는 대로 바로 바뀝니다.
- [ ] `$$…$$`, `\[…\]`, `\begin{align}…\end{align}`에서도 뜹니다.
- [ ] 창이 떠 있어도 타이핑과 한글 입력이 그대로 됩니다(포커스를 가져가지 않음).
- [ ] 커서가 수식 밖으로 나가거나 Esc를 누르면 닫힙니다. 창이 없을 때 Esc는 원래대로 동작합니다.
- [ ] `$\frac{a}{$`처럼 쓰면 빨간 물결 밑줄과 이유가 나오고, 미리보기 창은 마지막으로 맞던 수식을 흐리게 보여 줍니다.
- [ ] `$\foo + 1$`(모르는 명령)은 밑줄 없이 "Preview unavailable: \foo"만 나옵니다.
- [ ] 프리앰블에 `\newcommand{\R}{\mathbb{R}}`를 두면 `$\R^n$`이 제대로 그려집니다.
- [ ] Settings의 "Show math previews and syntax errors in the editor"를 끄면 창과 밑줄이 모두 사라집니다.
- [ ] 다크 테마에서 창의 글자/배경 색이 에디터와 맞습니다.
- [ ] `.tex` 에디터를 모두 닫은 뒤 활동 모니터에서 LightJet Dev의 CPU가 0% 근처입니다.

알려진 것: KaTeX가 `multline`, `eqnarray`, `flalign` 환경을 모르므로 그 안에서는 미리보기 불가로 나오고 밑줄도 없습니다.
아직 없는 것: PDF 미리보기 탭(단계 3), 더블클릭 이동, live rendering.

## 단계 3: PDF 미리보기 탭 (2026-11-30 설치)

준비: 단계 2의 `papers/` 폴더를 그대로 씁니다.

- [ ] `main.tex` 에디터에서 오른쪽 클릭 → **Open LaTeX Preview**를 누르면 `thesis.pdf` 탭이 열리고 PDF가 보입니다.
- [ ] **Open LaTeX Preview to the Side**를 누르면 오른쪽에 나눠서 열리고, 커서는 원래 에디터에 남습니다. 다시 눌러도 창이 더 생기지 않고 같은 쪽을 씁니다.
- [ ] `intro.tex`(다른 파일)에서 열어도 thesis 미리보기가 열립니다.
- [ ] 고치고 저장하면 컴파일 뒤 PDF가 흰 화면 깜빡임 없이 새 것으로 바뀌고, 보던 위치가 유지됩니다.
- [ ] LaTeX 도구 창의 프로젝트 줄에서 **Open Preview** 버튼으로도 열립니다.
- [ ] 아직 PDF가 없는 프로젝트(`out/`을 지운 cv 등)를 열면 먼저 컴파일하고, 끝나면 PDF가 보입니다.
- [ ] 라이트 ↔ 다크 테마를 바꾸면 미리보기 바탕색이 따라 바뀝니다. 페이지 색은 그대로입니다.
- [ ] Settings에서 다크 테마 색 뒤집기를 켜면 다크 테마에서 페이지가 어둡게 뒤집히고, 끄면 돌아옵니다(미리보기를 다시 열지 않아도).
- [ ] 미리보기 탭을 보고 나서 `intro.tex`(둘 이상 프로젝트가 쓰는 파일이면)를 저장하면 마지막으로 본 프로젝트가 컴파일됩니다.
- [ ] 탭을 닫았다가 다시 열면 PDF가 다시 보입니다.
- [ ] 깨진 PDF일 때(`out/main.pdf` 내용을 지우고 다시 열기) 위에 빨간 띠로 오류가 나옵니다.
- [ ] 큰 PDF(수십 쪽)를 열고 스크롤해도 끊기지 않습니다. 탭을 닫으면 활동 모니터에서 메모리가 다시 내려가고 CPU는 0% 근처입니다.

아직 없는 것: 더블클릭 이동(SyncTeX), live rendering.

## 단계 4: 분할 에디터, 툴바와 로그, 저장 위치 이동 (2026-11-30 설치)

준비: 설정 위치가 바뀌었으므로 Settings → LaTeX에서 컴파일러를 다시 XeLaTeX(또는 Tectonic)로 고릅니다. `~/info/out`, `~/info/.lightjet`은 지웠습니다.

**저장 위치**
- [ ] 컴파일해도 `~/info` 안에 `out/`이나 `.lightjet/`이 다시 생기지 않습니다.
- [ ] Settings → LaTeX → Projects에서 파일별 컴파일러를 바꾸고 IDE를 다시 켜도 그대로입니다.
- [ ] Projects 표에 Name, Main File, Compiler Override만 있고 Hide는 없습니다.

**분할 에디터 (도구 창 없음)**
- [ ] 왼쪽에 LaTeX 도구 창이 더 이상 없습니다.
- [ ] `.tex`를 열면 오른쪽 위에 Markdown처럼 버튼 3개(코드만 / 나눠 보기 / 미리보기만)가 있고 바꿀 수 있습니다.
- [ ] 코드만 보기로 열었을 때는 PDF 뷰어가 만들어지지 않습니다(활동 모니터에서 메모리가 늘지 않음). 나눠 보기로 바꾸면 PDF가 나옵니다.
- [ ] 탭을 닫고 다시 열면 마지막 보기 방식이 유지됩니다.
- [ ] 오른쪽 클릭 메뉴에 **Compile LaTeX**가 있습니다.

**한글, 수식 창**
- [ ] `~/info/08_Ch06_notes.tex`의 한글이 미리보기에 제대로 나옵니다.
- [ ] 수식 미리보기 창이 수식을 길게 쓸수록 넓어져서 잘리지 않습니다.

**미리보기 툴바**
- [ ] **Recompile**을 누르면 "Compiling…"과 빙글이가 나오고, 끝나면 PDF가 바뀌고 원래대로 돌아옵니다.
- [ ] Recompile 옆 ▾ 메뉴에서 Compile on save를 끄면 저장해도 컴파일하지 않습니다. Settings의 같은 체크박스와 서로 맞춰집니다.
- [ ] 같은 메뉴의 페이지 색 뒤집기(다크 테마)도 바로 적용되고, 다시 켜도 유지됩니다.
- [ ] 긴 컴파일 중 Stop을 누르면 멈추고, 실패 알림 없이 로그에 "Stopped" 정보가 남습니다.
- [ ] 다운로드 버튼을 누르면 저장 창이 `<프로젝트 이름>.pdf`로 뜨고, 저장한 파일이 열립니다.
- [ ] 확대/축소 버튼, 퍼센트 메뉴(fit width, fit page 포함), Cmd +/−/0이 동작하고 보던 위치가 유지됩니다.
- [ ] 미리보기를 닫았다 열어도 확대 비율이 그대로입니다.
- [ ] 쪽 번호 칸에 숫자를 넣고 Enter를 누르면 그 쪽으로 갑니다.
- [ ] 툴바 글꼴과 색이 IDE 라이트/다크 테마와 어울립니다.
- [ ] 미리보기를 좁게 해도 툴바가 깨지지 않습니다.

**로그 화면**
- [ ] `\foo` 같은 오류를 넣고 저장하면 Logs 버튼에 오류 개수가 나옵니다.
- [ ] Logs를 누르면 All / Errors / Warnings / Info 탭과 카드가 나오고, 탭마다 개수가 맞습니다.
- [ ] 카드의 위치 버튼을 누르면 그 파일 그 줄로 갑니다(미리보기만 보기에서도).
- [ ] Raw logs를 펼치면 전체 로그가 보입니다.
- [ ] **Back to PDF**를 누르면 보던 쪽 위치 그대로 PDF로 돌아옵니다.
- [ ] 실패 알림의 버튼을 누르면 미리보기가 로그 화면으로 열립니다.

아직 없는 것: 더블클릭 이동(SyncTeX), live rendering.

## 단계 5: SyncTeX 더블클릭 이동 (2026-11-30 설치)

준비: Settings → LaTeX의 "Synchronize on double-click"이 켜져 있어야 합니다(기본값).

- [ ] PDF에서 단어를 더블클릭하면 `.tex` 에디터의 그 줄로 가고, 커서가 에디터로 옵니다.
- [ ] `\input`으로 넣은 챕터 파일에서 온 글자를 더블클릭하면 그 챕터 파일이 열리고 그 줄로 갑니다(닫혀 있어도).
- [ ] 나눠 보기에서 `.tex`의 단어를 더블클릭하면 PDF가 그 위치로 스크롤되고 노란 표시가 잠깐 나옵니다. 커서와 단어 선택은 에디터에 그대로입니다.
- [ ] 코드만 보기에서 더블클릭하면 미리보기가 옆에 나타나고 그 위치로 스크롤됩니다.
- [ ] 챕터 파일에서 더블클릭하면 그 파일의 미리보기가 스크롤되고, `main.tex` 탭이 새로 열리지 않습니다.
- [ ] 한 번 클릭은 아무 일도 하지 않습니다. 더블클릭해도 타이핑이 끊기지 않습니다.
- [ ] "Synchronize on double-click"을 끄면 양쪽 다 아무 일도 하지 않습니다.
- [ ] 출력 폴더를 지우는 등 SyncTeX 데이터가 없을 때 경고가 한 번만 나오고, 클릭할 때마다 나오지 않습니다.
- [ ] XeLaTeX(latexmk)과 Tectonic 둘 다에서 됩니다.

아직 없는 것: live rendering.
