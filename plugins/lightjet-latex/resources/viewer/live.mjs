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
]);
const listEnvironments = new Set(["itemize", "enumerate", "description"]);
const tableEnvironments = new Set(["tabular", "tabular*", "tabularx", "longtable"]);
const textCommands = new Set(["text", "textrm", "textnormal", "mbox", "textup", "textit", "textbf"]);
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
      if (opening && listEnvironments.has(name) && readGroup(text, env.end, "[")) {
        // enumitem options such as [nosep] or [label=(\alph*)] are not understood by latex.js.
        replace(start, readGroup(text, env.end, "[").end, "\\begin{" + name + "}");
      }
      else if (name === "minipage" && !math) {
        // latex.js has no minipage; its contents still render in the column flow.
        let argEnd = env.end;
        if (opening) {
          for (let option; (option = readGroup(text, argEnd, "["));) argEnd = option.end;
          argEnd = readGroup(text, argEnd)?.end ?? argEnd;
        }
        replace(start, argEnd, "");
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
    else if (referenceCommands.has(command) || command === "label" || command === "color") {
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

export function parseLiveDocument(text, { parse, HtmlGenerator }, labels) {
  let prefix = "lightjet-placeholder-";
  while (text.includes(prefix)) prefix += "-";
  const placeholders = new Map();
  function addPlaceholder(value) {
    const id = prefix + placeholders.size;
    placeholders.set(id, value);
    return "\\verb|" + id + "|";
  }
  function fillPlaceholders(fragment) {
    for (const node of placeholders.size ? fragment.querySelectorAll("code.tt") : []) {
      const placeholder = placeholders.get(node.textContent);
      if (!placeholder) continue;
      const document = node.ownerDocument;
      if (placeholder.box) {
        node.closest(".list.quote")?.classList.add("live-box");
        node.remove();
      }
      else if (placeholder.rule) {
        const rule = document.createElement("hr");
        rule.className = "live-rule";
        const paragraph = node.closest("p");
        (paragraph?.textContent.trim() === node.textContent ? paragraph : node).replaceWith(rule);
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
        figure.textContent = labels.liveTikzFigure;
        node.replaceWith(figure);
      }
      else {
        node.classList.add("live-omitted");
        node.textContent = placeholder.snippet;
      }
    }
    return fragment;
  }
  function renderCell(source) {
    const generator = parse("\\documentclass{article}\\begin{document}" + source + "\\end{document}", { generator: new HtmlGenerator({ hyphenate: false }) });
    const fragment = fillPlaceholders(generator.domFragment());
    return fragment.querySelector(".body") ?? fragment;
  }
  let source = prepareLiveSource(text, addPlaceholder);
  for (let attempt = 0; ; attempt++) {
    try {
      const generator = parse(source, { generator: new HtmlGenerator({ hyphenate: false }) });
      return { generator, fragment: fillPlaceholders(generator.domFragment()) };
    }
    catch (error) {
      const recovered = attempt < 24 && (dropUnknownMacro(source, error) ?? recoverLiveSource(source, error?.location?.start, addPlaceholder));
      if (!recovered || recovered === source) throw error;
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
      .live-verbatim { white-space: pre-wrap; font-size: 0.85em; margin: 0.6em 0; }
      .live-rule { border: 0; border-top: 1px solid; margin: 0.6em 0; opacity: 0.6; }
      .live-table { border-collapse: collapse; margin: 0.6em auto; }
      .live-table td { padding: 0.15em 0.6em; vertical-align: top; }
      .live-table.live-rule-above, .live-table tr.live-rule-above td { border-top: 1px solid; }
      .live-table tr.live-rule-below td { border-bottom: 1px solid; }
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
