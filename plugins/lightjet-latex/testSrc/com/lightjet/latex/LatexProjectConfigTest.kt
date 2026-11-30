package com.lightjet.latex

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.file.Path

class LatexProjectConfigTest {
  @Test
  fun `round trips overrides and manual entries using relative paths and stable formatting`() {
    val root = Path.of("workspace").toAbsolutePath()
    val entries = mapOf(
      root.resolve("thesis/main.tex") to LatexProjectEdit("Thesis", LatexCompiler.XELATEX.id),
      root.resolve("scratch/test.tex") to LatexProjectEdit(hidden = true),
      root.resolve("report.tex") to LatexProjectEdit(),
    )
    val json = writeLatexProjectConfig(root, entries)
    assertEquals("""
      {
        "projects": [
          {
            "main": "report.tex"
          },
          {
            "main": "scratch/test.tex",
            "ignore": true
          },
          {
            "main": "thesis/main.tex",
            "name": "Thesis",
            "compiler": "latexmk-xelatex"
          }
        ]
      }
    """.trimIndent() + "\n", json)
    assertEquals(entries, readLatexProjectConfig(root, json))
  }
}
