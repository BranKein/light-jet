package com.lightjet.latex.math

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class LatexMathRegionsTest {
  private val dollar = '$'

  @Test
  fun delimitersAndDisplayMode() {
    val text = "\$a\$ \$\$b\$\$ \\(c\\) \\[d\\]"
    val regions = LatexMathRegions.findAll(text)
    assertEquals(listOf("a", "b", "c", "d"), regions.map { text.substring(it.contentStart, it.contentEnd) })
    assertEquals(listOf(false, true, false, true), regions.map { it.display })
  }

  @Test
  fun mathEnvironmentsKeepTheirDelimiters() {
    val environments = listOf("equation", "align*", "gather", "multline", "eqnarray", "math", "displaymath", "alignat", "flalign*")
    val formulas = environments.map { "\\begin{$it}x\\end{$it}" }
    val text = formulas.joinToString("\n")
    val regions = LatexMathRegions.findAll(text)
    assertEquals(formulas, regions.map { text.substring(it.contentStart, it.contentEnd) })
    assertTrue(regions.all { it.display })
  }

  @Test
  fun skipsEscapedDollarCommentsAndLiteralText() {
    val text = """
      \$dollar % ${dollar}comment$dollar
      \verb|${dollar}verb$dollar| \verb*+${dollar}star$dollar+
      \begin{verbatim}

      ${dollar}verbatim$dollar
      \end{verbatim}
      \begin{lstlisting}${dollar}listing$dollar\end{lstlisting}
      \begin{minted}{tex}${dollar}minted$dollar\end{minted}
      \% ${dollar}real$dollar
    """.trimIndent()
    assertEquals(listOf("real"), LatexMathRegions.findAll(text).map { text.substring(it.contentStart, it.contentEnd) })
    val index = LatexMathRegions.index(text)
    val insideVerbatim = text.indexOf("verbatim$dollar")
    assertNull(index.findAtCaret(insideVerbatim))
    assertNull(LatexMathRegions.findAtCaret(text, insideVerbatim, index.safeStart(insideVerbatim)))
  }

  @Test
  fun caretInAnUnclosedFormulaCanReachParagraphEnd() {
    val text = "before\n\nword \$open\n\ntext \$next\$"
    val start = text.indexOf("open")
    val end = start + "open".length
    val index = LatexMathRegions.index(text)
    val region = LatexMathRegions.findAtCaret(text, end, index.safeStart(end))!!
    assertEquals(start, region.contentStart)
    assertEquals(end, region.contentEnd)
    assertFalse(region.closed)
    assertNull(index.findAtCaret(start - 1))
    assertNull(index.findAtCaret(end + 2))
    assertEquals(2, LatexMathRegions.findAll(text).size)
  }

  @Test
  fun offsetsUseUtf16AndStopBeforeClosingDelimiters() {
    val text = "🙂 \\(x🙂\\) tail"
    val region = LatexMathRegions.findAll(text).single()
    assertEquals(5, region.contentStart)
    assertEquals(8, region.contentEnd)
    val index = LatexMathRegions.index(text)
    assertEquals(region, index.findAtCaret(8))
    assertNull(index.findAtCaret(9))
    assertNull(index.findAtCaret(10))
  }

  @Test
  fun checkpointsPreserveMultilineEnvironmentContextAfterAnEdit() {
    val original = "text\n\n\\begin{align}\n\nx &= y\n\\end{align}"
    val index = LatexMathRegions.index(original)
    val editAt = original.indexOf("y")
    val edited = original.replace("y", "xyz")
    val region = LatexMathRegions.findAtCaret(edited, editAt, index.safeStart(editAt))
    assertEquals(LatexMathRegions.findAll(edited).single(), region)
  }

  @Test
  fun removingABlankLineCanExtendAnUnclosedFormula() {
    val original = "text\n\n\$a\n\nb\$"
    val index = LatexMathRegions.index(original)
    val editAt = original.indexOf("b") - 1
    val edited = original.removeRange(editAt, editAt + 1)
    val region = LatexMathRegions.findAtCaret(edited, editAt, index.safeStart(editAt))
    assertEquals(LatexMathRegions.findAll(edited).single(), region)
  }
}
