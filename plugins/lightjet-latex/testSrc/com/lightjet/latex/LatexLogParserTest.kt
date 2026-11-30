package com.lightjet.latex

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.file.Path

class LatexLogParserTest {
  private val directory = Path.of("workspace", "thesis").toAbsolutePath()

  @Test
  fun `parses latexmk file line errors`() {
    assertEquals(
      LatexLogProblem(directory.resolve("chapter one.tex"), 11, "Undefined control sequence.", true),
      parseLatexLogLine(directory, "./chapter one.tex:12: Undefined control sequence."),
    )
    assertEquals(
      LatexLogProblem(directory.resolve("references.bib"), 1, "LaTeX Warning: Reference undefined.", false),
      parseLatexLogLine(directory, "./references.bib:2: LaTeX Warning: Reference undefined."),
    )
  }

  @Test
  fun `parses Tectonic errors and warnings`() {
    assertEquals(
      LatexLogProblem(directory.resolve("main.tex"), 0, "Missing \\$ inserted", true),
      parseLatexLogLine(directory, "error: main.tex:1: Missing \\$ inserted"),
    )
    assertEquals(
      LatexLogProblem(directory.parent.resolve("shared/macros.tex"), 41, "Overfull \\hbox", false),
      parseLatexLogLine(directory, "warning: ../shared/macros.tex:42: Overfull \\hbox"),
    )
  }

  @Test
  fun `ignores compiler summaries and malformed locations`() {
    assertNull(parseLatexLogLine(directory, "Latexmk: Errors, so I did not complete making targets"))
    assertNull(parseLatexLogLine(directory, "error: main.tex:0: Missing source line"))
    assertNull(parseLatexLogLine(directory, "warning: warnings were issued by the TeX engine"))
  }
}
