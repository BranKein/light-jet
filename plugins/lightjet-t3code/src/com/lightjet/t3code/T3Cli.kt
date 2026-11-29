package com.lightjet.t3code

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessOutput
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.diagnostic.logger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import org.jetbrains.annotations.Nls
import java.net.URI
import java.nio.file.Files
import java.time.Instant

internal object T3Cli {
  private const val COMMAND_TIMEOUT_MS = 10_000
  private const val SERVICE_ERROR_LIMIT = 2_000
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

  fun serviceStatus(): String? {
    val output = runService("status")?.takeIf { it.succeeded() } ?: return null
    return output.stdout.lineSequence()
      .firstOrNull { it.startsWith("Status:") }
      ?.removePrefix("Status:")?.trim()?.takeIf(String::isNotEmpty)
  }

  /** Returns the error to display, or null if the service was updated successfully. */
  fun updateService(install: Boolean): @Nls String? {
    val output = runService(if (install) "install" else "uninstall")
    if (output?.succeeded() == true) return null
    return output?.let { "${it.stderr.trim()}\n${it.stdout.trim()}".trim().take(SERVICE_ERROR_LIMIT) }
      ?.takeIf(String::isNotEmpty) ?: T3CodeBundle.message("settings.service.error.no.output")
  }

  private fun runService(command: String): ProcessOutput? {
    val args = listOf(T3Server.cli.toString(), "service", command)
    val baseDir = T3Server.customHome ?: return run(args)
    return run(args + listOf("--base-dir", baseDir.toString()))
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

  fun threads(projectPath: String): List<T3Thread>? {
    val output = run(listOf(T3Server.cli.toString(), "thread", "list", "--json", "--project", projectPath)) ?: return null
    if (!output.succeeded()) return null
    return try {
      val threads = Json.parseToJsonElement(output.stdout) as? JsonArray ?: return null
      threads.mapNotNull { element ->
        val thread = element as? JsonObject ?: return@mapNotNull null
        val threadId = (thread["threadId"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val title = (thread["title"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val status = (thread["status"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val updatedAt = (thread["updatedAt"] as? JsonPrimitive)?.contentOrNull?.let(::parseInstant)
        val parentThreadId = (thread["parentThreadId"] as? JsonPrimitive)?.contentOrNull
        val pinned = (thread["pinned"] as? JsonPrimitive)?.booleanOrNull ?: false
        val settled = (thread["settled"] as? JsonPrimitive)?.booleanOrNull ?: false
        val projectId = (thread["projectId"] as? JsonPrimitive)?.contentOrNull
        val link = (thread["link"] as? JsonPrimitive)?.contentOrNull
        T3Thread(threadId, title, status, updatedAt, parentThreadId, pinned, settled, projectId, link)
      }
    }
    catch (_: Exception) {
      null
    }
  }

  private fun parseInstant(value: String): Instant? = try {
    Instant.parse(value)
  }
  catch (_: Exception) {
    null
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

internal data class T3Thread(
  val threadId: String,
  val title: String,
  val status: String,
  val updatedAt: Instant?,
  val parentThreadId: String?,
  val pinned: Boolean,
  val settled: Boolean = false,
  val projectId: String? = null,
  val link: String? = null,
)
