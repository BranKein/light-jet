export function renderOptions(display, macros, throwOnError) {
  return {
    displayMode: display,
    throwOnError,
    strict: "ignore",
    trust: false,
    output: "htmlAndMathml",
    errorColor: "currentColor",
    // KaTeX defines \R itself. In this preview its definition comes from the project.
    macros: { "\\R": undefined, ...macros },
  };
}

export function classifyError(err, tex) {
  const message = err.rawMessage ?? err.message;
  const command = /^Undefined control sequence: (.+)$/.exec(message);
  if (command) {
    return { error: null, unsupported: [command[1]] };
  }
  const environment = /^(?:No such|Unknown) environment: (.+)$/.exec(message);
  if (environment) {
    return { error: null, unsupported: [`\\begin{${environment[1]}}`] };
  }

  let start = 0;
  let end = tex.length;
  if (Number.isInteger(err.position)) {
    start = Math.min(Math.max(err.position, 0), tex.length);
    if (start === tex.length && start > 0) {
      end = tex.trimEnd().length || tex.length;
      const lastCharacterWidth = end > 1 && tex.codePointAt(end - 2) > 0xffff ? 2 : 1;
      start = end - lastCharacterWidth;
    }
    else {
      end = Math.min(start + Math.max(err.length ?? 1, 1), tex.length);
    }
  }
  return { error: { message, start, end }, unsupported: [] };
}

/** Returns the brace group that starts at `start` after optional spaces, or null. */
function readGroup(text, start, open = "{", close = "}") {
  let index = start;
  while (/\s/.test(text[index] ?? "")) index++;
  if (text[index] !== open) return null;
  let depth = 0;
  for (let i = index; i < text.length; i++) {
    if (text[i] === "\\") i++;
    else if (text[i] === open) depth++;
    else if (text[i] === close && --depth === 0) return { value: text.slice(index + 1, i), end: i + 1 };
  }
  return null;
}

/** KaTeX arrays only know l, c, r, | and :, so other column specifiers are simplified or dropped. */
function arrayColumns(spec) {
  let columns = "";
  for (let i = 0; i < spec.length; i++) {
    const char = spec[i];
    if ("lcr|:".includes(char) || /\s/.test(char)) columns += char;
    else if ("@!<>".includes(char)) {
      const end = readGroup(spec, i + 1)?.end ?? i + 1;
      columns += " ".repeat(end - i);
      i = end - 1;
    }
    else if ("pmbw".includes(char)) {
      let end = readGroup(spec, i + 1)?.end ?? i + 1;
      if (char === "w") end = readGroup(spec, end)?.end ?? end;
      columns += "l" + " ".repeat(end - i - 1);
      i = end - 1;
    }
    else if (char === "*") {
      const count = readGroup(spec, i + 1);
      const repeated = count && readGroup(spec, count.end);
      if (!repeated) {
        columns += " ";
        continue;
      }
      columns += arrayColumns(repeated.value).replace(/\s/g, "").repeat(Math.min(Number.parseInt(count.value, 10) || 0, 64));
      i = repeated.end - 1;
    }
    else columns += " ";
  }
  return columns;
}

/** Rewrites array column specs for KaTeX; the text keeps its length unless a `*{n}{..}` is expanded. */
export function katexArrays(tex) {
  const begin = /\\begin\s*\{(?:sub)?array\}/g;
  let result = "";
  let last = 0;
  for (let match; (match = begin.exec(tex));) {
    const position = readGroup(tex, begin.lastIndex, "[", "]");
    const spec = readGroup(tex, position?.end ?? begin.lastIndex);
    if (!spec) continue;
    const specStart = spec.end - spec.value.length - 1;
    // KaTeX has no [t]/[b] position argument, so it becomes spaces.
    const blank = position ? " ".repeat(position.end - begin.lastIndex) : "";
    result += tex.slice(last, begin.lastIndex) + blank + tex.slice(position?.end ?? begin.lastIndex, specStart) + arrayColumns(spec.value) + "}";
    last = spec.end;
    begin.lastIndex = spec.end;
  }
  return result + tex.slice(last);
}

export function typeset(katex, tex, display, macros, renderUnsupported = false) {
  if (!tex.trim()) {
    return { markup: "", error: null, unsupported: [] };
  }
  tex = katexArrays(tex);

  try {
    const markup = katex.renderToString(tex, renderOptions(display, macros, true));
    return { markup, error: null, unsupported: [] };
  }
  catch (err) {
    if (!(err instanceof katex.ParseError)) {
      throw err;
    }
    const result = classifyError(err, tex);
    const markup = renderUnsupported && result.unsupported.length
      ? katex.renderToString(tex, renderOptions(display, macros, false))
      : "";
    return { markup, ...result };
  }
}

export function checkItems(katex, items, macros) {
  return items.map(({ id, tex, display }) => {
    const { error, unsupported } = typeset(katex, tex, display, macros);
    return { id, error, unsupported };
  });
}
