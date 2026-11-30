package com.lightjet.latex.preview

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.ex.FileEditorOpenRequest
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.messages.Topic
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexCompileListener
import com.lightjet.latex.LatexCompileResult
import com.lightjet.latex.LatexCompileService
import com.lightjet.latex.LatexProjectsService
import com.lightjet.latex.defaultLatexProjectName
import com.lightjet.latex.liveLatexSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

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
 * Shares the latest PDF bytes between the initialized preview panes of a project.
 * Each pane swaps to a new version URL after a successful compilation.
 */
@Service(Service.Level.PROJECT)
internal class LatexPreviewService(private val project: Project, private val scope: CoroutineScope) {
  private class Preview(val main: Path) {
    // Guarded by this.
    val editors = mutableListOf<LatexPreviewEditor>()
    var pdf: LatexPreviewPdf? = null
    var pdfPath: Path? = null
    var synctexPath: Path? = null
    var loading: Job? = null

    // EDT only: a scroll or the log view requested before a pane has initialized.
    var pendingScroll: LatexScrollTarget? = null
    var pendingLogs = false
    // EDT only: the latest Live source request, so an older one finishing later is dropped.
    var liveRequest = 0L
  }

  private val previews = ConcurrentHashMap<Path, Preview>()
  private val versions = AtomicLong()

  init {
    project.messageBus.connect(scope).subscribe(LatexCompileListener.TOPIC, object : LatexCompileListener {
      override fun compileFinished(result: LatexCompileResult) = compiled(result)
    })
  }

  /** Returns whether [main] now has a preview pane. */
  @RequiresEdt
  fun open(main: Path, focus: Boolean = true): Boolean {
    val file = LocalFileSystem.getInstance().findFileByNioFile(normalize(main)) ?: return false
    val manager = FileEditorManagerEx.getInstanceEx(project)
    val composite = manager.openFile(file, FileEditorOpenRequest(reuseOpen = true, requestFocus = focus, selectAsCurrent = focus))
    val editor = composite.allEditors.filterIsInstance<LatexSplitEditor>().firstOrNull() ?: return false
    when (editor.getLayout()) {
      TextEditorWithPreview.Layout.SHOW_EDITOR, null -> editor.setLayout(TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW)
      else -> Unit
    }
    return true
  }

  /** Opens the preview of [main] with its log view. */
  @RequiresEdt
  fun showLogs(main: Path) {
    if (!open(main)) return
    val preview = preview(main)
    val editors = synchronized(preview) { preview.editors.toList() }
    if (editors.isEmpty()) preview.pendingLogs = true
    else editors.forEach { it.showLogs() }
  }

  /** Opens [file] at the 1-based [line] and [column] in a text editor, showing the editor half of a preview split. */
  @RequiresEdt
  fun openSource(file: String, line: Int?, column: Int = 1) {
    val path = try {
      Path.of(file)
    }
    catch (_: InvalidPathException) {
      return
    }
    val virtualFile = LocalFileSystem.getInstance().findFileByNioFile(path) ?: return
    val descriptor = if (line == null) OpenFileDescriptor(project, virtualFile) else OpenFileDescriptor(project, virtualFile, line - 1, column - 1)
    showEditor(virtualFile)
    descriptor.navigate(true)
    // The file may have opened just now, with a remembered preview-only layout.
    if (showEditor(virtualFile)) descriptor.navigate(true)
  }

  /** Shows the preview half of the split of [file] that holds [editor], without moving the focus. */
  @RequiresEdt
  fun showPreview(file: VirtualFile, editor: Editor) {
    showBoth(file, TextEditorWithPreview.Layout.SHOW_EDITOR) { it.textEditor.editor == editor }
  }

  private fun showEditor(file: VirtualFile): Boolean = showBoth(file, TextEditorWithPreview.Layout.SHOW_PREVIEW) { true }

  private fun showBoth(file: VirtualFile, from: TextEditorWithPreview.Layout, accept: (LatexSplitEditor) -> Boolean): Boolean {
    var changed = false
    for (editor in FileEditorManager.getInstance(project).getEditors(file).filterIsInstance<LatexSplitEditor>()) {
      if (editor.getLayout() == from && accept(editor)) {
        editor.setLayout(TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW)
        changed = true
      }
    }
    return changed
  }

  /** Asks where to save the PDF shown in the preview of [main] and writes it there. */
  @RequiresEdt
  fun download(main: Path) {
    val bytes = pdf(main)?.bytes ?: return
    val name = project.service<LatexProjectsService>().projects().firstOrNull { it.main == normalize(main) }?.name
               ?: defaultLatexProjectName(main)
    val descriptor = FileSaverDescriptor(LatexBundle.message("preview.download.title"), LatexBundle.message("preview.download.description"), "pdf")
    val target = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
                   .save(null as Path?, "${FileUtil.sanitizeFileName(name, false)}.pdf")?.file?.toPath() ?: return
    scope.launch(Dispatchers.IO) {
      try {
        Files.write(target, bytes)
        LocalFileSystem.getInstance().refreshNioFiles(listOf(target))
      }
      catch (e: IOException) {
        thisLogger().info("Could not save $target", e)
        NotificationGroupManager.getInstance().getNotificationGroup("LightJet LaTeX")
          .createNotification(LatexBundle.message("preview.download.failed", target, e.localizedMessage.orEmpty()), NotificationType.ERROR)
          .notify(project)
      }
    }
  }

  /** Sends the current source of [main] to its showing Live previews. Does nothing without one. */
  @RequiresEdt
  fun updateLiveSource(main: Path) {
    val preview = previews[normalize(main)] ?: return
    if (synchronized(preview) { preview.editors.none { it.wantsLiveSource() } }) return
    val request = ++preview.liveRequest
    scope.launch {
      val source = readAction { liveLatexSource(preview.main) } ?: return@launch
      withContext(Dispatchers.EDT) {
        if (request != preview.liveRequest) return@withContext
        synchronized(preview) { preview.editors.filter { it.wantsLiveSource() } }.forEach { it.setLiveSource(source) }
      }
    }
  }

  /** Scrolls the previews of [main] that show the Live view to the 1-based [line] of [file]. Returns whether any shows it. */
  @RequiresEdt
  fun scrollLive(main: Path, file: Path, line: Int): Boolean {
    val editors = previews[normalize(main)]?.let { synchronized(it) { it.editors.filter(LatexPreviewEditor::isShowingLive) } }.orEmpty()
    editors.forEach { it.scrollLiveTo(file, line) }
    return editors.isNotEmpty()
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
    if (preview.pendingLogs) editor.showLogs()
    preview.pendingLogs = false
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
        preview.pendingLogs = false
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
    return previews.computeIfAbsent(normalize(main), ::Preview)
  }

  private fun diskSynctex(main: Path): Path? = existing(latexOutput(main, "synctex.gz")) ?: existing(latexOutput(main, "synctex"))
}

private fun normalize(main: Path): Path = main.toAbsolutePath().normalize()

private fun existing(path: Path): Path? = path.takeIf(Files::isRegularFile)
