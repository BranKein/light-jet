package com.lightjet.t3code

import com.intellij.openapi.util.SystemInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

internal object T3Server {
  val customHome: Path? = System.getenv("T3CODE_HOME")?.takeIf(String::isNotBlank)?.let(Path::of)?.toAbsolutePath()
  private val home = customHome ?: Path.of(System.getProperty("user.home"), ".t3")
  // The desktop app writes a batch launcher on Windows.
  val cli: Path = home.resolve(if (SystemInfo.isWindows) "bin/t3.cmd" else "bin/t3")
  val desktopApp: Path? = when {
    SystemInfo.isMac -> Path.of("/Applications/T3 Code (Beta).app")
    SystemInfo.isWindows -> localAppData().resolve("Programs/t3code/T3 Code (Beta).exe")
    else -> null
  }

  private fun localAppData(): Path =
    System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)?.let(Path::of) ?: Path.of(System.getProperty("user.home"), "AppData", "Local")

  private val runtimeFile = home.resolve("userdata/server-runtime.json")
  val serviceLog: Path = home.resolve("userdata/logs/boot-service.log")

  private val probeTimeout = Duration.ofSeconds(2)
  private val httpClient by lazy {
    // HTTP/1.1 only: after an h2c upgrade request, the T3 server on Windows stalls the next request on that connection.
    HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(HttpClient.Builder.NO_PROXY).connectTimeout(probeTimeout).build()
  }

  sealed interface State {
    data object NotInstalled : State
    data object NotRunning : State
    data class Ready(val baseUrl: URI) : State
  }

  // The file `t3 service install` writes: a launchd agent on macOS, the Task Scheduler task definition on Windows.
  private val serviceDefinition: Path? = when {
    SystemInfo.isMac -> Path.of(System.getProperty("user.home"), "Library/LaunchAgents/com.t3tools.t3code.service.plist")
    SystemInfo.isWindows -> localAppData().resolve("t3code/t3code-task.xml")
    else -> null
  }

  fun isServiceInstalled(): Boolean = serviceDefinition?.let(Files::exists) == true

  fun discover(): State {
    if (!Files.exists(cli) && desktopApp?.let(Files::exists) != true) return State.NotInstalled

    return try {
      val runtime = Json.parseToJsonElement(Files.readString(runtimeFile)) as? JsonObject
                    ?: return State.NotRunning
      // A headless server (`t3 serve`, the background service) writes only `origin`, not `host`,
      // and the Windows desktop app writes a wildcard bind address as `host`; `origin` is what clients connect to.
      val host = (runtime["host"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it !in WILDCARD_HOSTS }
                 ?: (runtime["origin"] as? JsonPrimitive)?.contentOrNull?.let { URI(it).host }
                 ?: return State.NotRunning
      val port = (runtime["port"] as? JsonPrimitive)?.intOrNull ?: return State.NotRunning
      val pid = (runtime["pid"] as? JsonPrimitive)?.longOrNull ?: return State.NotRunning
      if (port !in 1..65535 || pid <= 0 || ProcessHandle.of(pid).filter(ProcessHandle::isAlive).isEmpty) return State.NotRunning

      val baseUrl = URI("http", null, host, port, "/", null, null)
      if (!isLoopbackHost(baseUrl.host)) return State.NotRunning
      val request = HttpRequest.newBuilder(baseUrl).timeout(probeTimeout).GET().build()
      val response = httpClient.send(request, HttpResponse.BodyHandlers.discarding())
      if (response.statusCode() == 200) State.Ready(baseUrl) else State.NotRunning
    }
    catch (_: IOException) {
      State.NotRunning
    }
    catch (_: IllegalArgumentException) {
      State.NotRunning
    }
    catch (_: URISyntaxException) {
      State.NotRunning
    }
  }

  fun environmentId(baseUrl: URI): String? = try {
    val endpoint = baseUrl.resolve(".well-known/t3/environment")
    val request = HttpRequest.newBuilder(endpoint).timeout(probeTimeout).GET().build()
    val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    if (response.statusCode() != 200) return null
    val environmentId = ((Json.parseToJsonElement(response.body()) as? JsonObject)?.get("environmentId") as? JsonPrimitive)?.contentOrNull
    environmentId?.takeIf { ENVIRONMENT_ID.matches(it) }
  }
  catch (e: InterruptedException) {
    Thread.currentThread().interrupt()
    null
  }
  catch (_: Exception) {
    null
  }

  /** Asks the server whether the browser's session cookies are still valid. Cookie values are never logged. */
  fun isAuthenticated(baseUrl: URI, cookies: List<Pair<String, String>>): Boolean {
    if (cookies.isEmpty()) return false
    return try {
      val request = HttpRequest.newBuilder(baseUrl.resolve("api/auth/session")).timeout(probeTimeout)
        .header("Cookie", cookies.joinToString("; ") { (name, value) -> "$name=$value" })
        .GET().build()
      val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
      response.statusCode() == 200 &&
      ((Json.parseToJsonElement(response.body()) as? JsonObject)?.get("authenticated") as? JsonPrimitive)?.booleanOrNull == true
    }
    catch (e: InterruptedException) {
      Thread.currentThread().interrupt()
      false
    }
    catch (_: Exception) {
      false
    }
  }

  private fun isLoopbackHost(host: String): Boolean {
    if (host.equals("localhost", ignoreCase = true)) return true
    // Only resolve numeric addresses. The desktop server is local to the IDE host.
    return (host.startsWith('[') || host.all { it.isDigit() || it == '.' }) && InetAddress.getByName(host).isLoopbackAddress
  }

  private val WILDCARD_HOSTS = setOf("0.0.0.0", "::", "[::]", "::0", "[::0]")
  private val ENVIRONMENT_ID = Regex("[A-Za-z0-9-]{1,64}")
}
