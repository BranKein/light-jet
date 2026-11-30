import { getDocument, PDFWorker, TextLayer } from "./pdfjs/pdf.min.mjs";
import {
  canvasDimensions,
  capturePosition,
  clientPointToPdf,
  fitWidthScale,
  pdfBoxToPage,
  renderRange,
  restorePosition,
  visibleRange,
} from "./geometry.mjs";

// CID fonts without a ToUnicode map (e.g. Hangul from XeTeX) need the Adobe CMaps to load.
const CMAP_URL = new URL("./pdfjs/cmaps/", import.meta.url).href;

const root = document.documentElement;
const viewer = document.querySelector("#viewer");
const pageGap = parseFloat(getComputedStyle(root).getPropertyValue("--page-gap"));
const maxCanvasPixels = 4 * 1024 * 1024;
const maxCanvasSide = 8192;
const zoomStep = 1.2;

let active;
let pending;
let firstScroll;
let fitWidth = true;
let resizeFrame;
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
    }
    if (this.pages.length === 0) throw new Error("The PDF has no pages.");
    this.stack.append(placeholders);
    viewer.append(this.scroller);
  }

  get fittedScale() {
    return fitWidthScale(this.scroller.clientWidth - 2 * pageGap, this.widestPage);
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
  pending.layout(active?.scale ?? pending.fittedScale);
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
  }
  syncPending();
}

function setTheme({ dark, invertPages, background }) {
  root.toggleAttribute("data-dark", Boolean(dark));
  root.toggleAttribute("data-invert", Boolean(invertPages));
  if (background) root.style.setProperty("--viewer-background", background);
  else root.style.removeProperty("--viewer-background");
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
}

function zoom(multiplier) {
  fitWidth = multiplier === 0;
  const fit = active.fittedScale;
  const scale = fitWidth ? fit : Math.min(6 * fit, Math.max(0.25 * fit, active.scale * multiplier));
  setScale(scale);
}

viewer.addEventListener("wheel", event => {
  if (!active || !(event.ctrlKey || event.metaKey) || event.deltaY === 0) return;
  event.preventDefault();
  zoom(event.deltaY < 0 ? zoomStep : 1 / zoomStep);
}, { passive: false });

window.addEventListener("keydown", event => {
  if (!active || !(event.ctrlKey || event.metaKey)) return;
  const multiplier = { "+": zoomStep, "=": zoomStep, "-": 1 / zoomStep, "0": 0 }[event.key];
  if (multiplier === undefined) return;
  event.preventDefault();
  zoom(multiplier);
});

window.addEventListener("resize", () => {
  if (resizeFrame !== undefined) return;
  resizeFrame = requestAnimationFrame(() => {
    resizeFrame = undefined;
    if (active) setScale(fitWidth ? active.fittedScale : active.scale);
    else syncPending();
  });
});

window.addEventListener("pagehide", () => {
  retire(pending);
  retire(active);
  pending = active = undefined;
});

window.lightjetViewer = { show, scrollTo, setTheme };
post({ type: "ready" });
