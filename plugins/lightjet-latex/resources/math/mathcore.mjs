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

export function typeset(katex, tex, display, macros, renderUnsupported = false) {
  if (!tex.trim()) {
    return { markup: "", error: null, unsupported: [] };
  }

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
