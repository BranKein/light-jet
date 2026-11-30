package com.lightjet.latex

import com.intellij.openapi.application.PathManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.security.MessageDigest

class LatexProjectConfigTest {
  @Test
  fun `config path is keyed by the normalized absolute root`() {
    val root = Path.of("workspace", "thesis")
    val digest = MessageDigest.getInstance("SHA-256").digest(root.toAbsolutePath().normalize().toString().toByteArray())
    val key = digest.take(8).joinToString("") { "%02x".format(it) }
    val path = latexProjectConfigPath(root)
    assertEquals(PathManager.getConfigDir().resolve("lightjet-latex/projects/$key.json"), path)
    assertEquals(path, latexProjectConfigPath(root.toAbsolutePath().resolve(".././thesis")))
    assertNotEquals(path, latexProjectConfigPath(root.resolveSibling("paper")))
  }

  @Test
  fun `round trips overrides and manual entries using relative paths and stable formatting`() {
    val root = Path.of("workspace").toAbsolutePath()
    val entries = mapOf(
      root.resolve("thesis/main.tex") to LatexProjectEdit("Thesis", LatexCompiler.XELATEX.id),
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
