package com.lightjet.t3code

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessOutput
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.diagnostic.logger
import java.net.URI
import java.nio.file.Files

internal object T3Cli {
  private const val COMMAND_TIMEOUT_MS = 10_000
  private const val PAIRING_URL_PREFIX = "Pairing URL:"
  private val LOG = logger<T3Cli>()

  fun openApp(projectPath: String?): Boolean {
    if (Files.exists(T3Server.cli)) {
      val args = listOfNotNull(T3Server.cli.toString(), "app", projectPath)
      if (run(args)?.succeeded() == true) return true
    }
    if (!Files.exists(T3Server.macApp)) return false
    return run(listOf("/usr/bin/open", "-a", T3Server.macApp.toString()))?.succeeded() == true
  }

  fun addProject(projectPath: String): Boolean {
    val output = run(listOf(T3Server.cli.toString(), "project", "add", projectPath)) ?: return false
    return output.succeeded() || (!output.isTimeout && !output.isCancelled &&
           sequenceOf(output.stderr, output.stdout).any { it.contains("already exists", ignoreCase = true) })
  }

  fun pairingUrl(): String? {
    LOG.info("pairing started")
    val output = run(listOf(T3Server.cli.toString(), "pair", "--ttl", "5m", "--label", "LightJet"))
    if (output?.succeeded() == true) {
      val url = output.stdout.lineSequence().firstOrNull { it.startsWith(PAIRING_URL_PREFIX) }
        ?.removePrefix(PAIRING_URL_PREFIX)?.trim()
      if (url != null && isWebUrl(url)) return url
    }
    LOG.warn("pairing failed")
    return null
  }

  private fun isWebUrl(value: String): Boolean = try {
    val uri = URI(value)
    (uri.scheme == "http" || uri.scheme == "https") && uri.host != null && uri.userInfo == null
  }
  catch (_: java.net.URISyntaxException) {
    false
  }

  private fun run(args: List<String>): ProcessOutput? = try {
    ExecUtil.execAndGetOutput(GeneralCommandLine(args).withCharset(Charsets.UTF_8), COMMAND_TIMEOUT_MS)
  }
  catch (_: ExecutionException) {
    null
  }

  private fun ProcessOutput.succeeded(): Boolean = exitCode == 0 && !isTimeout && !isCancelled
}
