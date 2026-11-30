import assert from "node:assert/strict";
import { test } from "node:test";
import {
  canvasDimensions,
  capturePosition,
  clientPointToPdf,
  currentPageIndex,
  fitPageScale,
  fitWidthScale,
  pdfBoxToPage,
  pdfPointToClient,
  renderRange,
  restorePosition,
  visibleRange,
} from "../resources/viewer/geometry.mjs";

test("client coordinates use CSS pixels and round-trip through a scaled, cropped PDF page", () => {
  const viewport = {
    viewBox: [10, 20, 210, 320],
    userUnit: 1,
    width: 400,
    height: 600,
    convertToPdfPoint: (x, y) => [10 + x / 2, 320 - y / 2],
    convertToViewportPoint: (x, y) => [(x - 10) * 2, (320 - y) * 2],
  };
  const rect = { left: -32, top: 24, width: 200, height: 300 };
  assert.deepEqual(clientPointToPdf(18, 99, rect, viewport), { x: 50, y: 75 });
  assert.deepEqual(pdfPointToClient(50, 75, rect, viewport), { x: 18, y: 99 });
});

test("rotation and non-default PDF units preserve SyncTeX points and rotate the highlight", () => {
  const viewport = {
    viewBox: [10, 20, 210, 320],
    userUnit: 2,
    width: 600,
    height: 400,
    convertToPdfPoint: (x, y) => [10 + y / 2, 20 + x / 2],
    convertToViewportPoint: (x, y) => [(y - 20) * 2, (x - 10) * 2],
  };
  const rect = { left: 0, top: 0, width: 600, height: 400 };
  assert.deepEqual(clientPointToPdf(500, 30, rect, viewport), { x: 30, y: 100 });
  assert.deepEqual(pdfBoxToPage(30, 100, 40, 50, viewport), { left: 450, top: 30, width: 50, height: 40 });
});

test("fit width works for both enlargement and reduction", () => {
  assert.equal(fitWidthScale(900, 600), 1.5);
  assert.equal(fitWidthScale(300, 600), 0.5);
  assert.equal(fitWidthScale(0, 600), 1 / 600);
});

test("fit page uses the tighter of width and height", () => {
  assert.equal(fitPageScale(900, 400, 600, 800), 0.5);
  assert.equal(fitPageScale(300, 4000, 600, 800), 0.5);
  assert.equal(fitPageScale(0, 0, 600, 800), 1 / 800);
});

const pages = [{ top: 12, height: 100 }, { top: 124, height: 200 }, { top: 336, height: 100 }];

test("capture the page and fraction and restore them with new page heights", () => {
  const saved = capturePosition(pages, 174, 1.2);
  assert.deepEqual(saved, { index: 1, fraction: 0.25, scale: 1.2, atStart: false });
  const resized = [{ top: 12, height: 200 }, { top: 224, height: 400 }];
  assert.equal(restorePosition(resized, saved, 450), 324);
  assert.equal(restorePosition(resized, saved, 300), 300);
});

test("restore clamps removed pages, uses the next page in a gap, and preserves the very top", () => {
  const shorter = [{ top: 12, height: 300 }];
  assert.equal(restorePosition(shorter, capturePosition(pages, 386, 1), 250), 162);
  assert.equal(restorePosition(pages, capturePosition(pages, 119, 1), 400), 124);
  assert.equal(restorePosition(shorter, capturePosition(pages, 0, 1), 250), 0);
});

test("render only the visible range and at most one neighbor on either side", () => {
  assert.deepEqual(visibleRange(pages, 112, 220), { start: 1, end: 2 });
  assert.deepEqual(renderRange({ start: 1, end: 2 }, 5), { start: 0, end: 3 });
  assert.deepEqual(renderRange(visibleRange(pages, 0, 80), 3), { start: 0, end: 2 });
  assert.deepEqual(renderRange(visibleRange(pages, 300, 80), 3), { start: 0, end: 3 });
  assert.deepEqual(renderRange(visibleRange(pages, 330, 4), 3), { start: 1, end: 3 });
});

test("cap device pixels, including extreme aspect ratios and per-axis limits", () => {
  assert.deepEqual(canvasDimensions(600, 800, 2, 4_000_000, 8192), { width: 1200, height: 1600 });
  assert.deepEqual(canvasDimensions(2000, 2000, 2, 4_000_000, 8192), { width: 2000, height: 2000 });
  assert.deepEqual(canvasDimensions(20_000, 400, 2, 4_000_000, 8192), { width: 8192, height: 163 });
  assert.deepEqual(canvasDimensions(1, 100_000, 2, 100, 8192), { width: 1, height: 100 });
  assert.deepEqual(canvasDimensions(100_000, 1, 2, 100, 8192), { width: 100, height: 1 });
});

test("the current page is the one with the most visible height, the first on a tie", () => {
  assert.equal(currentPageIndex(pages, 0, 100), 0);
  assert.equal(currentPageIndex(pages, 80, 100), 1);
  assert.equal(currentPageIndex(pages, 112, 500), 1);
  assert.equal(currentPageIndex([{ top: 12, height: 50 }, { top: 74, height: 50 }], 0, 400), 0);
  assert.equal(currentPageIndex(pages, 330, 200), 2);
  assert.equal(currentPageIndex(pages, 2000, 100), 2);
});
