import assert from "node:assert/strict";
import test from "node:test";
import katex from "../resources/math/katex/katex.mjs";
import { katexArrays, typeset } from "../resources/math/mathcore.mjs";

test("typesets arrays whose column specs KaTeX does not know", () => {
  const table = "\\begin{array}{c|c@{\\qquad}c|c} w & x & w & x\\\\ \\hline 1 & 0011 & 9 & 1101 \\end{array}";
  assert.deepEqual(typeset(katex, table, true, {}).error, null);
  assert.deepEqual(typeset(katex, "\\begin{array}[t]{*{2}{c}|p{2cm}} a & b & c \\end{array}", false, {}).error, null);
});

test("keeps the formula length so error positions still match the source", () => {
  const tex = "\\begin{array}{c@{\\,}>{\\bfseries}l!{x}r} a \\end{array}";
  assert.equal(katexArrays(tex).length, tex.length);
  assert.equal(katexArrays("\\begin{array}{*{3}{c}}"), "\\begin{array}{ccc}");
  assert.ok(typeset(katex, "\\begin{array}{cc} a & \\frac{ \\end{array}", true, {}).error);
});
