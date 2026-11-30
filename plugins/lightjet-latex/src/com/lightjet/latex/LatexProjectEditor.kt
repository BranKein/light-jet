package com.lightjet.latex

import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import java.awt.Component
import javax.swing.JButton
import javax.swing.JCheckBox

internal class LatexProjectEditor(
  private val project: Project,
  private val selection: () -> LatexPdfProject?,
  onFilterChanged: () -> Unit,
) {
  private val projects = project.service<LatexProjectsService>()
  val rename = JButton(LatexBundle.message("projects.rename")).apply {
    addActionListener { selection()?.let(::rename) }
  }
  val compiler = JButton(LatexBundle.message("projects.change.compiler")).apply {
    addActionListener { selection()?.let { chooseCompiler(this, it) } }
  }
  val hide = JButton().apply {
    addActionListener { selection()?.let { selected -> projects.edit(selected.main) { it.copy(hidden = !it.hidden) } } }
  }
  val add = JButton(LatexBundle.message("projects.add.main")).apply {
    addActionListener { addMain(this) }
  }
  val showHidden = JCheckBox(LatexBundle.message("projects.show.hidden")).apply {
    addActionListener { onFilterChanged() }
  }

  fun updateButtons() {
    val selected = selection()
    rename.isEnabled = selected != null
    compiler.isEnabled = selected != null
    hide.isEnabled = selected != null
    hide.text = LatexBundle.message(if (selected?.hidden == true) "projects.unhide" else "projects.hide")
  }

  private fun rename(selected: LatexPdfProject) {
    val value = Messages.showInputDialog(
      project, LatexBundle.message("projects.name.prompt"), LatexBundle.message("projects.rename"),
      null, selected.name, null,
    )?.trim()?.takeIf { it.isNotEmpty() } ?: return
    projects.edit(selected.main) { it.copy(name = value.takeUnless { it == defaultLatexProjectName(selected.main) }) }
  }

  private fun chooseCompiler(anchor: Component, selected: LatexPdfProject) {
    val choices = listOf(null) + LatexCompiler.entries
    val labels = choices.map { it?.displayName ?: LatexBundle.message("projects.compiler.default") }
    JBPopupFactory.getInstance().createPopupChooserBuilder(labels)
      .setTitle(LatexBundle.message("projects.change.compiler"))
      .setSelectedValue(labels[choices.indexOf(selected.compilerOverride)], true)
      .setItemChosenCallback { label ->
        projects.edit(selected.main) { it.copy(compilerId = choices[labels.indexOf(label)]?.id) }
      }
      .createPopup().showUnderneathOf(anchor)
  }

  private fun addMain(parent: Component) {
    val descriptor = FileChooserDescriptorFactory.singleFile().withExtensionFilter("tex")
      .withTitle(LatexBundle.message("projects.add.main"))
    val file = FileChooser.chooseFile(descriptor, parent, project, null) ?: return
    if (!file.isInLocalFileSystem || !projects.canAddMain(file.toNioPath())) {
      Messages.showErrorDialog(project, LatexBundle.message("projects.add.outside.content"), LatexBundle.message("projects.title"))
      return
    }
    projects.edit(file.toNioPath()) { it.copy(hidden = false) }
  }
}
