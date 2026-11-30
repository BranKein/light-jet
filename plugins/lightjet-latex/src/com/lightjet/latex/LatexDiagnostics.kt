package com.lightjet.latex

import com.intellij.analysis.problemsView.FileProblem
import com.intellij.analysis.problemsView.ProblemsCollector
import com.intellij.analysis.problemsView.ProblemsProvider
import com.intellij.codeHighlighting.HighlightDisplayLevel
import com.intellij.openapi.application.UI
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.MarkupModel
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.messages.Topic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path

internal fun interface LatexDiagnosticsListener {
  fun diagnosticsChanged(main: Path)

  companion object {
    @Topic.ProjectLevel
    @JvmField
    val TOPIC = Topic("LaTeX compiler diagnostics", LatexDiagnosticsListener::class.java, Topic.BroadcastDirection.NONE)
  }
}

@Service(Service.Level.PROJECT)
internal class LatexDiagnostics(override val project: Project, scope: CoroutineScope) : ProblemsProvider {
  internal data class Report(val result: LatexCompileResult, val problems: List<LatexLogProblem>)

  private class ReportedProblem(
    override val provider: ProblemsProvider,
    override val file: VirtualFile,
    val diagnostic: LatexLogProblem,
  ) : FileProblem {
    override val line get() = diagnostic.line
    override val text get() = diagnostic.message
    override val icon get() = (if (diagnostic.isError) HighlightDisplayLevel.ERROR else HighlightDisplayLevel.WARNING).icon
    override val group get() = LatexBundle.message("projects.diagnostic.group")
  }

  private data class Mark(val model: MarkupModel, val highlighter: RangeHighlighter)

  // All published state and markup are confined to the EDT.
  private val reports = mutableMapOf<Path, Report>()
  private val reported = mutableMapOf<Path, List<ReportedProblem>>()
  private val marks = mutableMapOf<VirtualFile, List<Mark>>()

  init {
    project.messageBus.connect(scope).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
      override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
        updateMarks(file)
      }

      override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
        clearMarks(file)
      }
    })
  }

  fun report(main: Path): Report? = reports[main]

  suspend fun publish(result: LatexCompileResult, problems: List<LatexLogProblem>) {
    val fs = LocalFileSystem.getInstance()
    val values = problems.groupBy { it.file }.flatMap { (path, diagnostics) ->
      val file = fs.findFileByNioFile(path) ?: return@flatMap emptyList()
      diagnostics.map { ReportedProblem(this, file, it) }
    }
    withContext(Dispatchers.UI) {
      val previous = reports[result.main]
      if (previous != null && previous.result.version >= result.version) return@withContext
      reports[result.main] = Report(result, problems)
      val old = reported.put(result.main, values).orEmpty()
      val collector = project.getService(ProblemsCollector::class.java)
      old.forEach { collector?.problemDisappeared(it) }
      values.forEach { collector?.problemAppeared(it) }
      (old.asSequence() + values.asSequence()).map { it.file }.distinct().forEach(::updateMarks)
      project.messageBus.syncPublisher(LatexDiagnosticsListener.TOPIC).diagnosticsChanged(result.main)
    }
  }

  private fun updateMarks(file: VirtualFile) {
    clearMarks(file)
    if (!file.isValid || !FileEditorManager.getInstance(project).isFileOpen(file)) return
    val diagnostics = reported.values.asSequence().flatten().filter { it.file == file }.map { it.diagnostic }.distinct().toList()
    if (diagnostics.isEmpty()) return
    val document = FileDocumentManager.getInstance().getCachedDocument(file) ?: return
    val model = DocumentMarkupModel.forDocument(document, project, true)
    marks[file] = diagnostics.filter { it.line < document.lineCount }.map { diagnostic ->
      val attributes = if (diagnostic.isError) CodeInsightColors.ERRORS_ATTRIBUTES else CodeInsightColors.WARNINGS_ATTRIBUTES
      val layer = if (diagnostic.isError) HighlighterLayer.ERROR else HighlighterLayer.WARNING
      val highlighter = model.addLineHighlighter(attributes, diagnostic.line, layer)
      highlighter.errorStripeTooltip = diagnostic.message
      Mark(model, highlighter)
    }
  }

  private fun clearMarks(file: VirtualFile) {
    marks.remove(file)?.forEach { (model, highlighter) ->
      if (highlighter.isValid) model.removeHighlighter(highlighter)
    }
  }
}
