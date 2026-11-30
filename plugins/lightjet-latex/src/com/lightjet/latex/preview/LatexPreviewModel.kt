package com.lightjet.latex.preview

import com.intellij.ui.ColorUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.awt.Color
import java.nio.file.Path
import java.security.MessageDigest

/** A short key for URLs that stays the same for a main file across sessions. */
internal fun latexPreviewKey(main: Path): String {
  val digest = MessageDigest.getInstance("SHA-256").digest(main.toAbsolutePath().normalize().toString().toByteArray())
  return digest.take(8).joinToString("") { "%02x".format(it) }
}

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

internal data class LatexPreviewTheme(val dark: Boolean, val invertPages: Boolean, val background: String) {
  fun toJson(): String = buildJsonObject {
    put("dark", dark)
    put("invertPages", invertPages)
    put("background", background)
  }.toString()

  companion object {
    fun of(dark: Boolean, invertInDarkTheme: Boolean, background: Color): LatexPreviewTheme =
      LatexPreviewTheme(dark, dark && invertInDarkTheme, "#${ColorUtil.toHex(background)}")
  }
}

internal sealed interface LatexViewerMessage {
  data object Ready : LatexViewerMessage
  data class Rendered(val version: Long, val ms: Long) : LatexViewerMessage
  data class DoubleClicked(val page: Int, val x: Double, val y: Double, val word: String) : LatexViewerMessage
  data class Error(val message: String) : LatexViewerMessage
}

internal fun parseLatexViewerMessage(json: String): LatexViewerMessage? {
  val message = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
  fun field(key: String): JsonPrimitive? = message[key] as? JsonPrimitive
  fun number(key: String): JsonPrimitive? = field(key)?.takeUnless { it.isString }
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
  main.resolveSibling("out").resolve("${main.fileName.toString().substringBeforeLast('.')}.$extension")
