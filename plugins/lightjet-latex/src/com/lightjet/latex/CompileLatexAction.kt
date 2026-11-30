package com.lightjet.latex

import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile

internal class CompileLatexAction : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

  override fun update(e: AnActionEvent) {
    val enabled = e.project != null && latexEditorDocument(e)?.let(::texFile) != null
    e.presentation.isEnabled = enabled
    e.presentation.isVisible = enabled || e.place == ActionPlaces.TEXT_EDITOR_WITH_PREVIEW
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val document = latexEditorDocument(e) ?: return
    val file = texFile(document) ?: return
    project.service<LatexProjectsService>().compileManually(file.toNioPath(), document)
  }
}

internal fun latexEditorDocument(e: AnActionEvent): Document? {
  if (e.place == ActionPlaces.TEXT_EDITOR_WITH_PREVIEW) {
    return (e.getData(PlatformCoreDataKeys.FILE_EDITOR) as? TextEditor)?.editor?.document
  }
  return e.getData(CommonDataKeys.EDITOR)?.document
}

internal fun texFile(document: Document): VirtualFile? = FileDocumentManager.getInstance().getFile(document)?.takeIf { it.isLocalTexFile() }

internal fun VirtualFile.isLocalTexFile(): Boolean = !isDirectory && isInLocalFileSystem && extension.equals("tex", ignoreCase = true)
