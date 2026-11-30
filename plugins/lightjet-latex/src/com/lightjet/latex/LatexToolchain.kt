package com.lightjet.latex

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.util.EnvironmentUtil
import org.jetbrains.annotations.Nls
import java.io.File
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KMutableProperty1

private typealias SettingsState = LatexSettings.SettingsState

internal enum class LatexTool(val executable: String, val overridePath: KMutableProperty1<SettingsState, String?>) {
  TECTONIC("tectonic", SettingsState::tectonicPath),
  LATEXMK("latexmk", SettingsState::latexmkPath),
  SYNCTEX("synctex", SettingsState::synctexPath);

  val pathLabel: @Nls String
    get() = when (this) {
      TECTONIC -> LatexBundle.message("settings.path.tectonic")
      LATEXMK -> LatexBundle.message("settings.path.latexmk")
      SYNCTEX -> LatexBundle.message("settings.path.synctex")
    }
}

internal data class LatexExecutable(val path: Path, val version: String?)

@Service(Service.Level.APP)
internal class LatexToolchain {
  private data class Detection(val overridePath: String, val executable: LatexExecutable?)

  private val detections = ConcurrentHashMap<LatexTool, Detection>()
  private val loginPath by lazy { readLoginPath() }

  fun detect(
    tool: LatexTool,
    overridePath: String? = tool.overridePath.get(service<LatexSettings>().getState()),
    refresh: Boolean = false,
  ): LatexExecutable? {
    val path = overridePath.orEmpty().trim()
    return detections.compute(tool) { _, cached ->
      if (cached?.overridePath == path && !refresh) cached else Detection(path, findExecutable(tool, path))
    }?.executable
  }

  fun addTexPath(command: GeneralCommandLine, executable: Path) {
    val parentPath = command.parentEnvironment["PATH"].orEmpty()
    val entries = listOf(executable.parent.toString(), parentPath, loginPath).filter(String::isNotEmpty).distinct()
    command.withEnvironment("PATH", entries.joinToString(File.pathSeparator))
  }

  private fun findExecutable(tool: LatexTool, overridePath: String): LatexExecutable? {
    val candidates = sequence {
      if (overridePath.isNotEmpty()) yield(pathOrNull(overridePath))
      for (directory in STANDARD_PATHS) yield(Path.of(directory, tool.executable))
      for (directory in loginPath.split(File.pathSeparator)) {
        if (directory.isNotBlank()) yield(pathOrNull(directory)?.resolve(tool.executable))
      }
    }
    val path = candidates.filterNotNull().firstOrNull { it.isAbsolute && Files.isRegularFile(it) && Files.isExecutable(it) }
               ?: return null
    val command = GeneralCommandLine(path.toString(), "--version").withRedirectErrorStream(true)
    val version = capture(command)?.lineSequence()?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)
    return LatexExecutable(path, version)
  }

  private fun readLoginPath(): String {
    val shell = System.getenv("SHELL")?.takeIf(String::isNotBlank)
    val fromShell = shell?.let {
      capture(GeneralCommandLine(it, "-lc", "echo \$PATH").withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.SYSTEM))
        ?.lineSequence()?.lastOrNull { line -> line.isNotBlank() }?.trim()
    }
    return fromShell ?: EnvironmentUtil.getValue("PATH").orEmpty()
  }

  private fun capture(command: GeneralCommandLine): String? {
    return try {
      val output = ExecUtil.execAndGetOutput(command.withCharset(Charsets.UTF_8), PROBE_TIMEOUT_MS)
      output.stdout.takeIf { !output.isTimeout && !output.isCancelled }
    }
    catch (_: ExecutionException) {
      null
    }
  }

  private fun pathOrNull(path: String): Path? = try {
    Path.of(path)
  }
  catch (_: InvalidPathException) {
    null
  }

  companion object {
    private val STANDARD_PATHS = listOf("/Library/TeX/texbin", "/opt/homebrew/bin", "/usr/local/bin")
    private const val PROBE_TIMEOUT_MS = 3000
  }
}
