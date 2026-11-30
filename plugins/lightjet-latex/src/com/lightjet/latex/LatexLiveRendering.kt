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

/** [line] is 1-based. */
internal data class LatexSourceLine(val file: Path, val line: Int)

/** A Live preview source with the file and line each of its lines came from. */
internal class LatexLiveSource(val text: String, private val origins: List<LatexSourceLine>) {
  /** Where the 1-based [line] of [text] came from. */
  fun origin(line: Int): LatexSourceLine? = origins.getOrNull(line - 1)

  /** The 1-based line of [text] that holds [line] of [file], or the nearest one before it. */
  fun lineOf(file: Path, line: Int): Int? {
    var best: Int? = null
    var bestLine = 0
    origins.forEachIndexed { index, origin ->
      if (origin.file == file && origin.line in (bestLine + 1)..line) {
        best = index + 1
        bestLine = origin.line
      }
    }
    return best
  }
}

/**
 * The text of [main] with its `\input{...}` and `\include{...}` files inlined recursively, or null when [main] cannot be read.
 * Names resolve against the directory of [main] and get `.tex` without an extension, as in LaTeX.
 * Missing files, commented-out commands, cycles and nesting beyond a fixed depth stay as written.
 */
internal fun inlineLatexInputs(main: Path, readText: (Path) -> String?): String? = inlineLatexSource(main, readText)?.text

/** Like [inlineLatexInputs], and records where each line of the result came from. */
internal fun inlineLatexSource(main: Path, readText: (Path) -> String?): LatexLiveSource? {
  val root = main.toAbsolutePath().normalize()
  val rootText = readText(root) ?: return null
  val directory = root.parent ?: return LatexLiveSource(rootText, rootText.lines().indices.map { LatexSourceLine(root, it + 1) })
  val out = StringBuilder()
  val origins = mutableListOf(LatexSourceLine(root, 1))

  fun inline(text: String, file: Path, stack: List<Path>) {
    var line = 1
    fun append(part: CharSequence) {
      for (char in part) {
        out.append(char)
        if (char == '\n') origins.add(LatexSourceLine(file, ++line))
      }
    }
    var end = 0
    for (match in inputCommand.findAll(text)) {
      val target = latexInputPath(directory, match.groupValues[1])
      val included = if (target == null || target in stack || stack.size > MAX_INPUT_DEPTH || isCommented(text, match.range.first)) null
      else readText(target)
      append(text.subSequence(end, match.range.first))
      end = match.range.last + 1
      if (target == null || included == null) {
        append(match.value)
        continue
      }
      // An input on a line of its own makes that line start the included file.
      if (text.substring(text.lastIndexOf('\n', match.range.first - 1) + 1, match.range.first).isBlank()) {
        origins[origins.lastIndex] = LatexSourceLine(target, 1)
      }
      inline(included, target, stack.plusElement(target))
      line += match.value.count { it == '\n' }
    }
    append(text.subSequence(end, text.length))
  }

  inline(rootText, root, listOf(root))
  return LatexLiveSource(out.toString(), origins)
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
internal fun liveLatexSource(main: Path): LatexLiveSource? = inlineLatexSource(main) { path ->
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
