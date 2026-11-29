package com.lightjet.t3code

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.text.DateFormatUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.annotations.Nls
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Insets
import java.awt.Point
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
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
        // Threads open on double-click like files in the Project view; headers toggle on a single click.
        val expected = if (row is ThreadRow) 2 else 1
        if (event.clickCount == expected) activate(row)
      }
    })
    addMouseListener(object : PopupHandler() {
      override fun invokePopup(comp: Component, x: Int, y: Int) {
        showThreadMenu(this@apply, locationToIndex(Point(x, y)), x, y)
      }
    })
    val showSelectedMenu = ActionListener {
      val index = selectedIndex.takeIf { it >= 0 } ?: return@ActionListener
      val bounds = getCellBounds(index, index) ?: return@ActionListener
      scrollRectToVisible(bounds)
      showThreadMenu(this, index, bounds.x, bounds.y + bounds.height)
    }
    registerKeyboardAction(showSelectedMenu, KeyStroke.getKeyStroke("CONTEXT_MENU"), WHEN_FOCUSED)
    registerKeyboardAction(showSelectedMenu, KeyStroke.getKeyStroke("shift F10"), WHEN_FOCUSED)
    registerKeyboardAction({ selectedValue?.let(::activate) }, KeyStroke.getKeyStroke("ENTER"), WHEN_FOCUSED)
  }
  private var groups: List<ThreadGroup> = emptyList()
  private val expandedSettled = HashSet<String>()
  private val collapsedGroups = HashSet<String>()
  /** Git roots right below the project folder; each may be its own T3 project, like cheers-be inside cheers. */
  private var subprojectCandidates: List<Path>? = null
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

  fun reload(rescan: Boolean = false) {
    if (!canReload) return
    if (rescan) subprojectCandidates = null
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
    val selected = FileEditorManager.getInstance(project).selectedEditor as? T3ThreadEditor
    val editor = selected?.takeIf { it.isSettings } ?: selectedT3ThreadEditor(project)
    editor?.reload(pairAgain = true)
  }

  fun openSettings() {
    openT3Settings(project)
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
    val root = Path.of(projectPath)
    val candidates = subprojectCandidates ?: withContext(Dispatchers.IO) { findSubprojectCandidates(root) }.also { subprojectCandidates = it }
    val results = withContext(Dispatchers.IO) {
      (listOf(root) + candidates).map { path -> async { path to T3Cli.threads(path.toString()) } }.awaitAll()
    }
    val rootThreads = results.first().second
    if (rootThreads == null) {
      showStatus(T3CodeBundle.message("status.threads.load.failed"))
      return
    }
    val rootProjectIds = rootThreads.mapTo(HashSet()) { it.projectId }
    val groups = buildList {
      add(ThreadGroup(projectPath, project.name, topLevel(rootThreads)))
      for ((path, threads) in results.drop(1)) {
        // A folder that is not a T3 project of its own resolves to the enclosing project, so its threads are the root's.
        if (threads.isNullOrEmpty() || threads.any { it.projectId in rootProjectIds }) continue
        add(ThreadGroup(path.toString(), path.name, topLevel(threads)))
      }
    }
    showThreads(groups)
  }

  private fun topLevel(threads: List<T3Thread>): List<T3Thread> =
    threads.filter { it.parentThreadId == null }.sortedWith(compareByDescending<T3Thread> { it.pinned })

  private fun showThreads(groups: List<ThreadGroup>) {
    if (groups.all { it.threads.isEmpty() }) {
      showStatus(T3CodeBundle.message("status.threads.empty"), offerLaunch = true)
      return
    }
    this.groups = groups
    fillRows()
    body.removeAll()
    body.add(threadScrollPane, BorderLayout.CENTER)
    body.revalidate()
    body.repaint()
    showProjectStatus()
  }

  /**
   * Active threads first, then settled ones under a header that starts collapsed, like the T3 sidebar.
   * With subfolder projects, each project gets its own header so their threads stay apart.
   */
  private fun fillRows() {
    val selected = threadList.selectedValue
    val grouped = groups.size > 1
    threadModel.clear()
    for (group in groups) {
      if (grouped) {
        val expanded = group.key !in collapsedGroups
        threadModel.addElement(GroupHeader(group.key, group.name, group.threads.size, expanded))
        if (!expanded) continue
      }
      val (settled, active) = group.threads.partition { it.settled }
      active.forEach { threadModel.addElement(ThreadRow(it, grouped)) }
      if (settled.isNotEmpty()) {
        val expanded = group.key in expandedSettled
        threadModel.addElement(SettledHeader(group.key, settled.size, expanded, grouped))
        if (expanded) settled.forEach { threadModel.addElement(ThreadRow(it, grouped)) }
      }
    }
    val index = (0 until threadModel.size).firstOrNull { sameRow(threadModel[it], selected) } ?: 0
    threadList.selectedIndex = index
  }

  private fun sameRow(row: Row, other: Row?): Boolean = when (row) {
    is ThreadRow -> other is ThreadRow && other.thread.threadId == row.thread.threadId
    is SettledHeader -> other is SettledHeader && other.groupKey == row.groupKey
    is GroupHeader -> other is GroupHeader && other.key == row.key
  }

  private fun activate(row: Row) {
    when (row) {
      is ThreadRow -> openThread(project, row.thread)
      is SettledHeader -> {
        if (!expandedSettled.add(row.groupKey)) expandedSettled.remove(row.groupKey)
        fillRows()
      }
      is GroupHeader -> {
        if (!collapsedGroups.add(row.key)) collapsedGroups.remove(row.key)
        fillRows()
      }
    }
  }

  private fun showThreadMenu(list: JList<Row>, index: Int, x: Int, y: Int) {
    if (index < 0) return
    val thread = (list.model.getElementAt(index) as? ThreadRow)?.thread ?: return
    list.selectedIndex = index

    val pin = if (thread.pinned) "thread.unpin" else "thread.pin"
    val settle = if (thread.settled) "thread.unsettle" else "thread.settle"
    JPopupMenu().apply {
      add(menuItem(T3CodeBundle.message("thread.new")) {
        val file = openThread(project, thread)
        val editor = FileEditorManager.getInstance(project).getSelectedEditor(file) as? T3ThreadEditor
        editor?.newThread()
      })
      add(menuItem(T3CodeBundle.message(pin)) { dispatchThreadCommand(thread, pin) })
      add(menuItem(T3CodeBundle.message(settle)) {
        dispatchThreadCommand(thread, settle) {
          if (thread.settled) put("reason", "user")
        }
      })
      addSeparator()
      add(menuItem(T3CodeBundle.message("thread.rename")) { renameThread(thread) })
      add(menuItem(T3CodeBundle.message("thread.regenerate.title")) {
        dispatchThreadCommand(thread, "thread.metadata.update") { put("regenerateTitle", true) }
      })
      add(menuItem(T3CodeBundle.message("thread.mark.unread")) { dispatchThreadCommand(thread, "thread.mark-unread") })
      addSeparator()
      add(JMenu(T3CodeBundle.message("thread.copy")).apply {
        add(menuItem(T3CodeBundle.message("thread.copy.id")) { copy(thread.threadId) })
        thread.link?.let { link -> add(menuItem(T3CodeBundle.message("thread.copy.link")) { copy(link) }) }
      })
      add(menuItem(T3CodeBundle.message("action.LightJet.T3Code.Settings.text"), ::openSettings))
      addSeparator()
      add(menuItem(T3CodeBundle.message("thread.archive")) { dispatchThreadCommand(thread, "thread.archive") })
      add(menuItem(T3CodeBundle.message("thread.delete")) { deleteThread(thread) })
      show(list, x, y)
    }
  }

  private fun menuItem(@Nls text: String, action: () -> Unit): JMenuItem =
    JMenuItem(text).apply { addActionListener { action() } }

  private fun copy(text: String) {
    CopyPasteManager.getInstance().setContents(StringSelection(text))
  }

  private fun renameThread(thread: T3Thread) {
    val title = Messages.showInputDialog(
      project, T3CodeBundle.message("thread.rename.prompt"), T3CodeBundle.message("thread.rename.title"),
      null, thread.title, null,
    ) ?: return
    if (title.isBlank() || title == thread.title) return
    dispatchThreadCommand(thread, "thread.metadata.update") { put("title", title) }
  }

  private fun deleteThread(thread: T3Thread) {
    val confirmed = Messages.showYesNoDialog(
      project, T3CodeBundle.message("thread.delete.prompt", thread.title), T3CodeBundle.message("thread.delete.title"),
      T3CodeBundle.message("thread.delete.confirm"), Messages.getCancelButton(), Messages.getWarningIcon(),
    )
    if (confirmed == Messages.YES) dispatchThreadCommand(thread, "thread.delete")
  }

  private fun dispatchThreadCommand(thread: T3Thread, type: String, fields: JsonObjectBuilder.() -> Unit = {}) {
    val command = buildJsonObject {
      put("type", type)
      put("commandId", UUID.randomUUID().toString())
      put("threadId", thread.threadId)
      fields()
    }
    scope.launch {
      when (val result = service<T3Commands>().dispatch(command)) {
        T3Commands.Result.Success -> {
          operation?.join()
          reload()
        }
        is T3Commands.Result.Failure -> NotificationGroupManager.getInstance().getNotificationGroup("LightJet T3 Code")
          .createNotification(
            T3CodeBundle.message("thread.command.failed.title"),
            StringUtil.escapeXmlEntities(result.message),
            NotificationType.ERROR,
          ).notify(project)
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

  private data class ThreadRow(val thread: T3Thread, val indented: Boolean = false) : Row

  private data class SettledHeader(val groupKey: String, val count: Int, val expanded: Boolean, val indented: Boolean) : Row

  private data class GroupHeader(val key: String, val name: String, val count: Int, val expanded: Boolean) : Row

  private data class ThreadGroup(val key: String, val name: String, val threads: List<T3Thread>)

  private class ThreadRenderer : ColoredListCellRenderer<Row>() {
    private val defaultIpad = ipad
    override fun customizeCellRenderer(list: JList<out Row>, value: Row, index: Int, selected: Boolean, hasFocus: Boolean) {
      val indented = (value as? ThreadRow)?.indented ?: (value as? SettledHeader)?.indented ?: false
      ipad = if (indented) defaultIpad.run { Insets(top, left + JBUIScale.scale(INDENT), bottom, right) } else defaultIpad
      when (value) {
        is GroupHeader -> {
          icon = if (value.expanded) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
          append(value.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
          append("  ${value.count}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }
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

  private fun findSubprojectCandidates(root: Path): List<Path> = try {
    root.listDirectoryEntries()
      .filter { it.isDirectory() && !it.name.startsWith(".") && Files.exists(it.resolve(".git")) }
      .sortedBy { it.name }
  }
  catch (_: Exception) {
    emptyList()
  }

  companion object {
    val DATA_KEY: DataKey<T3CodePanel> = DataKey.create("LightJet.T3Code.Panel")
    private val PROJECT_ADDED = Key.create<Boolean>("LightJet.T3Code.ProjectAdded")
    private const val INDENT = 14
  }
}
