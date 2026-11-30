import katex from "./katex/katex.mjs";
import { checkItems, typeset } from "./mathcore.mjs";

const preview = document.getElementById("preview");
const formula = document.getElementById("formula");
const status = document.getElementById("status");
const themeStyle = document.documentElement.style;
const defaultUnsupportedLabel = "Preview unavailable: {0}";

let macros = {};
let unsupportedLabel = defaultUnsupportedLabel;
let lastRenderId = -Infinity;
let lastGoodMarkup = "";
let visibleMarkup = "";

function post(message) {
  const json = JSON.stringify(message);
  if (window.lightjetBridge?.post) {
    window.lightjetBridge.post(json);
  }
  else {
    console.log(json);
  }
}

function setMacros(projectMacros) {
  macros = { ...projectMacros };
}

function setTheme({ foreground, background, fontSizePx }) {
  themeStyle.setProperty("--math-foreground", foreground);
  themeStyle.setProperty("--math-background", background);
  themeStyle.setProperty("--math-font-size", `${fontSizePx}px`);
}

function setLabels(labels) {
  unsupportedLabel = labels.unsupported ?? defaultUnsupportedLabel;
}

function render(id, tex, display) {
  if (id < lastRenderId) {
    return;
  }
  lastRenderId = id;

  const { markup, error, unsupported } = typeset(katex, tex, display, macros, true);
  if (!error && !unsupported.length) {
    lastGoodMarkup = markup;
  }
  const nextMarkup = error ? lastGoodMarkup : markup;
  if (nextMarkup !== visibleMarkup) {
    formula.innerHTML = nextMarkup;
    visibleMarkup = nextMarkup;
  }
  formula.classList.toggle("dimmed", error !== null);

  const statusText = error?.message ?? (unsupported.length
    ? unsupportedLabel.replaceAll("{0}", () => unsupported.join(", "))
    : "");
  status.textContent = statusText;
  status.hidden = !statusText;
  status.classList.toggle("error", error !== null);

  const { width, height } = preview.getBoundingClientRect();
  post({
    type: "rendered",
    id,
    ok: error === null,
    width: Math.ceil(width),
    height: Math.ceil(height),
    error,
    unsupported,
  });
}

function check(batchId, items) {
  post({ type: "checked", batchId, results: checkItems(katex, items, macros) });
}

window.lightjetMath = { setMacros, setTheme, setLabels, render, check };

// Font faces normally load on first use. Load them before reporting any geometry.
await Promise.all(Array.from(document.fonts, font => font.load()));
await document.fonts.ready;
post({ type: "ready" });

if (new URLSearchParams(window.location.search).has("demo")) {
  render(0, String.raw`\int_{-\infty}^{\infty} e^{-x^2}\,dx = \sqrt{\pi}`, true);
}
