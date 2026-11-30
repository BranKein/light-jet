const documentClasses = new Set(["article", "book", "report"]);
const supportedPackages = new Set(["color", "gensymb", "latexsym", "multicol", "textcomp", "textgreek", "xcolor"]);
const defaultClass = "\\documentclass{article}";
const documentStart = /\\(?:\\|%)|%[^\r\n]*|\\begin\s*\{document\}/g;
// Handle class/package declarations (including lists split across lines) and simple preamble-only settings.
const simpleArgument = String.raw`\{(?:[^{}\r\n]|\{[^{}\r\n]*\})*\}`;
const preambleCommand = new RegExp([
  /\\(?:\\|%)|%[^\r\n]*/.source,
  /\\(documentclass|usepackage)(\s*(?:\[[^\]]*\]\s*)?\{)((?:%[^\r\n]*|[^{}%])*)\}/.source,
  /^[ \t]*\\(?:geometry|hypersetup|setmainfont|setsansfont|setmonofont|graphicspath|bibliographystyle)/.source +
    /[ \t]*(?:\[[^\]\r\n]*\][ \t]*)?/.source + simpleArgument + /[ \t]*(?=%|$)/.source,
  /^[ \t]*\\(?:newcommand|renewcommand|providecommand|DeclareMathOperator)\*?[ \t]*/.source +
    /(?:\{\\[a-zA-Z@]+\}|\\[a-zA-Z@]+)[ \t]*(?:\[[^\]\r\n]*\][ \t]*){0,2}/.source +
    simpleArgument + /[ \t]*(?=%|$)/.source,
].join("|"), "gm");

function lineBreaks(text) {
  return (text.match(/\r\n?|\n/g) ?? []).join("");
}

export function prepareLiveSource(text) {
  let bodyStart = -1;
  for (const match of text.matchAll(documentStart)) {
    if (match[0].startsWith("\\begin")) {
      bodyStart = match.index;
      break;
    }
  }

  const fragment = bodyStart === -1;
  let hasClass = false;
  const declarations = [];
  const preamble = (fragment ? text : text.slice(0, bodyStart)).replace(preambleCommand, (match, command, prefix, names) => {
    if (match.startsWith("%") || match === "\\%" || match === "\\\\") return match;
    if (!command) return lineBreaks(match);

    let keptNames;
    if (command === "documentclass") {
      hasClass = true;
      keptNames = documentClasses.has(names.trim()) ? names : "article";
    }
    else {
      const packages = names.replace(/%[^\r\n]*/g, "").split(",").map(name => name.trim());
      const kept = packages.filter(name => supportedPackages.has(name));
      if (!kept.length) return lineBreaks(match);
      keptNames = kept.length === packages.length ? names : kept.join(",");
    }

    const declaration = "\\" + command + prefix + keptNames + "}";
    if (fragment) {
      declarations.push(declaration.replace(/\s*[\r\n]+\s*/g, " "));
      return lineBreaks(match);
    }
    return declaration + (keptNames === names ? "" : lineBreaks(names));
  });
  const header = hasClass ? "" : defaultClass;
  if (!fragment) return header + preamble + text.slice(bodyStart);
  // Keep the wrapper on the first line so parser line numbers refer to the source.
  return header + declarations.join("") + "\\begin{document}" + preamble + "\n\\end{document}";
}

function scrollFraction(section) {
  const range = section.scrollHeight - section.clientHeight;
  return range > 0 ? section.scrollTop / range : 0;
}

function restoreScroll(section, fraction) {
  section.scrollTop = fraction * Math.max(0, section.scrollHeight - section.clientHeight);
}

function loadStylesheet(parent, path) {
  const link = document.createElement("link");
  link.rel = "stylesheet";
  link.href = new URL(path, import.meta.url).href;
  return new Promise((resolve, reject) => {
    link.onload = () => resolve(link.sheet);
    link.onerror = reject;
    parent.append(link);
  });
}

export function createLiveView(section, labels, post) {
  const errorBar = section.querySelector(".live-error");
  const errorPrefix = errorBar.querySelector("[data-label]");
  const errorMessage = errorBar.querySelector(".live-error-message");
  const errorLine = errorBar.querySelector(".live-error-line");
  const content = section.querySelector(".live-content");
  let loading;
  let loadResult;
  let latest;
  let rendered;
  let frame;
  let paper;
  let failure;
  let hiddenScroll = 0;

  function updateLabels() {
    section.setAttribute("aria-label", labels.live);
    errorPrefix.hidden = !failure;
    errorBar.toggleAttribute("data-failed", Boolean(failure));
    errorMessage.textContent = failure?.message ?? "";
    errorLine.textContent = failure?.line ? labels.liveErrorLine.replace("{line}", failure.line) : "";
  }

  function load() {
    if (loading) return;
    const shadow = content.attachShadow({ mode: "open" });
    const styles = [
      loadStylesheet(shadow, "./latexjs/css/base.css"),
      loadStylesheet(shadow, "./latexjs/css/article.css"),
      loadStylesheet(shadow, "./latexjs/css/book.css"),
      loadStylesheet(shadow, "./latexjs/css/katex.css"),
      // Chromium resolves font faces at document scope. This sheet holds only @font-face rules.
      loadStylesheet(document.head, "./latexjs/fonts/katex.css"),
    ];
    paper = document.createElement("div");
    paper.className = "page";
    const theme = document.createElement("style");
    theme.textContent = `
      .page {
        box-sizing: border-box;
        min-width: 0;
        max-width: 56rem;
        margin: 0 auto;
        padding: clamp(16px, 4vw, 40px);
        background: var(--bg);
        color: var(--fg);
        text-align: start;
        overflow-wrap: anywhere;
      }
      .body { min-width: 0; }
      a { color: var(--accent); }
    `;
    shadow.append(theme, paper);

    loading = Promise.all([import("./latexjs/latex.mjs"), ...styles]).then(
      ([latex, , article, book]) => {
        loadResult = { latex, article, book };
        scheduleRender();
      },
      () => {
        loadResult = { failed: true };
        scheduleRender();
      },
    );
  }

  function scheduleRender() {
    if (!loadResult || latest === rendered || frame !== undefined) return;
    frame = requestAnimationFrame(render);
  }

  function render() {
    frame = undefined;
    rendered = latest;
    const { text, version } = rendered;
    const fraction = section.hidden ? hiddenScroll : scrollFraction(section);
    const started = performance.now();
    let message;
    try {
      if (loadResult.failed) throw new Error(labels.liveLoadError);
      const { parse, HtmlGenerator } = loadResult.latex;
      const generator = parse(prepareLiveSource(text), { generator: new HtmlGenerator({ hyphenate: false }) });
      const fragment = generator.domFragment();
      // Keep generated links from navigating the viewer away from the bridge page.
      for (const link of fragment.querySelectorAll('a[href]:not([href^="#"])')) link.removeAttribute("href");
      const bookLayout = generator.macroManager.stylesheets().includes("css/book.css");
      loadResult.article.disabled = bookLayout;
      loadResult.book.disabled = !bookLayout;
      generator.applyLengthsAndGeometryToDom(paper);
      paper.replaceChildren(fragment);
      failure = undefined;
      message = { type: "liveRendered", version, ms: Math.round(performance.now() - started) };
    }
    catch (error) {
      failure = { message: error?.message || String(error), line: error?.location?.start?.line ?? null };
      message = { type: "liveError", version, ...failure };
    }
    updateLabels();
    if (!section.hidden) restoreScroll(section, fraction);
    post(message);
  }

  return {
    show(open) {
      if (open === !section.hidden) return;
      if (!open) hiddenScroll = scrollFraction(section);
      section.hidden = !open;
      if (open) {
        load();
        restoreScroll(section, hiddenScroll);
      }
    },
    setSource(source) {
      if (typeof source?.text !== "string" || !Number.isFinite(source.version) || source.version < latest?.version) return;
      latest = { text: source.text, version: source.version };
      load();
      scheduleRender();
    },
    updateLabels,
  };
}
