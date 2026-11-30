package com.lightjet.latex

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.UI
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.util.io.BaseDataReader
import com.intellij.util.io.BaseOutputReader
import com.intellij.util.messages.Topic
import com.lightjet.latex.preview.LatexPreviewService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

internal data class LatexCompileResult(
  val main: Path,
  val success: Boolean,
  val pdf: Path?,
  val log: Path?,
  val synctex: Path?,
  val durationMs: Long,
  val version: Long,
  val exitCode: Int,
  /** Stopped by [LatexCompileService.cancel]. */
  val cancelled: Boolean = false,
)

/**
 * Events run off the EDT. A superseded compilation is cancelled without a finish event;
 * a compilation stopped with [LatexCompileService.cancel] finishes with a cancelled result.
 */
internal interface LatexCompileListener {
  fun compileStarted(main: Path) {}
  fun outputLine(main: Path, line: String) {}
  fun compileFinished(result: LatexCompileResult) {}

  /** [LatexCompileService.isCompiling] may have changed for [main]. */
  fun compilingChanged(main: Path) {}

  companion object {
    @Topic.ProjectLevel
    @JvmField
    val TOPIC = Topic("LaTeX compilation", LatexCompileListener::class.java, Topic.BroadcastDirection.NONE)
  }
}

@Service(Service.Level.PROJECT)
internal class LatexCompileService(private val project: Project, private val scope: CoroutineScope) {
  private class CompileSlot {
    val mutex = Mutex()
    // Guarded by this.
    var job: Job? = null
    var stopped: Job? = null
    var version = 0L
  }

  private val slots = ConcurrentHashMap<Path, CompileSlot>()
  internal val log = LatexCompileLog()
  private val recentLogs = LinkedHashMap<Path, LatexCompileLog>(8, 0.75f, true)

  fun recentLog(main: Path): LatexCompileLog? = synchronized(recentLogs) { recentLogs[main] }

  private fun startLog(main: Path): LatexCompileLog = synchronized(recentLogs) {
    val projectLog = recentLogs.getOrPut(main, ::LatexCompileLog)
    if (recentLogs.size > 8) recentLogs.remove(recentLogs.keys.first())
    projectLog
  }

  fun compile(main: Path) {
    val path = main.toAbsolutePath().normalize()
    val slot = slots.computeIfAbsent(path) { CompileSlot() }
    synchronized(slot) {
      slot.job?.cancel()
      val job = scope.launch(Dispatchers.IO) {
        // Cancellation cleanup must finish before a replacement can write to the same output directory.
        slot.mutex.withLock {
          compileFile(path, ++slot.version, slot)
        }
      }
      slot.job = job
      job.invokeOnCompletion { compilingChanged(path) }
    }
    compilingChanged(path)
  }

  /** Stops the running or waiting compilation of [main]. A started one finishes with a cancelled result. */
  fun cancel(main: Path) {
    val slot = slots[main.toAbsolutePath().normalize()] ?: return
    synchronized(slot) {
      val job = slot.job ?: return
      slot.stopped = job
      job.cancel()
    }
  }

  /** Whether a compilation of [main] is running or waiting to start. */
  fun isCompiling(main: Path): Boolean = slots[main.toAbsolutePath().normalize()]?.let { synchronized(it) { it.job?.isActive } } == true

  private fun compilingChanged(main: Path) {
    if (!project.isDisposed) project.messageBus.syncPublisher(LatexCompileListener.TOPIC).compilingChanged(main)
  }

  private suspend fun compileFile(main: Path, version: Long, slot: CompileSlot) {
    currentCoroutineContext().ensureActive()
    val job = currentCoroutineContext().job
    val publisher = project.messageBus.syncPublisher(LatexCompileListener.TOPIC)
    val started = TimeSource.Monotonic.markNow()
    val projectLog = startLog(main)
    val problems = linkedSetOf<LatexLogProblem>()
    log.started(main)
    projectLog.started(main)
    publisher.compileStarted(main)

    fun outputLine(line: String) {
      log.output(main, line)
      projectLog.output(main, line)
      parseLatexLogLine(main.parent, line)?.let { synchronized(problems) { problems.add(it) } }
      publisher.outputLine(main, line)
    }

    fun failure(message: @Nls String): LatexCompileResult {
      message.lineSequence().forEach(::outputLine)
      return LatexCompileResult(main, false, null, null, null, started.elapsedNow().inWholeMilliseconds, version, NOT_STARTED)
    }

    val result = try {
      val projectOverride = project.service<LatexProjectsService>().projectsFor(main).firstOrNull { it.main == main }?.compilerOverride
      val compiler = resolveCompiler(main, projectOverride)
      val toolchain = service<LatexToolchain>()
      val executable = toolchain.detect(compiler.tool)
      if (executable == null) {
        failure(LatexBundle.message("compile.error.tool.not.found", compiler.tool.executable))
      }
      else {
        val out = Files.createDirectories(latexOutputDir(main))
        val extraArgs = service<LatexSettings>().getState().extraArgs.orEmpty()
        val command = compiler.commandLine(executable.path, main, out, extraArgs)
        if (compiler.tool == LatexTool.LATEXMK) toolchain.addTexPath(command, executable.path)
        val exitCode = runCompiler(command, ::outputLine)
        val stem = main.fileName.toString().substringBeforeLast('.')
        fun artifact(extension: String): Path? = out.resolve("$stem.$extension").takeIf(Files::isRegularFile)
        val success = exitCode == 0
        LatexCompileResult(
          main, success, if (success) artifact("pdf") else null, artifact("log"),
          if (success) artifact("synctex.gz") ?: artifact("synctex") else null,
          started.elapsedNow().inWholeMilliseconds, version, exitCode,
        )
      }
    }
    catch (e: ExecutionException) {
      failure(LatexBundle.message("compile.error.preparation", main.fileName, e.localizedMessage.orEmpty()))
    }
    catch (e: IOException) {
      failure(LatexBundle.message("compile.error.preparation", main.fileName, e.localizedMessage.orEmpty()))
    }
    catch (e: CancellationException) {
      if (synchronized(slot) { slot.stopped !== job }) throw e
      LatexCompileResult(main, false, null, null, null, started.elapsedNow().inWholeMilliseconds, version, NOT_STARTED, cancelled = true)
    }

    suspend fun finish() {
      log.finished(result)
      projectLog.finished(result)
      publisher.compileFinished(result)
      val reported = synchronized(problems) { problems.filter { !result.success || !it.isError } }
      project.service<LatexDiagnostics>().publish(result, reported)
      if (!result.success && !result.cancelled) withContext(Dispatchers.UI) { notifyFailure(result) }
    }

    if (result.cancelled) {
      // The job is cancelled, so the stopped result is reported regardless.
      withContext(NonCancellable) { finish() }
    }
    else {
      currentCoroutineContext().ensureActive()
      finish()
    }
  }

  private suspend fun runCompiler(command: GeneralCommandLine, outputLine: (String) -> Unit): Int {
    currentCoroutineContext().ensureActive()
    val exitCode = CompletableDeferred<Int>()
    val handler = object : OSProcessHandler(command) {
      override fun readerOptions(): BaseOutputReader.Options = object : BaseOutputReader.Options() {
        override fun policy(): BaseDataReader.SleepingPolicy = BaseDataReader.SleepingPolicy.BLOCKING
        override fun sendIncompleteLines(): Boolean = false
      }
    }
    handler.setShouldDestroyProcessRecursively(true)
    handler.addProcessListener(object : ProcessListener {
      override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
        outputLine(event.text.removeSuffix("\n"))
      }

      override fun processTerminated(event: ProcessEvent) {
        exitCode.complete(event.exitCode)
      }
    })
    handler.startNotify()
    try {
      return exitCode.await()
    }
    finally {
      if (!exitCode.isCompleted) {
        withContext(NonCancellable) {
          handler.destroyProcess()
          exitCode.await()
        }
      }
    }
  }

  private fun notifyFailure(result: LatexCompileResult) {
    NotificationGroupManager.getInstance().getNotificationGroup("LightJet LaTeX")
      .createNotification(LatexBundle.message("notification.title.failure"), result.status(), NotificationType.ERROR)
      .addAction(NotificationAction.createSimpleExpiring(LatexBundle.message("notification.action.open.log")) {
        project.service<LatexPreviewService>().showLogs(result.main)
      })
      .notify(project)
  }
}

private const val NOT_STARTED = -1

@Nls
internal fun LatexCompileResult.status(): String = when {
  success -> LatexBundle.message("compile.status.success", main.fileName, durationMs / 1000.0)
  cancelled -> LatexBundle.message("compile.status.cancelled", main.fileName)
  else -> LatexBundle.message("compile.status.failure", main.fileName, exitCode)
}
