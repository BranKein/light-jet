package com.lightjet.latex

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile

internal class CompileLatexAction : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = e.project != null && e.getData(CommonDataKeys.EDITOR)?.document?.let(::texFile) != null
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val document = e.getData(CommonDataKeys.EDITOR)?.document ?: return
    val file = texFile(document) ?: return
    project.service<LatexProjectsService>().compileManually(file.toNioPath(), document)
  }
}

internal fun texFile(document: Document): VirtualFile? = FileDocumentManager.getInstance().getFile(document)?.takeIf { it.isLocalTexFile() }

internal fun VirtualFile.isLocalTexFile(): Boolean = !isDirectory && isInLocalFileSystem && extension.equals("tex", ignoreCase = true)
