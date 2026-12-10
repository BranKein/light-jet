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
const bodyDeclarations = new Map([
  ["newcommand", 2], ["renewcommand", 2], ["providecommand", 2], ["setlength", 2], ["addtolength", 2], ["setcounter", 2],
  ["markboth", 2], ["markright", 1],
]);
// Rough sizes in em of the length registers used in \vspace and \hspace.
const registerLengths = { baselineskip: 1.2, parindent: 1.5, parskip: 0, smallskipamount: 0.3, medskipamount: 0.6, bigskipamount: 1.2 };
const listEnvironments = new Set(["itemize", "enumerate", "description"]);
const tableEnvironments = new Set(["tabular", "tabular*", "tabularx", "longtable"]);
const textCommands = new Set(["text", "textrm", "textnormal", "mbox", "textup", "textit", "textbf"]);
const paperSizes = {
  a4paper: [210, 297], letterpaper: [215.9, 279.4], a5paper: [148, 210], b5paper: [176, 250],
  legalpaper: [215.9, 355.6], executivepaper: [184.15, 266.7],
};
const pointsPerUnit = { pt: 1, bp: 72.27 / 72, mm: 72.27 / 25.4, cm: 72.27 / 2.54, in: 72.27, pc: 12 };
// LaTeX font sizes in points, \tiny to \Huge, for each class size option.
const fontSizes = {
  10: [5, 7, 8, 9, 10, 12, 14.4, 17.28, 20.74, 24.88],
  11: [6, 8, 9, 10, 10.95, 12, 14.4, 17.28, 20.74, 24.88],
  12: [6, 8, 10, 10.95, 12, 14.4, 17.28, 20.74, 24.88, 24.88],
};
const sizeNames = ["tiny", "scriptsize", "footnotesize", "small", "normalsize", "large", "Large", "LARGE", "huge", "Huge"];
const baseColors = {
  black: [0, 0, 0], white: [255, 255, 255], red: [255, 0, 0], green: [0, 255, 0], blue: [0, 0, 255],
  cyan: [0, 255, 255], magenta: [255, 0, 255], yellow: [255, 255, 0], gray: [128, 128, 128],
  darkgray: [64, 64, 64], lightgray: [191, 191, 191], brown: [191, 128, 64], lime: [191, 255, 0],
  olive: [128, 128, 0], orange: [255, 128, 0], pink: [255, 191, 191], purple: [191, 0, 64],
  teal: [0, 128, 128], violet: [128, 0, 128],
};
const beginOrEnd =/^\s*\{([a-zA-Z@][\w@*-]*)\}/;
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

// The start of the first \item of a list body, not one of a nested list.
function firstItem(text, start) {
  const token = /%[^\r\n]*|\\(begin|end)\s*\{[^}]*\}|\\item(?![a-zA-Z@])/g;
  token.lastIndex = start;
  for (let match, depth = 0; (match = token.exec(text));) {
    if (match[1] === "begin") depth++;
    else if (match[1] === "end" && --depth < 0) return;
    else if (match[0][0] === "\\" && !match[1] && depth === 0) return match.index;
  }
}

function skipArguments(text, start) {
  let end = start;
  for (let group; (group = readGroup(text, end) ?? readGroup(text, end, "["));) {
    end = group.end;
  }
  return end;
}

function readMacro(text, start, command, macros, counters) {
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
  // \renewcommand{\thefoo} restyles a counter declared with \newcounter{foo}.
  const defined = macros.has(name) || renewableCommands.has(name) || (name.startsWith("the") && counters?.has(name.slice(3)));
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

// The rest of the group, paragraph or environment that a \color declaration applies to.
function colorScopeEnd(text, start) {
  const token = /\\(?:begin|end)\s*\{|\\.|%[^\r\n]*|[{}]|\n[ \t]*(?:\r?\n)/gs;
  token.lastIndex = start;
  let depth = 0;
  for (let match; (match = token.exec(text));) {
    const value = match[0];
    if (value === "{" || value.startsWith("\\begin")) depth++;
    else if (value === "}" || value.startsWith("\\end")) {
      if (!depth--) return match.index;
    }
    else if (value[0] === "\n" && !depth) return match.index;
  }
  return text.length;
}

function preparePreamble(text, fragment) {
  if (!fragment && cachedPreamble?.original === text) return cachedPreamble;
  const macros = new Map();
  const boxes = new Set(boxEnvironments);
  const theorems = new Map();
  const branches = [];
  const declarations = [];
  const counters = new Set();
  // \newif switches by their \ifX name, set with \Xtrue or \Xfalse; the body keeps the active branch.
  const flags = new Map();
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
    const counter = command === "newcounter";
    const flag = /^(.+)(true|false)$/.exec(command ?? "");
    const switching = flag && flags.has("if" + flag[1]);
    if (fragment && !declaration && !macro && !environment && !counter && !switching && command !== "newif") break;
    let end = argsStart;
    let replacement = "";
    let definition;
    if (switching) {
      if (!branches.includes(false)) flags.set("if" + flag[1], flag[2] === "true");
    }
    else if (command?.startsWith("if")) branches.push(true);
    else if (command === "else" || command === "or") {
      if (branches.length) branches[branches.length - 1] = false;
    }
    else if (command === "fi") branches.pop();
    else if (command === "newif") {
      const name = /^\\if[a-zA-Z@]+/.exec(text.slice(skipSpace(text, end)));
      if (name) {
        end = skipSpace(text, end) + name[0].length;
        flags.set(name[0].slice(1), false);
      }
    }
    else if (counter && !branches.includes(false)) {
      // latex.js knows \newcounter, and macros such as \problem step the counter in the body.
      const name = readGroup(text, argsStart);
      end = readGroup(text, name?.end ?? argsStart, "[")?.end ?? name?.end ?? argsStart;
      if (name) {
        counters.add(name.value.trim());
        replacement = text.slice(start, end);
      }
    }
    else if (macro && !branches.includes(false)) {
      const parsed = readMacro(text, argsStart, command, macros, counters);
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
    if (fragment && (declaration || counter) && replacement) {
      declarations.push(replacement.replace(/%[^\r\n]*|[\r\n]+/g, " "));
      replacement = "";
    }
    parts.push(preserveLines(original, replacement));
    token.lastIndex = cursor = end;
  }
  const header = hasClass ? "" : defaultClass;
  const style = readDocumentStyle(fragment ? text.slice(0, cursor) : text);
  const prepared = { original: text, header, text: parts.join(""), cursor, declarations, macros, boxes, theorems, flags, counters, style };
  if (!fragment) cachedPreamble = prepared;
  return prepared;
}

const conditionals = new Set([
  "if", "ifx", "ifnum", "ifdim", "ifodd", "ifcat", "ifcase", "ifdefined", "ifcsname",
  "ifmmode", "ifvmode", "ifhmode", "ifinner", "ifvoid", "ifeof", "iftrue", "iffalse",
]);
const conditionalToken = /%[^\r\n]*|\\verb\*?([^a-zA-Z@\s]).*?\1|\\([a-zA-Z@]+)|\\./gs;
const emptinessTest = /\s*\\relax\s*\\detokenize\s*\{([^{}]*(?:\{[^{}]*\}[^{}]*)*)\}\s*\\relax/y;

// latex.js has no TeX conditionals, so keep the active branch where the test is known:
// a \newif switch, \iftrue, \iffalse, or the \if\relax\detokenize{#1}\relax check for an empty argument.
export function resolveConditionals(text, flags) {
  const token = new RegExp(conditionalToken);
  const parts = [];
  let cursor = 0;
  for (let match; (match = token.exec(text));) {
    const command = match[2];
    if (!command?.startsWith("if")) continue;
    let test = command === "iftrue" ? true : command === "iffalse" ? false : flags.get(command);
    let testEnd = token.lastIndex;
    if (command === "if") {
      emptinessTest.lastIndex = testEnd;
      const empty = emptinessTest.exec(text);
      if (empty) {
        test = !empty[1].trim();
        testEnd = emptinessTest.lastIndex;
      }
    }
    if (test === undefined) continue;
    const scan = new RegExp(conditionalToken);
    scan.lastIndex = testEnd;
    let depth = 0;
    let otherwise;
    let fi;
    for (let inner; !fi && (inner = scan.exec(text));) {
      const name = inner[2];
      if (conditionals.has(name) || flags.has(name)) depth++;
      else if (name === "else" && !depth) otherwise ??= inner;
      else if (name === "fi" && !depth--) fi = inner;
    }
    if (!fi) continue;
    const fiEnd = fi.index + fi[0].length;
    const [activeStart, activeEnd] = test ? [testEnd, otherwise?.index ?? fi.index] :
      otherwise ? [otherwise.index + otherwise[0].length, fi.index] : [fiEnd, fiEnd];
    parts.push(text.slice(cursor, match.index), preserveLines(text.slice(match.index, activeStart)),
      resolveConditionals(text.slice(activeStart, activeEnd), flags), preserveLines(text.slice(activeEnd, fiEnd)));
    token.lastIndex = cursor = fiEnd;
  }
  return parts.length ? parts.join("") + text.slice(cursor) : text;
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

// latex.js rejects a bare ] inside a macro argument, as in \textbf{[정의]}; brace it unless it closes an optional argument.
export function braceBrackets(text) {
  let result = "";
  let optional = 0;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (c === "\\") {
      const name = /^\\(?:[a-zA-Z@]+|.)/.exec(text.slice(i))[0];
      result += name;
      i += name.length - 1;
      if (text[i + 1] === "[" && /^\\(?:[a-zA-Z@]+|\\)$/.test(name)) {
        optional++;
        result += "[";
        i++;
      }
    }
    else if (c === "]" && optional) {
      optional--;
      result += c;
    }
    else if (c === "[" || c === "]") result += "{" + c + "}";
    else result += c;
  }
  return result;
}

function splitTopLevel(text, separator) {
  const parts = [];
  let depth = 0;
  let last = 0;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (c === "\\") {
      if (separator === "\\\\" && text[i + 1] === "\\" && !depth) {
        parts.push(text.slice(last, i));
        i++;
        const option = readGroup(text, i + 1, "[");
        if (option) i = option.end - 1;
        last = i + 1;
        continue;
      }
      i++;
    }
    else if (c === "{") depth++;
    else if (c === "}") depth--;
    else if (c === "$" && separator === "&") {
      const close = text.indexOf("$", i + 1);
      if (close > i) i = close;
    }
    else if (c === separator && !depth) {
      parts.push(text.slice(last, i));
      last = i + 1;
    }
  }
  parts.push(text.slice(last));
  return parts;
}

function readOptions(value = "") {
  const options = new Map();
  for (const part of splitTopLevel(value, ",")) {
    const [key, ...rest] = part.split("=");
    if (key.trim()) options.set(key.trim(), rest.join("=").trim().replace(/^\{([\s\S]*)\}$/, "$1"));
  }
  return options;
}

function lengthInPt(value, size) {
  const match = /^(-?(?:\d+\.?\d*|\.\d+))\s*(pt|bp|mm|cm|in|pc|em|ex)$/.exec(value?.trim() ?? "");
  if (!match) return;
  const number = Number(match[1]);
  return match[2] === "em" ? number * size : match[2] === "ex" ? number * size * 0.43 : number * pointsPerUnit[match[2]];
}

// Lengths become em of the body size so the whole page scales with its width, like a PDF page.
function emLength(value, size) {
  const points = lengthInPt(value, size);
  return points === undefined ? undefined : Number((points / size).toFixed(4)) + "em";
}

function modelColor(model, spec) {
  const values = spec.split(",").map(Number);
  let color;
  if (model === "HTML") color = /^[0-9a-f]{6}$/i.test(spec.trim()) ? [0, 2, 4].map(i => parseInt(spec.trim().slice(i, i + 2), 16)) : undefined;
  else if (model === "RGB" && values.length === 3) color = values;
  else if (model === "rgb" && values.length === 3) color = values.map(value => value * 255);
  else if (model === "gray" && values.length === 1) color = [values[0] * 255, values[0] * 255, values[0] * 255];
  else if (model === "cmyk" && values.length === 4) color = values.slice(0, 3).map(value => 255 * (1 - value) * (1 - values[3]));
  return color?.every(Number.isFinite) ? color : undefined;
}

// Reads xcolor expressions such as ansblue, gray!50 and red!30!blue as [r, g, b].
export function parseColor(spec, colors = new Map()) {
  const parts = spec.replace(/\s+/g, "").split("!");
  const named = name => colors.get(name) ?? baseColors[name];
  let color = named(parts[0]);
  for (let i = 1; color && i < parts.length; i += 2) {
    const percent = Number(parts[i]);
    const other = i + 1 < parts.length ? named(parts[i + 1]) : baseColors.white;
    if (!Number.isFinite(percent) || !other) return;
    color = color.map((value, j) => value * percent / 100 + other[j] * (1 - percent / 100));
  }
  return color?.map(value => Math.round(Math.min(255, Math.max(0, value))));
}

function cssColor(color) {
  return "#" + color.map(value => value.toString(16).padStart(2, "0")).join("");
}

function boxStyle(options, colors, size) {
  const color = name => options.has(name) ? parseColor(options.get(name), colors) : undefined;
  const background = color("backgroundcolor");
  const line = color("linecolor") ?? baseColors.black;
  const width = emLength(options.get("linewidth") ?? "0.4pt", size);
  const sides = ["top", "right", "bottom", "left"].map(side => options.get(side + "line") === "false" ? "0" : width);
  const inner = ["innertopmargin", "innerrightmargin", "innerbottommargin", "innerleftmargin"]
    .map((name, i) => emLength(options.get(name) ?? (i % 2 ? "10pt" : "5pt"), size) ?? "0.5em");
  const skip = ["skipabove", "skipbelow"].map(name => emLength(options.get(name) ?? "6pt", size) ?? "0.5em");
  return [
    background && "background: " + cssColor(background),
    "border: 0 solid " + cssColor(line),
    "border-width: " + sides.join(" "),
    "padding: " + inner.join(" "),
    "margin: " + skip[0] + " 0 " + skip[1],
  ].filter(Boolean).join("; ");
}

// Collects what the PDF layout depends on: page geometry, body size, fonts, spacing, colors and box frames.
export function readDocumentStyle(text) {
  const source = text.replace(/(^|[^\\])%[^\r\n]*/g, "$1");
  const style = { size: 10, paper: paperSizes.letterpaper, margins: undefined, lengths: {}, fonts: {}, colors: new Map(), boxes: new Map() };
  const geometry = new Map();
  const command = /\\(documentclass|usepackage|geometry|setlength|setlist|setmainfont|setmainhangulfont|definecolor|newmdenv)(?![a-zA-Z@])/g;
  for (let match; (match = command.exec(source));) {
    const name = match[1];
    const option = readGroup(source, command.lastIndex, "[");
    const first = readGroup(source, option?.end ?? command.lastIndex);
    if (!first && name !== "newmdenv") continue;
    if (name === "documentclass") {
      for (const value of option?.value.split(",") ?? []) {
        const key = value.trim();
        if (/^1[012]pt$/.test(key)) style.size = Number(key.slice(0, 2));
        if (paperSizes[key]) style.paper = paperSizes[key];
      }
    }
    else if ((name === "usepackage" && first.value.trim() === "geometry") || name === "geometry") {
      for (const [key, value] of readOptions(name === "geometry" ? first.value : option?.value)) {
        if (paperSizes[key]) style.paper = paperSizes[key];
        else geometry.set(key, value);
      }
    }
    else if (name === "setlength") {
      const value = readGroup(source, first.end)?.value;
      const key = first.value.trim().slice(1);
      if (key === "parindent" || key === "parskip") style.lengths[key] = value;
    }
    else if (name === "setlist" && !option) {
      for (const [key, value] of readOptions(first.value)) {
        if (key === "itemsep" || key === "topsep" || key === "parsep") style.lengths[key] = value;
        if (key === "nosep" || key === "noitemsep") style.lengths.itemsep = "0pt";
        if (key === "nosep") style.lengths.topsep = style.lengths.parsep = "0pt";
      }
    }
    else if (name === "setmainfont") style.fonts.main = first.value.trim();
    else if (name === "setmainhangulfont") style.fonts.hangul = first.value.trim();
    else if (name === "definecolor") {
      const model = readGroup(source, first.end);
      const spec = model && readGroup(source, model.end);
      const color = spec && modelColor(model.value.trim(), spec.value);
      if (color) style.colors.set(first.value.trim(), color);
    }
    else if (name === "newmdenv") {
      const box = readGroup(source, option?.end ?? command.lastIndex);
      if (box) style.boxes.set(box.value.trim(), readOptions(option?.value));
    }
  }
  // Points per millimetre, then the side margins geometry resolves when only some are given.
  const toMm = value => {
    const points = lengthInPt(value, style.size);
    return points === undefined ? undefined : points * 25.4 / 72.27;
  };
  const [paperWidth] = style.paper;
  const margin = toMm(geometry.get("margin") ?? geometry.get("hmargin"));
  let left = toMm(geometry.get("left") ?? geometry.get("lmargin") ?? geometry.get("inner")) ?? margin;
  let right = toMm(geometry.get("right") ?? geometry.get("rmargin") ?? geometry.get("outer")) ?? margin;
  const textWidth = toMm(geometry.get("textwidth") ?? geometry.get("width"));
  if (textWidth !== undefined) {
    if (left === undefined && right === undefined) left = right = (paperWidth - textWidth) / 2;
    else if (left === undefined) left = paperWidth - textWidth - right;
    else right ??= paperWidth - textWidth - left;
  }
  if (left !== undefined || right !== undefined) {
    left ??= right;
    right ??= left;
    const top = toMm(geometry.get("top") ?? geometry.get("tmargin") ?? geometry.get("vmargin")) ?? margin ?? 25;
    const bottom = toMm(geometry.get("bottom") ?? geometry.get("bmargin") ?? geometry.get("vmargin")) ?? margin ?? 25;
    style.margins = { left, right, top, bottom };
  }
  for (const [name, options] of style.boxes) style.boxes.set(name, boxStyle(options, style.colors, style.size));
  return style;
}

function quoteFont(name) {
  return '"' + name.replace(/["\\]/g, "") + '"';
}

// Page CSS for one document style. Sizes follow the LaTeX classes and scale with the page width.
function documentStyleSheet(style) {
  const sizes = fontSizes[style.size];
  const normal = sizes[4];
  const ratio = index => Number((sizes[index] / normal).toFixed(4));
  const length = (name, fallback) => emLength(style.lengths[name] ?? "", style.size) ?? fallback;
  const fonts = [style.fonts.main, "KaTeX_Main", style.fonts.hangul, "Apple SD Gothic Neo", "Noto Serif CJK KR", "serif"]
    .filter(Boolean).map(name => name === "serif" ? name : quoteFont(name)).join(", ");
  const sizeRules = sizeNames.map((name, index) => `.${name} { font-size: calc(var(--size) * ${ratio(index)}); }`).join("\n");
  return `
    .page {
      --font: ${fonts};
      --parindent: ${length("parindent", "1.5em")};
      --parskip: ${length("parskip", "0px")};
      --smallskipamount: 0.3em;
      --medskipamount: 0.6em;
      --bigskipamount: 1.2em;
      --labelsep: 0.5em;
      font-family: var(--font);
    }
    .page .list { --topsep: ${length("topsep", "0.8em")}; --parsep: ${length("parsep", "0.4em")}; --itemsep: ${length("itemsep", "0.4em")}; }
    .page .list .list { --topsep: ${length("topsep", "0.4em")}; --parsep: ${length("parsep", "0.2em")}; --itemsep: ${length("itemsep", "0.2em")}; }
    .page .list.center, .page .list.flushleft, .page .list.flushright { --topsep: 0.6em; }
    ${sizeRules}
    .katex { font-family: ${fonts.replace(/^"[^"]*", (?="KaTeX_Main")/, "")}; }
    h2 { font-size: calc(var(--size) * ${ratio(6)}); }
    h3 { font-size: calc(var(--size) * ${ratio(5)}); }
    h4 { font-size: var(--size); }
    .title { font-size: calc(var(--size) * ${ratio(7)}); }
    .author, .date { font-size: calc(var(--size) * ${ratio(5)}); }
  `;
}

// Turns a tabular body into rows of cell sources; latex.js has no tabular support.
export function parseTabular(body, name = "tabular") {
  let cursor = 0;
  const skips = name === "tabular*" || name === "tabularx" ? 2 : 1;
  cursor = readGroup(body, cursor, "[")?.end ?? cursor;
  for (let i = 0; i < skips; i++) cursor = readGroup(body, cursor)?.end ?? cursor;
  const rows = [];
  for (let row of splitTopLevel(body.slice(cursor), "\\\\")) {
    row = row.replace(/%[^\r\n]*/g, "");
    const rule = /\\(hline|toprule|midrule|bottomrule|cline\s*\{[^}]*\})/.test(row);
    row = row.replace(/\\(hline|toprule|midrule|bottomrule)\b|\\cline\s*\{[^}]*\}/g, "").trim();
    if (!row) {
      if (rule && rows.length) rows.at(-1).ruleBelow = true;
      else if (rule) rows.ruleAbove = true;
      continue;
    }
    const cells = splitTopLevel(row, "&").map(cell => {
      const multi = /^\s*\\multicolumn\s*\{(\d+)\}\s*\{[^}]*\}\s*\{([\s\S]*)\}\s*$/.exec(cell);
      return multi ? { span: Number(multi[1]), source: multi[2].trim() } : { span: 1, source: cell.trim() };
    });
    rows.push({ cells, ruleAbove: rule });
  }
  return rows;
}

/** KaTeX arrays only know l, c, r, | and :, so other column specifiers are simplified or dropped. */
function mathColumns(spec) {
  let columns = "";
  for (let i = 0; i < spec.length; i++) {
    const char = spec[i];
    if ("lcr|:".includes(char)) columns += char;
    else if ("@!<>".includes(char)) i = (readGroup(spec, i + 1)?.end ?? i + 1) - 1;
    else if ("pmbw".includes(char)) {
      let groupEnd = readGroup(spec, i + 1)?.end ?? i + 1;
      if (char === "w") groupEnd = readGroup(spec, groupEnd)?.end ?? groupEnd;
      columns += "l";
      i = groupEnd - 1;
    }
    else if (char === "*") {
      const count = readGroup(spec, i + 1);
      const repeated = count && readGroup(spec, count.end);
      if (!repeated) continue;
      columns += mathColumns(repeated.value).repeat(Math.min(Number.parseInt(count.value, 10) || 0, 64));
      i = repeated.end - 1;
    }
  }
  return columns;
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
    // latex.js rejects the \| control symbol in math, so use its \Vert name.
    if (command === "|" && math) {
      replace(start, end, "\\Vert ");
      continue;
    }
    // latex.js also rejects the \; \: \> spaces, so use their names, or a plain skip in text (where \> is a tab stop).
    if (command === ";" || command === ":" || command === ">" && math) {
      const thick = command === ";";
      replace(start, end, math ? (thick ? "\\thickspace " : "\\medspace ") : `\\hspace{${thick ? "0.2778" : "0.2222"}em}`);
      continue;
    }
    const macro = preamble.macros.get(command);
    if (macro && depth < 16 && expansionBudget.remaining > 0) {
      const args = [];
      let macroEnd = end;
      if (macro.defaultArg !== undefined) {
        const optional = readGroup(text, macroEnd, "[");
        args.push(optional?.value ?? macro.defaultArg);
        macroEnd = optional?.end ?? macroEnd;
      }
      const single = /\s*(\\[a-zA-Z@]+|\\.|[^\s{}%\\])/y;
      while (args.length < macro.parameters) {
        // A blank line is a \par that ends the arguments in TeX, so the missing ones are left empty.
        if (/\n[ \t]*\n/.test(text.slice(macroEnd, skipSpace(text, macroEnd)).replace(/%[^\r\n]*(\r?\n[ \t]*)?/g, ""))) {
          while (args.length < macro.parameters) args.push("");
          break;
        }
        const group = readGroup(text, macroEnd);
        single.lastIndex = macroEnd;
        // TeX also takes one token as an argument, as in \MI XY.
        const token = group ? undefined : single.exec(text);
        if (!group && !token) break;
        args.push(group?.value ?? token[1]);
        macroEnd = group?.end ?? single.lastIndex;
      }
      if (args.length === macro.parameters) {
        let expanded = macro.expansion.replace(/##|#([1-9])/g, (_, index) => index ? args[Number(index) - 1] ?? "" : "#");
        expanded = resolveConditionals(expanded, preamble.flags);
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
      if (opening && listEnvironments.has(name) && !math) {
        // enumitem options such as [nosep] or [label=(\alph*)] are not understood by latex.js.
        const optionsEnd = readGroup(text, env.end, "[")?.end ?? env.end;
        // latex.js drops a whole list with content before its first \item, so that content moves above the list.
        const itemStart = firstItem(text, optionsEnd);
        const before = itemStart === undefined ? "" : text.slice(optionsEnd, itemStart);
        if (/\S/.test(before.replace(/%[^\r\n]*/g, ""))) {
          replace(start, itemStart, replaceBody(before, preamble, addPlaceholder, expansionBudget, depth + 1, false) + "\\begin{" + name + "}");
        }
        else if (optionsEnd !== env.end) replace(start, optionsEnd, "\\begin{" + name + "}");
      }
      else if (name === "minipage" && !math) {
        // latex.js has no minipage; its contents still render in the column flow.
        let argEnd = env.end;
        if (opening) {
          for (let option; (option = readGroup(text, argEnd, "["));) argEnd = option.end;
          argEnd = readGroup(text, argEnd)?.end ?? argEnd;
          // latex.js cannot group a list, so a centered minipage becomes a center block that keeps \centering inside.
          const centered = /^\s*\\centering(?![a-zA-Z@])/.exec(text.slice(argEnd));
          const whole = centered && environmentRanges(text, start, name).ranges.at(-1);
          if (whole?.start === start) {
            const inner = text.slice(argEnd + centered[0].length, whole.end - "\\end{minipage}".length);
            replace(start, whole.end, "\\begin{center}" + replaceBody(inner, preamble, addPlaceholder, expansionBudget, depth + 1, false) + "\\end{center}");
            continue;
          }
        }
        replace(start, argEnd, "");
      }
      else if (opening && math && (name === "array" || name === "subarray")) {
        const position = readGroup(text, env.end, "[");
        const spec = readGroup(text, position?.end ?? env.end);
        const columns = spec && mathColumns(spec.value);
        // KaTeX has no [t]/[b] position argument, so it is dropped too.
        if (columns !== undefined && (position || columns !== spec.value)) {
          replace(start, spec.end, `\\begin{${name}}{${columns}}`);
        }
      }
      else if (opening && tableEnvironments.has(name) && !math) {
        const table = environmentRanges(text, start, name).ranges.at(-1);
        if (table?.start === start) {
          const rows = parseTabular(text.slice(env.end, table.end - ("\\end{" + name + "}").length), name);
          for (const row of rows) {
            for (const cell of row.cells) cell.source = replaceBody(cell.source, preamble, addPlaceholder, expansionBudget, depth + 1, false);
          }
          replace(start, table.end, addPlaceholder({ table: rows }));
        }
      }
      else if (opening && opaqueEnvironments.has(name)) {
        // latex.js fails on some verbatim lines, so the block is shown as preformatted text instead.
        const verbatimEnd = skipVerbatim(text, name, env.end);
        const content = text.slice(env.end, Math.max(env.end, verbatimEnd - ("\\end{" + name + "}").length));
        replace(start, verbatimEnd, addPlaceholder({ verbatim: content.replace(/^[ \t]*\r?\n/, "").replace(/\r?\n[ \t]*$/, "") }));
      }
      else if (opening && figureEnvironments.has(name)) {
        const figure = environmentRanges(text, start, name).ranges.at(-1);
        if (figure?.start === start) replace(start, figure.end, addPlaceholder({ figure: true }));
      }
      // A box is text, so an environment defined in the preamble but used in math, as \newenvironment{psmallmatrix}, is not one.
      else if ((preamble.boxes.has(name) || preamble.theorems.has(name)) && !math) {
        const option = opening ? readGroup(text, env.end, "[") : undefined;
        const title = opening ? preamble.theorems.get(name) : undefined;
        let heading = "";
        if (title) {
          const caption = inlineMacro(title + (option?.value ? " (" + option.value + ")" : ""));
          heading = "\\textbf{" + caption + ".} ";
        }
        else if (opening && preamble.boxes.has(name)) heading = addPlaceholder({ box: preamble.style.boxes.get(name) ?? "" });
        replace(start, option?.end ?? env.end, "\\" + command + "{quote}" + heading);
      }
      else if (Object.hasOwn(matrixDelimiters, name)) {
        const [left, right] = matrixDelimiters[name];
        replace(start, env.end, opening ?
          (math ? "" : "$") + "\\left" + left + "\\begin{smallmatrix}" :
          "\\end{smallmatrix}\\right" + right + (math ? "" : "$"));
      }
      else if (displayEnvironments.has(name.replace(/\*$/, ""))) {
        // latex.js only renders KaTeX's inner environments, so align becomes \[\begin{aligned}..\end{aligned}\].
        const base = name.replace(/\*$/, "");
        const inner = base === "gather" ? "gathered" : base === "equation" || base === "multline" ? "" : "aligned";
        if (opening && !math) {
          displays.push(name);
          const argEnd = base === "alignat" ? readGroup(text, env.end)?.end ?? env.end : env.end;
          replace(start, argEnd, "\\[" + (inner && "\\begin{" + inner + "}"));
        }
        else if (!opening && displays.at(-1) === name) {
          displays.pop();
          replace(start, env.end, (inner && "\\end{" + inner + "}") + "\\]");
        }
      }
      continue;
    }
    if (command === "setcounter" && preamble.counters.has(readGroup(text, end)?.value.trim())) continue;
    if (bodyDeclarations.has(command)) {
      // Layout settings in the body, such as \renewcommand{\arraystretch}{1.25}, have no effect on the preview.
      let declarationEnd = end + (text[end] === "*" ? 1 : 0);
      for (let i = 0; i < bodyDeclarations.get(command); i++) {
        declarationEnd = readGroup(text, declarationEnd, "[")?.end ?? declarationEnd;
        declarationEnd = readGroup(text, declarationEnd)?.end ?? declarationEnd;
      }
      replace(start, declarationEnd, "");
    }
    else if (command === "hfill" || command === "vfill") replace(start, end, " ");
    else if ((command === "vspace" || command === "hspace") && !math) {
      // latex.js only takes plain lengths, and a failed \vspace{-\baselineskip} would drop every \vspace in the document.
      const star = text[end] === "*" ? 1 : 0;
      const length = readGroup(text, end + star);
      if (!length?.value.includes("\\")) continue;
      // Like \hfill, a rubber \hspace{\fill} is only a space here.
      if (/\\(?:fill|stretch)(?![a-zA-Z@])/.test(length.value)) {
        replace(start, length.end, command === "hspace" ? " " : "");
        continue;
      }
      const register = /^\s*(-?)\s*([\d.]*)\s*\\([a-zA-Z@]+)\s*$/.exec(length.value);
      const size = register && registerLengths[register[3]];
      replace(start, length.end, size === undefined ? "" : `\\${command}${star ? "*" : ""}{${register[1]}${(Number(register[2] || 1) * size).toFixed(3)}em}`);
    }
    else if ((command === "hbox" || command === "vbox") && !math) {
      // latex.js has no TeX boxes, so only their group stays, without a "to 6in" width.
      const spec = /\s*(?:to|spread)\s*(?:-?[\d.]+\s*[a-z]{2}|\\[a-zA-Z@]+)/y;
      spec.lastIndex = end;
      replace(start, spec.test(text) ? spec.lastIndex : end, "");
    }
    else if (command === "includegraphics" && !math) {
      let argEnd = end + (text[end] === "*" ? 1 : 0);
      for (let option; (option = readGroup(text, argEnd, "["));) argEnd = option.end;
      const file = readGroup(text, argEnd);
      if (file) replace(start, file.end, addPlaceholder({ figure: true, image: file.value.trim() }));
    }
    else if (command === "hrule" || (command === "rule" && !math)) {
      let ruleEnd = end;
      if (command === "rule") {
        ruleEnd = readGroup(text, ruleEnd, "[")?.end ?? ruleEnd;
        for (let i = 0; i < 2; i++) ruleEnd = readGroup(text, ruleEnd)?.end ?? ruleEnd;
      }
      replace(start, ruleEnd, addPlaceholder({ rule: true }));
    }
    else if (command === "!" && math) {
      // latex.js reads \! as a text-mode symbol inside boxes; KaTeX knows the named form.
      replace(start, end, "\\negthinspace ");
    }
    else if (textCommands.has(command) && math) {
      // latex.js ends math at a nested $, so turn \text{a $x$ b} into \text{a }x\text{ b}.
      const group = readGroup(text, end);
      if (group && /\$|\\\(/.test(group.value)) {
        const inner = group.value.replace(/\$([^$]*)\$|\\\(([\s\S]*?)\\\)/g, (_, a, b) => "}" + (a ?? b) + "\\" + command + "{");
        replace(start, group.end, "\\" + command + "{" + replaceBody(inner, preamble, addPlaceholder, expansionBudget, depth + 1, true) + "}");
      }
    }
    else if (command === "toprule" || command === "midrule" || command === "bottomrule") {
      replace(start, readGroup(text, end, "[")?.end ?? end, "\\hline ");
    }
    else if (command === "color" || command === "textcolor" || command === "colorbox") {
      // Text colors become marker pairs that the DOM pass wraps in a span; KaTeX reads hex colors in math, written without # since latex.js takes # as a parameter.
      let argEnd = end;
      const model = readGroup(text, argEnd, "[");
      argEnd = model?.end ?? argEnd;
      const name = readGroup(text, argEnd);
      if (!name) continue;
      const rgb = model ? modelColor(model.value.trim(), name.value) : parseColor(name.value, preamble.style.colors);
      const content = command === "color" ? undefined : readGroup(text, name.end);
      if (command !== "color" && !content) continue;
      if (math) {
        replace(start, name.end, rgb && command !== "colorbox" ? "\\" + command + "{" + cssColor(rgb).slice(1) + "}" : "");
        continue;
      }
      const scopeEnd = content ? content.end - 1 : colorScopeEnd(text, name.end);
      const inner = replaceBody(text.slice(content ? content.end - content.value.length - 1 : name.end, scopeEnd),
        preamble, addPlaceholder, expansionBudget, depth + 1, false);
      if (!rgb || depth >= 16) replace(start, content?.end ?? scopeEnd, content ? "{" + inner + "}" : inner);
      else {
        const marker = { [command === "colorbox" ? "background" : "color"]: cssColor(rgb) };
        const open = addPlaceholder(marker);
        const close = addPlaceholder({ colorEnd: marker });
        replace(start, content?.end ?? scopeEnd, (content ? "{" : "") + open + inner + close + (content ? "}" : ""));
      }
    }
    else if (command === "tableofcontents") replace(start, end, "\\tableofcontents" + addPlaceholder({ toc: true }));
    else if (referenceCommands.has(command) || command === "label") {
      let argEnd = end + (text[end] === "*" ? 1 : 0);
      for (let option; (option = readGroup(text, argEnd, "["));) argEnd = option.end;
      const argument = readGroup(text, argEnd);
      if (argument) replace(start, argument.end, referenceCommands.has(command) ? "??" : "");
    }
    else if (!math && depth < 16 && /^[a-zA-Z]/.test(command ?? "") && /[\]\\]/.test(readGroup(text, end)?.value ?? "")) {
      // Brackets may only appear after macro expansion, as in \subsection{.. \slide{6-19}}.
      const group = readGroup(text, end);
      const inner = replaceBody(group.value, preamble, addPlaceholder, expansionBudget, depth + 1, false);
      if (inner.includes("]")) replace(start, group.end, "\\" + command + "{" + braceBrackets(inner) + "}");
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

// Lines where text may not go: math, tables, figures and verbatim, and lists before their first \item.
const unmarkedEnvironments = new Set([
  ...displayEnvironments, ...tableEnvironments, ...figureEnvironments, ...opaqueEnvironments,
  "array", "eqnarray", "math", "displaymath", "tabbing", "picture",
]);
const lineToken = /%[^\r\n]*|\\verb\*?([^a-zA-Z@\s]).*?\1|\\(begin|end)\s*\{([^}]*)\}|\\(item)(?![a-zA-Z@])|\\[()[\]]|\\[a-zA-Z@]+|\\.|\$\$?|[{}]/g;

// Puts a line marker at the start of each body line that begins in plain text, so double-clicks can map the preview to source lines.
export function markLines(text, firstLine, addPlaceholder) {
  const parts = [];
  const stack = [];
  let depth = 0;
  let math = false;
  let line = firstLine;
  for (const source of text.split(/(?<=\n)/)) {
    const lead = /^[ \t]*/.exec(source)[0].length;
    const rest = source.slice(lead);
    const safe = () => depth === 0 && !math && stack.every(env => !env.unmarked && !env.needsItem);
    let marked = source;
    if (/^\\item(?![a-zA-Z@])/.test(rest)) {
      const top = stack.at(-1);
      if (top) top.needsItem = false;
      const item = readGroup(source, lead + 5, "[")?.end ?? lead + 5;
      const at = skipSpace(source, item);
      if (safe()) marked = source.slice(0, at) + addPlaceholder({ line }) + source.slice(at);
    }
    else if (rest.trim() && !/^(?:%|\\(?:end|centering|\\)(?![a-zA-Z@])|[[\]{}&])/.test(rest) && safe()) {
      marked = source.slice(0, lead) + addPlaceholder({ line }) + rest;
    }
    parts.push(marked);
    for (const match of source.matchAll(lineToken)) {
      const [token, , command, name, item] = match;
      if (token === "{") depth++;
      else if (token === "}") depth = Math.max(0, depth - 1);
      else if (token[0] === "$" || token === "\\(" || token === "\\[") math = token[0] === "$" ? !math : true;
      else if (token === "\\)" || token === "\\]") math = false;
      else if (item && stack.length) stack.at(-1).needsItem = false;
      else if (command === "begin") stack.push({ name, unmarked: unmarkedEnvironments.has(name.replace(/\*$/, "")), needsItem: listEnvironments.has(name) });
      else if (command === "end" && stack.at(-1)?.name === name) stack.pop();
    }
    line++;
  }
  return parts.join("");
}

export function prepareLiveSource(text, addPlaceholder = value => value.figure ? "\\texttt{TikZ figure}" : "", context = {}) {
  const document = findDocumentStart(text);
  const preamble = preparePreamble(document ? text.slice(0, document.start) : text, !document);
  context.style = preamble.style;
  const bodyStart = document?.end ?? preamble.cursor;
  let body = verbatimBlocks(resolveConditionals(text.slice(bodyStart), preamble.flags), text.slice(0, bodyStart));
  if (context.markLines) body = markLines(body, text.slice(0, bodyStart).split("\n").length, addPlaceholder);
  body = replaceBody(body, preamble, addPlaceholder, { remaining: 256_000 });
  if (document) return preamble.header + preamble.text + text.slice(document.start, document.end) + body;
  // Keep the wrapper on the first line so parser line numbers refer to the source.
  return preamble.header + preamble.declarations.join("") + "\\begin{document}" + preamble.text + body + "\n\\end{document}";
}

// fancyvrb and listings blocks, and the ones a preamble defines with them, become plain verbatim blocks.
function verbatimBlocks(body, preamble) {
  const names = new Set(["Verbatim", "BVerbatim", "LVerbatim", "lstlisting"]);
  for (const match of preamble.matchAll(/\\(?:DefineVerbatimEnvironment|lstnewenvironment)\s*\{\s*([a-zA-Z@*]+)\s*\}/g)) names.add(match[1]);
  const block = /\\begin\s*\{([a-zA-Z@*]+)\}(\[[^\]\r\n]*\])?/g;
  const parts = [];
  let cursor = 0;
  for (let match; (match = block.exec(body));) {
    if (!names.has(match[1])) continue;
    const ending = body.indexOf("\\end{" + match[1] + "}", block.lastIndex);
    if (ending < 0) break;
    parts.push(body.slice(cursor, match.index), "\\begin{verbatim}", (match[2] ?? "").replace(/[^\r\n]/g, ""), body.slice(block.lastIndex, ending), "\\end{verbatim}");
    block.lastIndex = cursor = ending + match[1].length + 6;
  }
  return parts.join("") + body.slice(cursor);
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

// A command latex.js does not know is dropped everywhere in the body at once, instead of one line per attempt.
export function dropUnknownMacro(text, error) {
  const name = /^unknown macro: \\([a-zA-Z@]+)$/.exec(error?.message ?? "")?.[1];
  const document = findDocumentStart(text);
  if (!name || !document) return;
  // A math command used in text, such as \boxed{..}, is wrapped in $..$ where it failed.
  const at = text.lastIndexOf("\\" + name, error.location?.start?.offset ?? -1);
  const argument = at >= document.end && readGroup(text, at + name.length + 1);
  if (argument && error.location.start.offset - at <= 1) {
    return text.slice(0, at) + "$" + text.slice(at, argument.end) + "$" + text.slice(argument.end);
  }
  const pattern = new RegExp("\\\\" + name + "(?![a-zA-Z@])\\*?", "g");
  const body = text.slice(document.end);
  if (!pattern.test(body)) return;
  return text.slice(0, document.end) + body.replace(pattern, "");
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

// A block placeholder replaces its whole paragraph when nothing else in it has content; line markers stay before it.
function replaceBlock(node, block, isLineMark) {
  const paragraph = node.closest("p");
  const children = paragraph ? [...paragraph.childNodes] : [];
  const alone = paragraph && children.every(child => child === node || isLineMark(child) ||
    (!child.textContent.trim() && (child.nodeType === Node.TEXT_NODE || child.localName === "span")));
  if (alone) paragraph.replaceWith(...children.filter(isLineMark), block);
  else node.replaceWith(block);
}

// latex.js leaves \tableofcontents empty, so the entries are copied from the numbered headings.
function fillContents(toc, fragment) {
  const document = toc.ownerDocument;
  for (const heading of fragment.querySelectorAll("h2[id], h3[id], h4[id]")) {
    if (heading.tagName === "H4") continue;
    const entry = document.createElement("a");
    entry.className = "live-toc-" + heading.tagName.toLowerCase();
    entry.dataset.target = heading.id;
    const text = heading.cloneNode(true);
    const number = /^\s*(\d[\d.]*)\s/.exec(text.textContent)?.[1];
    if (number) {
      const walker = document.createTreeWalker(text, NodeFilter.SHOW_TEXT);
      let rest = number.length;
      for (let node; (node = walker.nextNode());) {
        const trimmed = node.textContent.trimStart();
        const cut = Math.min(rest, trimmed.length);
        node.textContent = trimmed.slice(cut).trimStart();
        rest -= cut;
        if (rest <= 0 && node.textContent) break;
      }
      const label = document.createElement("span");
      label.className = "live-toc-number";
      label.textContent = number;
      entry.append(label);
    }
    const title = document.createElement("span");
    title.append(...text.childNodes);
    entry.append(title);
    toc.append(entry);
  }
}

function renderTable(document, rows, renderCell) {
  const table = document.createElement("table");
  table.className = "live-table";
  if (rows.ruleAbove) table.classList.add("live-rule-above");
  for (const row of rows) {
    const tr = table.insertRow();
    if (row.ruleAbove) tr.classList.add("live-rule-above");
    if (row.ruleBelow) tr.classList.add("live-rule-below");
    for (const cell of row.cells) {
      const td = tr.insertCell();
      if (cell.span > 1) td.colSpan = cell.span;
      try {
        const body = renderCell(cell.source);
        const paragraph = body.querySelector("p");
        td.append(...(body.children.length === 1 && paragraph ? paragraph.childNodes : body.childNodes));
      }
      catch {
        td.textContent = cell.source;
      }
    }
  }
  return table;
}

export function parseLiveDocument(text, { parse, HtmlGenerator }, labels, { markLines = true } = {}) {
  let prefix = "lightjet-placeholder-";
  while (text.includes(prefix)) prefix += "-";
  const placeholders = new Map();
  function addPlaceholder(value) {
    const id = prefix + placeholders.size;
    placeholders.set(id, value);
    return "\\verb|" + id + "|";
  }
  const isLineMark = node => node.classList?.contains("live-line") || placeholders.get(node.localName === "code" && node.textContent)?.line !== undefined;
  function fillPlaceholders(fragment) {
    const colorStarts = new Map();
    const colorEnds = [];
    const lineMarks = [];
    for (const node of placeholders.size ? fragment.querySelectorAll("code.tt") : []) {
      const placeholder = placeholders.get(node.textContent);
      if (!placeholder) continue;
      const document = node.ownerDocument;
      if (placeholder.line) {
        const mark = document.createElement("span");
        mark.className = "live-line";
        mark.dataset.line = placeholder.line;
        node.replaceWith(mark);
        lineMarks.push(mark);
      }
      else if (placeholder.box !== undefined) {
        const box = node.closest(".list.quote");
        box?.classList.add("live-box");
        if (placeholder.box) box?.setAttribute("style", placeholder.box);
        node.remove();
      }
      else if (placeholder.color || placeholder.background) colorStarts.set(placeholder, node);
      else if (placeholder.colorEnd) colorEnds.push([placeholder.colorEnd, node]);
      else if (placeholder.toc) {
        const toc = document.createElement("div");
        toc.className = "live-toc";
        replaceBlock(node, toc, isLineMark);
      }
      else if (placeholder.rule) {
        const rule = document.createElement("hr");
        rule.className = "live-rule";
        replaceBlock(node, rule, isLineMark);
      }
      else if (placeholder.verbatim !== undefined) {
        const pre = document.createElement("pre");
        pre.className = "live-verbatim";
        pre.textContent = placeholder.verbatim;
        node.replaceWith(pre);
      }
      else if (placeholder.table) node.replaceWith(renderTable(document, placeholder.table, renderCell));
      else if (placeholder.figure) {
        const figure = document.createElement("span");
        figure.className = "live-figure";
        // An image is shown by its file name; the page cannot load local files.
        if (placeholder.image) figure.dataset.image = placeholder.image;
        figure.textContent = placeholder.image ?? labels.liveTikzFigure;
        node.replaceWith(figure);
      }
      else {
        node.classList.add("live-omitted");
        node.textContent = placeholder.snippet;
      }
    }
    // Inner colors close first, so wrapping from the last end marker keeps outer ranges intact.
    for (const [marker, end] of colorEnds.reverse()) {
      const start = colorStarts.get(marker);
      colorStarts.delete(marker);
      if (start?.parentNode && end.parentNode && start.compareDocumentPosition(end) & Node.DOCUMENT_POSITION_FOLLOWING) {
        const range = end.ownerDocument.createRange();
        range.setStartAfter(start);
        range.setEndBefore(end);
        const span = end.ownerDocument.createElement("span");
        if (marker.color) span.style.color = marker.color;
        else span.style.backgroundColor = marker.background;
        span.append(range.extractContents());
        range.insertNode(span);
      }
      start?.remove();
      end.remove();
    }
    for (const start of colorStarts.values()) start.remove();
    // A paragraph that only held markers, as before a heading, would add an empty gap.
    for (const mark of lineMarks) {
      const paragraph = mark.parentNode?.closest?.("p");
      if (paragraph && !paragraph.textContent.trim() && !paragraph.querySelector(":not(span)")) paragraph.replaceWith(...paragraph.querySelectorAll(".live-line"));
    }
    for (const toc of fragment.querySelectorAll(".live-toc")) fillContents(toc, fragment);
    return fragment;
  }
  function renderCell(source) {
    const generator = parse("\\documentclass{article}\\begin{document}" + source + "\\end{document}", { generator: new HtmlGenerator({ hyphenate: false }) });
    const fragment = fillPlaceholders(generator.domFragment());
    return fragment.querySelector(".body") ?? fragment;
  }
  const context = { markLines };
  let source = prepareLiveSource(text, addPlaceholder, context);
  for (let attempt = 0; ; attempt++) {
    try {
      const generator = parse(source, { generator: new HtmlGenerator({ hyphenate: false }) });
      return { generator, fragment: fillPlaceholders(generator.domFragment()), style: context.style };
    }
    catch (error) {
      const recovered = attempt < 24 && (dropUnknownMacro(source, error) ?? recoverLiveSource(source, error?.location?.start, addPlaceholder));
      if (!recovered || recovered === source) throw error;
      source = recovered;
    }
  }
}

// The index of the last line marker before node, or -1.
function markBefore(marks, node) {
  let low = 0;
  let high = marks.length - 1;
  let found = -1;
  while (low <= high) {
    const middle = (low + high) >> 1;
    if (marks[middle].compareDocumentPosition(node) & Node.DOCUMENT_POSITION_FOLLOWING) {
      found = middle;
      low = middle + 1;
    }
    else high = middle - 1;
  }
  return found;
}

// The source position of a double-clicked word: the first line from line up to next that contains it, else line itself.
export function findWord(text, line, next, word) {
  const lines = text.split(/\r\n?|\n/);
  for (let index = line; word && index < Math.max(next, line + 1) && index <= lines.length; index++) {
    const column = lines[index - 1].indexOf(word);
    if (column >= 0) return { line: index, column: column + 1 };
  }
  return { line, column: 1 };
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

function applyDocumentStyle(paper, sheet, style) {
  const css = documentStyleSheet(style);
  if (sheet.textContent !== css) sheet.textContent = css;
  const [paperWidth, paperHeight] = style.paper;
  const paperPoints = paperWidth * 72.27 / 25.4;
  // Body text keeps its share of the paper width, so line breaks stay close to the PDF.
  paper.style.setProperty("--size", `calc(var(--pw) * ${(style.size / paperPoints).toFixed(5)})`);
  const share = mm => Number((mm / paperWidth * 100).toFixed(3));
  const margins = style.margins ?? { left: paperWidth * 0.18, right: paperWidth * 0.18, top: paperHeight * 0.12, bottom: paperHeight * 0.12 };
  if (style.margins) {
    paper.style.setProperty("--marginleftwidth", share(margins.left) + "%");
    paper.style.setProperty("--textwidth", share(paperWidth - margins.left - margins.right) + "%");
    paper.style.setProperty("--marginrightwidth", share(margins.right) + "%");
  }
  paper.style.paddingTop = `calc(var(--pw) * ${share(margins.top) / 100})`;
  paper.style.paddingBottom = `calc(var(--pw) * ${share(margins.bottom) / 100})`;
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
  let documentStyle;
  let failure;
  let hiddenScroll = 0;
  // The source of the page now on screen, and a line to scroll to once the first page renders.
  let shown;
  let pendingLine;

  function updateLabels() {
    section.setAttribute("aria-label", labels.live);
    errorPrefix.hidden = !failure;
    errorBar.toggleAttribute("data-failed", Boolean(failure));
    errorMessage.textContent = failure?.message ?? "";
    errorLine.textContent = failure?.line ? labels.liveErrorLine.replace("{line}", failure.line) : "";
    for (const figure of paper?.querySelectorAll(".live-figure:not([data-image])") ?? []) figure.textContent = labels.liveTikzFigure;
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
    // The page is always white paper with black ink, scaled to the pane like a PDF page fitted to width.
    theme.textContent = `
      :host { display: block; container-type: inline-size; }
      .page {
        --pw: clamp(480px, 100cqw - 32px, 1000px);
        box-sizing: border-box;
        width: var(--pw);
        margin: 16px auto;
        background: #fff;
        color: #000;
        color-scheme: light;
        box-shadow: 0 0 0 1px rgb(0 0 0 / 12%), 0 2px 10px rgb(0 0 0 / 18%);
        overflow-wrap: anywhere;
      }
      .body { min-width: 0; }
      a { color: inherit; }
      .katex-display { overflow-x: auto; overflow-y: hidden; }
      .live-box { margin-left: 0; margin-right: 0; border: 0.04em solid; padding: 0.45em 0.9em; }
      .live-toc { margin-top: 0.8em; }
      .live-toc a { display: flex; cursor: pointer; text-decoration: none; }
      .live-toc a:hover > span:last-child { text-decoration: underline; }
      .live-toc-h2 { font-weight: bold; margin-top: 0.9em; }
      .live-toc-h3 { margin-top: 0.35em; padding-left: 1.5em; }
      .live-toc-number { flex: none; min-width: 1.6em; }
      .live-toc-h3 .live-toc-number { min-width: 2.4em; }
      .live-verbatim { white-space: pre-wrap; font-size: 0.85em; margin: 0.6em 0; }
      .live-rule { border: 0; border-top: 1px solid; margin: 0.6em 0; opacity: 0.6; }
      .live-table { border-collapse: collapse; margin: 0.6em auto; }
      .live-table td { padding: 0.15em 0.6em; vertical-align: top; }
      .live-table.live-rule-above, .live-table tr.live-rule-above td { border-top: 1px solid; }
      .live-table tr.live-rule-below td { border-bottom: 1px solid; }
      .page { position: relative; }
      .live-sync {
        position: absolute;
        left: 0;
        right: 0;
        height: 1.5em;
        border-left: 3px solid #d87313;
        background: rgb(255 184 71 / 35%);
        pointer-events: none;
        animation: live-sync-fade 1s both;
      }
      @keyframes live-sync-fade {
        0%, 65% { opacity: 1; }
        100% { opacity: 0; }
      }
      .live-figure, .live-omitted {
        display: inline-block;
        border: 1px solid;
        border-radius: 3px;
        padding: 0.15em 0.45em;
      }
    `;
    documentStyle = document.createElement("style");
    shadow.append(theme, documentStyle, paper);
    paper.addEventListener("click", event => {
      const target = event.target.closest?.("[data-target]")?.dataset.target;
      if (target) paper.querySelector("#" + CSS.escape(target))?.scrollIntoView({ block: "start" });
    });
    paper.addEventListener("dblclick", event => {
      if (!shown) return;
      const selection = shadow.getSelection?.() ?? document.getSelection();
      const node = selection?.anchorNode && paper.contains(selection.anchorNode) ? selection.anchorNode : event.target;
      const marks = paper.querySelectorAll(".live-line");
      const index = markBefore(marks, node);
      if (index < 0) return;
      const line = Number(marks[index].dataset.line);
      const next = Number(marks[index + 1]?.dataset.line ?? line + 1);
      post({ type: "liveDoubleClicked", version: shown.version, ...findWord(shown.text, line, next, selection?.toString().trim()) });
    });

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
      const { generator, fragment, style } = parseLiveDocument(text, loadResult.latex, labels);
      // Keep generated links from navigating the viewer away from the bridge page.
      for (const link of fragment.querySelectorAll('a[href]:not([href^="#"])')) link.removeAttribute("href");
      const bookLayout = generator.macroManager.stylesheets().includes("css/book.css");
      loadResult.article.disabled = bookLayout;
      loadResult.book.disabled = !bookLayout;
      generator.applyLengthsAndGeometryToDom(paper);
      applyDocumentStyle(paper, documentStyle, style);
      paper.replaceChildren(fragment);
      shown = rendered;
      failure = undefined;
      message = { type: "liveRendered", version, ms: Math.round(performance.now() - started) };
    }
    catch (error) {
      failure = { message: error?.message || String(error), line: error?.location?.start?.line ?? null };
      message = { type: "liveError", version, ...failure };
    }
    updateLabels();
    if (!section.hidden) restoreScroll(section, fraction);
    if (shown && pendingLine !== undefined) scrollToLine(pendingLine);
    post(message);
  }

  // Scrolls to the 1-based source line: its marker, or a point between the markers around it, and flashes it.
  function scrollToLine(line) {
    pendingLine = shown ? undefined : line;
    if (!shown || section.hidden) return;
    const marks = [...paper.querySelectorAll(".live-line")];
    let best;
    for (const mark of marks) {
      const markLine = Number(mark.dataset.line);
      if (markLine <= line && markLine > Number(best?.dataset.line ?? 0)) best = mark;
    }
    if (!best) return;
    const paperTop = paper.getBoundingClientRect().top;
    // A mark before a heading sits in its top margin, so measure the first text after the mark.
    const top = mark => {
      const next = marks[marks.indexOf(mark) + 1];
      const walker = document.createTreeWalker(paper, NodeFilter.SHOW_TEXT);
      walker.currentNode = mark;
      let text = walker.nextNode();
      while (text && !text.data.trim()) text = walker.nextNode();
      const range = document.createRange();
      if (text && !(next && next.compareDocumentPosition(text) & Node.DOCUMENT_POSITION_FOLLOWING)) range.selectNodeContents(text);
      else range.selectNode(mark);
      return range.getBoundingClientRect().top - paperTop;
    };
    const start = Number(best.dataset.line);
    const following = marks.slice(marks.indexOf(best) + 1).find(mark => Number(mark.dataset.line) > start);
    let y = top(best);
    if (following && line > start) y += (top(following) - y) * Math.min(1, (line - start) / (Number(following.dataset.line) - start));
    section.scrollTop += paperTop - section.getBoundingClientRect().top + y - section.clientHeight / 3;
    paper.querySelector(".live-sync")?.remove();
    const flash = document.createElement("div");
    flash.className = "live-sync";
    flash.style.top = y + "px";
    flash.addEventListener("animationend", () => flash.remove(), { once: true });
    paper.append(flash);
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
    scrollToLine(line) {
      if (Number.isInteger(line) && line > 0) scrollToLine(line);
    },
    updateLabels,
  };
}
