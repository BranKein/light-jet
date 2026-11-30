package com.lightjet.latex

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.lightjet.latex.preview.LatexPreviewService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** How long typing must pause before the Live preview gets the new source. The viewer renders at most once per frame. */
internal const val LIVE_RENDERING_DELAY_MS: Long = 80

private const val MAX_INPUT_DEPTH = 16

/** Runs [action] for a key once [delayMs] passes without another [restart] of that key. */
internal class LatexDebouncer<K : Any>(
  private val scope: CoroutineScope,
  private val delayMs: Long,
  private val context: CoroutineContext = EmptyCoroutineContext,
  private val action: suspend (K) -> Unit,
) {
  private val jobs = ConcurrentHashMap<K, Job>()

  fun restart(key: K) {
    val job = scope.launch(context, CoroutineStart.LAZY) {
      delay(delayMs)
      action(key)
    }
    job.invokeOnCompletion { jobs.remove(key, job) }
    jobs.put(key, job)?.cancel()
    job.start()
  }

  fun cancelAll() {
    jobs.values.forEach { it.cancel() }
  }
}

private val inputCommand = Regex("""\\(?:input|include)\s*\{([^}]*)}""")

/**
 * The text of [main] with its `\input{...}` and `\include{...}` files inlined recursively, or null when [main] cannot be read.
 * Names resolve against the directory of [main] and get `.tex` without an extension, as in LaTeX.
 * Missing files, commented-out commands, cycles and nesting beyond a fixed depth stay as written.
 */
internal fun inlineLatexInputs(main: Path, readText: (Path) -> String?): String? {
  val root = main.toAbsolutePath().normalize()
  val directory = root.parent ?: return readText(root)

  fun inline(text: String, stack: List<Path>): String = inputCommand.replace(text) { match ->
    val target = latexInputPath(directory, match.groupValues[1])
    if (target == null || target in stack || stack.size > MAX_INPUT_DEPTH || isCommented(text, match.range.first)) return@replace match.value
    val included = readText(target) ?: return@replace match.value
    inline(included, stack.plusElement(target))
  }

  return readText(root)?.let { inline(it, listOf(root)) }
}

private fun latexInputPath(directory: Path, name: String): Path? {
  val trimmed = name.trim()
  if (trimmed.isEmpty()) return null
  val withExtension = if (trimmed.substringAfterLast('/').contains('.')) trimmed else "$trimmed.tex"
  return try {
    directory.resolve(withExtension).normalize()
  }
  catch (_: InvalidPathException) {
    null
  }
}

/** Whether an unescaped `%` precedes [index] on its line. */
private fun isCommented(text: String, index: Int): Boolean {
  var escaped = false
  for (i in text.lastIndexOf('\n', index - 1) + 1 until index) {
    when {
      escaped -> escaped = false
      text[i] == '\\' -> escaped = true
      text[i] == '%' -> return true
    }
  }
  return false
}

/** The Live preview source of [main]: open documents with their unsaved edits, other files from disk. Needs read access. */
internal fun liveLatexSource(main: Path): String? = inlineLatexInputs(main) { path ->
  val document = LocalFileSystem.getInstance().findFileByNioFile(path)?.let { FileDocumentManager.getInstance().getCachedDocument(it) }
  document?.text ?: try {
    if (Files.isRegularFile(path)) Files.readString(path) else null
  }
  catch (_: IOException) {
    null
  }
}

/** Sends the edited LaTeX source to the open Live previews shortly after typing pauses while "Live rendering" is on. */
@Service(Service.Level.APP)
internal class LatexLiveRendering(scope: CoroutineScope) {
  private val debouncer = LatexDebouncer<Document>(
    scope,
    LIVE_RENDERING_DELAY_MS,
    Dispatchers.EDT + ModalityState.nonModal().asContextElement(),
    ::render,
  )

  init {
    ApplicationManager.getApplication().messageBus.connect(scope).subscribe(LatexSettingsListener.TOPIC, LatexSettingsListener {
      if (!liveRenderingEnabled()) debouncer.cancelAll()
    })
  }

  fun documentEdited(document: Document) = debouncer.restart(document)

  private fun render(document: Document) {
    if (!liveRenderingEnabled()) return
    val path = texFile(document)?.toNioPath() ?: return
    for (project in ProjectManager.getInstance().openProjects) {
      if (project.isDisposed) continue
      val main = project.serviceIfCreated<LatexProjectsService>()?.preferredProject(path)?.main ?: continue
      project.serviceIfCreated<LatexPreviewService>()?.updateLiveSource(main)
    }
  }
}

internal class LatexLiveRenderingListener : DocumentListener {
  override fun documentChanged(event: DocumentEvent) {
    if (!liveRenderingEnabled()) return
    val path = texFile(event.document)?.toNioPath() ?: return
    val inLatexProject = ProjectManager.getInstance().openProjects.any { project ->
      !project.isDisposed && project.serviceIfCreated<LatexProjectsService>()?.projectsFor(path)?.isNotEmpty() == true
    }
    if (inLatexProject) service<LatexLiveRendering>().documentEdited(event.document)
  }
}

internal fun liveRenderingEnabled(): Boolean = service<LatexSettings>().getState().liveRendering
