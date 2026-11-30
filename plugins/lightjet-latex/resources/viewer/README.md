# LightJet PDF viewer

The viewer uses the core modules from `pdfjs-dist@4.10.38` under the included Apache 2.0 license, plus its `cmaps/` folder (`pdfjs/cmaps/`), which CID fonts without a ToUnicode map, such as Hangul from XeTeX, need.

## JavaScript API

- `window.lightjetViewer.show(url, version)` loads a PDF. Use monotonically increasing numeric versions per preview tab. A successful swap preserves the top page, its fractional offset and the zoom.
- `window.lightjetViewer.scrollTo(page, x, y, w, h)` centers and briefly highlights a SyncTeX box. A request before the first swap is queued. To target a specific new version, call after receiving that version's `rendered` message.
- `window.lightjetViewer.setTheme({ dark, invertPages, background })` sets the viewer color scheme and optional CSS background color. Page inversion defaults to off.

Page numbers are 1-based. SyncTeX coordinates are PDF big points (1/72 inch) from the unrotated page's top-left, right and down. The viewer accounts for PDF rotation and display scale. Device pixel ratio affects only the canvas resolution.

## Bridge and resource handler

Install `window.lightjetBridge.post(json)` before the module runs, or check for `window.lightjetViewer` if injecting after page load. Without the bridge, the same JSON is logged to the console.

- `{type:"ready"}` when the API is installed
- `{type:"rendered", version, ms}` when the new document replaces the old one, with elapsed milliseconds
- `{type:"doubleClicked", page, x, y, word}` after native word selection, with `word` trimmed and potentially empty
- `{type:"error", message}` on a failed load or render

Serve `.html` as `text/html`, `.css` as `text/css`, `.mjs` (including the worker) as `text/javascript`, and `.pdf` as `application/pdf`. The asset and module-worker URLs are relative to the viewer. Register the custom scheme for same-origin module and dedicated worker loading. pdf.js fetches custom-scheme PDFs with XHR. If the project PDF uses a different host from the viewer, allow the viewer origin in the PDF response's CORS headers. Serve the full PDF for each versioned URL.
