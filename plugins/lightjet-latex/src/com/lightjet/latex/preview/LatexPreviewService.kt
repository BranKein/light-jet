package com.lightjet.latex.preview

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.ex.FileEditorOpenRequest
import com.intellij.openapi.fileEditor.impl.EditorWindow
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.messages.Topic
import com.lightjet.latex.LatexCompileListener
import com.lightjet.latex.LatexCompileResult
import com.lightjet.latex.LatexCompileService
import com.lightjet.latex.LatexProjectsService
import com.lightjet.latex.defaultLatexProjectName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.swing.SwingConstants

/** Events from the PDF preview, on the EDT. */
internal interface LatexPreviewListener {
  /** [x] and [y] are PDF big points from the page's top-left, as SyncTeX expects; [page] is 1-based. */
  fun pdfDoubleClicked(main: Path, page: Int, x: Double, y: Double, word: String) {}

  companion object {
    @Topic.ProjectLevel
    @JvmField
    val TOPIC = Topic("LaTeX preview", LatexPreviewListener::class.java, Topic.BroadcastDirection.NONE)
  }
}

/**
 * Keeps one preview tab per PDF project. PDF bytes stay in memory only while a tab of that project is open,
 * and only the latest version: the page swaps to a new version URL after each successful compilation.
 */
@Service(Service.Level.PROJECT)
internal class LatexPreviewService(private val project: Project, private val scope: CoroutineScope) {
  private class Preview(val main: Path, val file: LatexPreviewFile) {
    // Guarded by this.
    val editors = mutableListOf<LatexPreviewEditor>()
    var pdf: LatexPreviewPdf? = null
    var pdfPath: Path? = null
    var synctexPath: Path? = null
    var loading: Job? = null

    // EDT only: a scroll requested before the tab's editor exists.
    var pendingScroll: LatexScrollTarget? = null
  }

  private val previews = ConcurrentHashMap<Path, Preview>()
  private val versions = AtomicLong()

  init {
    project.messageBus.connect(scope).subscribe(LatexCompileListener.TOPIC, object : LatexCompileListener {
      override fun compileFinished(result: LatexCompileResult) = compiled(result)
    })
  }

  @RequiresEdt
  fun open(main: Path, toSide: Boolean = false, focus: Boolean = true) {
    val preview = preview(main)
    val manager = FileEditorManagerEx.getInstanceEx(project)
    val file = preview.file
    val window = manager.windows.firstOrNull { it.isFileOpen(file) } ?: if (toSide) sideWindow(manager) else null
    if (window == null && toSide) {
      val current = manager.currentWindow
      if (current != null && current.tabCount > 0) {
        // Splits the current window to the right, or opens in its existing sibling split.
        current.split(SwingConstants.VERTICAL, false, file, focus)
        return
      }
    }
    manager.openFile(file, FileEditorOpenRequest(targetWindow = window, reuseOpen = true, requestFocus = focus, selectAsCurrent = focus))
  }

  fun isOpen(main: Path): Boolean = previews[normalize(main)]?.let { synchronized(it) { it.editors.isNotEmpty() } } == true

  /** Scrolls the open previews of [main] to a SyncTeX box once they show the current PDF. Any thread. */
  fun scrollTo(main: Path, page: Int, x: Double, y: Double, w: Double, h: Double) {
    if (page < 1 || !listOf(x, y, w, h).all(Double::isFinite)) return
    val target = LatexScrollTarget(page, x, y, w, h)
    val preview = preview(main)
    scope.launch(Dispatchers.EDT) {
      val editors = synchronized(preview) { preview.editors.toList() }
      if (editors.isEmpty()) preview.pendingScroll = target
      else editors.forEach { it.scrollTo(target) }
    }
  }

  /** The PDF of the last successful compilation, or the one already on disk. May touch the disk. */
  fun currentPdf(main: Path): Path? = recorded(main) { it.pdfPath } ?: existing(latexOutput(normalize(main), "pdf"))

  /** The SyncTeX file of [currentPdf]. May touch the disk. */
  fun currentSynctex(main: Path): Path? = recorded(main) { it.synctexPath } ?: diskSynctex(normalize(main))

  internal fun pdf(main: Path): LatexPreviewPdf? = recorded(main) { it.pdf }

  private fun <T> recorded(main: Path, value: (Preview) -> T?): T? = previews[normalize(main)]?.let { synchronized(it) { value(it) } }

  @RequiresEdt
  internal fun editorOpened(main: Path, editor: LatexPreviewEditor) {
    val preview = preview(main)
    val load = synchronized(preview) {
      preview.editors.add(editor)
      preview.pdf == null && preview.loading?.isActive != true
    }
    preview.pendingScroll?.let(editor::scrollTo)
    preview.pendingScroll = null
    if (load) synchronized(preview) { preview.loading = scope.launch(Dispatchers.IO) { loadFromDisk(preview) } }
  }

  @RequiresEdt
  internal fun editorClosed(main: Path, editor: LatexPreviewEditor) {
    val preview = previews[main] ?: return
    synchronized(preview) {
      preview.editors.remove(editor)
      if (preview.editors.isEmpty()) {
        preview.loading?.cancel()
        preview.loading = null
        preview.pdf = null
        preview.pendingScroll = null
      }
    }
  }

  /** Runs on the compiler's thread while it holds the output folder, so the PDF cannot change while it is copied. */
  private fun compiled(result: LatexCompileResult) {
    val pdfPath = result.pdf
    if (!result.success || pdfPath == null) return
    val preview = previews[normalize(result.main)] ?: return
    val open = synchronized(preview) {
      preview.pdfPath = pdfPath
      preview.synctexPath = result.synctex
      preview.editors.isNotEmpty()
    }
    if (!open) return
    val bytes = read(pdfPath) ?: return
    store(preview, bytes)
  }

  private fun loadFromDisk(preview: Preview) {
    val pdfPath = synchronized(preview) { preview.pdfPath } ?: latexOutput(preview.main, "pdf")
    val bytes = if (Files.isRegularFile(pdfPath)) read(pdfPath) else null
    if (bytes == null) {
      // No PDF yet: compile, and the finished compilation shows it.
      project.service<LatexCompileService>().compile(preview.main)
      return
    }
    synchronized(preview) {
      // A compilation that finished meanwhile already stored a newer PDF.
      if (preview.pdf != null) return
      if (preview.pdfPath == null) {
        preview.pdfPath = pdfPath
        preview.synctexPath = diskSynctex(preview.main)
      }
    }
    store(preview, bytes)
  }

  private fun store(preview: Preview, bytes: ByteArray) {
    synchronized(preview) {
      if (preview.editors.isEmpty()) return
      // Dropping the previous array frees it once the page has finished reading it.
      preview.pdf = LatexPreviewPdf(versions.incrementAndGet(), bytes)
    }
    scope.launch(Dispatchers.EDT) {
      synchronized(preview) { preview.editors.toList() }.forEach { it.pdfChanged() }
    }
  }

  private fun read(pdf: Path): ByteArray? = try {
    Files.readAllBytes(pdf)
  }
  catch (e: IOException) {
    thisLogger().warn("Could not read $pdf", e)
    null
  }

  private fun preview(main: Path): Preview {
    val path = normalize(main)
    return previews.computeIfAbsent(path) {
      val name = project.service<LatexProjectsService>().projects().firstOrNull { it.main == path }?.name ?: defaultLatexProjectName(path)
      Preview(path, LatexPreviewFile(path, "$name.pdf"))
    }
  }

  private fun sideWindow(manager: FileEditorManagerEx): EditorWindow? {
    val current = manager.currentWindow
    return manager.windows.firstOrNull { window -> window != current && window.fileList.any { it is LatexPreviewFile } }
  }

  private fun diskSynctex(main: Path): Path? = existing(latexOutput(main, "synctex.gz")) ?: existing(latexOutput(main, "synctex"))
}

private fun normalize(main: Path): Path = main.toAbsolutePath().normalize()

private fun existing(path: Path): Path? = path.takeIf(Files::isRegularFile)
