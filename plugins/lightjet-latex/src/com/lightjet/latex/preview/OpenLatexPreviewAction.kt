package com.lightjet.latex.preview

import com.intellij.codeInsight.hint.HintManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexProjectsService
import com.lightjet.latex.parseLatexSource

internal class OpenLatexPreviewAction : OpenLatexPreviewActionBase(toSide = false)

internal class OpenLatexPreviewToSideAction : OpenLatexPreviewActionBase(toSide = true)

internal abstract class OpenLatexPreviewActionBase(private val toSide: Boolean) : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    val enabled = e.project != null && e.getData(CommonDataKeys.EDITOR) != null && texFile(e) != null
    e.presentation.isEnabledAndVisible = enabled
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val editor = e.getData(CommonDataKeys.EDITOR) ?: return
    val path = texFile(e)?.toNioPath() ?: return
    val main = project.service<LatexProjectsService>().preferredProject(path)?.main
               ?: path.takeIf { parseLatexSource(editor.document.charsSequence.lineSequence()).hasDocumentClass }
    if (main == null) {
      HintManager.getInstance().showErrorHint(editor, LatexBundle.message("preview.no.project"))
      return
    }
    // To the side keeps typing in the source, like a side-by-side preview.
    project.service<LatexPreviewService>().open(main, toSide, focus = !toSide)
  }

  private fun texFile(e: AnActionEvent): VirtualFile? {
    val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
               ?: e.getData(CommonDataKeys.EDITOR)?.document?.let(FileDocumentManager.getInstance()::getFile)
    return file?.takeIf { it.isInLocalFileSystem && it.extension.equals("tex", ignoreCase = true) }
  }
}
