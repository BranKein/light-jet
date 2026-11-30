package com.lightjet.latex

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.file.Path

class LatexCompileLogTest {
  private val main = Path.of("main.tex")

  @Test
  fun `snapshot retains the newest output with the final status`() {
    val log = LatexCompileLog()
    log.started(main)
    for (index in 0..5000) log.output(main, "output $index")
    log.output(Path.of("other.tex"), "unrelated output")
    val result = LatexCompileResult(main, false, null, null, null, 100, 1, 1)
    log.finished(result)

    val expected = buildString {
      appendLine(result.status())
      for (index in 1..5000) appendLine("output $index")
    }
    assertEquals(expected, log.text())
  }

  @Test
  fun `starting a new compilation replaces the previous output`() {
    val log = LatexCompileLog()
    log.started(main)
    log.output(main, "old output")
    log.started(main)
    log.output(main, "new output")

    assertEquals(LatexBundle.message("compile.status.running", main.fileName) + "\nnew output\n", log.text())
  }
}
