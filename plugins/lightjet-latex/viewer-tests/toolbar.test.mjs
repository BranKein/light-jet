import assert from "node:assert/strict";
import { test } from "node:test";
import {
  clampZoom,
  countEntries,
  filterEntries,
  formatLocation,
  logBadge,
  MAX_ZOOM,
  MIN_ZOOM,
  normalizeEntries,
  parsePageInput,
  parseZoom,
  splitMessage,
  stepZoom,
  zoomPercent,
} from "../resources/viewer/toolbar.mjs";

const entries = normalizeEntries([
  { severity: "error", message: "Undefined control sequence.\nl.12 \\foo", file: "main.tex", line: 12 },
  { severity: "warning", message: "Overfull \\hbox", file: "chapters/intro.tex", line: null },
  { severity: "warning", message: "Citation undefined", file: "main.tex", line: 30 },
  { severity: "info", message: "Package hyperref", file: "", line: 0 },
  { severity: "fatal", message: 42 },
  null,
]);

test("normalize entries: unknown severities become info, bad files and lines become null, junk is dropped", () => {
  assert.equal(entries.length, 5);
  assert.deepEqual(entries[3], { severity: "info", message: "Package hyperref", file: null, line: null });
  assert.deepEqual(entries[4], { severity: "info", message: "42", file: null, line: null });
  assert.deepEqual(normalizeEntries(undefined), []);
});

test("count and filter entries per tab", () => {
  assert.deepEqual(countEntries(entries), { all: 5, error: 1, warning: 2, info: 2 });
  assert.equal(filterEntries(entries, "all"), entries);
  assert.deepEqual(filterEntries(entries, "warning").map(entry => entry.line), [null, 30]);
  assert.deepEqual(filterEntries(entries, "error").map(entry => entry.file), ["main.tex"]);
});

test("the badge prefers errors, then warnings, and hides without either", () => {
  assert.deepEqual(logBadge(countEntries(entries)), { severity: "error", count: 1 });
  assert.deepEqual(logBadge(countEntries(entries.slice(1))), { severity: "warning", count: 2 });
  assert.equal(logBadge(countEntries(entries.slice(3))), undefined);
});

test("split a message into its bold first line and the rest", () => {
  assert.deepEqual(splitMessage("\nUndefined.\r\nl.12 \\foo\n\n"), { head: "Undefined.", rest: "l.12 \\foo" });
  assert.deepEqual(splitMessage("One line"), { head: "One line", rest: "" });
  assert.equal(formatLocation("main.tex", 12), "main.tex, 12");
  assert.equal(formatLocation("main.tex", null), "main.tex");
  assert.equal(formatLocation(null, 3), "");
});

test("zoom steps move strictly up or down and clamp at the ends", () => {
  assert.equal(stepZoom(1, 1), 1.1);
  assert.equal(stepZoom(1, -1), 0.9);
  assert.equal(stepZoom(0.87, 1), 0.9);
  assert.equal(stepZoom(0.87, -1), 0.8);
  assert.equal(stepZoom(1.0005, 1), 1.1);
  assert.equal(stepZoom(MAX_ZOOM, 1), MAX_ZOOM);
  assert.equal(stepZoom(MIN_ZOOM, -1), MIN_ZOOM);
  assert.equal(stepZoom(9, -1), 4);
  assert.equal(clampZoom(0.01), MIN_ZOOM);
  assert.equal(clampZoom(10), MAX_ZOOM);
  assert.equal(zoomPercent(1.254), "125%");
});

test("parse zoom values from Kotlin", () => {
  assert.equal(parseZoom("fit-width"), "fit-width");
  assert.equal(parseZoom("fit-page"), "fit-page");
  assert.equal(parseZoom(1.5), 1.5);
  assert.equal(parseZoom(12), MAX_ZOOM);
  for (const bad of ["150%", 0, -1, NaN, Infinity, null, undefined]) assert.equal(parseZoom(bad), undefined);
});

test("page input accepts a page number in range, optionally followed by the page count", () => {
  assert.equal(parsePageInput("3", 10), 3);
  assert.equal(parsePageInput(" 10 / 10 ", 10), 10);
  assert.equal(parsePageInput("1/", 10), 1);
  for (const bad of ["0", "11", "", "abc", "2.5", "-1", "1e1"]) assert.equal(parsePageInput(bad, 10), undefined);
});
