package com.lightjet.latex.preview

import com.intellij.ui.ColorUtil
import com.lightjet.latex.LatexCompileResult
import com.lightjet.latex.LatexLogProblem
import com.lightjet.latex.latexOutputDir
import com.lightjet.latex.latexPathKey
import com.lightjet.latex.status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.awt.Color
import java.nio.file.Path

/** A short key for URLs that stays the same for a main file across sessions. */
internal fun latexPreviewKey(main: Path): String = latexPathKey(main)

internal const val PDF_ROUTE = "pdf"

internal fun latexPdfRoute(key: String, version: Long): String = "$PDF_ROUTE/$key/$version.pdf"

internal data class LatexPdfRoute(val key: String, val version: Long)

private val pdfRoutePattern = Regex("""$PDF_ROUTE/([0-9a-f]{16})/([1-9][0-9]{0,17})\.pdf""")

internal fun parseLatexPdfRoute(path: String): LatexPdfRoute? {
  val match = pdfRoutePattern.matchEntire(path) ?: return null
  return LatexPdfRoute(match.groupValues[1], match.groupValues[2].toLong())
}

/** The PDF bytes served for one version. A new compilation replaces the whole object. */
internal class LatexPreviewPdf(val version: Long, val bytes: ByteArray)

internal data class LatexScrollTarget(val page: Int, val x: Double, val y: Double, val w: Double, val h: Double) {
  fun call(): String = "scrollTo($page, $x, $y, $w, $h)"
}

/** [font] is a CSS font-family list. */
internal data class LatexPreviewTheme(
  val dark: Boolean,
  val invertPages: Boolean,
  val background: String,
  val foreground: String,
  val accent: String,
  val font: String,
) {
  fun toJson(): String = buildJsonObject {
    put("dark", dark)
    put("invertPages", invertPages)
    put("background", background)
    put("foreground", foreground)
    put("accent", accent)
    put("font", font)
  }.toString()

  companion object {
    fun of(
      dark: Boolean,
      invertInDarkTheme: Boolean,
      background: Color,
      foreground: Color,
      accent: Color,
      fontFamily: String,
    ): LatexPreviewTheme = LatexPreviewTheme(
      dark, dark && invertInDarkTheme, cssColor(background), cssColor(foreground), cssColor(accent), cssFontFamily(fontFamily),
    )

    private fun cssColor(color: Color): String = "#${ColorUtil.toHex(color)}"

    private fun cssFontFamily(family: String): String =
      "\"${family.replace("\\", "\\\\").replace("\"", "\\\"")}\", system-ui, sans-serif"
  }
}

private val zoomModes = setOf("fit-width", "fit-page")

/** The viewer's `setZoom` argument for a saved zoom, or null when nothing valid is saved. */
internal fun latexZoomJson(saved: String?): String? {
  if (saved in zoomModes) return JsonPrimitive(saved).toString()
  val scale = saved?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return null
  return JsonPrimitive(scale).toString()
}

internal enum class LatexLogSeverity(val id: String) {
  ERROR("error"),
  WARNING("warning"),
  INFO("info"),
}

/** [line] is 1-based. */
internal data class LatexLogEntry(val severity: LatexLogSeverity, val message: String, val file: String?, val line: Int?)

/** The compiler problems, led by the status when it explains the result better than the problems do. */
internal fun latexLogEntries(result: LatexCompileResult, problems: List<LatexLogProblem>): List<LatexLogEntry> {
  val entries = problems.map {
    LatexLogEntry(if (it.isError) LatexLogSeverity.ERROR else LatexLogSeverity.WARNING, it.message, it.file.toString(), it.line + 1)
  }
  val status = when {
    result.cancelled -> LatexLogEntry(LatexLogSeverity.INFO, result.status(), null, null)
    !result.success && entries.none { it.severity == LatexLogSeverity.ERROR } -> LatexLogEntry(LatexLogSeverity.ERROR, result.status(), null, null)
    else -> null
  }
  return listOfNotNull(status) + entries
}

/** The viewer's `setLog` argument. */
internal fun latexLogJson(entries: List<LatexLogEntry>, raw: String): String = buildJsonObject {
  putJsonArray("entries") {
    for (entry in entries) {
      addJsonObject {
        put("severity", entry.severity.id)
        put("message", entry.message)
        put("file", entry.file)
        put("line", entry.line)
      }
    }
  }
  put("raw", raw)
}.toString()

internal sealed interface LatexViewerMessage {
  data object Ready : LatexViewerMessage
  data class Rendered(val version: Long, val ms: Long) : LatexViewerMessage
  data class DoubleClicked(val page: Int, val x: Double, val y: Double, val word: String) : LatexViewerMessage
  data class Error(val message: String) : LatexViewerMessage
  data object Recompile : LatexViewerMessage
  data object StopCompile : LatexViewerMessage
  data object Download : LatexViewerMessage
  data class SetCompileOnSave(val value: Boolean) : LatexViewerMessage
  data class SetInvertPages(val value: Boolean) : LatexViewerMessage
  /** [line] is 1-based. */
  data class OpenSource(val file: String, val line: Int?) : LatexViewerMessage
  /** [zoom] is saved as is and restored with [latexZoomJson]. */
  data class ZoomChanged(val zoom: String) : LatexViewerMessage
  data class ShowLive(val value: Boolean) : LatexViewerMessage
  /** [line] and [column] are 1-based, in the Live source of [version]. */
  data class LiveDoubleClicked(val version: Long, val line: Int, val column: Int) : LatexViewerMessage
  /** [view] is "pdf", "live" or "logs". */
  data class ViewChanged(val view: String) : LatexViewerMessage
}

internal fun parseLatexViewerMessage(json: String): LatexViewerMessage? {
  val message = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
  fun field(key: String): JsonPrimitive? = message[key] as? JsonPrimitive
  fun number(key: String): JsonPrimitive? = field(key)?.takeUnless { it.isString }
  fun string(key: String): String? = field(key)?.takeIf { it.isString }?.content
  return when (field("type")?.contentOrNull) {
    "ready" -> LatexViewerMessage.Ready
    "rendered" -> LatexViewerMessage.Rendered(number("version")?.longOrNull ?: return null, number("ms")?.longOrNull ?: 0)
    "doubleClicked" -> LatexViewerMessage.DoubleClicked(
      number("page")?.intOrNull ?: return null,
      number("x")?.doubleOrNull ?: return null,
      number("y")?.doubleOrNull ?: return null,
      field("word")?.contentOrNull.orEmpty(),
    )
    "error" -> LatexViewerMessage.Error(field("message")?.contentOrNull.orEmpty())
    "recompile" -> LatexViewerMessage.Recompile
    "stopCompile" -> LatexViewerMessage.StopCompile
    "download" -> LatexViewerMessage.Download
    "setCompileOnSave" -> LatexViewerMessage.SetCompileOnSave(number("value")?.booleanOrNull ?: return null)
    "setInvertPages" -> LatexViewerMessage.SetInvertPages(number("value")?.booleanOrNull ?: return null)
    "showLive" -> LatexViewerMessage.ShowLive(number("value")?.booleanOrNull ?: return null)
    "liveDoubleClicked" -> LatexViewerMessage.LiveDoubleClicked(
      number("version")?.longOrNull ?: return null,
      number("line")?.intOrNull?.takeIf { it > 0 } ?: return null,
      number("column")?.intOrNull?.takeIf { it > 0 } ?: 1,
    )
    "viewChanged" -> LatexViewerMessage.ViewChanged(string("view") ?: return null)
    "openSource" -> LatexViewerMessage.OpenSource(string("file") ?: return null, number("line")?.intOrNull?.takeIf { it > 0 })
    "zoomChanged" -> {
      val zoom = string("zoom")?.takeIf { it in zoomModes }
                 ?: number("zoom")?.doubleOrNull?.takeIf { it.isFinite() && it > 0 }?.toString()
                 ?: return null
      LatexViewerMessage.ZoomChanged(zoom)
    }
    else -> null
  }
}

/**
 * Tracks what one viewer page has. Versions are the service's PDF versions; 0 means no PDF.
 * A scroll waits until the page shows the current version, so it lands in the new layout.
 */
internal class LatexPreviewPage {
  var isReady = false
    private set
  private var requested = 0L
  private var shown = 0L
  private var scroll: LatexScrollTarget? = null

  /** A (re)loaded page starts empty. */
  fun ready() {
    isReady = true
    requested = 0
    shown = 0
  }

  /** Returns the version to send to the page, or null when the page already has it or is not ready. */
  fun offer(current: Long): Long? {
    if (!isReady || current <= requested) return null
    requested = current
    return current
  }

  fun rendered(version: Long, current: Long): LatexScrollTarget? {
    shown = maxOf(shown, version)
    return takeScroll(current)
  }

  /** The page keeps the previous document after a failed swap, so a waiting scroll goes there. */
  fun failed(): LatexScrollTarget? = if (isReady && shown > 0) scroll.also { scroll = null } else null

  fun scroll(target: LatexScrollTarget, current: Long): LatexScrollTarget? {
    scroll = target
    return takeScroll(current)
  }

  private fun takeScroll(current: Long): LatexScrollTarget? {
    if (!isReady || current == 0L || shown < current) return null
    return scroll.also { scroll = null }
  }
}

internal fun latexOutput(main: Path, extension: String): Path =
  latexOutputDir(main).resolve("${main.fileName.toString().substringBeforeLast('.')}.$extension")
