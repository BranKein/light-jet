package com.lightjet.t3code

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.text.DateFormatUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.annotations.Nls
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.KeyStroke
import kotlin.time.Duration.Companion.seconds

internal class T3CodePanel(private val project: Project) : JPanel(BorderLayout()), Disposable, UiDataProvider {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
  private val body = JPanel(BorderLayout())
  private val status = JLabel()
  private val openButton = JButton(T3CodeBundle.message("button.open.app"))
  private val threadModel = DefaultListModel<Row>()
  private val threadList = object : JBList<Row>(threadModel) {
    // JList maps a point below the last row to that row, so a click on empty space would select and open it.
    override fun locationToIndex(location: Point): Int {
      val index = super.locationToIndex(location)
      return if (index >= 0 && getCellBounds(index, index)?.contains(location) == true) index else -1
    }
  }.apply {
    cellRenderer = ThreadRenderer()
    addMouseListener(object : MouseAdapter() {
      override fun mouseClicked(event: MouseEvent) {
        if (event.button != MouseEvent.BUTTON1) return
        val row = locationToIndex(event.point).takeIf { it >= 0 }?.let(model::getElementAt) ?: return
        // Threads open on double-click like files in the Project view; the Settled header toggles on a single click.
        val expected = if (row is SettledHeader) 1 else 2
        if (event.clickCount == expected) activate(row)
      }
    })
    registerKeyboardAction({ selectedValue?.let(::activate) }, KeyStroke.getKeyStroke("ENTER"), WHEN_FOCUSED)
  }
  private var threads: List<T3Thread> = emptyList()
  private var settledExpanded = false
  private val threadScrollPane = JBScrollPane(threadList)
  private var state: T3Server.State? = null
  private var operation: Job? = null

  val canReload: Boolean get() = operation?.isActive != true
  val canPair: Boolean get() = state is T3Server.State.Ready
  val canOpenApp: Boolean get() = operation?.isActive != true && state != null && state != T3Server.State.NotInstalled

  init {
    val actions = ActionManager.getInstance()
    val group = actions.getAction("LightJet.T3Code.Toolbar") as ActionGroup
    val toolbar = actions.createActionToolbar("LightJet.T3Code.ToolWindow", group, true)
    toolbar.targetComponent = this
    add(toolbar.component, BorderLayout.NORTH)
    add(body, BorderLayout.CENTER)
    add(status, BorderLayout.SOUTH)
    openButton.addActionListener { openApp() }

    reload()
    scope.launch {
      while (isActive) {
        delay(10.seconds)
        if (isShowing) reload()
      }
    }
  }

  fun preferredFocusComponent(): JComponent = if (threadList.isShowing) threadList else openButton

  override fun uiDataSnapshot(sink: DataSink) {
    sink[DATA_KEY] = this
  }

  fun reload() {
    if (!canReload) return
    operation = scope.launch {
      when (state) {
        is T3Server.State.Ready -> refreshThreads()
        else -> showState(discover())
      }
    }
  }

  fun openApp() {
    if (!canOpenApp) return
    val waitForServer = state == T3Server.State.NotRunning
    if (waitForServer) showStatus(T3CodeBundle.message("status.starting"))
    operation = scope.launch {
      val launched = withContext(Dispatchers.IO) { T3Cli.openApp(project.basePath) }
      if (waitForServer) {
        if (launched) {
          val ready = withTimeoutOrNull(30.seconds) {
            var found = discover()
            while (found == T3Server.State.NotRunning) {
              delay(1.seconds)
              found = discover()
            }
            found
          }
          showState(ready ?: T3Server.State.NotRunning)
        }
        else showStatus(T3CodeBundle.message("status.launch.failed"), offerLaunch = true)
      }
      else if (!launched) showStatus(T3CodeBundle.message("status.launch.failed"))
    }
  }

  fun pairAgain() {
    if (state !is T3Server.State.Ready) return
    selectedT3ThreadEditor(project)?.reload(pairAgain = true)
  }

  private suspend fun discover(): T3Server.State = withContext(Dispatchers.IO) { T3Server.discover() }

  private suspend fun showState(newState: T3Server.State) {
    state = newState
    when (newState) {
      T3Server.State.NotInstalled -> showStatus(T3CodeBundle.message("status.not.installed"))
      T3Server.State.NotRunning -> showStatus(T3CodeBundle.message("status.not.running"), offerLaunch = true)
      is T3Server.State.Ready -> {
        val projectPath = project.basePath
        if (projectPath != null && project.getUserData(PROJECT_ADDED) == null) {
          val added = withContext(Dispatchers.IO) { T3Cli.addProject(projectPath) }
          project.putUserData(PROJECT_ADDED, added)
        }
        refreshThreads()
      }
    }
  }

  private suspend fun refreshThreads() {
    val projectPath = project.basePath
    if (projectPath == null) {
      showStatus(T3CodeBundle.message("status.load.failed"))
      return
    }
    val threads = withContext(Dispatchers.IO) { T3Cli.threads(projectPath) }
    if (threads == null) {
      showStatus(T3CodeBundle.message("status.threads.load.failed"))
      return
    }
    showThreads(threads.filter { it.parentThreadId == null }.sortedWith(compareByDescending<T3Thread> { it.pinned }))
  }

  private fun showThreads(threads: List<T3Thread>) {
    if (threads.isEmpty()) {
      showStatus(T3CodeBundle.message("status.threads.empty"), offerLaunch = true)
      return
    }
    this.threads = threads
    fillRows()
    body.removeAll()
    body.add(threadScrollPane, BorderLayout.CENTER)
    body.revalidate()
    body.repaint()
    showProjectStatus()
  }

  /** Active threads first, then settled ones under a header that starts collapsed, like the T3 sidebar. */
  private fun fillRows() {
    val selected = threadList.selectedValue
    val (settled, active) = threads.partition { it.settled }
    threadModel.clear()
    active.forEach { threadModel.addElement(ThreadRow(it)) }
    if (settled.isNotEmpty()) {
      threadModel.addElement(SettledHeader(settled.size, settledExpanded))
      if (settledExpanded) settled.forEach { threadModel.addElement(ThreadRow(it)) }
    }
    val index = (0 until threadModel.size).firstOrNull { sameRow(threadModel[it], selected) } ?: 0
    threadList.selectedIndex = index
  }

  private fun sameRow(row: Row, other: Row?): Boolean = when (row) {
    is ThreadRow -> other is ThreadRow && other.thread.threadId == row.thread.threadId
    is SettledHeader -> other is SettledHeader
  }

  private fun activate(row: Row) {
    when (row) {
      is ThreadRow -> openThread(project, row.thread)
      is SettledHeader -> {
        settledExpanded = !settledExpanded
        fillRows()
      }
    }
  }

  private fun showProjectStatus() {
    status.text = if (project.getUserData(PROJECT_ADDED) == false) T3CodeBundle.message("status.project.add.failed") else null
    status.isVisible = status.text != null
  }

  private fun showStatus(@Nls message: String?, offerLaunch: Boolean = false) {
    status.text = message
    status.isVisible = message != null
    body.removeAll()
    if (offerLaunch) {
      body.add(JPanel(FlowLayout(FlowLayout.LEADING)).apply { add(openButton) }, BorderLayout.NORTH)
    }
    body.revalidate()
    body.repaint()
  }

  override fun dispose() {
    scope.cancel()
  }

  private sealed interface Row

  private data class ThreadRow(val thread: T3Thread) : Row

  private data class SettledHeader(val count: Int, val expanded: Boolean) : Row

  private class ThreadRenderer : ColoredListCellRenderer<Row>() {
    override fun customizeCellRenderer(list: JList<out Row>, value: Row, index: Int, selected: Boolean, hasFocus: Boolean) {
      when (value) {
        is SettledHeader -> {
          icon = if (value.expanded) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
          append(T3CodeBundle.message("thread.settled.header"), SimpleTextAttributes.GRAYED_BOLD_ATTRIBUTES)
          append("  ${value.count}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }
        is ThreadRow -> {
          val thread = value.thread
          icon = if (thread.status == "running") AnimatedIcon.Default.INSTANCE else T3_CODE_ICON
          append(thread.title)
          val detail = buildString {
            append(thread.status)
            thread.updatedAt?.let { append(" · ").append(DateFormatUtil.formatPrettyDateTime(it.toEpochMilli())) }
          }
          append("  $detail", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }
      }
    }
  }

  companion object {
    val DATA_KEY: DataKey<T3CodePanel> = DataKey.create("LightJet.T3Code.Panel")
    private val PROJECT_ADDED = Key.create<Boolean>("LightJet.T3Code.ProjectAdded")
  }
}
