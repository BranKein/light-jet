package com.lightjet.latex.preview

import com.intellij.openapi.application.PathManager
import com.lightjet.latex.LatexCompileResult
import com.lightjet.latex.LatexLogProblem
import com.lightjet.latex.LatexResources
import com.lightjet.latex.latexOutputDir
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Color
import java.nio.file.Path

class LatexPreviewModelTest {
  private val main = Path.of("workspace", "thesis", "main.tex").toAbsolutePath()

  @Test
  fun `project key is short, stable and path specific`() {
    val key = latexPreviewKey(main)
    assertTrue(key.matches(Regex("[0-9a-f]{16}")), key)
    assertEquals(key, latexPreviewKey(main.parent.resolve("../thesis/./main.tex")))
    assertNotEquals(key, latexPreviewKey(main.resolveSibling("paper.tex")))
  }

  @Test
  fun `parses its own route paths`() {
    val key = latexPreviewKey(main)
    assertEquals("pdf/$key/7.pdf", latexPdfRoute(key, 7))
    assertEquals(LatexPdfRoute(key, 7), parseLatexPdfRoute(latexPdfRoute(key, 7)))
  }

  @Test
  fun `rejects other route paths`() {
    val key = latexPreviewKey(main)
    for (path in listOf(
      "pdf/$key/0.pdf", "pdf/$key/-1.pdf", "pdf/$key/01.pdf", "pdf/$key/7.PDF", "pdf/$key/7", "pdf/$key/7.pdf/x",
      "pdf/${key.uppercase()}/7.pdf", "pdf/${key.take(15)}/7.pdf", "pdf/../$key/7.pdf", "viewer/$key/7.pdf",
      "pdf/$key/99999999999999999999.pdf",
    )) {
      assertNull(parseLatexPdfRoute(path), path)
    }
  }

  @Test
  fun `parses viewer messages`() {
    assertEquals(LatexViewerMessage.Ready, parseLatexViewerMessage("""{"type":"ready"}"""))
    assertEquals(LatexViewerMessage.Rendered(3, 41), parseLatexViewerMessage("""{"type":"rendered","version":3,"ms":41}"""))
    assertEquals(
      LatexViewerMessage.DoubleClicked(2, 72.5, 100.0, "théorème"),
      parseLatexViewerMessage("""{"type":"doubleClicked","page":2,"x":72.5,"y":100,"word":"théorème"}"""),
    )
    assertEquals(
      LatexViewerMessage.DoubleClicked(1, 0.0, 0.0, ""),
      parseLatexViewerMessage("""{"type":"doubleClicked","page":1,"x":0,"y":0,"word":""}"""),
    )
    assertEquals(LatexViewerMessage.Error("Invalid PDF structure."),
                 parseLatexViewerMessage("""{"type":"error","message":"Invalid PDF structure."}"""))
  }

  @Test
  fun `parses toolbar and log view messages`() {
    assertEquals(LatexViewerMessage.Recompile, parseLatexViewerMessage("""{"type":"recompile"}"""))
    assertEquals(LatexViewerMessage.StopCompile, parseLatexViewerMessage("""{"type":"stopCompile"}"""))
    assertEquals(LatexViewerMessage.Download, parseLatexViewerMessage("""{"type":"download"}"""))
    assertEquals(LatexViewerMessage.SetCompileOnSave(false), parseLatexViewerMessage("""{"type":"setCompileOnSave","value":false}"""))
    assertEquals(LatexViewerMessage.SetInvertPages(true), parseLatexViewerMessage("""{"type":"setInvertPages","value":true}"""))
    assertEquals(LatexViewerMessage.ShowLive(false), parseLatexViewerMessage("""{"type":"showLive","value":false}"""))
    assertEquals(
      LatexViewerMessage.OpenSource("/work/thesis/chapter 1.tex", 12),
      parseLatexViewerMessage("""{"type":"openSource","file":"/work/thesis/chapter 1.tex","line":12}"""),
    )
    assertEquals(
      LatexViewerMessage.OpenSource("/work/thesis/main.tex", null),
      parseLatexViewerMessage("""{"type":"openSource","file":"/work/thesis/main.tex","line":null}"""),
    )
    assertEquals(LatexViewerMessage.ZoomChanged("fit-page"), parseLatexViewerMessage("""{"type":"zoomChanged","zoom":"fit-page"}"""))
    assertEquals(LatexViewerMessage.ZoomChanged("1.25"), parseLatexViewerMessage("""{"type":"zoomChanged","zoom":1.25}"""))
    assertEquals(LatexViewerMessage.ZoomChanged("2.0"), parseLatexViewerMessage("""{"type":"zoomChanged","zoom":2}"""))
  }

  @Test
  fun `ignores malformed viewer messages`() {
    for (json in listOf("", "null", "[]", "{", """{"type":"other"}""", """{"type":"rendered"}""",
                        """{"type":"doubleClicked","page":"2","x":1,"y":1}""", """{"type":"doubleClicked","page":2,"x":1}""",
                        """{"type":"setCompileOnSave"}""", """{"type":"setCompileOnSave","value":"true"}""",
                        """{"type":"setInvertPages","value":1}""", """{"type":"showLive","value":"true"}""", """{"type":"openSource","line":3}""",
                        """{"type":"openSource","file":null,"line":3}""", """{"type":"zoomChanged","zoom":"auto"}""",
                        """{"type":"zoomChanged","zoom":0}""", """{"type":"zoomChanged","zoom":"1.5"}""", """{"type":"zoomChanged"}""")) {
      assertNull(parseLatexViewerMessage(json), json)
    }
  }

  @Test
  fun `theme inverts pages only in a dark theme with the setting on`() {
    val background = Color(0x1e, 0x1f, 0x22)
    val foreground = Color(0xdf, 0xe1, 0xe5)
    val accent = Color(0x35, 0x74, 0xf0)
    fun theme(dark: Boolean, invert: Boolean, background: Color) = LatexPreviewTheme.of(dark, invert, background, foreground, accent, "Inter")
    assertTrue(theme(true, true, background).invertPages)
    assertFalse(theme(true, false, background).invertPages)
    assertFalse(theme(false, true, Color.WHITE).invertPages)
    assertEquals(LatexPreviewTheme(true, false, "#1e1f22", "#dfe1e5", "#3574f0", "\"Inter\", system-ui, sans-serif"), theme(true, false, background))
    assertEquals(
      """{"dark":true,"invertPages":false,"background":"#1e1f22","foreground":"#dfe1e5","accent":"#3574f0","font":"\"Inter\", system-ui, sans-serif"}""",
      theme(true, false, background).toJson(),
    )
  }

  @Test
  fun `theme quotes the font family for CSS`() {
    val theme = LatexPreviewTheme.of(false, false, Color.WHITE, Color.BLACK, Color.BLUE, """.Apple "UI\ Font""")
    assertEquals("""".Apple \"UI\\ Font", system-ui, sans-serif""", theme.font)
  }

  @Test
  fun `restores only valid saved zooms`() {
    assertEquals("\"fit-width\"", latexZoomJson("fit-width"))
    assertEquals("\"fit-page\"", latexZoomJson("fit-page"))
    assertEquals("1.25", latexZoomJson("1.25"))
    for (saved in listOf(null, "", "auto", "0", "-1", "NaN", "Infinity")) {
      assertNull(latexZoomJson(saved), saved)
    }
  }

  @Test
  fun `log entries list problems with 1-based lines`() {
    val chapter = main.resolveSibling("chapter.tex")
    val problems = listOf(
      LatexLogProblem(chapter, 4, "Undefined control sequence.", true),
      LatexLogProblem(main, 0, "LaTeX Warning: Reference `x' undefined.", false),
    )
    assertEquals(
      listOf(
        LatexLogEntry(LatexLogSeverity.ERROR, "Undefined control sequence.", chapter.toString(), 5),
        LatexLogEntry(LatexLogSeverity.WARNING, "LaTeX Warning: Reference `x' undefined.", main.toString(), 1),
      ),
      latexLogEntries(result(success = false), problems),
    )
    assertEquals(listOf(LatexLogEntry(LatexLogSeverity.WARNING, "w", main.toString(), 3)),
                 latexLogEntries(result(success = true), listOf(LatexLogProblem(main, 2, "w", false))))
  }

  @Test
  fun `log entries explain a failure without errors and a stopped compilation`() {
    val failed = latexLogEntries(result(success = false), emptyList()).single()
    assertEquals(LatexLogSeverity.ERROR, failed.severity)
    assertTrue(failed.message.contains("main.tex"), failed.message)
    assertNull(failed.file)
    assertNull(failed.line)

    val warning = LatexLogProblem(main, 0, "w", false)
    val stopped = latexLogEntries(result(success = false, cancelled = true), listOf(warning))
    assertEquals(listOf(LatexLogSeverity.INFO, LatexLogSeverity.WARNING), stopped.map { it.severity })
  }

  @Test
  fun `log json matches the viewer's setLog argument`() {
    val entries = listOf(
      LatexLogEntry(LatexLogSeverity.ERROR, "Missing \$ inserted.\nl.3 x", "/work/main.tex", 3),
      LatexLogEntry(LatexLogSeverity.INFO, "Stopped", null, null),
    )
    assertEquals(
      """{"entries":[{"severity":"error","message":"Missing ${'$'} inserted.\nl.3 x","file":"/work/main.tex","line":3},""" +
      """{"severity":"info","message":"Stopped","file":null,"line":null}],"raw":"line 1\nline 2"}""",
      latexLogJson(entries, "line 1\nline 2"),
    )
  }

  @Test
  fun `labels cover every viewer label`() {
    val source = checkNotNull(LatexResources::class.java.getResource("/viewer/viewer.mjs")).readText()
    val block = checkNotNull(Regex("""const labels = \{(.*?)\n};""", RegexOption.DOT_MATCHES_ALL).find(source)).groupValues[1]
    val keys = Regex("""^\s*(\w+):""", RegexOption.MULTILINE).findAll(block).map { it.groupValues[1] }.toList()
    assertTrue(keys.size > 20, keys.toString())
    assertEquals(keys, latexViewerLabels().keys.toList())
    assertTrue(latexViewerLabels().values.none(String::isBlank))
  }

  private fun result(success: Boolean, cancelled: Boolean = false) =
    LatexCompileResult(main, success, null, null, null, 1200, 1, if (success) 0 else 1, cancelled)

  @Test
  fun `page sends each new version once after it is ready`() {
    val page = LatexPreviewPage()
    assertNull(page.offer(1))
    page.ready()
    assertNull(page.offer(0))
    assertEquals(1L, page.offer(1))
    assertNull(page.offer(1))
    assertEquals(3L, page.offer(3))
    assertNull(page.offer(2))
    // A reloaded page has nothing yet.
    page.ready()
    assertEquals(3L, page.offer(3))
  }

  @Test
  fun `scroll waits for the current version`() {
    val target = LatexScrollTarget(2, 72.0, 144.0, 300.0, 12.0)
    val page = LatexPreviewPage()
    assertNull(page.scroll(target, 0))
    page.ready()
    page.offer(1)
    assertNull(page.rendered(1, 2))
    assertEquals(target, page.rendered(2, 2))
    assertNull(page.rendered(2, 2))
    assertEquals(target, page.scroll(target, 2))
    assertNull(page.scroll(target, 3))
    // A failed swap leaves the previous document, which then takes the scroll.
    assertEquals(target, page.failed())
    assertNull(page.failed())
  }

  @Test
  fun `scroll target calls the viewer`() {
    assertEquals("scrollTo(2, 72.0, 144.5, 300.0, 12.0)", LatexScrollTarget(2, 72.0, 144.5, 300.0, 12.0).call())
  }

  @Test
  fun `each main has its own output directory under the IDE system directory`() {
    val directory = latexOutputDir(main)
    assertEquals(PathManager.getSystemDir().resolve("lightjet-latex/out/${latexPreviewKey(main)}"), directory)
    assertTrue(directory.isAbsolute)
    assertEquals(directory, latexOutputDir(main.parent.resolve("../thesis/./main.tex")))
    assertNotEquals(directory, latexOutputDir(main.resolveSibling("paper.tex")))
    assertEquals(directory.resolve("main.pdf"), latexOutput(main, "pdf"))
    assertEquals(directory.resolve("main.synctex.gz"), latexOutput(main, "synctex.gz"))
  }
}
