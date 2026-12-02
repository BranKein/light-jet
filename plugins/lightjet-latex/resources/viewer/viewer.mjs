import { getDocument, PDFWorker, TextLayer } from "./pdfjs/pdf.min.mjs";
import {
  canvasDimensions,
  capturePosition,
  clientPointToPdf,
  currentPageIndex,
  fitPageScale,
  fitWidthScale,
  pdfBoxToPage,
  renderRange,
  restorePosition,
  visibleRange,
} from "./geometry.mjs";
import { createLiveView } from "./live.mjs";
import { createLogView, icon } from "./logs.mjs";
import { clampZoom, CSS_UNITS, logBadge, MAX_ZOOM, MIN_ZOOM, parsePageInput, parseZoom, stepZoom, ZOOM_MENU, zoomPercent } from "./toolbar.mjs";

// CID fonts without a ToUnicode map (e.g. Hangul from XeTeX) need the Adobe CMaps to load.
const CMAP_URL = new URL("./pdfjs/cmaps/", import.meta.url).href;

const root = document.documentElement;
const viewer = document.querySelector("#viewer");
const pageGap = parseFloat(getComputedStyle(root).getPropertyValue("--page-gap"));
const maxCanvasPixels = 4 * 1024 * 1024;
const maxCanvasSide = 8192;

let active;
let pending;
let firstScroll;
let zoomMode = "fit-width";
let zoomNotice;
let resizeFrame;
let pageFrame;
let retiring = Promise.resolve();

function post(message) {
  const json = JSON.stringify(message);
  if (window.lightjetBridge?.post) {
    window.lightjetBridge.post(json);
  }
  else {
    console.log(json);
  }
}

function report(error) {
  post({ type: "error", message: error?.message || String(error) });
}

function element(tag, className) {
  const node = document.createElement(tag);
  node.className = className;
  return node;
}

function freeCanvas(canvas) {
  canvas.width = 0;
  canvas.height = 0;
  canvas.remove();
}

function contains({ start, end }, index) {
  return index >= start && index < end;
}

class DocumentLayer {
  pages = [];
  rendered = new Map();
  failed = new Map();
  controller = new AbortController();
  scale = 0;
  widestPage = 0;
  tallestPage = 0;

  constructor(version) {
    this.version = version;
    this.scroller = element("div", "document-layer");
    this.scroller.tabIndex = 0;
    this.scroller.dataset.staging = "";
    this.stack = element("div", "pages");
    this.scroller.append(this.stack);
    this.stopped = new Promise(resolve => this.controller.signal.addEventListener("abort", resolve, { once: true }));
  }

  async load(url) {
    // Use a real worker even for custom schemes, whose URLs can have an opaque origin in JavaScript.
    this.worker = new Worker(new URL("./pdfjs/pdf.worker.min.mjs", import.meta.url), { type: "module" });
    this.worker.addEventListener("error", event => {
      this.workerError = new Error(event.message || "Could not run the PDF worker.");
      if (this === pending) failSwap(this, this.workerError);
      else if (this === active) {
        this.cancelPage();
        report(this.workerError);
      }
    }, { signal: this.controller.signal });
    this.pdfWorker = new PDFWorker({ port: this.worker });
    this.loading = getDocument({ url, worker: this.pdfWorker, isEvalSupported: false, cMapUrl: CMAP_URL, cMapPacked: true });
    this.loading.onPassword = () => failSwap(this, new Error("The PDF requires a password."));

    const pdf = await this.loading.promise;
    const placeholders = document.createDocumentFragment();
    for (let number = 1; number <= pdf.numPages; number++) {
      // Fetch page dimensions without requesting operator lists or text.
      const proxy = await pdf.getPage(number);
      this.controller.signal.throwIfAborted();
      const unitViewport = proxy.getViewport({ scale: 1 });
      const placeholder = element("div", "page");
      placeholder.dataset.index = this.pages.length;
      placeholders.append(placeholder);
      this.pages.push({ proxy, unitViewport, placeholder });
      this.widestPage = Math.max(this.widestPage, unitViewport.width);
      this.tallestPage = Math.max(this.tallestPage, unitViewport.height);
    }
    if (this.pages.length === 0) throw new Error("The PDF has no pages.");
    this.stack.append(placeholders);
    viewer.append(this.scroller);
  }

  scaleFor(mode) {
    const width = this.scroller.clientWidth - 2 * pageGap;
    if (mode === "fit-width") return fitWidthScale(width, this.widestPage);
    if (mode === "fit-page") return fitPageScale(width, this.scroller.clientHeight - 2 * pageGap, this.widestPage, this.tallestPage);
    return mode * CSS_UNITS;
  }

  layout(scale) {
    const dpr = window.devicePixelRatio || 1;
    if (this.scale === scale && this.dpr === dpr) return;
    this.cancelPage();
    this.failed.clear();
    this.scale = scale;
    this.dpr = dpr;
    let top = pageGap;
    for (const page of this.pages) {
      // Keep the position math in sync with Chromium's fractional CSS layout units.
      page.width = Math.max(1, Math.round(page.unitViewport.width * scale * 64)) / 64;
      page.height = Math.max(1, Math.round(page.unitViewport.height * scale * 64)) / 64;
      page.top = top;
      top += page.height + pageGap;
      page.placeholder.style.width = `${page.width}px`;
      page.placeholder.style.height = `${page.height}px`;
    }
    this.stack.style.setProperty("--scale-factor", scale);
  }

  position() {
    return capturePosition(this.pages, this.scroller.scrollTop, this.scale);
  }

  restore(position, scrollLeft) {
    this.scroller.scrollTop = restorePosition(this.pages, position, this.scroller.scrollHeight - this.scroller.clientHeight);
    this.scroller.scrollLeft = scrollLeft;
  }

  visible() {
    return visibleRange(this.pages, this.scroller.scrollTop, this.scroller.clientHeight);
  }

  keep(range) {
    if (this.job && !contains(range, this.job.index)) this.cancelPage();
    for (const index of this.rendered.keys()) {
      if (!contains(range, index)) this.evict(index);
    }
    for (const index of this.failed.keys()) {
      if (!contains(range, index)) this.failed.delete(index);
    }
  }

  next(range) {
    for (let index = range.start; index < range.end; index++) {
      const rendered = this.rendered.get(index);
      if (!this.failed.has(index) && (rendered?.scale !== this.scale || rendered?.dpr !== this.dpr)) return index;
    }
    return undefined;
  }

  async renderPage(index) {
    const { proxy, placeholder } = this.pages[index];
    const viewport = proxy.getViewport({ scale: this.scale });
    const pixels = canvasDimensions(viewport.width, viewport.height, this.dpr, maxCanvasPixels, maxCanvasSide);
    const canvas = document.createElement("canvas");
    const job = { index, canvas, cancelled: false };
    this.job = job;
    try {
      canvas.width = pixels.width;
      canvas.height = pixels.height;
      const canvasContext = canvas.getContext("2d", { alpha: false });
      if (!canvasContext) throw new Error("Could not create a PDF canvas.");
      job.raster = proxy.render({
        canvasContext,
        viewport,
        transform: [pixels.width / viewport.width, 0, 0, pixels.height / viewport.height, 0, 0],
      });
      await job.raster.promise;
      if (job.cancelled) return;
      job.raster = undefined;

      const art = element("div", "page-art");
      const text = element("div", "textLayer");
      job.text = new TextLayer({ textContentSource: proxy.streamTextContent(), container: text, viewport });
      await job.text.render();
      if (job.cancelled) return;

      this.evict(index);
      art.append(canvas, text);
      placeholder.prepend(art);
      this.rendered.set(index, { art, canvas, scale: this.scale, dpr: this.dpr });
    }
    catch (error) {
      if (!job.cancelled) {
        this.failed.set(index, error);
        if (this === active) report(error);
      }
    }
    finally {
      if (this.rendered.get(index)?.canvas !== canvas) freeCanvas(canvas);
      proxy.cleanup();
      this.job = undefined;
    }
  }

  cancelPage() {
    if (!this.job || this.job.cancelled) return;
    this.job.cancelled = true;
    this.job.raster?.cancel();
    this.job.text?.cancel();
    freeCanvas(this.job.canvas);
  }

  evict(index) {
    const rendered = this.rendered.get(index);
    if (!rendered) return;
    freeCanvas(rendered.canvas);
    rendered.art.remove();
    this.rendered.delete(index);
  }

  activate() {
    delete this.scroller.dataset.staging;
    const signal = this.controller.signal;
    this.scroller.addEventListener("dblclick", handleDoubleClick, { signal });
    this.scroller.addEventListener("scroll", syncPending, { passive: true, signal });
    this.scroller.addEventListener("scroll", schedulePageUpdate, { passive: true, signal });
    this.observer = new IntersectionObserver(() => this.updateWindow(), { root: this.scroller });
    for (const { placeholder } of this.pages) this.observer.observe(placeholder);
    this.updateWindow();
  }

  updateWindow() {
    this.keep(renderRange(this.visible(), this.pages.length));
    void this.renderVisiblePages();
  }

  async renderVisiblePages() {
    if (this.running || this.workerError || this.controller.signal.aborted) return;
    this.running = true;
    try {
      while (!this.controller.signal.aborted && !this.workerError) {
        const visible = this.visible();
        const nearby = renderRange(visible, this.pages.length);
        this.keep(nearby);
        const index = this.next(visible) ?? (pending ? undefined : this.next(nearby));
        if (index === undefined) break;
        await this.renderPage(index);
      }
    }
    finally {
      this.running = false;
    }
  }

  navigate({ page, x, y, w, h }, highlight) {
    const { proxy, placeholder, top } = this.pages[Math.min(this.pages.length, Math.max(1, page)) - 1];
    const viewport = proxy.getViewport({ scale: this.scale });
    const box = pdfBoxToPage(x, y, w, h, viewport);
    this.scroller.scrollTop = top + box.top + box.height / 2 - this.scroller.clientHeight / 2;
    this.scroller.scrollLeft = placeholder.offsetLeft + box.left + box.width / 2 - this.scroller.clientWidth / 2;
    if (!highlight) return;
    this.highlight?.remove();
    const marker = element("div", "sync-highlight");
    marker.style.left = `${box.left / viewport.width * 100}%`;
    marker.style.top = `${box.top / viewport.height * 100}%`;
    marker.style.width = `${box.width / viewport.width * 100}%`;
    marker.style.height = `${box.height / viewport.height * 100}%`;
    marker.addEventListener("animationend", () => {
      marker.remove();
      if (this.highlight === marker) this.highlight = undefined;
    }, { once: true });
    this.highlight = marker;
    placeholder.append(marker);
  }

  async dispose() {
    this.controller.abort();
    this.observer?.disconnect();
    this.scroller.remove();
    this.cancelPage();
    for (const index of this.rendered.keys()) this.evict(index);
    try {
      const closing = this.loading?.destroy();
      if (this.workerError) closing?.catch(console.warn);
      else await closing;
    }
    finally {
      this.pdfWorker?.destroy();
      this.worker?.terminate();
    }
  }
}

function retire(layer) {
  if (!layer) return;
  const disposal = layer.dispose().catch(console.warn);
  retiring = Promise.all([retiring, disposal]).then(() => {});
}

function failSwap(layer, error) {
  if (pending !== layer) return;
  pending = undefined;
  retire(layer);
  report(error);
  active?.updateWindow();
}

function syncPending() {
  if (!pending?.scroller.isConnected) return;
  pending.layout(active?.scale ?? pending.scaleFor(zoomMode));
  if (active) pending.restore(active.position(), active.scroller.scrollLeft);
  else if (firstScroll) pending.navigate(firstScroll, false);
  pending.keep(pending.visible());
}

async function prepareSwap(layer, url, started) {
  await retiring;
  if (pending !== layer) return;
  await layer.load(url);
  let readyForFrame = false;
  while (pending === layer) {
    // Recheck after each render and in the swap frame: the reader can move while the PDF loads.
    syncPending();
    const visible = layer.visible();
    for (const [index, error] of layer.failed) {
      if (contains(visible, index)) throw error;
    }
    const index = layer.next(visible);
    if (index !== undefined) {
      await layer.renderPage(index);
      readyForFrame = false;
      continue;
    }
    if (!readyForFrame) {
      await new Promise(resolve => requestAnimationFrame(resolve));
      readyForFrame = true;
      continue;
    }
    const previous = active;
    const restoreFocus = document.hasFocus() && previous?.scroller.contains(document.activeElement);
    active = layer;
    pending = undefined;
    if (firstScroll) layer.navigate(firstScroll, true);
    firstScroll = undefined;
    retire(previous);
    layer.activate();
    if (restoreFocus) layer.scroller.focus({ preventScroll: true });
    updateDocumentControls();
    post({ type: "rendered", version: layer.version, ms: Math.round(performance.now() - started) });
  }
}

async function show(url, version) {
  if (!Number.isFinite(version) || version <= Math.max(active?.version ?? -Infinity, pending?.version ?? -Infinity)) return;
  retire(pending);
  const layer = new DocumentLayer(version);
  pending = layer;
  active?.cancelPage();
  try {
    await Promise.race([prepareSwap(layer, url, performance.now()), layer.stopped]);
  }
  catch (error) {
    failSwap(layer, error);
  }
}

function scrollTo(page, x, y, w, h) {
  if (![page, x, y, w, h].every(Number.isFinite) || !Number.isInteger(page)) return;
  const target = { page, x, y, w, h };
  if (!active) {
    firstScroll = target;
  }
  else {
    active.navigate(target, true);
    active.updateWindow();
    updatePageControls();
  }
  syncPending();
}

const themeProperties = { background: "--viewer-background", foreground: "--viewer-foreground", accent: "--viewer-accent", font: "--viewer-font" };

function setTheme({ dark, invertPages, ...colors }) {
  root.toggleAttribute("data-dark", Boolean(dark));
  setInvert(Boolean(invertPages));
  for (const [key, property] of Object.entries(themeProperties)) {
    if (typeof colors[key] === "string" && colors[key]) root.style.setProperty(property, colors[key]);
    else root.style.removeProperty(property);
  }
}

function handleDoubleClick(event) {
  const pageElement = event.target.closest(".page");
  if (!pageElement) return;
  const index = Number(pageElement.dataset.index);
  const viewport = active.pages[index].proxy.getViewport({ scale: active.scale });
  const point = clientPointToPdf(event.clientX, event.clientY, pageElement.getBoundingClientRect(), viewport);
  const word = window.getSelection()?.toString().trim() ?? "";
  post({ type: "doubleClicked", page: index + 1, ...point, word });
}

function setScale(scale) {
  const position = active.position();
  const left = active.scroller.scrollLeft;
  active.layout(scale);
  active.restore(position, left * scale / position.scale);
  active.updateWindow();
  syncPending();
  updateZoomControls();
  updatePageControls();
}

function currentZoom() {
  return active ? active.scale / CSS_UNITS : 1;
}

// Kotlin restores a remembered zoom with notify off; user zooms report the new mode, debounced for wheel bursts.
function setZoom(value, notify = false) {
  const mode = parseZoom(value);
  if (mode === undefined) return;
  zoomMode = mode;
  if (active) setScale(active.scaleFor(zoomMode));
  else syncPending();
  updateZoomControls();
  if (!notify) return;
  clearTimeout(zoomNotice);
  zoomNotice = setTimeout(() => post({ type: "zoomChanged", zoom: typeof zoomMode === "number" ? Math.round(zoomMode * 1e4) / 1e4 : zoomMode }), 250);
}

function zoomStepBy(direction) {
  if (active) setZoom(stepZoom(currentZoom(), direction), true);
}

// A trackpad pinch sends more wheel events the faster the fingers move. Zoom at a fixed rate
// while they keep coming, so the speed does not follow the fingers.
const pinchRatePerSecond = 2.5;
const pinchHoldMs = 100;
let pinch;

function pinchFrame(time) {
  if (!active || time - pinch.last > pinchHoldMs) {
    pinch = undefined;
    return;
  }
  const elapsed = Math.min(50, time - pinch.time);
  pinch.time = time;
  const factor = pinchRatePerSecond ** (pinch.direction * elapsed / 1000);
  if (elapsed > 0) setZoom(clampZoom(currentZoom() * factor), true);
  requestAnimationFrame(pinchFrame);
}

viewer.addEventListener("wheel", event => {
  if (!active || !(event.ctrlKey || event.metaKey) || event.deltaY === 0) return;
  event.preventDefault();
  const now = performance.now();
  const direction = event.deltaY < 0 ? 1 : -1;
  if (pinch) Object.assign(pinch, { direction, last: now });
  else {
    pinch = { direction, last: now, time: now };
    requestAnimationFrame(pinchFrame);
  }
}, { passive: false });

window.addEventListener("keydown", event => {
  if (event.key === "Escape" && openMenu) {
    closeMenu(true);
    return;
  }
  if (!active || currentView !== "pdf" || !(event.ctrlKey || event.metaKey) || event.altKey) return;
  const direction = { "+": 1, "=": 1, "-": -1, "_": -1, "0": 0 }[event.key];
  if (direction === undefined) return;
  event.preventDefault();
  if (direction === 0) setZoom("fit-width", true);
  else zoomStepBy(direction);
});

window.addEventListener("resize", () => {
  if (resizeFrame !== undefined) return;
  resizeFrame = requestAnimationFrame(() => {
    resizeFrame = undefined;
    if (active) setScale(active.scaleFor(zoomMode));
    else syncPending();
  });
});

window.addEventListener("pagehide", () => {
  retire(pending);
  retire(active);
  pending = active = undefined;
});

// Toolbar and alternate views

const labels = {
  recompile: "Recompile",
  compiling: "Compiling\u2026",
  compileOptions: "Compile options",
  compileOnSave: "Compile on save",
  stopCompilation: "Stop compilation",
  logs: "Logs",
  live: "Live preview",
  liveError: "Live preview error",
  liveErrorLine: "(line {line})",
  liveLoadError: "Could not load the LaTeX preview files.",
  liveTikzFigure: "TikZ figure",
  liveToggle: "Live",
  backToPdf: "Back to PDF",
  download: "Download PDF",
  invertPages: "Invert page colors",
  previousPage: "Previous page",
  nextPage: "Next page",
  pageNumber: "Page number",
  zoomOut: "Zoom out",
  zoomIn: "Zoom in",
  zoom: "Zoom",
  fitWidth: "Fit width",
  fitPage: "Fit page",
  allLogs: "All logs",
  errors: "Errors",
  warnings: "Warnings",
  info: "Info",
  rawLogs: "Raw logs",
  goToSource: "Go to source",
  noLog: "No compilation log yet.",
  noEntries: "No log entries.",
  noErrors: "No errors.",
  noWarnings: "No warnings.",
  noInfo: "No info messages.",
};

const $ = selector => document.querySelector(selector);
const controls = {
  recompile: $("#recompile"),
  recompileLabel: $("#recompile-label"),
  compileMenuButton: $("#compile-menu-button"),
  compileOnSave: $("#compile-on-save"),
  stopCompile: $("#stop-compile"),
  logs: $("#logs"),
  badge: $("#log-badge"),
  back: $("#back"),
  liveToggle: $("#live-toggle"),
  download: $("#download"),
  invert: $("#invert"),
  previousPage: $("#previous-page"),
  nextPage: $("#next-page"),
  pageInput: $("#page-input"),
  pageCount: $("#page-count"),
  zoomOut: $("#zoom-out"),
  zoomIn: $("#zoom-in"),
  zoomMenuButton: $("#zoom-menu-button"),
  zoomMenu: $("#zoom-menu"),
  zoomLabel: $("#zoom-label"),
};
const logsSection = $("#logs-view");
const liveSection = $("#live-view");
const compileState = { compiling: false, compileOnSave: false };
const logView = createLogView(logsSection, labels, (file, line) => post({ type: "openSource", file, line }));
const liveView = createLiveView(liveSection, labels, post);
let currentView = "pdf";
let openMenu;

function setInvert(invert) {
  root.toggleAttribute("data-invert", invert);
  controls.invert.setAttribute("aria-pressed", String(invert));
}

function applyLabels() {
  for (const node of document.querySelectorAll("[data-label]")) node.textContent = labels[node.dataset.label];
  for (const node of document.querySelectorAll("[data-title]")) {
    node.title = labels[node.dataset.title];
    node.setAttribute("aria-label", node.title);
  }
  buildZoomMenu();
  updateCompileControls();
  updateLogBadge();
  logView.render();
  liveView.updateLabels();
}

function setLabels(values) {
  for (const [key, value] of Object.entries(values ?? {})) {
    if (key in labels && typeof value === "string") labels[key] = value;
  }
  applyLabels();
}

function updateCompileControls() {
  const { compiling, compileOnSave } = compileState;
  root.toggleAttribute("data-compiling", compiling);
  controls.recompile.disabled = compiling;
  controls.recompileLabel.textContent = compiling ? labels.compiling : labels.recompile;
  controls.compileOnSave.setAttribute("aria-checked", String(compileOnSave));
  controls.stopCompile.disabled = !compiling;
}

function setCompileState(state) {
  if (typeof state?.compiling === "boolean") compileState.compiling = state.compiling;
  if (typeof state?.compileOnSave === "boolean") compileState.compileOnSave = state.compileOnSave;
  updateCompileControls();
}

function updateLogBadge() {
  const badge = logBadge(logView.counts);
  controls.badge.hidden = !badge;
  if (!badge) return;
  controls.badge.dataset.severity = badge.severity;
  controls.badge.textContent = String(badge.count);
  controls.badge.title = `${labels[badge.severity === "error" ? "errors" : "warnings"]}: ${badge.count}`;
}

function setLog(log) {
  logView.setLog(log);
  updateLogBadge();
}

function showLogs(open) {
  if (open || currentView === "logs") showView(open ? "logs" : "pdf");
}

function showLive(open) {
  if (open || currentView === "live") showView(open ? "live" : "pdf");
}

/** A plain PDF file: no compile, logs, Live or download controls. */
function setStandalone() {
  root.toggleAttribute("data-standalone", true);
}

function setLiveAvailable(available) {
  controls.liveToggle.hidden = !available;
}

function showView(view) {
  if (currentView === view) return;
  const focused = document.activeElement;
  const outgoing = currentView === "logs" ? logsSection : currentView === "live" ? liveSection : viewer;
  const restoreFocus = outgoing.contains(focused) || focused === (currentView === "pdf" ? controls.logs : controls.back);
  currentView = view;
  post({ type: "viewChanged", view });
  closeMenu(false);
  root.toggleAttribute("data-alternate-view", view !== "pdf");
  logsSection.hidden = view !== "logs";
  liveView.show(view === "live");
  controls.logs.hidden = view !== "pdf";
  controls.back.hidden = view === "pdf";
  controls.liveToggle.setAttribute("aria-pressed", String(view === "live"));
  if (restoreFocus) (view === "pdf" ? controls.logs : controls.back).focus();
}

function buildZoomMenu() {
  controls.zoomMenu.replaceChildren(...ZOOM_MENU.flatMap((mode, index) => {
    const item = document.createElement("button");
    item.type = "button";
    item.setAttribute("role", "menuitemradio");
    item.dataset.zoom = String(mode);
    item.append(icon("check", "icon check"), mode === "fit-width" ? labels.fitWidth : mode === "fit-page" ? labels.fitPage : zoomPercent(mode));
    return index === 2 ? [document.createElement("hr"), item] : [item];
  }));
  updateZoomControls();
}

function updateZoomControls() {
  // Before the first document there is no scale yet, so name the mode instead.
  controls.zoomLabel.textContent = active ? zoomPercent(currentZoom())
    : typeof zoomMode === "number" ? zoomPercent(zoomMode) : labels[zoomMode === "fit-page" ? "fitPage" : "fitWidth"];
  for (const item of controls.zoomMenu.querySelectorAll("[data-zoom]")) {
    item.setAttribute("aria-checked", String(item.dataset.zoom === String(zoomMode)));
  }
  const zoom = currentZoom();
  controls.zoomOut.disabled = !active || zoom <= MIN_ZOOM + 1e-6;
  controls.zoomIn.disabled = !active || zoom >= MAX_ZOOM - 1e-6;
}

function currentPage() {
  return currentPageIndex(active.pages, active.scroller.scrollTop, active.scroller.clientHeight) + 1;
}

function updatePageControls() {
  const count = active?.pages.length ?? 0;
  const page = active ? currentPage() : 0;
  controls.pageCount.textContent = `/ ${count}`;
  if (document.activeElement !== controls.pageInput) controls.pageInput.value = active ? String(page) : "";
  controls.pageInput.disabled = !active;
  controls.previousPage.disabled = !active || page <= 1;
  controls.nextPage.disabled = !active || page >= count;
}

function schedulePageUpdate() {
  if (pageFrame !== undefined) return;
  pageFrame = requestAnimationFrame(() => {
    pageFrame = undefined;
    updatePageControls();
  });
}

function updateDocumentControls() {
  controls.download.disabled = !active;
  controls.zoomMenuButton.disabled = !active;
  updateZoomControls();
  updatePageControls();
}

function goToPage(page) {
  if (!active) return;
  const target = active.pages[Math.min(active.pages.length, Math.max(1, page)) - 1];
  active.scroller.scrollTop = target.top - pageGap;
  active.updateWindow();
  syncPending();
  updatePageControls();
}

function toggleMenu(button) {
  const menu = document.getElementById(button.getAttribute("aria-controls"));
  if (openMenu === menu) {
    closeMenu(false);
    return;
  }
  closeMenu(false);
  openMenu = menu;
  menu.hidden = false;
  button.setAttribute("aria-expanded", "true");
  menu.querySelector("button:not(:disabled)")?.focus();
}

function closeMenu(restoreFocus) {
  if (!openMenu) return;
  const button = document.querySelector(`[aria-controls="${openMenu.id}"]`);
  openMenu.hidden = true;
  openMenu = undefined;
  button.setAttribute("aria-expanded", "false");
  if (restoreFocus) button.focus();
}

document.addEventListener("pointerdown", event => {
  if (openMenu && !event.target.closest(".menu-anchor")?.contains(openMenu)) closeMenu(false);
});

controls.recompile.addEventListener("click", () => post({ type: "recompile" }));
controls.compileMenuButton.addEventListener("click", () => toggleMenu(controls.compileMenuButton));
controls.compileOnSave.addEventListener("click", () => {
  compileState.compileOnSave = !compileState.compileOnSave;
  updateCompileControls();
  post({ type: "setCompileOnSave", value: compileState.compileOnSave });
  closeMenu(true);
});
controls.stopCompile.addEventListener("click", () => {
  post({ type: "stopCompile" });
  closeMenu(true);
});
controls.logs.addEventListener("click", () => showLogs(true));
controls.back.addEventListener("click", () => showView("pdf"));
controls.liveToggle.addEventListener("click", () => post({ type: "showLive", value: currentView !== "live" }));
controls.download.addEventListener("click", () => post({ type: "download" }));
controls.invert.addEventListener("click", () => {
  const invert = !root.hasAttribute("data-invert");
  setInvert(invert);
  post({ type: "setInvertPages", value: invert });
});
controls.previousPage.addEventListener("click", () => active && goToPage(currentPage() - 1));
controls.nextPage.addEventListener("click", () => active && goToPage(currentPage() + 1));
controls.pageInput.addEventListener("keydown", event => {
  if (event.key === "Enter") {
    const page = active && parsePageInput(controls.pageInput.value, active.pages.length);
    if (page) goToPage(page);
    controls.pageInput.select();
    updatePageControls();
  }
  else if (event.key === "Escape") {
    controls.pageInput.blur();
  }
});
controls.pageInput.addEventListener("focus", () => controls.pageInput.select());
controls.pageInput.addEventListener("blur", updatePageControls);
controls.zoomOut.addEventListener("click", () => zoomStepBy(-1));
controls.zoomIn.addEventListener("click", () => zoomStepBy(1));
controls.zoomMenuButton.addEventListener("click", () => toggleMenu(controls.zoomMenuButton));
controls.zoomMenu.addEventListener("click", event => {
  const item = event.target.closest("[data-zoom]");
  if (!item) return;
  const { zoom } = item.dataset;
  setZoom(zoom.startsWith("fit-") ? zoom : Number(zoom), true);
  closeMenu(true);
});

applyLabels();
updateDocumentControls();

window.lightjetViewer = {
  show, scrollTo, setTheme, setZoom: value => setZoom(value), setCompileState, setLog, setLabels, showLogs, showLive, setLiveAvailable, setStandalone,
  setLiveSource: liveView.setSource, scrollLiveTo: liveView.scrollToLine,
};
post({ type: "ready" });
