// Pure toolbar and log helpers, kept free of the DOM so node tests can cover them.

// A zoom of 1 (100%) shows one PDF point as 96/72 CSS pixels, like other PDF viewers.
export const CSS_UNITS = 96 / 72;
export const MIN_ZOOM = 0.25;
export const MAX_ZOOM = 4;
export const ZOOM_STEPS = [0.25, 0.33, 0.5, 0.67, 0.75, 0.8, 0.9, 1, 1.1, 1.25, 1.5, 1.75, 2, 2.5, 3, 4];
export const ZOOM_MENU = ["fit-width", "fit-page", 0.5, 0.75, 1, 1.25, 1.5, 2, 3, 4];
export const SEVERITIES = ["error", "warning", "info"];

export function clampZoom(zoom) {
  return Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, zoom));
}

// The next step strictly above (direction > 0) or below the current zoom, so a fitted zoom between steps snaps to one.
export function stepZoom(current, direction) {
  const epsilon = 1e-3;
  if (direction > 0) return ZOOM_STEPS.find(step => step > current * (1 + epsilon)) ?? MAX_ZOOM;
  return ZOOM_STEPS.findLast(step => step < current * (1 - epsilon)) ?? MIN_ZOOM;
}

// Returns "fit-width", "fit-page", a clamped number, or undefined for anything else.
export function parseZoom(value) {
  if (value === "fit-width" || value === "fit-page") return value;
  return typeof value === "number" && Number.isFinite(value) && value > 0 ? clampZoom(value) : undefined;
}

export function zoomPercent(zoom) {
  return `${Math.round(zoom * 100)}%`;
}

// Accepts "3" or "3 / 10" style input; returns a 1-based page or undefined when it is out of range.
export function parsePageInput(text, pageCount) {
  const match = /^\s*(\d+)\s*(?:\/.*)?$/.exec(String(text));
  if (!match) return undefined;
  const page = Number(match[1]);
  return page >= 1 && page <= pageCount ? page : undefined;
}

export function normalizeEntries(entries) {
  if (!Array.isArray(entries)) return [];
  return entries.filter(entry => entry && typeof entry === "object").map(entry => ({
    severity: SEVERITIES.includes(entry.severity) ? entry.severity : "info",
    message: typeof entry.message === "string" ? entry.message : String(entry.message ?? ""),
    file: typeof entry.file === "string" && entry.file !== "" ? entry.file : null,
    line: Number.isInteger(entry.line) && entry.line > 0 ? entry.line : null,
  }));
}

export function countEntries(entries) {
  const counts = { all: entries.length, error: 0, warning: 0, info: 0 };
  for (const { severity } of entries) counts[severity]++;
  return counts;
}

export function filterEntries(entries, tab) {
  return tab === "all" ? entries : entries.filter(entry => entry.severity === tab);
}

// The Logs button shows the error count, or the warning count when there are no errors.
export function logBadge(counts) {
  if (counts.error > 0) return { severity: "error", count: counts.error };
  if (counts.warning > 0) return { severity: "warning", count: counts.warning };
  return undefined;
}

export function splitMessage(message) {
  const text = message.replace(/\r\n?/g, "\n").replace(/^\n+|\s+$/g, "");
  const newline = text.indexOf("\n");
  return newline < 0 ? { head: text, rest: "" } : { head: text.slice(0, newline), rest: text.slice(newline + 1) };
}

export function formatLocation(file, line) {
  if (!file) return "";
  return line == null ? file : `${file}, ${line}`;
}
