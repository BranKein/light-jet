package com.lightjet.latex

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileTypes.FileTypes
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.testFramework.ReadOnlyLightVirtualFile
import java.nio.file.Path

internal class ShowLatexLogAction : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabled = e.project != null && latexEditorDocument(e)?.let(::texFile) != null
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val file = latexEditorDocument(e)?.let(::texFile)?.toNioPath()?.toAbsolutePath()?.normalize() ?: return
    val main = project.service<LatexProjectsService>().preferredProject(file)?.main ?: file
    openLatexLog(project, main)
  }
}

internal fun openLatexLog(project: Project, main: Path) {
  val name = project.service<LatexProjectsService>().projects().firstOrNull { it.main == main }?.name ?: defaultLatexProjectName(main)
  val text = project.service<LatexCompileService>().recentLog(main)?.text() ?: LatexBundle.message("projects.log.unavailable")
  val file = ReadOnlyLightVirtualFile(LatexBundle.message("compile.log.file.name", name), FileTypes.PLAIN_TEXT.language, text)
  FileEditorManager.getInstance(project).openFile(file, true)
}
