package com.lightjet.latex

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.service
import com.intellij.util.execution.ParametersListUtil
import org.jetbrains.annotations.Nls
import java.nio.file.Files
import java.nio.file.Path

internal enum class LatexCompiler(val id: String, val tool: LatexTool, private val latexmkMode: String? = null) {
  TECTONIC("tectonic", LatexTool.TECTONIC),
  PDFLATEX("latexmk-pdflatex", LatexTool.LATEXMK, "-pdf"),
  XELATEX("latexmk-xelatex", LatexTool.LATEXMK, "-xelatex"),
  LUALATEX("latexmk-lualatex", LatexTool.LATEXMK, "-lualatex");

  val displayName: @Nls String
    get() = when (this) {
      TECTONIC -> LatexBundle.message("settings.compiler.tectonic")
      PDFLATEX -> LatexBundle.message("settings.compiler.pdflatex")
      XELATEX -> LatexBundle.message("settings.compiler.xelatex")
      LUALATEX -> LatexBundle.message("settings.compiler.lualatex")
    }

  fun commandLine(executable: Path, main: Path, out: Path, extraArgs: String): GeneralCommandLine {
    val options = if (latexmkMode == null) {
      listOf("-X", "compile", "--synctex", "-k", "-o", out.toString())
    }
    else {
      listOf(latexmkMode, "-synctex=1", "-interaction=nonstopmode", "-file-line-error", "-outdir=$out")
    }
    return GeneralCommandLine(listOf(executable.toString()) + options + main.toString() + ParametersListUtil.parse(extraArgs))
      .withWorkingDirectory(main.parent)
      .withCharset(Charsets.UTF_8)
      .withRedirectErrorStream(true)
  }

  companion object {
    fun fromId(id: String?): LatexCompiler = entries.firstOrNull { it.id == id } ?: TECTONIC
  }
}

private val PROGRAM_COMMENT = Regex("""^\s*%\s*!TEX\s+(?:TS-)?program\s*=\s*(\S+)\s*$""", RegexOption.IGNORE_CASE)

internal fun resolveCompiler(mainFile: Path, projectOverride: LatexCompiler? = null): LatexCompiler {
  val directive = Files.newInputStream(mainFile).bufferedReader().useLines { lines ->
    lines.take(20).firstNotNullOfOrNull { line ->
      val program = PROGRAM_COMMENT.matchEntire(line.removePrefix("\uFEFF"))?.groupValues?.get(1)
      when (program?.lowercase()) {
        "tectonic" -> LatexCompiler.TECTONIC
        "pdflatex" -> LatexCompiler.PDFLATEX
        "xelatex" -> LatexCompiler.XELATEX
        "lualatex" -> LatexCompiler.LUALATEX
        else -> null
      }
    }
  }
  return directive ?: projectOverride ?: LatexCompiler.fromId(service<LatexSettings>().getState().defaultCompiler)
}
