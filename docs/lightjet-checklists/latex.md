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
아직 없는 것: PDF 미리보기 탭(L4 진행 중), 더블클릭 이동, live rendering.
