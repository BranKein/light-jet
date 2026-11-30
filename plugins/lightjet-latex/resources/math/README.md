# LaTeX math preview

Serve `math/index.html` and its relative assets from the same JCEF origin, for example
`lightjet-latex://math/index.html`. Serve `.html` as `text/html`, `.mjs` as
`text/javascript`, `.css` as `text/css`, and `.woff2` as `font/woff2`.
For a standalone demo, serve this folder over HTTP and open `index.html?demo`.

Install `window.lightjetBridge.post(json)` before page startup. The page logs outgoing
JSON to the console when running standalone. Wait for `{type: "ready"}` before calling
`window.lightjetMath`. The page sends it once after installing the API and loading the fonts.

| Method | Contract |
| --- | --- |
| `setMacros(macros)` | Set the project macro map, for example `{"\\R": "\\mathbb{R}"}`. Refresh it on project or macro changes. Pass `{}` to clear it. Each formula gets its own copy. |
| `setTheme({foreground, background, fontSizePx})` | Set CSS colors and the base font size in pixels before rendering. Refresh these when editor appearance changes. |
| `setLabels({unsupported})` | Set the localized unsupported template before rendering. The page replaces `{0}` with the KaTeX command or environment. |
| `render(id, tex, display)` | Pass a numeric request ID and a boolean display flag. Use increasing IDs across the shared browser's lifetime. Lower IDs are ignored. Send a blank render when switching formula/editor to clear the previous good preview. |
| `check(batchId, items)` | Pass changed formulas as `[{id, tex, display}]`. Each batch produces one response and leaves the preview alone. |

`render` posts `{type: "rendered", id, ok, width, height, error, unsupported}`.
The dimensions are rounded-up CSS pixels including padding, with width capped at 900 px.
A syntax error sets `ok` to false and dims the last good formula. An unsupported
construct sets `ok` to true and puts the first unsupported command or `\begin{environment}`
in the `unsupported` array. KaTeX can render past ordinary undefined commands. For
unknown environments, its fallback displays the source text.

`check` posts `{type: "checked", batchId, results: [{id, error, unsupported}]}` in input order.
`error` is either null or `{message, start, end}`. The range is half-open and uses
zero-based UTF-16 offsets into the exact `tex` passed to JS. Add the document offset
of that string to both endpoints. Only underline a non-null `error`. For a missing
position the range covers the entire string, and an end-of-input error highlights the
last non-space character.

The page uses KaTeX 0.16.11 (MIT) with HTML and MathML output. The vendor folder
contains the npm distribution's `katex.mjs`, `katex.min.css` with WOFF2-only font
sources, all 20 WOFF2 fonts, and the original `LICENSE`.
The preview shadows KaTeX's built-in `\R` so it follows the project's definition.
