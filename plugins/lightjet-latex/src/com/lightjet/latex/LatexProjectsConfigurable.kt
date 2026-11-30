package com.lightjet.latex

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.invokeLater
import com.intellij.openapi.components.service
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.messages.MessageBusConnection
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel

internal class LatexProjectsConfigurable(private val project: Project) : SearchableConfigurable {
  private var connection: MessageBusConnection? = null

  override fun getId(): String = "lightjet.latex.projects"

  override fun getDisplayName(): String = LatexBundle.message("projects.title")

  override fun isModified(): Boolean = false

  override fun apply() {}

  override fun createComponent(): JComponent {
    val projects = project.service<LatexProjectsService>()
    val model = ProjectsTableModel()
    val table = JBTable(model).apply {
      setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
      accessibleContext.accessibleName = displayName
    }
    fun selection() = model.rows.getOrNull(table.selectedRow)
    val editor = LatexProjectEditor(project, ::selection) {
      model.replace(projects.projects(), !model.showHidden)
    }
    fun refresh() {
      val main = selection()?.main
      model.replace(projects.projects(), editor.showHidden.isSelected)
      val row = model.rows.indexOfFirst { it.main == main }
      if (row >= 0) table.setRowSelectionInterval(row, row)
      editor.updateButtons()
    }

    connection = project.messageBus.connect().also { bus ->
      bus.subscribe(LatexProjectsListener.TOPIC, LatexProjectsListener {
        invokeLater(ModalityState.any()) { if (!project.isDisposed && connection === bus) refresh() }
      })
    }
    table.selectionModel.addListSelectionListener { editor.updateButtons() }
    refresh()
    return JPanel(BorderLayout()).apply {
      add(JPanel(FlowLayout(FlowLayout.LEADING)).apply {
        add(editor.rename)
        add(editor.compiler)
        add(editor.hide)
        add(editor.add)
        add(editor.showHidden)
      }, BorderLayout.NORTH)
      add(JBScrollPane(table), BorderLayout.CENTER)
    }
  }

  override fun disposeUIResources() {
    connection?.disconnect()
    connection = null
  }

  private class ProjectsTableModel : AbstractTableModel() {
    var rows: List<LatexPdfProject> = emptyList()
      private set
    var showHidden = false
      private set
    private val columns = listOf("projects.column.name", "projects.column.main", "projects.column.compiler", "projects.column.visibility")

    fun replace(projects: List<LatexPdfProject>, showHidden: Boolean) {
      this.showHidden = showHidden
      rows = if (showHidden) projects else projects.filterNot { it.hidden }
      fireTableDataChanged()
    }

    override fun getRowCount() = rows.size
    override fun getColumnCount() = columns.size
    override fun getColumnName(column: Int) = LatexBundle.message(columns[column])
    override fun getValueAt(rowIndex: Int, columnIndex: Int): String {
      val entry = rows[rowIndex]
      return when (columnIndex) {
        0 -> entry.name
        1 -> entry.main.toString()
        2 -> entry.compilerOverride?.displayName ?: LatexBundle.message("projects.compiler.default")
        else -> LatexBundle.message(if (entry.hidden) "projects.visibility.hidden" else "projects.visibility.visible")
      }
    }
  }
}
