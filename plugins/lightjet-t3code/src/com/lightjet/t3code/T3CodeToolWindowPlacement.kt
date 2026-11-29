package com.lightjet.t3code

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.impl.ToolWindowManagerImpl

private const val PLACED_PROPERTY = "lightjet.t3code.toolwindow.placed"
private const val SHOWN_PROPERTY = "lightjet.t3code.toolwindow.shown"

/**
 * Puts the T3 Code tool window on the left stripe, above Commit, once per project,
 * and opens it the first time a project is opened. Later the saved layout decides.
 * A layout saved before LightJet moved the tool window would otherwise keep it on the right.
 */
internal class T3CodeToolWindowPlacement : ProjectActivity {
  override suspend fun execute(project: Project) {
    val properties = PropertiesComponent.getInstance(project)
    if (properties.getBoolean(PLACED_PROPERTY) && properties.getBoolean(SHOWN_PROPERTY)) return
    val manager = ToolWindowManager.getInstance(project) as? ToolWindowManagerImpl ?: return
    manager.invokeLater {
      val toolWindow = manager.getToolWindow(T3_CODE_TOOL_WINDOW_ID) ?: return@invokeLater
      if (!properties.getBoolean(SHOWN_PROPERTY)) {
        toolWindow.show()
        properties.setValue(SHOWN_PROPERTY, true)
      }
      if (properties.getBoolean(PLACED_PROPERTY)) return@invokeLater
      val layout = manager.getLayout()
      val left = layout.getInfos().values.filter { it.anchor == ToolWindowAnchor.LEFT && it.order >= 0 }
      val order = left.firstOrNull { it.id == "Commit" }?.order
                  ?: left.firstOrNull { it.id == "Project" }?.order?.plus(1)
                  ?: 0
      manager.setToolWindowAnchor(T3_CODE_TOOL_WINDOW_ID, ToolWindowAnchor.LEFT, order)
      manager.setVisibleOnLargeStripe(T3_CODE_TOOL_WINDOW_ID, true)
      properties.setValue(PLACED_PROPERTY, true)
    }
  }
}
