# LightJet PDF viewer

The viewer uses the core modules from `pdfjs-dist@4.10.38` under the included Apache 2.0 license, plus its `cmaps/` folder (`pdfjs/cmaps/`), which CID fonts without a ToUnicode map, such as Hangul from XeTeX, need.

## JavaScript API

- `window.lightjetViewer.show(url, version)` loads a PDF. Use monotonically increasing numeric versions per preview tab. A successful swap preserves the top page, its fractional offset and the zoom.
- `window.lightjetViewer.scrollTo(page, x, y, w, h)` centers and briefly highlights a SyncTeX box. A request before the first swap is queued. To target a specific new version, call after receiving that version's `rendered` message.
- `window.lightjetViewer.setTheme({ dark, invertPages, background, foreground, accent, font })` sets the viewer color scheme, page inversion (default off) and optional CSS colors and font family for the page and its toolbar. Missing values fall back to light or dark defaults.
- `window.lightjetViewer.setZoom(zoom)` restores a zoom without reporting it back: `"fit-width"` (the default), `"fit-page"`, or a number where 1 is 100% (one PDF point is 96/72 CSS pixels), clamped to 0.25–4.
- `window.lightjetViewer.setCompileState({ compiling, compileOnSave })` updates the Recompile button (spinner and "Compiling…" while compiling) and the "Compile on save" check. Either field may be left out.
- `window.lightjetViewer.setLog({ entries, raw })` replaces the log. Each entry is `{ severity: "error"|"warning"|"info", message, file, line }`; `file` is a display path or null, `line` a 1-based number or null. The first message line is the card title and the rest shows when the card is expanded. `raw` is the full log text for the collapsed "Raw logs" card.
- `window.lightjetViewer.showLogs(open)` switches between the pages and the log view. The PDF stays loaded and keeps its position.
- `window.lightjetViewer.setLabels({ key: text, ... })` replaces user-visible strings; unknown keys are ignored. Keys and English defaults are in the `labels` object in `viewer.mjs`.

The toolbar has Recompile (with a menu for "Compile on save" and "Stop compilation"), Logs with an error or warning count, Download PDF, a page-inversion toggle in the dark theme, previous and next page, a page number field, and zoom out, zoom in and a zoom menu. Cmd/Ctrl with `+`, `-` and `0` (fit width) zoom while the pages are shown. Zooming keeps the reading position and re-renders only the visible pages and their neighbors.

Page numbers are 1-based. SyncTeX coordinates are PDF big points (1/72 inch) from the unrotated page's top-left, right and down. The viewer accounts for PDF rotation and display scale. Device pixel ratio affects only the canvas resolution.

## Bridge and resource handler

Install `window.lightjetBridge.post(json)` before the module runs, or check for `window.lightjetViewer` if injecting after page load. Without the bridge, the same JSON is logged to the console.

- `{type:"ready"}` when the API is installed
- `{type:"rendered", version, ms}` when the new document replaces the old one, with elapsed milliseconds
- `{type:"doubleClicked", page, x, y, word}` after native word selection, with `word` trimmed and potentially empty
- `{type:"error", message}` on a failed load or render
- `{type:"recompile"}`, `{type:"stopCompile"}` and `{type:"download"}` from the toolbar
- `{type:"setCompileOnSave", value}` and `{type:"setInvertPages", value}` when the user toggles them; the page applies the new state right away
- `{type:"openSource", file, line}` from a log entry's go-to-source button, with the entry's `file` and `line`
- `{type:"zoomChanged", zoom}` after a user zoom, debounced, with a number or `"fit-width"`/`"fit-page"` as in `setZoom`

Serve `.html` as `text/html`, `.css` as `text/css`, `.mjs` (including the worker) as `text/javascript`, and `.pdf` as `application/pdf`. The asset and module-worker URLs are relative to the viewer. Register the custom scheme for same-origin module and dedicated worker loading. pdf.js fetches custom-scheme PDFs with XHR. If the project PDF uses a different host from the viewer, allow the viewer origin in the PDF response's CORS headers. Serve the full PDF for each versioned URL.
