package com.lightjet.t3code

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.content.ContentFactory

internal const val T3_CODE_TOOL_WINDOW_ID = "T3 Code"

internal class T3CodeToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = T3CodePanel(project)
    val content = ContentFactory.getInstance().createContent(panel, null, false)
    content.setDisposer(panel)
    content.setPreferredFocusedComponent { panel.preferredFocusComponent() }
    toolWindow.contentManager.addContent(content)
  }
}

/** Reconnects every T3 panel and tab after the T3 server changed under them. Must be called on EDT. */
internal fun reconnectT3Views(serviceInstalled: Boolean) {
  for (project in ProjectManager.getInstance().openProjects) {
    val panels = ToolWindowManager.getInstance(project).getToolWindow(T3_CODE_TOOL_WINDOW_ID)?.contentManager?.contents
      ?.mapNotNull { it.component as? T3CodePanel }.orEmpty()
    if (panels.isEmpty()) reloadT3Tabs(project) else panels.forEach { it.reconnect(serviceInstalled) }
  }
}

internal fun reloadT3Tabs(project: Project) {
  FileEditorManager.getInstance(project).allEditors.filterIsInstance<T3ThreadEditor>().forEach { it.reload() }
}

internal abstract class T3CodeToolbarAction : DumbAwareAction() {
  final override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

  final override fun update(e: AnActionEvent) {
    val panel = e.getData(T3CodePanel.DATA_KEY)
    e.presentation.isEnabled = panel != null && isEnabled(panel)
  }

  final override fun actionPerformed(e: AnActionEvent) {
    val panel = e.getData(T3CodePanel.DATA_KEY) ?: return
    if (isEnabled(panel)) perform(panel)
  }

  protected abstract fun isEnabled(panel: T3CodePanel): Boolean
  protected abstract fun perform(panel: T3CodePanel)
}

internal class ReloadT3CodeAction : T3CodeToolbarAction() {
  override fun isEnabled(panel: T3CodePanel): Boolean = panel.canReload
  override fun perform(panel: T3CodePanel) = panel.reload(rescan = true)
}

internal class PairT3CodeAction : T3CodeToolbarAction() {
  override fun isEnabled(panel: T3CodePanel): Boolean = panel.canPair
  override fun perform(panel: T3CodePanel) = panel.pairAgain()
}

internal class OpenT3CodeAppAction : T3CodeToolbarAction() {
  override fun isEnabled(panel: T3CodePanel): Boolean = panel.canOpenApp
  override fun perform(panel: T3CodePanel) = panel.openApp()
}

internal class OpenT3SettingsAction : T3CodeToolbarAction() {
  override fun isEnabled(panel: T3CodePanel): Boolean = panel.canPair
  override fun perform(panel: T3CodePanel) = panel.openSettings()
}

internal class NewT3ThreadAction : T3CodeToolbarAction() {
  override fun isEnabled(panel: T3CodePanel): Boolean = panel.canNewThread
  override fun perform(panel: T3CodePanel) = panel.newThread()
}
