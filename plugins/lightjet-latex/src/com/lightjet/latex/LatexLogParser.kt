package com.lightjet.latex

import java.nio.file.Path

internal data class LatexLogProblem(val file: Path, val line: Int, val message: String, val isError: Boolean)

private val tectonicLocation = Regex("""^(error|warning):\s*(.+?):(\d+):\s*(.+)$""")
private val texLiveLocation = Regex("""^((?:\./|\.\./|/)?[^:]+\.[\w-]+):(\d+):\s*(.+)$""")

/** Recognizes Tectonic diagnostics and TeX's -file-line-error output. Lines are zero based. */
internal fun parseLatexLogLine(directory: Path, line: String): LatexLogProblem? {
  val text = line.trim()
  val tectonic = tectonicLocation.matchEntire(text)
  val location = tectonic ?: texLiveLocation.matchEntire(text) ?: return null
  val (fileName, lineNumber, message) = location.groupValues.takeLast(3)
  val file = resolveLatexPath(directory, fileName) ?: return null
  val sourceLine = lineNumber.toIntOrNull()?.takeIf { it > 0 } ?: return null
  val isError = if (tectonic != null) tectonic.groupValues[1] == "error" else !message.contains("Warning:", ignoreCase = true)
  return LatexLogProblem(file, sourceLine - 1, message, isError)
}
