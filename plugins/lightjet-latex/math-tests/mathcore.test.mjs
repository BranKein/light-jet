import assert from "node:assert/strict";
import { test } from "node:test";
import katex from "../resources/math/katex/katex.mjs";
import { checkItems, classifyError, typeset } from "../resources/math/mathcore.mjs";

function checkFormula(tex, { display = false, macros = {} } = {}) {
  return checkItems(katex, [{ id: "formula", tex, display }], macros)[0];
}

test("valid math has no diagnostics", () => {
  const tex = String.raw`x^2 + \alpha`;
  assert.deepEqual(checkFormula(tex), { id: "formula", error: null, unsupported: [] });
  assert.match(typeset(katex, tex, true, {}).markup, /class="katex-display"/);
  assert.match(typeset(katex, tex, false, {}).markup, /class="katex-mathml"/);
});

test("blank math produces no markup or diagnostics", () => {
  assert.deepEqual(typeset(katex, " \t\n", false, {}), { markup: "", error: null, unsupported: [] });
});

test("end-of-input errors underline the last non-space character", () => {
  const tex = String.raw`\frac{a}{  `;
  const { error, unsupported } = checkFormula(tex);
  assert.match(error.message, /^Unexpected end of input/);
  assert.deepEqual([error.start, error.end], [8, 9]);
  assert.equal(tex.slice(error.start, error.end), "{");
  assert.deepEqual(unsupported, []);
});

test("unexpected and double superscripts use KaTeX token positions", () => {
  assert.deepEqual(checkFormula("a^^b").error, { message: "Expected group after '^'", start: 1, end: 2 });
  assert.deepEqual(checkFormula("😀a^b^c").error, { message: "Double superscript", start: 5, end: 6 });
});

test("a mismatched environment is a syntax error", () => {
  const tex = String.raw`\begin{align} a \end{aligned}`;
  const { error, unsupported } = checkFormula(tex, { display: true });
  assert.match(error.message, /^Mismatch:/);
  assert.equal(tex.slice(error.start, error.end), String.raw`\end`);
  assert.deepEqual(unsupported, []);
});

test("an undefined command can still render with a warning", () => {
  const tex = String.raw`\foo + 1`;
  assert.deepEqual(checkFormula(tex), { id: "formula", error: null, unsupported: [String.raw`\foo`] });
  const { markup, error, unsupported } = typeset(katex, tex, false, {}, true);
  assert.match(markup, /class="katex-html"/);
  assert.equal(error, null);
  assert.deepEqual(unsupported, [String.raw`\foo`]);
});

test("an unknown environment is unsupported", () => {
  const tex = String.raw`\begin{unavailable} a \end{unavailable}`;
  assert.deepEqual(checkFormula(tex, { display: true }), {
    id: "formula",
    error: null,
    unsupported: [String.raw`\begin{unavailable}`],
  });
  assert.match(typeset(katex, tex, true, {}, true).markup, /class="katex-error"/);
});

test("project macros are available to each formula", () => {
  const tex = String.raw`\R^n`;
  const macros = { [String.raw`\R`]: String.raw`\mathbb{R}` };
  assert.deepEqual(checkFormula(tex, { macros }), { id: "formula", error: null, unsupported: [] });
  assert.deepEqual(checkFormula(tex), { id: "formula", error: null, unsupported: [String.raw`\R`] });
});

test("a batch preserves IDs and global definitions stay inside each formula", () => {
  const macros = {};
  const results = checkItems(katex, [
    { id: 24, tex: String.raw`\gdef\local{1}\local`, display: false },
    { id: 7, tex: String.raw`\local`, display: false },
    { id: 19, tex: "x+y", display: true },
  ], macros);
  assert.deepEqual(results, [
    { id: 24, error: null, unsupported: [] },
    { id: 7, error: null, unsupported: [String.raw`\local`] },
    { id: 19, error: null, unsupported: [] },
  ]);
  assert.deepEqual(macros, {});
});

test("missing and out-of-range positions produce visible ranges", () => {
  const tex = "x😀  ";
  assert.deepEqual(classifyError({ message: "missing" }, tex).error, { message: "missing", start: 0, end: 5 });
  assert.deepEqual(classifyError({ rawMessage: "end", position: 12, length: 2 }, tex).error, {
    message: "end", start: 1, end: 3,
  });
  assert.deepEqual(classifyError({ rawMessage: "start", position: -10, length: 20 }, tex).error, {
    message: "start", start: 0, end: 5,
  });
});
