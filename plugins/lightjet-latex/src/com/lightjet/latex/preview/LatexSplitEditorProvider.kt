package com.lightjet.latex.preview

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.fileEditor.TextEditorWithPreviewProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.jcef.JBCefApp
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexProjectsListener
import com.lightjet.latex.LatexProjectsService
import com.lightjet.latex.isLocalTexFile
import java.awt.BorderLayout
import java.awt.event.HierarchyEvent
import java.beans.PropertyChangeListener
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

internal class LatexSplitEditorProvider : TextEditorWithPreviewProvider(LatexPreviewPaneProvider), DumbAware {
  override fun createSplitEditor(firstEditor: TextEditor, secondEditor: FileEditor): FileEditor =
    LatexSplitEditor(firstEditor, secondEditor)
}

internal class LatexSplitEditor(editor: TextEditor, preview: FileEditor) :
  TextEditorWithPreview(editor, preview, LatexBundle.message("preview.editor.name")) {
  override val isShowFloatingToolbar: Boolean get() = false
  override val isShowActionsInTabs: Boolean get() = false

  override fun createRightToolbarActionGroup(): ActionGroup =
    ActionManager.getInstance().getAction("LightJet.Latex.Toolbar") as ActionGroup
}

private object LatexPreviewPaneProvider : FileEditorProvider {
  override fun accept(project: Project, file: VirtualFile): Boolean = file.isLocalTexFile()

  override fun createEditor(project: Project, file: VirtualFile): FileEditor = LatexPreviewPane(project, file)

  override fun getEditorTypeId(): String = "lightjet-latex-preview-pane"

  override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.NONE
}

private class LatexPreviewPane(private val project: Project, private val file: VirtualFile) : UserDataHolderBase(), FileEditor {
  private val projects = project.service<LatexProjectsService>()
  private val panel = JPanel(BorderLayout())
  private var main: Path? = null
  private var preview: LatexPreviewEditor? = null
  private var selected = false
  @Volatile private var disposed = false

  init {
    // Also fires when a restored tab is first shown and when the split layout changes.
    panel.addHierarchyListener { event ->
      if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && panel.isShowing) refresh()
    }
    project.messageBus.connect(this).subscribe(LatexProjectsListener.TOPIC, LatexProjectsListener {
      ApplicationManager.getApplication().invokeLater({ refresh() }, ModalityState.any()) { disposed }
    })
  }

  private fun refresh() {
    if (disposed || !panel.isShowing) return
    val nextMain = projects.preferredProject(file.toNioPath())?.main
    if (selected && nextMain != null) projects.markViewed(nextMain)
    if (nextMain == main && panel.componentCount != 0) return
    main = nextMain

    panel.removeAll()
    preview?.let(Disposer::dispose)
    preview = null
    val content = when {
      nextMain == null -> JBLabel(LatexBundle.message("preview.no.project"), SwingConstants.CENTER)
      !JBCefApp.isSupported() -> JBLabel(LatexBundle.message("preview.unsupported"), SwingConstants.CENTER)
      else -> LatexPreviewEditor(project, nextMain).also {
        Disposer.register(this, it)
        preview = it
      }.component
    }
    panel.add(content, BorderLayout.CENTER)
    panel.revalidate()
    panel.repaint()
  }

  override fun selectNotify() {
    selected = true
    refresh()
  }

  override fun deselectNotify() {
    selected = false
  }

  override fun getComponent(): JComponent = panel
  override fun getPreferredFocusedComponent(): JComponent? = preview?.preferredFocusedComponent
  override fun getName(): String = LatexBundle.message("preview.editor.name")
  override fun getFile(): VirtualFile = file
  override fun setState(state: FileEditorState) {}
  override fun isModified(): Boolean = false
  override fun isValid(): Boolean = file.isValid && !disposed
  override fun addPropertyChangeListener(listener: PropertyChangeListener) {}
  override fun removePropertyChangeListener(listener: PropertyChangeListener) {}

  override fun dispose() {
    disposed = true
  }
}
