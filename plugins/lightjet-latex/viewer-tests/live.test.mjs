import assert from "node:assert/strict";
import test from "node:test";
import { prepareLiveSource } from "../resources/viewer/live.mjs";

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
  assert.doesNotMatch(prepared, /kotex|tikz|hyperref|hypersetup|graphicspath|newcommand/);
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

test("leaves a supported document, its comments, and its body unchanged", () => {
  const source = String.raw`\documentclass[11pt]{book}
% Leave \usepackage{tikz} alone in comments.
\usepackage{color, xcolor}
\title{A title}
\begin{document}
\chapter{Introduction}
\verb|\usepackage{tikz}|
\end{document}`;
  assert.equal(prepareLiveSource(source), source);
});
