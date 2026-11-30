package com.lightjet.t3code

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

@Service(Service.Level.APP)
internal class T3ServeProcess : Disposable {
  @Volatile
  private var process: Process? = null
  private var disposed = false

  val isOwned: Boolean get() = process?.isAlive == true

  @Synchronized
  fun start(): Boolean {
    if (disposed) return false
    if (isOwned || T3Server.discover() is T3Server.State.Ready) return true
    // launchd starts the installed service; a server of our own would take the T3 home from it.
    if (T3Server.isServiceInstalled()) return true
    return try {
      process = ProcessBuilder(T3Server.cli.toString(), "serve", "--no-browser")
        .directory(File(System.getProperty("user.home")))
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .apply { T3Server.customHome?.let { environment()["T3CODE_HOME"] = it.toString() } }
        .start()
      true
    }
    catch (_: IOException) {
      false
    }
  }

  @Synchronized
  fun stop() {
    val ownedProcess = process ?: return
    ownedProcess.destroy()
    try {
      if (!ownedProcess.waitFor(5, TimeUnit.SECONDS)) {
        ownedProcess.destroyForcibly().waitFor(1, TimeUnit.SECONDS)
      }
    }
    catch (_: InterruptedException) {
      ownedProcess.destroyForcibly()
      Thread.currentThread().interrupt()
    }
    if (!ownedProcess.isAlive) process = null
  }

  @Synchronized
  fun <T> withServerStopped(action: () -> T): T {
    stop()
    return action()
  }

  @Synchronized
  override fun dispose() {
    disposed = true
    stop()
  }
}
