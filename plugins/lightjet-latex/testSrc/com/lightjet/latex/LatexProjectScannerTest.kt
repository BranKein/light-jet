package com.lightjet.latex

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

class LatexProjectScannerTest {
  @Test
  fun `finds main files and references without following comments`() {
    val main = parseLatexSource("""
      \documentclass[12pt]{book}
      % \input{commented}
      \% \input{macros} % \include{ignored}
      \include
        {sections/first}
      \input plain
      \includegraphics[width=8cm]{images/plot.png}
      \bibliography{first, refs/second.bib}
      \addbibresource[location=local]{refs/third}
    """.trimIndent().lineSequence())
    assertTrue(main.hasDocumentClass)
    assertFalse(parseLatexSource(sequenceOf("  % \\documentclass{article}")).hasDocumentClass)
    assertEquals(
      setOf(
        LatexReference(LatexReferenceKind.TEX, "macros"),
        LatexReference(LatexReferenceKind.TEX, "sections/first"),
        LatexReference(LatexReferenceKind.TEX, "plain"),
        LatexReference(LatexReferenceKind.GRAPHIC, "images/plot.png"),
        LatexReference(LatexReferenceKind.BIB, "first"),
        LatexReference(LatexReferenceKind.BIB, "refs/second.bib"),
        LatexReference(LatexReferenceKind.BIB, "refs/third"),
      ),
      main.references,
    )
  }

  @Test
  fun `resolves nested references from each main and keeps shared files in both projects`() {
    val root = Path.of("workspace").toAbsolutePath()
    val main = root.resolve("thesis/main.tex")
    val second = root.resolve("cv/cv.tex")
    val child = root.resolve("thesis/chapter.tex")
    val directed = root.resolve("thesis/parts/directed.tex")
    val shared = root.resolve("shared/macros.tex")
    val sources = mapOf(
      main to parseLatexSource(sequenceOf("\\documentclass{book}", "\\subfile{chapter}", "\\bibliography{refs/references}")),
      second to parseLatexSource(sequenceOf("\\documentclass{article}", "\\input{../shared/macros}")),
      child to parseLatexSource(sequenceOf("\\documentclass[main.tex]{subfiles}", "\\input{../shared/macros}", "\\input{main}")),
      directed to parseLatexSource(sequenceOf("% !TEX root = ../main.tex", "\\documentclass{article}", "\\includegraphics{img/plot.pdf}")),
      shared to parseLatexSource(emptySequence()),
    )
    val graph = buildLatexProjectGraph(sources, emptySet())
    assertEquals(setOf(main, second), graph.detectedMains)
    assertEquals(
      setOf(main, child, directed, shared, root.resolve("thesis/refs/references.bib"), root.resolve("thesis/img/plot.pdf")),
      graph.filesByMain.getValue(main),
    )
    assertEquals(setOf(second, shared), graph.filesByMain.getValue(second))
    assertEquals("thesis", defaultLatexProjectName(main))
    assertEquals("cv", defaultLatexProjectName(second))
  }

  @Test
  fun `includes an explicitly configured main without a document class`() {
    val main = Path.of("workspace", "report.tex").toAbsolutePath()
    val graph = buildLatexProjectGraph(mapOf(main to parseLatexSource(emptySequence())), setOf(main))
    assertTrue(graph.detectedMains.isEmpty())
    assertEquals(setOf(main), graph.filesByMain.getValue(main))
  }

  @Test
  fun `takes a file that inputs its preamble as the main instead of the preamble`() {
    val root = Path.of("workspace", "notes").toAbsolutePath()
    val preamble = root.resolve("preamble.tex")
    val note = root.resolve("08_intro.tex")
    val split = root.resolve("split.tex")
    val body = root.resolve("body.tex")
    val sources = mapOf(
      preamble to parseLatexSource(sequenceOf("\\documentclass{article}", "\\usepackage{tikz}")),
      note to parseLatexSource(sequenceOf("\\input{preamble}", "\\begin{document}", "Text", "\\end{document}")),
      split to parseLatexSource(sequenceOf("\\documentclass{article}", "\\input{body}")),
      body to parseLatexSource(sequenceOf("\\begin {document}", "Text", "\\end{document}")),
    )
    assertTrue(sources.getValue(note).hasDocumentBody)
    val graph = buildLatexProjectGraph(sources, emptySet())
    assertEquals(setOf(note, split), graph.detectedMains)
    assertEquals(setOf(note, preamble), graph.filesByMain.getValue(note))
  }
}
