package com.lightjet.t3code

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.jetbrains.annotations.PropertyKey
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.net.http.WebSocket
import java.net.http.WebSocketHandshakeException
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Service
internal class T3Commands : Disposable {
  sealed interface Result {
    data object Success : Result
    data class Failure(val message: String) : Result
  }

  private class Session(val token: String, val id: String, val expiresAt: Instant)

  // HTTP/1.1 only, like T3Server: the T3 server stalls requests on a connection that offered an h2c upgrade.
  private val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(HttpClient.Builder.NO_PROXY).build()
  private val sessionLock = Any()
  private var session: Session? = null
  @Volatile private var disposed = false

  suspend fun dispatch(command: JsonObject): Result = withSession { server, session ->
    request(server, session, "orchestration.dispatchCommand", command).result
  }

  suspend fun createThread(projectPath: String, threadId: String, title: String): Result = withSession { server, session ->
    val snapshot = getProjects(server, session) ?: return@withSession failure("thread.command.failed")
    val workspace = Path.of(projectPath).canonical()
    // The IDE registers this folder. An enclosing project is not a target for its first thread.
    val project = snapshot.objects("projects").firstOrNull {
      it.string("deletedAt") == null && it.string("archivedAt") == null &&
      it.string("workspaceRoot")?.let { root -> Path.of(root).canonical() } == workspace
    } ?: return@withSession failure("thread.create.project.missing")
    val projectId = project.string("id") ?: return@withSession failure("thread.create.project.missing")
    val reply = request(server, session, "server.getConfig", buildJsonObject {})
    if (reply.result is Result.Failure) return@withSession reply.result
    val config = reply.value ?: return@withSession failure("thread.command.failed")
    val settings = config.obj("settings") ?: return@withSession failure("thread.command.failed")
    val overrides = settings.obj("projectSettingsOverrides")?.obj(projectId)
    val model = defaultModel(config, settings, overrides, project)
                ?: return@withSession failure("thread.create.model.missing")
    val runtimeMode = overrides?.string("defaultRuntimeMode") ?: settings.string("defaultRuntimeMode") ?: "full-access"
    val command = buildJsonObject {
      put("type", "thread.create")
      put("commandId", UUID.randomUUID().toString())
      put("threadId", threadId)
      put("projectId", projectId)
      put("title", title)
      put("modelSelection", model)
      put("runtimeMode", runtimeMode)
      put("interactionMode", "default")
      put("branch", JsonNull)
      put("worktreePath", JsonNull)
      put("createdBy", "user")
      put("creationSource", "web")
    }
    request(server, session, "orchestration.dispatchCommand", command).result
  }

  private suspend fun withSession(action: (T3Server.State.Ready, Session) -> Result): Result = runInterruptible(Dispatchers.IO) {
    try {
      val server = when (val state = T3Server.discover()) {
        T3Server.State.NotInstalled -> return@runInterruptible failure("status.not.installed")
        T3Server.State.NotRunning -> return@runInterruptible failure("status.not.running")
        is T3Server.State.Ready -> state
      }
      val current = getSession() ?: return@runInterruptible failure("thread.command.auth.failed")
      try {
        action(server, current)
      }
      catch (e: Exception) {
        if (e !is Unauthorized && (e.cause as? WebSocketHandshakeException)?.response?.statusCode() != 401) throw e
        val refreshed = getSession(rejected = current) ?: return@runInterruptible failure("thread.command.auth.failed")
        action(server, refreshed)
      }
    }
    catch (e: InterruptedException) {
      throw e
    }
    catch (e: CancellationException) {
      throw e
    }
    catch (_: Unauthorized) {
      failure("thread.command.auth.failed")
    }
    catch (_: HttpTimeoutException) {
      failure("thread.command.timeout")
    }
    catch (_: TimeoutException) {
      failure("thread.command.timeout")
    }
    catch (e: ExecutionException) {
      when {
        e.cause is HttpTimeoutException -> failure("thread.command.timeout")
        (e.cause as? WebSocketHandshakeException)?.response?.statusCode() == 401 -> failure("thread.command.auth.failed")
        else -> failure("thread.command.failed")
      }
    }
    catch (_: Exception) {
      failure("thread.command.failed")
    }
  }

  private fun getProjects(server: T3Server.State.Ready, session: Session): JsonObject? {
    val request = HttpRequest.newBuilder(server.baseUrl.resolve("/api/projects"))
      .timeout(Duration.ofMillis(TIMEOUT_MS.toLong()))
      .header("Authorization", "Bearer ${session.token}")
      .build()
    val response = client.send(request, HttpResponse.BodyHandlers.ofString())
    if (response.statusCode() == 401) throw Unauthorized()
    if (response.statusCode() != 200) return null
    return Json.parseToJsonElement(response.body()) as? JsonObject
  }

  private fun defaultModel(config: JsonObject, settings: JsonObject, overrides: JsonObject?, project: JsonObject): JsonObject? {
    val providers = config.objects("providers")
    val projectProviders = overrides?.obj("providerInstances")
    fun isEnabled(provider: JsonObject): Boolean =
      projectProviders?.obj(provider.string("instanceId").orEmpty())?.boolean("enabled") ?: (provider.boolean("enabled") == true)

    val projectModel = overrides?.get("defaultModelSelection")
                       ?: project.obj("defaultModelSelection").takeUnless { settings.boolean("projectSettingsFolded") == true }
    val serverModel = settings.obj("defaultModelSelection").takeUnless { projectModel == JsonNull }
    for (selection in listOfNotNull(projectModel as? JsonObject, serverModel)) {
      val instanceId = selection.string("instanceId") ?: continue
      val model = selection.string("model") ?: continue
      val provider = providers.firstOrNull { it.string("instanceId") == instanceId && isEnabled(it) } ?: continue
      val hidden = settings.obj("providerModelPreferences")?.obj(instanceId)?.get("hiddenModels") as? JsonArray
      if (hidden?.contains(JsonPrimitive(model)) == true &&
          provider.objects("models").none { it.string("slug") == model && it.boolean("isCustom") == true }) continue
      return selection
    }

    // Automatic selection uses T3's advertised catalog so it never has to guess a model slug.
    val candidates = providers.filter {
      isEnabled(it) && it.boolean("installed") == true && it.string("availability") != "unavailable" &&
      it.string("status") != "error" && it.obj("auth")?.string("status") != "unauthenticated"
    }.sortedBy { it.string("status") != "ready" }
    for (provider in candidates) {
      val instanceId = provider.string("instanceId") ?: continue
      val hidden = settings.obj("providerModelPreferences")?.obj(instanceId)?.get("hiddenModels") as? JsonArray
      val models = provider.objects("models").filter {
        it.boolean("isLegacy") != true && (it.boolean("isCustom") == true || it["slug"] !in hidden.orEmpty())
      }
      val model = models.firstOrNull { it.boolean("isDefault") == true && it.boolean("isCustom") != true }
                  ?: models.firstOrNull { it.boolean("isCustom") != true } ?: models.firstOrNull()
      val slug = model?.string("slug") ?: continue
      return buildJsonObject {
        put("instanceId", instanceId)
        put("model", slug)
      }
    }
    return null
  }

  private class Unauthorized : IOException()

  private fun getSession(rejected: Session? = null): Session? = synchronized(sessionLock) {
    if (disposed) return null
    session?.takeIf { it !== rejected && Instant.now().isBefore(it.expiresAt) }?.let { return it }
    session = null
    val output = ExecUtil.execAndGetOutput(
      GeneralCommandLine(
        T3Server.cli.toString(), "auth", "session", "issue", "--ttl", "12h", "--label", "LightJet",
        "--scope", "orchestration:read", "--scope", "orchestration:operate", "--json",
      ).withCharset(Charsets.UTF_8),
      TIMEOUT_MS,
    )
    if (output.exitCode != 0 || output.isTimeout || output.isCancelled) return null
    val response = Json.parseToJsonElement(output.stdout) as? JsonObject ?: return null
    val token = response.string("token")?.takeIf(String::isNotBlank) ?: return null
    val id = response.string("sessionId")?.takeIf(String::isNotBlank) ?: return null
    val expiresAt = response.string("expiresAt")?.let(Instant::parse) ?: return null
    Session(token, id, expiresAt).also { session = it }
  }

  private class Reply(val result: Result, val value: JsonObject? = null)

  private fun request(server: T3Server.State.Ready, session: Session, tag: String, payload: JsonObject): Reply {
    val url = URI("ws", null, server.baseUrl.host, server.baseUrl.port, "/ws", "orchestrationProtocol=2", null)
    val request = buildJsonObject {
      put("_tag", "Request")
      put("id", REQUEST_ID)
      put("tag", tag)
      put("payload", payload)
      put("headers", buildJsonArray {})
    }
    val listener = ReplyListener()
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS.toLong())
    val connection = client.newWebSocketBuilder()
      .connectTimeout(Duration.ofMillis(TIMEOUT_MS.toLong()))
      .header("Authorization", "Bearer ${session.token}")
      .buildAsync(url, listener)
    val socket = try {
      connection.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
    }
    catch (e: Exception) {
      // If the upgrade finishes after a timeout or cancellation, close the late connection too.
      connection.thenAccept(WebSocket::abort)
      throw e
    }
    var receivedExit = false
    try {
      socket.sendText(request.toString(), true).get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
      val exit = listener.exit.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
      receivedExit = true
      if (exit.string("_tag") == "Success") return Reply(Result.Success, exit.obj("value"))
      val cause = (exit["cause"] as? JsonArray)?.firstOrNull() as? JsonObject
      val error = (cause?.get("error") as? JsonObject)?.string("message")
      val result = error?.takeIf(String::isNotBlank)?.let {
        Result.Failure(it.replace(session.token, "[redacted]").replace(session.id, "[redacted]"))
      } ?: failure("thread.command.failed")
      return Reply(result)
    }
    finally {
      if (receivedExit) socket.sendClose(WebSocket.NORMAL_CLOSURE, "").whenComplete { _, _ -> socket.abort() }
      else socket.abort()
    }
  }

  private class ReplyListener : WebSocket.Listener {
    val exit = CompletableFuture<JsonObject>()
    private val frame = StringBuilder()

    override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletableFuture<*>? {
      frame.append(data)
      if (last) {
        val message = try {
          Json.parseToJsonElement(frame.toString()) as? JsonObject
        }
        catch (_: IllegalArgumentException) {
          null
        }
        frame.setLength(0)
        if (message?.string("_tag") == "Exit" && message.string("requestId") == REQUEST_ID) {
          val result = message["exit"] as? JsonObject
          if (result != null) exit.complete(result)
          else exit.completeExceptionally(IOException())
        }
      }
      webSocket.request(1)
      return null
    }

    override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletableFuture<*>? {
      exit.completeExceptionally(IOException())
      return null
    }

    override fun onError(webSocket: WebSocket, error: Throwable) {
      exit.completeExceptionally(IOException())
    }
  }

  override fun dispose() {
    disposed = true
    AppExecutorUtil.getAppExecutorService().execute {
      val id = synchronized(sessionLock) {
        val id = session?.id
        session = null
        id
      } ?: return@execute
      try {
        ExecUtil.execAndGetOutput(GeneralCommandLine(T3Server.cli.toString(), "auth", "session", "revoke", id), TIMEOUT_MS)
      }
      catch (_: Exception) {
        // Revocation is best effort during shutdown.
      }
    }
  }

  private companion object {
    const val TIMEOUT_MS = 10_000
    const val REQUEST_ID = "1"

    fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
    fun JsonObject.boolean(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull
    fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
    fun JsonObject.objects(key: String): List<JsonObject> = (get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    fun Path.canonical(): Path = try {
      toRealPath()
    }
    catch (_: IOException) {
      toAbsolutePath().normalize()
    }

    fun failure(@PropertyKey(resourceBundle = "messages.T3CodeBundle") key: String): Result.Failure =
      Result.Failure(T3CodeBundle.message(key))
  }
}
