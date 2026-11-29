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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import org.jetbrains.annotations.PropertyKey
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpTimeoutException
import java.net.http.WebSocket
import java.net.http.WebSocketHandshakeException
import java.time.Duration
import java.time.Instant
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

  private val client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
  private val sessionLock = Any()
  private var session: Session? = null
  @Volatile private var disposed = false

  suspend fun dispatch(command: JsonObject): Result = runInterruptible(Dispatchers.IO) {
    try {
      val server = when (val state = T3Server.discover()) {
        T3Server.State.NotInstalled -> return@runInterruptible failure("status.not.installed")
        T3Server.State.NotRunning -> return@runInterruptible failure("status.not.running")
        is T3Server.State.Ready -> state
      }
      val url = URI("ws", null, server.baseUrl.host, server.baseUrl.port, "/ws", "orchestrationProtocol=2", null)
      val request = buildJsonObject {
        put("_tag", "Request")
        put("id", REQUEST_ID)
        put("tag", "orchestration.dispatchCommand")
        put("payload", command)
        put("headers", buildJsonArray {})
      }
      val current = getSession() ?: return@runInterruptible failure("thread.command.auth.failed")
      try {
        exchange(url, request, current)
      }
      catch (e: ExecutionException) {
        if ((e.cause as? WebSocketHandshakeException)?.response?.statusCode() != 401) throw e
        val refreshed = getSession(rejected = current) ?: return@runInterruptible failure("thread.command.auth.failed")
        exchange(url, request, refreshed)
      }
    }
    catch (e: InterruptedException) {
      throw e
    }
    catch (e: CancellationException) {
      throw e
    }
    catch (_: TimeoutException) {
      failure("thread.command.timeout")
    }
    catch (e: ExecutionException) {
      if (e.cause is HttpTimeoutException) failure("thread.command.timeout")
      else failure("thread.command.failed")
    }
    catch (_: Exception) {
      failure("thread.command.failed")
    }
  }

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
    val id = response.string("sessionId") ?: return null
    val expiresAt = response.string("expiresAt")?.let(Instant::parse) ?: return null
    Session(token, id, expiresAt).also { session = it }
  }

  private fun exchange(url: URI, request: JsonObject, session: Session): Result {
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
      if (exit.string("_tag") == "Success") return Result.Success
      val cause = (exit["cause"] as? JsonArray)?.firstOrNull() as? JsonObject
      val error = (cause?.get("error") as? JsonObject)?.string("message")
      return error?.takeIf(String::isNotBlank)?.let { Result.Failure(it.replace(session.token, "[redacted]")) }
             ?: failure("thread.command.failed")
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

    fun failure(@PropertyKey(resourceBundle = "messages.T3CodeBundle") key: String): Result.Failure =
      Result.Failure(T3CodeBundle.message(key))
  }
}
