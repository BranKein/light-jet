package com.lightjet.latex

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.UI
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.awt.BorderLayout
import javax.swing.JPanel

internal const val LATEX_TOOL_WINDOW_ID = "LaTeX"
internal const val LATEX_TOOLBAR_PLACE = "LightJet.Latex.ToolWindow"

internal class LatexToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.UI)
    val logPanel = LatexLogPanel(project.service<LatexCompileService>().log, scope)
    val panel = JPanel(BorderLayout())
    val actionManager = ActionManager.getInstance()
    val group = actionManager.getAction("LightJet.Latex.Toolbar") as ActionGroup
    val toolbar = actionManager.createActionToolbar(LATEX_TOOLBAR_PLACE, group, true)
    toolbar.targetComponent = panel
    panel.add(toolbar.component, BorderLayout.NORTH)
    panel.add(logPanel, BorderLayout.CENTER)

    val content = ContentFactory.getInstance().createContent(panel, null, false)
    content.setDisposer(Disposable { scope.cancel() })
    content.setPreferredFocusedComponent { logPanel.textArea }
    toolWindow.contentManager.addContent(content)
  }
}
