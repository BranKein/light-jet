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
