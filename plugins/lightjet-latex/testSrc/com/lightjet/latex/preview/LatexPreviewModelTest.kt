package com.lightjet.latex.preview

import com.intellij.openapi.application.PathManager
import com.lightjet.latex.latexOutputDir
import org.junit.jupiter.api.Assertions.assertEquals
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
  fun `ignores malformed viewer messages`() {
    for (json in listOf("", "null", "[]", "{", """{"type":"other"}""", """{"type":"rendered"}""",
                        """{"type":"doubleClicked","page":"2","x":1,"y":1}""", """{"type":"doubleClicked","page":2,"x":1}""")) {
      assertNull(parseLatexViewerMessage(json), json)
    }
  }

  @Test
  fun `theme inverts pages only in a dark theme with the setting on`() {
    val background = Color(0x1e, 0x1f, 0x22)
    assertEquals(LatexPreviewTheme(true, true, "#1e1f22"), LatexPreviewTheme.of(true, true, background))
    assertEquals(LatexPreviewTheme(true, false, "#1e1f22"), LatexPreviewTheme.of(true, false, background))
    assertEquals(LatexPreviewTheme(false, false, "#ffffff"), LatexPreviewTheme.of(false, true, Color.WHITE))
    assertEquals("""{"dark":true,"invertPages":false,"background":"#1e1f22"}""", LatexPreviewTheme.of(true, false, background).toJson())
  }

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
