import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { prepareLiveSource, recoverLiveSource } from "../resources/viewer/live.mjs";

test("removes unsupported packages and simple preamble settings without shifting body lines", () => {
  const source = String.raw`\documentclass[12pt]{article}
\usepackage{kotex,tikz,hyperref}
\usepackage[dvipsnames]{xcolor,
  tikz, % comment
  textcomp}
\hypersetup{colorlinks=true}
\graphicspath{{figures/}}
\newcommand{\project}[1]{\textbf{#1}}
\begin{document}
Hello.
\end{document}`;
  const prepared = prepareLiveSource(source);
  assert.equal(prepared.split("\n").length, source.split("\n").length);
  assert.match(prepared, /\\usepackage\[dvipsnames\]\{xcolor,textcomp\}/);
  assert.doesNotMatch(prepared, /kotex|tikz|hyperref|hypersetup|graphicspath/);
  assert.match(prepared, /\\newcommand\{\\project\}\[1\]\{\\textbf\{#1\}\}/);
  assert.equal(prepared.slice(prepared.indexOf("\\begin{document}")), source.slice(source.indexOf("\\begin{document}")));
});

test("wraps a fragment and ignores a commented document start", () => {
  const fragment = "% \\begin{document}\nHello $x$.";
  assert.equal(
    prepareLiveSource(fragment),
    "\\documentclass{article}\\begin{document}" + fragment + "\n\\end{document}",
  );
});

test("wraps source without a document start and keeps its class and supported packages", () => {
  const fragment = "\\documentclass{report}\n\\usepackage{xcolor,tikz}\n\\chapter{Introduction}";
  assert.equal(
    prepareLiveSource(fragment),
    "\\documentclass{report}\\usepackage{xcolor}\\begin{document}\n\n\\chapter{Introduction}\n\\end{document}",
  );
});

test("maps an unknown class to article and keeps its options", () => {
  const source = "\\documentclass[11pt]{scrartcl}\\begin{document}Hi\\end{document}";
  assert.equal(prepareLiveSource(source), source.replace("scrartcl", "article"));
});

test("adds a default class when only the document environment is present", () => {
  const source = "\\begin{document}Hi\\end{document}";
  assert.equal(prepareLiveSource(source), "\\documentclass{article}" + source);
});

test("leaves supported declarations, comments, and verbatim text unchanged", () => {
  const source = String.raw`\documentclass[11pt]{book}
% Leave \usepackage{tikz} alone in comments.
\usepackage{color, xcolor}
\title{A title}
\begin{document}
\chapter{Introduction}
\verb|\usepackage{tikz}|
\end{document}`;
  assert.equal(prepareLiveSource(source), source.replace("\\title{A title}", ""));
});

const notes = readFileSync(new URL("./fixtures/notes.tex", import.meta.url), "utf8");

test("rebuilds a lecture-note preamble without shifting source lines", () => {
  const prepared = prepareLiveSource(notes);
  const preamble = prepared.slice(0, prepared.indexOf("\\begin{document}"));
  assert.doesNotMatch(preamble, /\\(?:if|else|fi|IfFontExistsTF|tikzset|setlength|definecolor|newmdenv)|headrulewidth|second branch/);
  for (const macro of ["branchname", "slide", "anslabel", "cX", "E", "MI", "Aep"]) {
    assert.ok(preamble.includes("\\newcommand{\\" + macro + "}"), macro);
  }
  assert.ok(preamble.includes("\\newcommand{\\argmax}{\\operatorname*{arg\\,max}}"));
  assert.equal(prepared.split("\n").length, notes.split("\n").length);
  const sectionLine = text => text.split("\n").findIndex(line => line.includes("\\section"));
  assert.equal(sectionLine(prepared), sectionLine(notes));
});

test("prepares lecture-note math, boxes, theorem headings, and references", () => {
  const prepared = prepareLiveSource(notes);
  const body = prepared.slice(prepared.indexOf("\\begin{document}"));
  assert.ok(body.includes("확률과 정보이론 강의 노트. 첫 번째 분기."));
  assert.ok(body.includes("\\[\\begin{align*}"));
  assert.ok(body.includes("I(X;Y) &= H(X)"));
  assert.ok(body.includes("\\operatorname*{arg\\,max}_{x \\in \\mathcal{X}}"));
  assert.ok(body.includes("\\begin{quote}") && body.includes("\\textbf{보충.}"));
  assert.ok(body.includes("\\textbf{Lemma (Typical sequences).}"));
  assert.ok(body.includes("\\left(\\begin{smallmatrix}"));
  assert.ok(body.includes("\\hline"));
  assert.ok(body.includes("핵심 요약.") && body.includes("Section~?? and ??."));
  assert.ok(body.includes("TikZ figure"));
  assert.doesNotMatch(body, /\\(?:toprule|midrule|bottomrule|label|ref|cite|draw)\b|\\(?:begin|end)\{tikzpicture\}/);
});

test("handles nested branches, balanced arguments, defaults, and cached preamble edits", () => {
  const header = String.raw`\documentclass{article}
\ifcustom
  \ifpdf
    \newcommand{\greet}[2][{Hello [friend]}]{\textbf{#1 {#2}}}
  \else
    \renewcommand{\greet}{wrong}
  \fi
\else
  \newcommand{\dropped}{wrong}
\fi
\newenvironment{hint}[1][]{\begin{quote}}{\end{quote}}
\providecommand{\greet}{wrong}
\providecommand{\titleword}{Note}
\renewcommand{\titleword}{Hint}
\def\detail{{Nested {braces}}}
\begin{document}
`;
  const prepare = text => prepareLiveSource(header + text + "\n\\end{document}").split("\\begin{document}").at(-1);
  assert.match(prepare("\\greet{World}"), /\\textbf\{\{Hello \[friend\]\} \{World\}\}/);
  assert.match(prepare("\\begin{hint}[Optional]\\greet[Hi]{there}\\titleword: \\detail\\end{hint}"),
    /\\begin\{quote\}\\textbf\{Hi \{there\}\}Hint: \{Nested \{braces\}\}\\end\{quote\}/);
  assert.doesNotMatch(prepareLiveSource(header + "\\end{document}"), /wrong|dropped/);
});

test("recovery skips the innermost environment and preserves lines and surrounding text", () => {
  const source = String.raw`\documentclass{article}
\begin{document}
\begin{quote}
Before
\begin{unknown}
Details
\end{unknown}
After
\end{quote}
Last line
\end{document}`;
  const recovered = recoverLiveSource(source, { line: 6 }, ({ snippet }) => "\\verb|" + snippet + "|");
  assert.equal(recovered.split("\n").length, source.split("\n").length);
  assert.match(recovered, /Before\n\\verb\|\\begin\{unknown\} Details \\end\{unknown\}\|\n\n\nAfter/);
  assert.match(recovered, /\\end\{quote\}\nLast line/);
  assert.equal(recoverLiveSource(source, { line: 1 }, () => "unused"), undefined);
});

test("recovery can replace a body line without consuming the document wrapper", () => {
  const source = "\\documentclass{article}\\begin{document}\\unavailable{value}\\end{document}";
  const recovered = recoverLiveSource(source, { line: 1, offset: source.indexOf("\\unavailable") + 1 },
    ({ snippet }) => "\\verb|" + snippet + "|");
  assert.equal(recovered, "\\documentclass{article}\\begin{document}\\verb|\\unavailable{value}|\\end{document}");
});
