package com.lightjet.latex.preview

import com.lightjet.latex.LatexBundle
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.annotations.Nls

/** The viewer's user-visible strings, keyed like the `labels` object in `viewer.mjs`. */
internal fun latexViewerLabels(): Map<String, @Nls String> = linkedMapOf(
  "recompile" to LatexBundle.message("preview.label.recompile"),
  "compiling" to LatexBundle.message("preview.label.compiling"),
  "compileOptions" to LatexBundle.message("preview.label.compile.options"),
  "compileOnSave" to LatexBundle.message("preview.label.compile.on.save"),
  "stopCompilation" to LatexBundle.message("preview.label.stop.compilation"),
  "logs" to LatexBundle.message("preview.label.logs"),
  "live" to LatexBundle.message("preview.label.live"),
  "liveError" to LatexBundle.message("preview.label.live.error"),
  "liveErrorLine" to LatexBundle.message("preview.label.live.error.line"),
  "liveLoadError" to LatexBundle.message("preview.label.live.load.error"),
  "liveTikzFigure" to LatexBundle.message("preview.label.live.tikz.figure"),
  "liveToggle" to LatexBundle.message("preview.label.live.toggle"),
  "backToPdf" to LatexBundle.message("preview.label.back.to.pdf"),
  "download" to LatexBundle.message("preview.label.download"),
  "invertPages" to LatexBundle.message("preview.label.invert.pages"),
  "previousPage" to LatexBundle.message("preview.label.previous.page"),
  "nextPage" to LatexBundle.message("preview.label.next.page"),
  "pageNumber" to LatexBundle.message("preview.label.page.number"),
  "zoomOut" to LatexBundle.message("preview.label.zoom.out"),
  "zoomIn" to LatexBundle.message("preview.label.zoom.in"),
  "zoom" to LatexBundle.message("preview.label.zoom"),
  "fitWidth" to LatexBundle.message("preview.label.fit.width"),
  "fitPage" to LatexBundle.message("preview.label.fit.page"),
  "allLogs" to LatexBundle.message("preview.label.all.logs"),
  "errors" to LatexBundle.message("preview.label.errors"),
  "warnings" to LatexBundle.message("preview.label.warnings"),
  "info" to LatexBundle.message("preview.label.info"),
  "rawLogs" to LatexBundle.message("preview.label.raw.logs"),
  "goToSource" to LatexBundle.message("preview.label.go.to.source"),
  "noLog" to LatexBundle.message("preview.label.no.log"),
  "noEntries" to LatexBundle.message("preview.label.no.entries"),
  "noErrors" to LatexBundle.message("preview.label.no.errors"),
  "noWarnings" to LatexBundle.message("preview.label.no.warnings"),
  "noInfo" to LatexBundle.message("preview.label.no.info"),
)

/** The viewer's `setLabels` argument. */
internal fun latexViewerLabelsJson(): String = buildJsonObject {
  for ((key, text) in latexViewerLabels()) put(key, text)
}.toString()
