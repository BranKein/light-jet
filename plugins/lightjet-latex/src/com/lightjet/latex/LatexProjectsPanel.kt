package com.lightjet.latex

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.invokeLater
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.lightjet.latex.preview.LatexPreviewService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel

internal class LatexProjectsPanel(
  private val project: Project,
  private val scope: CoroutineScope,
  private val openLog: (Path) -> Unit,
) : JPanel(BorderLayout()) {
  private val projects = project.service<LatexProjectsService>()
  private val diagnostics = project.service<LatexDiagnostics>()
  val projectsList = JBList<LatexPdfProject>()
  private val problemsList = JBList<LatexLogProblem>()
  private val editor = LatexProjectEditor(project, { projectsList.selectedValue }, ::refresh)
  private var refreshing = false
  private val compile = JButton(LatexBundle.message("projects.compile")).apply {
    addActionListener {
      val selected = projectsList.selectedValue ?: return@addActionListener
      val document = LocalFileSystem.getInstance().findFileByNioFile(selected.main)
        ?.let(FileDocumentManager.getInstance()::getCachedDocument)
      projects.compileManually(selected.main, document, selected.main)
    }
  }
  private val log = JButton(LatexBundle.message("projects.open.log")).apply {
    addActionListener { projectsList.selectedValue?.main?.let(openLog) }
  }
  private val preview = JButton(LatexBundle.message("projects.open.preview")).apply {
    addActionListener { projectsList.selectedValue?.main?.let { project.service<LatexPreviewService>().open(it) } }
  }

  fun openLogFor(main: Path) = openLog(main)

  init {
    projectsList.apply {
      selectionMode = ListSelectionModel.SINGLE_SELECTION
      accessibleContext.accessibleName = LatexBundle.message("projects.title")
      emptyText.text = LatexBundle.message("projects.empty")
      cellRenderer = ProjectRenderer()
      addListSelectionListener {
        if (!it.valueIsAdjusting && !refreshing) {
          selectedValue?.main?.let(projects::markViewed)
          updateSelection()
        }
      }
    }
    problemsList.apply {
      selectionMode = ListSelectionModel.SINGLE_SELECTION
      accessibleContext.accessibleName = LatexBundle.message("projects.diagnostics.title")
      emptyText.text = LatexBundle.message("projects.diagnostics.empty")
      cellRenderer = ProblemRenderer()
      addMouseListener(object : MouseAdapter() {
        override fun mouseClicked(event: MouseEvent) {
          val row = locationToIndex(event.point)
          if (event.clickCount == 2 && event.button == MouseEvent.BUTTON1 &&
              row >= 0 && getCellBounds(row, row).contains(event.point)) {
            navigate(model.getElementAt(row))
          }
        }
      })
      registerKeyboardAction({ selectedValue?.let(::navigate) }, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), WHEN_FOCUSED)
    }
    add(JPanel(VerticalLayout(0)).apply {
      add(JPanel(FlowLayout(FlowLayout.LEADING)).apply {
        add(compile)
        add(preview)
        add(log)
        add(editor.rename)
      })
      add(JPanel(FlowLayout(FlowLayout.LEADING)).apply {
        add(editor.compiler)
        add(editor.hide)
      })
      add(JPanel(FlowLayout(FlowLayout.LEADING)).apply {
        add(editor.add)
        add(editor.showHidden)
      })
    }, BorderLayout.NORTH)
    add(JBSplitter(true, 0.65f).apply {
      firstComponent = JBScrollPane(projectsList)
      secondComponent = JBScrollPane(problemsList)
    }, BorderLayout.CENTER)
    project.messageBus.connect(scope).apply {
      subscribe(LatexProjectsListener.TOPIC, LatexProjectsListener {
        invokeLater(ModalityState.any()) { if (!project.isDisposed && scope.isActive) refresh() }
      })
      subscribe(LatexCompileListener.TOPIC, object : LatexCompileListener {
        override fun compileStarted(main: Path) {
          invokeLater(ModalityState.any()) {
            if (!project.isDisposed && scope.isActive && main == projectsList.selectedValue?.main) log.isEnabled = true
          }
        }
      })
      subscribe(LatexDiagnosticsListener.TOPIC, LatexDiagnosticsListener { main ->
        projectsList.repaint()
        if (main == projectsList.selectedValue?.main) updateSelection()
      })
    }
    refresh()
  }

  private fun refresh() {
    val main = projectsList.selectedValue?.main
    val rows = projects.projects().filter { editor.showHidden.isSelected || !it.hidden }
    refreshing = true
    try {
      projectsList.setListData(rows.toTypedArray())
      projectsList.selectedIndex = rows.indexOfFirst { it.main == main }
    }
    finally {
      refreshing = false
    }
    updateSelection()
  }

  private fun updateSelection() {
    val main = projectsList.selectedValue?.main
    val report = main?.let(diagnostics::report)
    compile.isEnabled = main != null
    preview.isEnabled = main != null
    log.isEnabled = report != null || (main != null && project.service<LatexCompileService>().recentLog(main) != null)
    editor.updateButtons()
    problemsList.setListData(report?.problems.orEmpty().toTypedArray())
  }

  private fun navigate(problem: LatexLogProblem) {
    scope.launch {
      val file = withContext(Dispatchers.IO) {
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(problem.file)
      } ?: return@launch
      OpenFileDescriptor(project, file, problem.line, 0).navigate(true)
    }
  }

  private inner class ProjectRenderer : ColoredListCellRenderer<LatexPdfProject>() {
    override fun customizeCellRenderer(
      list: JList<out LatexPdfProject>, value: LatexPdfProject?, index: Int, selected: Boolean, hasFocus: Boolean,
    ) {
      val entry = value ?: return
      append(entry.name)
      if (entry.hidden) append(LatexBundle.message("projects.row.hidden"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
      val report = diagnostics.report(entry.main) ?: return
      val seconds = report.result.durationMs / 1000.0
      val status = if (report.result.success) LatexBundle.message("projects.row.success", seconds)
      else LatexBundle.message("projects.row.failure", report.problems.count { it.isError }, seconds)
      append(status, SimpleTextAttributes.GRAYED_ATTRIBUTES)
    }
  }

  private class ProblemRenderer : ColoredListCellRenderer<LatexLogProblem>() {
    override fun customizeCellRenderer(
      list: JList<out LatexLogProblem>, value: LatexLogProblem?, index: Int, selected: Boolean, hasFocus: Boolean,
    ) {
      val problem = value ?: return
      val severity = LatexBundle.message(if (problem.isError) "projects.diagnostic.error" else "projects.diagnostic.warning")
      append(LatexBundle.message("projects.diagnostic.row", severity, problem.file.fileName, problem.line + 1, problem.message))
    }
  }
}
