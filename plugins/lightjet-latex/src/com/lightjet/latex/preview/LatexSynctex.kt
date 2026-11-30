package com.lightjet.latex.preview

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.util.ExecUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseEventArea
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexProjectsService
import com.lightjet.latex.LatexSettings
import com.lightjet.latex.LatexTool
import com.lightjet.latex.LatexToolchain
import com.lightjet.latex.isLocalTexFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import java.awt.event.InputEvent
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import javax.swing.SwingUtilities

/** A `synctex edit` result. [line] is 1-based; [column] is null when SyncTeX does not know it. */
internal data class LatexSynctexSource(val input: String, val line: Int, val column: Int?)

/** The first record of `synctex edit` output. */
internal fun parseSynctexEdit(output: String): LatexSynctexSource? {
  val fields = firstRecord(output, "Input") ?: return null
  val input = fields["Input"]?.takeIf(String::isNotEmpty) ?: return null
  val line = fields["Line"]?.toIntOrNull() ?: return null
  return LatexSynctexSource(input, line.coerceAtLeast(1), fields["Column"]?.toIntOrNull()?.takeIf { it > 0 })
}

/**
 * The first box of `synctex view` output as a viewer target: SyncTeX gives the left edge `h` and the baseline `v`,
 * with the box `H` high above it and `W` wide, all in big points from the page's top-left.
 */
internal fun parseSynctexView(output: String): LatexScrollTarget? {
  val fields = firstRecord(output, "Page") ?: return null
  val page = fields["Page"]?.toIntOrNull() ?: return null
  val (h, v, w, height) = listOf("h", "v", "W", "H").map { fields[it]?.toDoubleOrNull() ?: return null }
  return LatexScrollTarget(page, h, v - height, w, height)
}

/** The fields from the first [start] line up to the next one. */
private fun firstRecord(output: String, start: String): Map<String, String>? {
  val fields = HashMap<String, String>()
  for (line in output.lineSequence()) {
    val key = line.substringBefore(':', "")
    if (key.isEmpty()) continue
    if (key == start && fields.isNotEmpty()) break
    if (key == start || fields.isNotEmpty()) fields.putIfAbsent(key, line.substringAfter(':').trim())
  }
  return fields.takeIf { it.isNotEmpty() }
}

/**
 * The source file for a SyncTeX input name. Names may be relative to [directory], the main file's folder,
 * and Tectonic may leave out the `.tex` extension.
 */
internal fun resolveSynctexInput(input: String, directory: Path, exists: (Path) -> Boolean = Files::isRegularFile): Path? {
  val path = try {
    directory.resolve(input).toAbsolutePath().normalize()
  }
  catch (_: InvalidPathException) {
    return null
  }
  if (exists(path)) return path
  return path.resolveSibling("${path.fileName}.tex").takeIf(exists)
}

/** Runs SyncTeX lookups between the TeX sources and the PDF shown in their preview. */
@Service(Service.Level.PROJECT)
internal class LatexSynctex(private val project: Project, private val scope: CoroutineScope) {
  private val warned = ConcurrentHashMap.newKeySet<String>()
  // EDT only.
  private var lookup: Job? = null

  /** Opens the source of a point in the PDF of [main]; [x] and [y] are big points from the page's top-left. */
  @RequiresEdt
  fun showSource(main: Path, page: Int, x: Double, y: Double) {
    if (!enabled()) return
    start {
      val output = run(main) { pdf -> listOf("edit", "-o", "$page:$x:$y:$pdf") } ?: return@start
      val source = parseSynctexEdit(output) ?: return@start
      val file = resolveSynctexInput(source.input, main.parent) ?: return@start
      withContext(Dispatchers.EDT) { project.service<LatexPreviewService>().openSource(file.toString(), source.line) }
    }
  }

  /** Shows the preview of [editor] and scrolls it to the PDF location of the 1-based [line]. */
  @RequiresEdt
  fun showPdf(editor: Editor, file: VirtualFile, line: Int, column: Int) {
    if (!enabled()) return
    val source = file.toNioPath().toAbsolutePath().normalize()
    val main = project.service<LatexProjectsService>().preferredProject(source)?.main ?: return
    val previews = project.service<LatexPreviewService>()
    previews.showPreview(file, editor)
    start {
      // SyncTeX matches input names textually, so also try the name TeX was given when the absolute one has no match.
      val target = sequenceOf(source.toString(), main.parent.relativize(source).toString()).distinct().firstNotNullOfOrNull { input ->
        run(main) { pdf -> listOf("view", "-i", "$line:$column:$input", "-o", pdf.toString()) }?.let(::parseSynctexView)
      } ?: return@start
      previews.scrollTo(main, target.page, target.x, target.y, target.w, target.h)
    }
  }

  private fun enabled(): Boolean = service<LatexSettings>().state.syncOnDoubleClick

  private fun start(block: suspend CoroutineScope.() -> Unit) {
    lookup?.cancel()
    lookup = scope.launch(Dispatchers.IO, block = block)
  }

  /** The standard output of `synctex` with the arguments for the PDF of [main], or null after a failure or warning. */
  private fun run(main: Path, arguments: (pdf: Path) -> List<String>): String? {
    val executable = service<LatexToolchain>().detect(LatexTool.SYNCTEX)
    if (executable == null) {
      warnOnce("tool", LatexBundle.message("synctex.tool.not.found"))
      return null
    }
    val previews = project.service<LatexPreviewService>()
    val pdf = previews.currentPdf(main)
    val synctex = previews.currentSynctex(main)
    if (pdf == null || synctex == null) {
      warnOnce("data:$main", LatexBundle.message("synctex.no.data", main.fileName))
      return null
    }
    val command = GeneralCommandLine(listOf(executable.path.toString()) + arguments(pdf) + listOf("-d", synctex.parent.toString()))
      .withWorkingDirectory(main.parent)
      .withCharset(Charsets.UTF_8)
    return try {
      val output = ExecUtil.execAndGetOutput(command, TIMEOUT_MS)
      if (output.isTimeout) thisLogger().info("SyncTeX timed out: ${command.commandLineString}")
      output.stdout.takeIf { !output.isTimeout && !output.isCancelled }
    }
    catch (e: ExecutionException) {
      thisLogger().info("Could not run SyncTeX", e)
      null
    }
  }

  private fun warnOnce(key: String, message: @Nls String) {
    if (!warned.add(key)) return
    NotificationGroupManager.getInstance().getNotificationGroup("LightJet LaTeX")
      .createNotification(message, NotificationType.WARNING)
      .notify(project)
  }

  private companion object {
    const val TIMEOUT_MS = 5000
  }
}

/** Jumps from a double-clicked point in a PDF preview to its source. */
internal class LatexSynctexPreviewListener(private val project: Project) : LatexPreviewListener {
  override fun pdfDoubleClicked(main: Path, page: Int, x: Double, y: Double, word: String) {
    project.service<LatexSynctex>().showSource(main, page, x, y)
  }
}

/** Scrolls the preview to a double-clicked word in a TeX editor, after the editor has selected it. */
internal class LatexSynctexMouseListener : EditorMouseListener {
  override fun mouseClicked(event: EditorMouseEvent) {
    val mouse = event.mouseEvent
    if (event.isConsumed || mouse.clickCount != 2 || !SwingUtilities.isLeftMouseButton(mouse) || mouse.modifiersEx and MODIFIERS != 0) return
    if (event.area != EditorMouseEventArea.EDITING_AREA) return
    val editor = event.editor
    if (editor.editorKind != EditorKind.MAIN_EDITOR || !service<LatexSettings>().state.syncOnDoubleClick) return
    val project = editor.project ?: return
    val file = FileDocumentManager.getInstance().getFile(editor.document)?.takeIf(VirtualFile::isLocalTexFile) ?: return
    val document = editor.document
    val offset = event.offset.coerceIn(0, document.textLength)
    val line = document.getLineNumber(offset)
    project.service<LatexSynctex>().showPdf(editor, file, line + 1, offset - document.getLineStartOffset(line) + 1)
  }

  private companion object {
    const val MODIFIERS = InputEvent.SHIFT_DOWN_MASK or InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK or InputEvent.META_DOWN_MASK
  }
}
