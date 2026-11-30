package com.lightjet.latex

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.UI
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JPanel

internal const val LATEX_TOOL_WINDOW_ID = "LaTeX"
internal const val LATEX_TOOLBAR_PLACE = "LightJet.Latex.ToolWindow"
private val OPEN_LOG = Key.create<(Path) -> Unit>("lightjet.latex.open.log")

internal fun ToolWindow.openLatexLog(main: Path) {
  contentManager.contents.firstNotNullOfOrNull { it.getUserData(OPEN_LOG) }?.invoke(main)
}

internal class LatexToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.UI)
    val compiler = project.service<LatexCompileService>()
    val factory = ContentFactory.getInstance()
    val logContainer = JPanel(BorderLayout())
    val logContent = factory.createContent(logContainer, LatexBundle.message("projects.log.title"), false)
    var logScope: CoroutineScope? = null
    var logRequest: Job? = null
    fun showLog(log: LatexCompileLog?) {
      logScope?.cancel()
      val childScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.UI)
      logScope = childScope
      logContainer.removeAll()
      val panel = log?.let { LatexLogPanel(it, childScope) }
      logContainer.add(panel ?: JBLabel(LatexBundle.message("projects.log.unavailable")), BorderLayout.CENTER)
      logContent.setPreferredFocusedComponent { panel?.textArea ?: logContainer }
      logContainer.revalidate()
      logContainer.repaint()
    }
    showLog(compiler.log)
    val projectsPanel = LatexProjectsPanel(project, scope) { main ->
      logRequest?.cancel()
      val recent = compiler.recentLog(main)
      showLog(recent)
      toolWindow.contentManager.setSelectedContent(logContent)
      if (recent == null) {
        val path = project.service<LatexDiagnostics>().report(main)?.result?.log
        if (path != null) {
          logRequest = scope.launch {
            val file = withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) }
            if (file != null) OpenFileDescriptor(project, file).navigate(true)
          }
        }
      }
    }
    val panel = JPanel(BorderLayout())
    val actionManager = ActionManager.getInstance()
    val group = actionManager.getAction("LightJet.Latex.Toolbar") as ActionGroup
    val toolbar = actionManager.createActionToolbar(LATEX_TOOLBAR_PLACE, group, true)
    toolbar.targetComponent = panel
    panel.add(toolbar.component, BorderLayout.NORTH)
    panel.add(projectsPanel, BorderLayout.CENTER)

    val content = factory.createContent(panel, LatexBundle.message("projects.title"), false)
    content.setDisposer(Disposable { scope.cancel() })
    content.setPreferredFocusedComponent { projectsPanel.projectsList }
    content.putUserData(OPEN_LOG) { main -> projectsPanel.openLogFor(main) }
    toolWindow.contentManager.addContent(content)
    toolWindow.contentManager.addContent(logContent)
  }
}
