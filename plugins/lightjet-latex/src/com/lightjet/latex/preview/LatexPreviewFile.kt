package com.lightjet.latex.preview

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileTypes.ex.FakeFileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.lightjet.latex.LatexBundle
import java.nio.file.Path
import javax.swing.Icon

/** The editor tab of one PDF project. [LatexPreviewService] keeps one instance per main file. */
internal class LatexPreviewFile(val main: Path, name: String) : LightVirtualFile(name, LatexPreviewFileType, "") {
  init {
    isWritable = false
  }
}

internal object LatexPreviewFileType : FakeFileType() {
  override fun getName(): String = "LightJet LaTeX Preview"

  override fun getDescription(): String = LatexBundle.message("preview.editor.name")

  override fun getIcon(): Icon = AllIcons.Actions.Preview

  override fun isMyFileType(file: VirtualFile): Boolean = file is LatexPreviewFile
}

internal class LatexPreviewEditorProvider : FileEditorProvider, DumbAware {
  override fun accept(project: Project, file: VirtualFile): Boolean = file is LatexPreviewFile

  override fun acceptRequiresReadAction(): Boolean = false

  override fun createEditor(project: Project, file: VirtualFile): FileEditor = LatexPreviewEditor(project, file as LatexPreviewFile)

  override fun getEditorTypeId(): String = "lightjet-latex-preview"

  override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}
