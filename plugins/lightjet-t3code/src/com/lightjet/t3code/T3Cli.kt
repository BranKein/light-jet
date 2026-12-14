package com.lightjet.t3code

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessOutput
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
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
  // Install and uninstall wait for launchd or Task Scheduler and for the server to start or stop, which takes longer than other commands.
  private const val SERVICE_UPDATE_TIMEOUT_MS = 120_000
  // Covers the T3 desktop app quitting while the service waits for the T3 home.
  private const val SERVICE_START_TIMEOUT_MS = 180_000
  private const val SERVICE_READY_LINE = "T3 Code server is ready."
  private const val SERVICE_HOME_BUSY_LINE = "Another T3 Code server owns this T3 home."
  private const val SERVICE_HOME_FREE_LINE = "The T3 home is free again."
  private const val SERVICE_ERROR_LIMIT = 2_000
  private const val PAIRING_URL_PREFIX = "Pairing URL:"
  private val LOG = logger<T3Cli>()

  fun openApp(projectPath: String?): Boolean {
    if (Files.exists(T3Server.cli)) {
      val args = listOfNotNull(T3Server.cli.toString(), "app", projectPath)
      if (run(args)?.succeeded() == true) return true
    }
    val app = T3Server.desktopApp?.takeIf(Files::exists) ?: return false
    if (SystemInfo.isWindows) return startDetached(app.toString())
    return run(listOf("/usr/bin/open", "-a", app.toString()))?.succeeded() == true
  }

  private fun startDetached(executable: String): Boolean = try {
    GeneralCommandLine(executable).toProcessBuilder()
      .redirectOutput(ProcessBuilder.Redirect.DISCARD)
      .redirectError(ProcessBuilder.Redirect.DISCARD)
      .start()
    true
  }
  catch (e: java.io.IOException) {
    LOG.warn("failed to start the T3 desktop app", e)
    false
  }

  fun serviceStatus(): String? {
    val output = runService("status")?.takeIf { it.succeeded() } ?: return null
    // The CLI indents the line: "  Status: installed · t3@0.1.13".
    return output.stdout.lineSequence().map(String::trim)
      .firstOrNull { it.startsWith("Status:") }
      ?.removePrefix("Status:")?.trim()?.takeIf(String::isNotEmpty)
  }

  /** Returns the error to display, or null if the service was updated successfully. */
  fun updateService(install: Boolean): @Nls String? {
    val command = if (install) "install" else "uninstall"
    val started = System.nanoTime()
    val output = runService(command, SERVICE_UPDATE_TIMEOUT_MS)
    LOG.info("service $command finished in ${(System.nanoTime() - started) / 1_000_000} ms: " +
             "exit=${output?.exitCode}, timeout=${output?.isTimeout}, stdout=${output?.stdout?.length}, stderr=${output?.stderr?.length}")
    if (output?.succeeded() == true) return null
    if (output?.isTimeout == true) return T3CodeBundle.message("settings.service.error.timeout")
    return output?.let { "${it.stderr.trim()}\n${it.stdout.trim()}".trim().take(SERVICE_ERROR_LIMIT) }
      ?.takeIf(String::isNotEmpty) ?: T3CodeBundle.message("settings.service.error.no.output")
  }

  /**
   * Waits until the just installed service reports in its log that it serves, and answers.
   * Calls [onHomeBusy] while another T3 server (such as the desktop app) keeps the T3 home; the service starts once it quits.
   * Returns the error to display, or null once the service serves.
   */
  fun waitForServiceStart(serviceLogStart: Long, onHomeBusy: (Boolean) -> Unit): @Nls String? {
    val deadline = System.nanoTime() + SERVICE_START_TIMEOUT_MS * 1_000_000L
    var homeBusy = false
    while (System.nanoTime() < deadline) {
      val log = serviceLogSince(serviceLogStart)
      if (log.contains(SERVICE_READY_LINE) && T3Server.discover() is T3Server.State.Ready) {
        LOG.info("service started")
        return null
      }
      val busy = log.lastIndexOf(SERVICE_HOME_BUSY_LINE) > log.lastIndexOf(SERVICE_HOME_FREE_LINE)
      if (busy != homeBusy) {
        homeBusy = busy
        LOG.info("service waits for the T3 home: $busy")
        onHomeBusy(busy)
      }
      Thread.sleep(1_000)
    }
    LOG.info("service did not start in time, home busy: $homeBusy")
    return T3CodeBundle.message(if (homeBusy) "settings.service.error.home.busy" else "settings.service.error.not.started")
  }

  fun serviceLogSize(): Long = try {
    Files.size(T3Server.serviceLog)
  }
  catch (_: java.io.IOException) {
    0
  }

  private fun serviceLogSince(start: Long): String = try {
    Files.newByteChannel(T3Server.serviceLog).use { channel ->
      if (channel.size() <= start) return ""
      val buffer = java.nio.ByteBuffer.allocate(minOf(channel.size() - start, 64_000L).toInt())
      channel.position(start).read(buffer)
      String(buffer.array(), 0, buffer.position(), Charsets.UTF_8)
    }
  }
  catch (_: java.io.IOException) {
    ""
  }

  private fun runService(command: String, timeoutMs: Int = COMMAND_TIMEOUT_MS): ProcessOutput? {
    val args = listOf(T3Server.cli.toString(), "service", command)
    val baseDir = T3Server.customHome ?: return run(args, timeoutMs)
    return run(args + listOf("--base-dir", baseDir.toString()), timeoutMs)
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

  private fun run(args: List<String>, timeoutMs: Int = COMMAND_TIMEOUT_MS): ProcessOutput? = try {
    ExecUtil.execAndGetOutput(GeneralCommandLine(args).withCharset(Charsets.UTF_8), timeoutMs)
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
