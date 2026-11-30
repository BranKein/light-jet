const documentClasses = new Set(["article", "book", "report"]);
const supportedPackages = new Set(["color", "gensymb", "latexsym", "multicol", "textcomp", "textgreek", "xcolor"]);
const defaultClass = "\\documentclass{article}";
const documentToken = /\\verb\*?([^a-zA-Z@\s]).*?\1|%[^\r\n]*|\\begin\s*\{document\}|\\[^\r\n]|[{}]/g;
const macroCommands = new Set(["newcommand", "renewcommand", "providecommand", "def", "DeclareMathOperator"]);
const renewableCommands = new Set([
  "abstractname", "appendixname", "bibname", "chaptername", "contentsname", "figurename", "refname", "tablename",
  "thechapter", "thesection", "thesubsection", "thepage", "theequation", "labelenumi", "labelenumii", "labelitemi",
]);
const boxCommands = new Set(["newmdenv", "newtcolorbox", "newenvironment", "renewenvironment"]);
const figureEnvironments = new Set(["tikzpicture", "pgfpicture", "circuitikz", "forest"]);
const boxEnvironments = new Set(["mdframed", "tcolorbox", "framed"]);
const displayEnvironments = new Set(["align", "alignat", "equation", "flalign", "gather", "multline"]);
const matrixDelimiters = {
  psmallmatrix: ["(", ")"], bsmallmatrix: ["[", "]"], Bsmallmatrix: ["\\{", "\\}"],
  vsmallmatrix: ["|", "|"], Vsmallmatrix: ["\\Vert", "\\Vert"],
};
const referenceCommands = new Set(["ref", "pageref", "eqref", "autoref", "cite", "citep", "citet"]);
const formattingCommands = new Map([
  ["textcolor", 2], ["colorbox", 2], ["fcolorbox", 3], ["uline", 1], ["uwave", 1], ["sout", 1],
]);
// Skip comments, control symbols and inline verbatim before interpreting control words.
const bodyToken = /%[^\r\n]*|\\verb\*?([^a-zA-Z@\s]).*?\1|\\([a-zA-Z@]+|[^\r\n])|\$\$?/g;
const opaqueEnvironments = new Set(["verbatim", "verbatim*"]);
const beginOrEnd = /^\s*\{([a-zA-Z@][\w@*-]*)\}/;
let cachedPreamble;

function preserveLines(original, replacement = "") {
  const originalBreaks = original.match(/\r\n?|\n/g);
  if (!originalBreaks) return replacement;
  const replacementBreaks = replacement.match(/\r\n?|\n/g) ?? [];
  return replacement + originalBreaks.slice(replacementBreaks.length).join("");
}

function skipSpace(text, start) {
  const space = /(?:\s|%[^\r\n]*)*/y;
  space.lastIndex = start;
  space.test(text);
  return space.lastIndex;
}

function readGroup(text, start, open = "{") {
  start = skipSpace(text, start);
  if (text[start] !== open) return;
  const delimiters = [open === "{" ? "}" : "]"];
  for (let i = start + 1; i < text.length; i++) {
    const char = text[i];
    if (char === "\\") i++;
    else if (char === "%") {
      while (i + 1 < text.length && !/[\r\n]/.test(text[i + 1])) i++;
    }
    else if (char === "{") delimiters.push("}");
    else if (char === "[" && delimiters.at(-1) === "]") delimiters.push("]");
    else if (char === delimiters.at(-1)) {
      delimiters.pop();
      if (!delimiters.length) return { value: text.slice(start + 1, i), end: i + 1 };
    }
  }
}

function skipArguments(text, start) {
  let end = start;
  for (let group; (group = readGroup(text, end) ?? readGroup(text, end, "["));) {
    end = group.end;
  }
  return end;
}

function readMacro(text, start, command, macros) {
  const macroStart = skipSpace(text, start);
  const named = readGroup(text, macroStart);
  const name = /^\\([a-zA-Z@]+)$/.exec(named?.value.trim() ?? "")?.[1] ??
    /^\\([a-zA-Z@]+)/.exec(text.slice(macroStart))?.[1];
  if (!name) return;
  const nameEnd = named?.end ?? macroStart + name.length + 1;
  const acceptsParameters = command !== "def" && command !== "DeclareMathOperator";
  const arity = acceptsParameters ? readGroup(text, nameEnd, "[") : undefined;
  const defaultArg = arity ? readGroup(text, arity.end, "[") : undefined;
  const body = readGroup(text, defaultArg?.end ?? arity?.end ?? nameEnd);
  if (!body) return;
  const parameters = Number(arity?.value ?? 0);
  if (!Number.isInteger(parameters) || parameters < 0 || parameters > 9) return { end: body.end };
  const defined = macros.has(name) || renewableCommands.has(name);
  if ((command === "renewcommand" && !defined) || (command === "providecommand" && defined)) return { end: body.end };
  const expansion = command === "DeclareMathOperator" ?
    "\\operatorname" + (text[start - 1] === "*" ? "*" : "") + "{" + body.value + "}" : body.value;
  macros.set(name, {
    parameters,
    defaultArg: defaultArg && inlineMacro(defaultArg.value),
    expansion: inlineMacro(expansion),
  });
  return {
    end: body.end,
    definition: command === "DeclareMathOperator" ? "\\newcommand{\\" + name + "}{" + expansion + "}" : undefined,
    kept: true,
  };
}

function inlineMacro(text) {
  return text.replace(/\\[%\\]|%[^\r\n]*(?:\r\n?|\n|$)|\r\n?|\n/g, token =>
    token.startsWith("\\") ? token : token.startsWith("%") ? "" : " ");
}

function preparePreamble(text, fragment) {
  if (!fragment && cachedPreamble?.original === text) return cachedPreamble;
  const macros = new Map();
  const boxes = new Set(boxEnvironments);
  const theorems = new Map();
  const branches = [];
  const declarations = [];
  const parts = [];
  const token = /%[^\r\n]*|\s+|\\([a-zA-Z@]+)\*?|./gsy;
  let hasClass = false;
  let cursor = 0;
  for (let match; (match = token.exec(text));) {
    const [raw, command] = match;
    const start = match.index;
    const argsStart = token.lastIndex;
    if (/^[%\s]/.test(raw)) {
      parts.push(raw);
      cursor = argsStart;
      continue;
    }
    const declaration = command === "documentclass" || command === "usepackage";
    const macro = macroCommands.has(command);
    const environment = boxCommands.has(command) || command === "newtheorem";
    if (fragment && !declaration && !macro && !environment) break;
    let end = argsStart;
    let replacement = "";
    let definition;
    if (command?.startsWith("if")) branches.push(true);
    else if (command === "else" || command === "or") {
      if (branches.length) branches[branches.length - 1] = false;
    }
    else if (command === "fi") branches.pop();
    else if (command === "newif") {
      const name = /^\\if[a-zA-Z@]+/.exec(text.slice(skipSpace(text, end)));
      if (name) end = skipSpace(text, end) + name[0].length;
    }
    else if (macro && !branches.includes(false)) {
      const parsed = readMacro(text, argsStart, command, macros);
      end = parsed?.end ?? skipArguments(text, argsStart);
      if (parsed?.kept) definition = parsed.definition ?? text.slice(start, end);
    }
    else if (declaration && !branches.length) {
      const option = readGroup(text, argsStart, "[");
      const names = readGroup(text, option?.end ?? argsStart);
      if (names) {
        end = names.end;
        const list = names.value.replace(/%[^\r\n]*/g, "").split(",").map(name => name.trim());
        let kept;
        if (command === "documentclass" && !hasClass) {
          hasClass = true;
          kept = [documentClasses.has(list[0]) ? list[0] : "article"];
        }
        else if (command === "usepackage") kept = list.filter(name => supportedPackages.has(name));
        if (kept?.length) {
          replacement = kept.length === list.length && kept.every((name, i) => name === list[i]) ?
            text.slice(start, end) : text.slice(start, names.end - names.value.length - 1) + kept.join(",") + "}";
        }
      }
    }
    else {
      end = Math.max(end, skipArguments(text, command ? argsStart : start));
      if (environment && !branches.length) {
        const nameStart = readGroup(text, argsStart, "[")?.end ?? argsStart;
        const name = readGroup(text, nameStart)?.value.trim();
        if (name && command !== "newtheorem") boxes.add(name);
        if (name && command === "newtheorem") {
          const nameGroup = readGroup(text, nameStart);
          const sharedCounter = readGroup(text, nameGroup.end, "[");
          const title = readGroup(text, sharedCounter?.end ?? nameGroup.end);
          if (title) theorems.set(name, title.value);
        }
      }
    }
    const original = text.slice(start, end);
    // latex.js cannot read TeX definitions. We expand their invocations below.
    // Retain standalone definitions as comments for readable, line-aligned prepared source.
    if (definition && /^[ \t]*(?:%[^\r\n]*)?[\r\n]/.test(text.slice(end))) {
      replacement = "% " + definition.replace(/(\r\n?|\n)/g, "$1% ");
    }
    if (fragment && declaration && replacement) {
      declarations.push(replacement.replace(/%[^\r\n]*|[\r\n]+/g, " "));
      replacement = "";
    }
    parts.push(preserveLines(original, replacement));
    token.lastIndex = cursor = end;
  }
  const header = hasClass ? "" : defaultClass;
  const prepared = { original: text, header, text: parts.join(""), cursor, declarations, macros, boxes, theorems };
  if (!fragment) cachedPreamble = prepared;
  return prepared;
}

function findDocumentStart(text) {
  let depth = 0;
  for (const match of text.matchAll(documentToken)) {
    const [token] = match;
    if (token === "{") depth++;
    else if (token === "}") depth = Math.max(0, depth - 1);
    else if (!depth && token.startsWith("\\begin")) return { start: match.index, end: match.index + token.length };
  }
}

function readEnvironment(text, start) {
  const match = beginOrEnd.exec(text.slice(start));
  if (match) return { name: match[1], end: start + match[0].length };
}

function skipVerbatim(text, name, start) {
  const ending = "\\end{" + name + "}";
  const index = text.indexOf(ending, start);
  return index < 0 ? text.length : index + ending.length;
}

function replaceBody(text, preamble, addPlaceholder, expansionBudget, depth = 0, inMath = false) {
  const token = new RegExp(bodyToken);
  const parts = [];
  const displays = [];
  let cursor = 0;
  function replace(start, end, replacement) {
    parts.push(text.slice(cursor, start), preserveLines(text.slice(start, end), replacement));
    token.lastIndex = cursor = end;
  }
  for (let match; (match = token.exec(text));) {
    const [, , command] = match;
    const start = match.index;
    const end = token.lastIndex;
    if (match[0][0] === "$") inMath = !inMath;
    if (command === "(" || command === "[") inMath = true;
    if (command === ")" || command === "]") inMath = false;
    const math = inMath || displays.length > 0;
    const macro = preamble.macros.get(command);
    if (macro && depth < 16 && expansionBudget.remaining > 0) {
      const args = [];
      let macroEnd = end;
      if (macro.defaultArg !== undefined) {
        const optional = readGroup(text, macroEnd, "[");
        args.push(optional?.value ?? macro.defaultArg);
        macroEnd = optional?.end ?? macroEnd;
      }
      while (args.length < macro.parameters) {
        const group = readGroup(text, macroEnd);
        if (!group) break;
        args.push(group.value);
        macroEnd = group.end;
      }
      if (args.length === macro.parameters) {
        let expanded = macro.expansion.replace(/##|#([1-9])/g, (_, index) => index ? args[Number(index) - 1] ?? "" : "#");
        expansionBudget.remaining -= Math.max(1, expanded.length);
        if (expansionBudget.remaining < 0) continue;
        expanded = replaceBody(expanded, preamble, addPlaceholder, expansionBudget, depth + 1, math);
        if (/\\[a-zA-Z@]+$/.test(expanded) && /^[a-zA-Z@]/.test(text.slice(macroEnd))) expanded += " ";
        replace(start, macroEnd, expanded);
      }
      continue;
    }
    if (command === "begin" || command === "end") {
      const env = readEnvironment(text, end);
      if (!env) continue;
      const { name } = env;
      const opening = command === "begin";
      if (opening && opaqueEnvironments.has(name)) {
        token.lastIndex = skipVerbatim(text, name, env.end);
      }
      else if (opening && figureEnvironments.has(name)) {
        const figure = environmentRanges(text, start, name).ranges.at(-1);
        if (figure?.start === start) replace(start, figure.end, addPlaceholder({ figure: true }));
      }
      else if (preamble.boxes.has(name) || preamble.theorems.has(name)) {
        const option = opening ? readGroup(text, env.end, "[") : undefined;
        const title = opening ? preamble.theorems.get(name) : undefined;
        let heading = "";
        if (title) {
          const caption = inlineMacro(title + (option?.value ? " (" + option.value + ")" : ""));
          heading = "\\textbf{" + caption + ".} ";
        }
        else if (opening && preamble.boxes.has(name)) heading = addPlaceholder({ box: true });
        replace(start, option?.end ?? env.end, "\\" + command + "{quote}" + heading);
      }
      else if (Object.hasOwn(matrixDelimiters, name)) {
        const [left, right] = matrixDelimiters[name];
        replace(start, env.end, opening ?
          (math ? "" : "$") + "\\left" + left + "\\begin{smallmatrix}" :
          "\\end{smallmatrix}\\right" + right + (math ? "" : "$"));
      }
      else if (displayEnvironments.has(name.replace(/\*$/, ""))) {
        if (opening && !math) {
          displays.push(name);
          replace(start, env.end, "\\[" + match[0] + "{" + name + "}");
        }
        else if (!opening && displays.at(-1) === name) {
          displays.pop();
          replace(start, env.end, "\\end{" + name + "}\\]");
        }
      }
      continue;
    }
    if (command === "toprule" || command === "midrule" || command === "bottomrule") {
      replace(start, readGroup(text, end, "[")?.end ?? end, "\\hline ");
    }
    else if (referenceCommands.has(command) || command === "label" || command === "color") {
      let argEnd = end + (text[end] === "*" ? 1 : 0);
      for (let option; (option = readGroup(text, argEnd, "["));) argEnd = option.end;
      const argument = readGroup(text, argEnd);
      if (argument) replace(start, argument.end, referenceCommands.has(command) ? "??" : "");
    }
    else if (formattingCommands.has(command) && !math) {
      let argEnd = readGroup(text, end, "[")?.end ?? end;
      let content;
      for (let i = 0; i < formattingCommands.get(command); i++) {
        content = readGroup(text, argEnd);
        if (!content) break;
        argEnd = content.end;
      }
      if (content && depth < 16) {
        const inner = replaceBody(content.value, preamble, addPlaceholder, expansionBudget, depth + 1, math);
        replace(start, content.end, "{" + inner + "}");
      }
    }
  }
  return parts.length ? parts.join("") + text.slice(cursor) : text;
}

export function prepareLiveSource(text, addPlaceholder = value => value.figure ? "\\texttt{TikZ figure}" : "") {
  const document = findDocumentStart(text);
  const preamble = preparePreamble(document ? text.slice(0, document.start) : text, !document);
  const body = replaceBody(text.slice(document?.end ?? preamble.cursor), preamble, addPlaceholder, { remaining: 256_000 });
  if (document) return preamble.header + preamble.text + text.slice(document.start, document.end) + body;
  // Keep the wrapper on the first line so parser line numbers refer to the source.
  return preamble.header + preamble.declarations.join("") + "\\begin{document}" + preamble.text + body + "\n\\end{document}";
}

// Build matched ranges only for recovery or when skipping a figure. Start at the
// figure opener in the latter case so each skipped figure is scanned just once.
function environmentRanges(text, start, stopAt) {
  const token = new RegExp(bodyToken);
  token.lastIndex = start;
  const stack = [];
  const ranges = [];
  for (let match; (match = token.exec(text));) {
    const [, , command] = match;
    if (command !== "begin" && command !== "end") continue;
    const env = readEnvironment(text, token.lastIndex);
    if (!env) continue;
    token.lastIndex = env.end;
    if (command === "begin") {
      if (opaqueEnvironments.has(env.name)) token.lastIndex = skipVerbatim(text, env.name, env.end);
      else stack.push({ name: env.name, start: match.index });
    }
    else if (stack.at(-1)?.name === env.name) {
      const opening = stack.pop();
      ranges.push({ ...opening, end: env.end });
      if (stopAt === env.name && !stack.length) return { ranges, end: env.end };
    }
    else if (env.name === "document") return { ranges, end: match.index };
  }
  return { ranges, end: text.length };
}

export function recoverLiveSource(text, location, addPlaceholder) {
  const document = findDocumentStart(text);
  if (!document || !location?.line) return;
  const lines = /\r\n?|\n/g;
  let start = 0;
  for (let i = 1; i < location.line; i++) {
    if (!lines.exec(text)) return;
    start = lines.lastIndex;
  }
  lines.lastIndex = start;
  let end = lines.exec(text)?.index ?? text.length;
  const offset = location.offset ?? start + Math.max(0, (location.column ?? 1) - 1);
  if (offset < document.end || offset >= text.length) return;
  const { ranges, end: bodyEnd } = environmentRanges(text, document.end);
  if (offset >= bodyEnd) return;
  const range = ranges.find(range => range.start <= offset && offset < range.end);
  if (range) ({ start, end } = range);
  else {
    start = Math.max(start, document.end);
    end = Math.min(end, bodyEnd);
  }
  const original = text.slice(start, end);
  const snippet = original.trim().replace(/\s+/g, " ");
  if (!snippet) return;
  const placeholder = addPlaceholder({ snippet: snippet.length > 40 ? snippet.slice(0, 40) + "…" : snippet });
  return text.slice(0, start) + preserveLines(original, placeholder) + text.slice(end);
}

function parseLiveDocument(text, { parse, HtmlGenerator }, labels) {
  let prefix = "lightjet-placeholder-";
  while (text.includes(prefix)) prefix += "-";
  const placeholders = new Map();
  function addPlaceholder(value) {
    const id = prefix + placeholders.size;
    placeholders.set(id, value);
    return "\\verb|" + id + "|";
  }
  let source = prepareLiveSource(text, addPlaceholder);
  let firstError;
  for (let attempt = 0; ; attempt++) {
    try {
      const generator = parse(source, { generator: new HtmlGenerator({ hyphenate: false }) });
      const fragment = generator.domFragment();
      if (placeholders.size) {
        for (const node of fragment.querySelectorAll("code.tt")) {
          const placeholder = placeholders.get(node.textContent);
          if (!placeholder) continue;
          if (placeholder.box) {
            node.closest(".list.quote")?.classList.add("live-box");
            node.remove();
          }
          else if (placeholder.figure) {
            const figure = node.ownerDocument.createElement("span");
            figure.className = "live-figure";
            figure.textContent = labels.liveTikzFigure;
            node.replaceWith(figure);
          }
          else {
            node.classList.add("live-omitted");
            node.textContent = placeholder.snippet;
          }
        }
      }
      return { generator, fragment };
    }
    catch (error) {
      firstError ??= error;
      const recovered = attempt < 8 && recoverLiveSource(source, error?.location?.start, addPlaceholder);
      if (!recovered || recovered === source) throw firstError;
      source = recovered;
    }
  }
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
    for (const figure of paper?.querySelectorAll(".live-figure") ?? []) figure.textContent = labels.liveTikzFigure;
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
      .live-box { border-inline-start: 2px solid; padding-inline-start: 0.8em; }
      .live-figure, .live-omitted {
        display: inline-block;
        border: 1px solid;
        border-radius: 3px;
        padding: 0.15em 0.45em;
      }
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
      const { generator, fragment } = parseLiveDocument(text, loadResult.latex, labels);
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
