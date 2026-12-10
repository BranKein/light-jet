import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { braceBrackets, dropUnknownMacro, parseTabular, prepareLiveSource, recoverLiveSource } from "../resources/viewer/live.mjs";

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
  assert.ok(body.includes("\\[\\begin{aligned}"));
  assert.ok(body.includes("I(X;Y) &= H(X)"));
  assert.ok(body.includes("\\operatorname*{arg\\,max}_{x \\in \\mathcal{X}}"));
  assert.ok(body.includes("\\begin{quote}") && body.includes("\\textbf{보충.}"));
  assert.ok(body.includes("\\textbf{Lemma (Typical sequences).}"));
  assert.ok(body.includes("\\left(\\begin{smallmatrix}"));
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
  assert.match(prepare("\\greet{World}"), /\\textbf\{\{Hello \{\[\}friend\{\]\}\} \{World\}\}/);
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

test("rewrites constructs latex.js cannot parse in real lecture notes", () => {
  const placeholders = [];
  const add = value => (placeholders.push(value), "\\verb|p" + (placeholders.length - 1) + "|");
  const source = String.raw`\documentclass{article}
\begin{document}
\hrule \rule{\linewidth}{0.4pt}
\begin{itemize}[nosep]
\item a
\end{itemize}
\begin{align*}
P &= x && \text{(오류 $i$의 확률)} \\
\end{align*}
\begin{alignat}{2} a &= b \end{alignat}
\begin{tabular}{l|c}
\hline A & $x$ \\ \hline
B & \textbf{y} \\
\end{tabular}
\end{document}`;
  const prepared = prepareLiveSource(source, add);
  assert.equal(prepared.split("\n").length, source.split("\n").length);
  assert.doesNotMatch(prepared, /\\hrule|\\rule|\[nosep\]|align\*|alignat|tabular/);
  assert.match(prepared, /\\\[\\begin\{aligned\}[\s\S]*\\text\{\(오류 \}i\\text\{의 확률\)\}[\s\S]*\\end\{aligned\}\\\]/);
  assert.match(prepared, /\\\[\\begin\{aligned\} a &= b \\end\{aligned\}\\\]/);
  assert.deepEqual(placeholders.slice(0, 2), [{ rule: true }, { rule: true }]);
  const table = placeholders.find(value => value.table).table;
  assert.deepEqual(table.map(row => row.cells.map(cell => cell.source)), [["A", "$x$"], ["B", "\\textbf{y}"]]);
  assert.deepEqual(table.map(row => row.ruleAbove), [true, true]);
});

test("parses multicolumn cells and keeps escaped ampersands", () => {
  const rows = parseTabular(String.raw`{ll} \multicolumn{2}{c}{Head} \\ a \& b & c`);
  assert.deepEqual(rows.map(row => row.cells), [[{ span: 2, source: "Head" }], [{ span: 1, source: "a \\& b" }, { span: 1, source: "c" }]]);
});

test("drops every use of an unknown macro in the body at once", () => {
  const source = "\\newcommand{\\foo}{x}\\begin{document}\\foo a \\foox \\foo* b\\end{document}";
  assert.equal(dropUnknownMacro(source, { message: "unknown macro: \\foo" }), "\\newcommand{\\foo}{x}\\begin{document} a \\foox  b\\end{document}");
  assert.equal(dropUnknownMacro(source, { message: "something else" }), undefined);
});

test("braces brackets in macro arguments except optional arguments", () => {
  assert.equal(braceBrackets(String.raw`[정의] \,[6-19] a\\[2pt] \item[x] $[0,1]$`), "{[}정의{]} \\,{[}6-19{]} a\\\\[2pt] \\item[x] ${[}0,1{]}$");
  const prepared = prepareLiveSource(String.raw`\newcommand{\slide}[1]{{\small\,[#1]}}\begin{document}\subsection{A \slide{6}} \textbf{[x]}\end{document}`);
  assert.ok(prepared.endsWith(String.raw`\subsection{A {\small\,{[}6{]}}} \textbf{{[}x{]}}\end{document}`));
});

test("wraps a math command used in text mode where it failed", () => {
  const source = "\\begin{document}a \\boxed{x\\mid y} b \\boxed{z}\\end{document}";
  assert.equal(dropUnknownMacro(source, { message: "unknown macro: \\boxed", location: { start: { offset: 19 } } }),
    "\\begin{document}a $\\boxed{x\\mid y}$ b \\boxed{z}\\end{document}");
});

test("drops body layout settings, unwraps minipage, and keeps verbatim text for the preview", () => {
  const placeholders = [];
  const add = value => (placeholders.push(value), "\\verb|p" + (placeholders.length - 1) + "|");
  const source = String.raw`\begin{document}
\renewcommand{\arraystretch}{1.25}\setlength{\parskip}{2pt}
\noindent\begin{minipage}[c]{0.5\linewidth}
\begin{verbatim}
x = [1 2]; % not a comment
\end{verbatim}
\end{minipage}\hfill
a $H\!x$
\end{document}`;
  const prepared = prepareLiveSource(source, add);
  assert.equal(prepared.split("\n").length, source.split("\n").length);
  assert.doesNotMatch(prepared, /renewcommand|arraystretch|setlength|minipage|hfill|verbatim\}/);
  assert.match(prepared, /\$H\\negthinspace x\$/);
  assert.deepEqual(placeholders, [{ verbatim: "x = [1 2]; % not a comment" }]);
});

test("keeps counters and resolves known conditionals like a homework template", () => {
  const source = String.raw`\documentclass{article}
\newif\ifshowquestions
\showquestionstrue
\newif\ifdraft
\newcounter{problem}
\newcommand{\problem}[1][]{\stepcounter{problem}\setcounter{subproblem}{0}Problem \theproblem\if\relax\detokenize{#1}\relax\else\ (#1)\fi}
\newcounter{subproblem}
\renewcommand{\thesubproblem}{(\alph{subproblem})}
\begin{document}
\problem[Title]
\ifshowquestions
Question
\else
Hidden
\fi
\ifdraft Draft\fi
\problem
\includegraphics[width=0.5\linewidth]{figures/plot}
$a \iff b$
\end{document}`;
  const placeholders = [];
  const prepared = prepareLiveSource(source, value => {
    placeholders.push(value);
    return "@";
  });
  assert.equal(prepared.split("\n").length, source.split("\n").length);
  assert.match(prepared, /\\newcounter\{problem\}/);
  assert.match(prepared, /\\stepcounter\{problem\}\\setcounter\{subproblem\}\{0\}Problem \\theproblem\\ \(Title\)/);
  assert.match(prepared, /Problem \\theproblem\n/);
  assert.match(prepared, /Question/);
  assert.doesNotMatch(prepared.split("\\begin{document}")[1], /Hidden|Draft|\\ifshowquestions|\\ifdraft|\\fi|\\detokenize/);
  assert.match(prepared, /\$a \\iff b\$/);
  assert.deepEqual(placeholders, [{ figure: true, image: "figures/plot" }]);
});

test("writes the norm bars in math as \\Vert and leaves line breaks alone", () => {
  const source = "\\documentclass{article}\\begin{document}\n$\\|x\\|$ a\\\\|b\n\\[\\|X^n\\|\\|Y^n\\|\\]\n\\end{document}";
  const body = prepareLiveSource(source).split("\\begin{document}")[1];
  assert.match(body, /\$\\Vert x\\Vert \$ a\\\\\|b/);
  assert.match(body, /\\\[\\Vert X\^n\\Vert \\Vert Y\^n\\Vert \\\]/);
});

test("simplifies math array column specs that KaTeX does not know", () => {
  const source = "\\documentclass{article}\\begin{document}\n\\[\\begin{array}{c|c@{\\qquad}c|c} a & b & c & d \\end{array}\\]\n$\\begin{array}[t]{*{2}{c}|p{2cm}} a & b & c \\end{array}$\n\\end{document}";
  const body = prepareLiveSource(source).split("\\begin{document}")[1];
  assert.match(body, /\\begin\{array\}\{c\|cc\|c\}/);
  assert.match(body, /\$\\begin\{array\}\{cc\|l\}/);
});

test("writes the \\; \\: \\> spaces with names latex.js knows", () => {
  const source = "\\documentclass{article}\\begin{document}\n\\[\\binom{n}{d} \\;\\le\\; 2^{n}\\]\n$a\\:b\\>c$ x\\;y\\:z \\>w\n\\end{document}";
  const body = prepareLiveSource(source).split("\\begin{document}")[1];
  assert.match(body, /\\\[\\binom\{n\}\{d\} \\thickspace \\le\\thickspace  2\^\{n\}\\\]/);
  assert.match(body, /\$a\\medspace b\\medspace c\$/);
  assert.match(body, /x\\hspace\{0\.2778em\}y\\hspace\{0\.2222em\}z \\>w/);
});

test("expands a macro whose arguments end at a blank line, with the missing ones empty", () => {
  const source = String.raw`\documentclass{article}
\newcommand{\homework}[5]{\framebox{\vbox{\hbox to 6in {#1 \hfill} \hbox to 6in {#3 / #4}}}\markboth{#4}{#1}}
\begin{document}
\homework{HW 4}{}{Prof}
{
% name
Kim
}
% end

Text
\end{document}`;
  const body = prepareLiveSource(source).split("\\begin{document}")[1];
  assert.doesNotMatch(body, /\\homework|\\[hv]box|to 6in|\\markboth/);
  assert.match(body, /\\framebox\{\{ \{HW 4  \}  \{Prof \/ \n% name\nKim\n\}\}\}/);
  assert.match(body, /\n\nText/);
});

test("moves content before the first \\item above the list", () => {
  const source = String.raw`\documentclass{article}\begin{document}
\begin{enumerate}[label=(\alph*)]
\leavevmode\vspace*{-\baselineskip}
\begin{quote}Q \begin{itemize}\item q\end{itemize}\end{quote}
\item A
\end{enumerate}
\end{document}`;
  const body = prepareLiveSource(source).split("\\begin{document}")[1];
  assert.match(body, /^\n\n\\leavevmode\\vspace\*\{-1\.200em\}\n\\begin\{quote\}Q \\begin\{itemize\}\\item q\\end\{itemize\}\\end\{quote\}\n\\begin\{enumerate\}\\item A/);
});

test("writes length registers in \\vspace and \\hspace as plain lengths", () => {
  const source = String.raw`\documentclass{article}\begin{document}
a\vspace{0.5\baselineskip}b\hspace{\parindent}c\hspace{\fill}d\vspace{\textheight}e\vspace{2mm}f
\end{document}`;
  const body = prepareLiveSource(source).split("\\begin{document}")[1];
  assert.match(body, /a\\vspace\{0\.600em\}b\\hspace\{1\.500em\}c de\\vspace\{2mm\}f/);
});

test("shows fancyvrb and listings blocks, and ones a preamble defines, as verbatim", () => {
  const source = String.raw`\documentclass{article}
\DefineVerbatimEnvironment{code}{Verbatim}{fontsize=\small}
\begin{document}
\begin{itemize}
\item a
\begin{code}
x := y \end{itemize}
\end{code}
\item b
\end{itemize}
\begin{lstlisting}[language=C]
int x;
\end{lstlisting}
\end{document}`;
  const body = prepareLiveSource(source, value => value.verbatim === undefined ? "" : `[${value.verbatim}]`).split("\\begin{document}")[1];
  assert.match(body, /\\item a\n\[x := y \\end\{itemize\}\]\n\n\n\\item b\n\\end\{itemize\}\n\[int x;\]\n\n\n\\end\{document\}/);
});
