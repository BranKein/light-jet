package com.lightjet.t3code

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import java.io.IOException
import java.nio.file.Path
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
    // launchd or Task Scheduler starts the installed service; a server of our own would take the T3 home from it.
    if (T3Server.isServiceInstalled()) return true
    return try {
      // GeneralCommandLine takes care of quoting when the CLI is a batch file on Windows.
      process = GeneralCommandLine(T3Server.cli.toString(), "serve", "--no-browser")
        .withWorkingDirectory(Path.of(System.getProperty("user.home")))
        .apply { T3Server.customHome?.let { withEnvironment("T3CODE_HOME", it.toString()) } }
        .toProcessBuilder()
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
      true
    }
    catch (_: IOException) {
      false
    }
    catch (_: ExecutionException) {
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
