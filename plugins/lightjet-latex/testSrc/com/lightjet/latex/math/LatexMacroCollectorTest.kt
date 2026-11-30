package com.lightjet.latex.math

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class LatexMacroCollectorTest {
  @Test
  fun newRenewAndProvideCommand() {
    val text = """
      \newcommand{\foo}[2]{\frac{#1}{#2}}
      \renewcommand{\foo}[1][{a[b]}]{\mathbf{#1}}
      \providecommand{\foo}{ignored}
      \providecommand\bar{provided}
      \newcommand*{\baz}{\{literal\}}
    """.trimIndent()
    assertEquals(
      mapOf("\\foo" to "\\mathbf{#1}", "\\bar" to "provided", "\\baz" to "\\{literal\\}"),
      LatexMacroParser.macros(text),
    )
  }

  @Test
  fun defSupportsOnlyConsecutiveUndelimitedParameters() {
    val text = """\def\plain{z} \def\pair#1#2{(#1,#2)} \def\bad#1,#2{#1} \def\skip#2{#2}"""
    assertEquals(mapOf("\\plain" to "z", "\\pair" to "(#1,#2)"), LatexMacroParser.macros(text))
  }

  @Test
  fun declaresMathOperators() {
    val text = """\DeclareMathOperator{\rank}{rank} \DeclareMathOperator*{\argmin}{arg\,min}"""
    assertEquals(
      mapOf("\\rank" to "\\operatorname{rank}", "\\argmin" to "\\operatorname*{arg\\,min}"),
      LatexMacroParser.macros(text),
    )
  }

  @Test
  fun onlyReadsRealCommandsAndIncludes() {
    val text = """
      % \newcommand{\commented}{a}
      \verb|\def\literal{b}|
      \begin{minted}{tex}\def\code{c} \input{ignored}\end{minted}
      \input{chapter/intro}
      \include chapter/outro.tex
      \def\real{a% remove this line break
      b\%}
    """.trimIndent()
    assertEquals(
      listOf(
        LatexMacroParser.Include("chapter/intro"),
        LatexMacroParser.Include("chapter/outro.tex"),
        LatexMacroParser.Definition("\\real", "ab\\%"),
      ),
      LatexMacroParser.parse(text),
    )
  }
}
