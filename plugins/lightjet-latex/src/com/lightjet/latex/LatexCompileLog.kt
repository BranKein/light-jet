package com.lightjet.latex

import java.nio.file.Path

/** Retains the status and recent output of the latest compilation. */
internal class LatexCompileLog {
  private var main: Path? = null
  private var status = LatexBundle.message("compile.status.idle")
  private val lines = ArrayDeque<String>()

  @Synchronized
  fun started(main: Path) {
    this.main = main
    lines.clear()
    status = LatexBundle.message("compile.status.running", main.fileName)
  }

  @Synchronized
  fun output(main: Path, line: String) {
    if (main != this.main) return
    if (lines.size == MAX_LINES) lines.removeFirst()
    lines.addLast(line)
  }

  @Synchronized
  fun finished(result: LatexCompileResult) {
    if (result.main != main) return
    status = result.status()
  }

  @Synchronized
  fun text(): String = buildString {
    appendLine(status)
    for (line in lines) appendLine(line)
  }

  companion object {
    private const val MAX_LINES = 5000
  }
}
