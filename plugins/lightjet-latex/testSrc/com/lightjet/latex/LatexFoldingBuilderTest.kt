package com.lightjet.latex

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LatexFoldingBuilderTest {
  private fun folded(text: String) = latexEnvironmentFolds(text).map { text.substring(it.startOffset, it.endOffset) }

  @Test
  fun `folds nested environments between the begin line and the end`() {
    val text = "\\begin{document}\n\\begin{align}[x]\na \\\\\nb\n\\end{align}\n\\end{document}\n"
    assertEquals(listOf("\n\\begin{align}[x]\na \\\\\nb\n\\end{align}\n", "\na \\\\\nb\n"), folded(text))
  }

  @Test
  fun `skips comments, single-line environments and verbatim contents`() {
    val text = "\\begin{itemize}\n% \\end{itemize}\n\\begin{bf}x\\end{bf} 50\\%\n\\begin{verbatim}\n\\begin{foo}\n\\end{verbatim}\n\\end{itemize}\n"
    assertEquals(
      listOf("\n% \\end{itemize}\n\\begin{bf}x\\end{bf} 50\\%\n\\begin{verbatim}\n\\begin{foo}\n\\end{verbatim}\n", "\n\\begin{foo}\n"),
      folded(text),
    )
  }
}
