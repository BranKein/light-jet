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
import com.intellij.openapi.application.ApplicationManager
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
import com.intellij.ui.hover.ListHoverListener
import com.intellij.ui.render.RenderingUtil
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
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
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.annotations.Nls
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Point
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.isDirectory
import kotlin.time.Duration
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import javax.swing.DefaultListModel
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.KeyStroke
import javax.swing.ListCellRenderer
import javax.swing.SwingConstants
import kotlin.time.Duration.Companion.seconds

internal class T3CodePanel(private val project: Project) : JPanel(BorderLayout()), Disposable, UiDataProvider {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
  private val body = JPanel(BorderLayout())
  private val status = JLabel()
  private val openButton = JButton(T3CodeBundle.message("button.open.app"))
  private val newThreadButton = JButton(T3CodeBundle.message("thread.new"))
  private val threadModel = DefaultListModel<Row>()
  private val threadList = object : JBList<Row>(threadModel) {
    override fun getScrollableTracksViewportWidth(): Boolean = true

    // JList maps a point below the last row to that row, so a click on empty space would select and open it.
    override fun locationToIndex(location: Point): Int {
      val index = super.locationToIndex(location)
      return if (index >= 0 && getCellBounds(index, index)?.contains(location) == true) index else -1
    }
  }.apply {
    cellRenderer = ThreadRenderer()
    setExpandableItemsEnabled(false)
    putClientProperty(AnimatedIcon.ANIMATION_IN_RENDERER_ALLOWED, true)
    ListHoverListener.DEFAULT.addTo(this)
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
  private var expandedSettled = false
  private val collapsedGroups = HashSet<String>()
  /** Git roots right below the project folder; each may be its own T3 project, like cheers-be inside cheers. */
  private var subprojectCandidates: List<Path>? = null
  private val threadScrollPane = JBScrollPane(threadList)
  private var state: T3Server.State? = null
  private var operation: Job? = null
  private var creation: Job? = null
  private var autoStartAttempted = false

  val canReload: Boolean get() = operation?.isActive != true
  val canPair: Boolean get() = state is T3Server.State.Ready
  val canNewThread: Boolean get() = canPair && creation?.isActive != true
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
    newThreadButton.addActionListener { newThread() }

    ApplicationManager.getApplication().messageBus.connect(this).subscribe(T3_THREAD_TAB_REBOUND, Runnable { reload() })
    reload()
    scope.launch {
      while (isActive) {
        delay(10.seconds)
        // Open thread tabs take their titles from this list, so keep it fresh while any is open.
        if (isShowing || hasThreadTabs()) reload()
      }
    }
  }

  fun preferredFocusComponent(): JComponent = if (threadList.isShowing) threadList else openButton

  override fun uiDataSnapshot(sink: DataSink) {
    sink[DATA_KEY] = this
  }

  fun reload(rescan: Boolean = false) {
    if (!canReload) return
    if (rescan) {
      subprojectCandidates = null
      autoStartAttempted = false
    }
    operation = scope.launch {
      if (!rescan && state is T3Server.State.Ready) refreshThreads()
      else showState(discover())
    }
  }

  /**
   * Reconnects this panel and the project's T3 tabs after the server behind them changed.
   * After a service install LightJet must not start its own server, which would compete with the service for the T3 home.
   */
  fun reconnect(serviceInstalled: Boolean) {
    scope.launch {
      operation?.join()
      subprojectCandidates = null
      autoStartAttempted = serviceInstalled
      showStatus(T3CodeBundle.message("status.starting"))
      operation = scope.launch { showState(if (serviceInstalled) waitForServer(SERVICE_START_TIMEOUT) else discover()) }
      operation?.join()
      reloadT3Tabs(project)
    }
  }

  fun openApp() {
    if (!canOpenApp) return
    val server = service<T3ServeProcess>()
    val waitForDesktop = state == T3Server.State.NotRunning || server.isOwned
    autoStartAttempted = true
    if (waitForDesktop) showStatus(T3CodeBundle.message("status.starting"))
    operation = scope.launch {
      val launched = withContext(Dispatchers.IO) {
        server.withServerStopped { T3Cli.openApp(project.basePath) }
      }
      if (waitForDesktop) {
        if (launched) {
          showState(waitForServer())
        }
        else {
          state = T3Server.State.NotRunning
          showStatus(T3CodeBundle.message("status.launch.failed"), offerLaunch = true)
        }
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

  fun newThread() {
    if (!canNewThread) return
    latestRootThread()?.let { return openDraft(it) }
    val projectPath = project.basePath ?: return notifyThreadCommandFailure(T3CodeBundle.message("thread.create.project.missing"))
    newThreadButton.isEnabled = false
    creation = scope.launch {
      try {
        operation?.join()
        if (!canPair) return@launch
        latestRootThread()?.let { return@launch openDraft(it) }
        val threadId = UUID.randomUUID().toString()
        val title = T3CodeBundle.message("thread.new")
        when (val result = service<T3Commands>().createThread(projectPath, threadId, title)) {
          T3Commands.Result.Success -> {
            operation?.join()
            reload()
            openT3Tab(project, threadId, title)
            operation?.join()
          }
          is T3Commands.Result.Failure -> notifyThreadCommandFailure(result.message)
        }
      }
      finally {
        newThreadButton.isEnabled = true
      }
    }
  }

  private fun latestRootThread(): T3Thread? = groups.firstOrNull()?.threads?.maxWithOrNull(compareBy { it.updatedAt })

  private fun openDraft(thread: T3Thread) = openDraftTab(project, thread)

  private fun hasThreadTabs(): Boolean =
    FileEditorManager.getInstance(project).openFiles.any { it is T3ThreadVirtualFile && it.threadId != null }

  private suspend fun discover(): T3Server.State = runInterruptible(Dispatchers.IO) { T3Server.discover() }

  private suspend fun waitForServer(timeout: Duration = 30.seconds): T3Server.State = withTimeoutOrNull(timeout) {
    var found = discover()
    while (found == T3Server.State.NotRunning) {
      delay(1.seconds)
      found = discover()
    }
    found
  } ?: T3Server.State.NotRunning

  private suspend fun showState(discovered: T3Server.State) {
    var newState = discovered
    if (newState == T3Server.State.NotRunning && !autoStartAttempted && service<T3CodeSettings>().autoStartServer &&
        withContext(Dispatchers.IO) { Files.exists(T3Server.cli) }) {
      autoStartAttempted = true
      showStatus(T3CodeBundle.message("status.starting"))
      val started = withContext(Dispatchers.IO) { service<T3ServeProcess>().start() }
      if (started) newState = waitForServer()
    }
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
      showStatus(T3CodeBundle.message("status.threads.empty"), offerLaunch = true, offerNewThread = true)
      return
    }
    this.groups = groups
    syncThreadTabTitles(project, groups.flatMap { it.threads })
    fillRows()
    body.removeAll()
    body.add(threadScrollPane, BorderLayout.CENTER)
    body.revalidate()
    body.repaint()
    showProjectStatus()
  }

  private fun fillRows() {
    val selected = threadList.selectedValue
    val grouped = groups.size > 1
    val settledRows = mutableListOf<ThreadRow>()
    threadModel.clear()
    for (group in groups) {
      val (settled, active) = group.threads.partition { it.settled }
      val groupName = group.name.takeIf { grouped }
      settled.mapTo(settledRows) { ThreadRow(it, indented = grouped, groupName = groupName) }
      if (grouped) {
        val expanded = group.key !in collapsedGroups
        threadModel.addElement(GroupHeader(group.key, group.name, group.threads.size, expanded))
        if (!expanded) continue
      }
      active.forEach { threadModel.addElement(ThreadRow(it, grouped)) }
    }
    if (settledRows.isNotEmpty()) {
      threadModel.addElement(SettledHeader(settledRows.size, expandedSettled))
      if (expandedSettled) settledRows.forEach(threadModel::addElement)
    }
    val index = (0 until threadModel.size).firstOrNull { sameRow(threadModel[it], selected) } ?: 0
    threadList.selectedIndex = index
  }

  private fun sameRow(row: Row, other: Row?): Boolean = when (row) {
    is ThreadRow -> other is ThreadRow && other.thread.threadId == row.thread.threadId
    is SettledHeader -> other is SettledHeader
    is GroupHeader -> other is GroupHeader && other.key == row.key
  }

  private fun activate(row: Row) {
    when (row) {
      is ThreadRow -> openThread(project, row.thread)
      is SettledHeader -> {
        expandedSettled = !expandedSettled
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
      add(menuItem(T3CodeBundle.message("thread.new")) { openDraft(thread) })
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
        is T3Commands.Result.Failure -> notifyThreadCommandFailure(result.message)
      }
    }
  }

  private fun notifyThreadCommandFailure(message: String) {
    NotificationGroupManager.getInstance().getNotificationGroup("LightJet T3 Code")
      .createNotification(
        T3CodeBundle.message("thread.command.failed.title"),
        StringUtil.escapeXmlEntities(message),
        NotificationType.ERROR,
      ).notify(project)
  }

  private fun showProjectStatus() {
    status.text = if (project.getUserData(PROJECT_ADDED) == false) T3CodeBundle.message("status.project.add.failed") else null
    status.isVisible = status.text != null
  }

  private fun showStatus(@Nls message: String?, offerLaunch: Boolean = false, offerNewThread: Boolean = false) {
    groups = emptyList()
    status.text = message
    status.isVisible = message != null
    body.removeAll()
    if (offerLaunch || offerNewThread) {
      body.add(JPanel(FlowLayout(FlowLayout.LEADING)).apply {
        if (offerLaunch) add(openButton)
        if (offerNewThread) add(newThreadButton)
      }, BorderLayout.NORTH)
    }
    body.revalidate()
    body.repaint()
  }

  override fun dispose() {
    scope.cancel()
  }

  private sealed interface Row

  private data class ThreadRow(val thread: T3Thread, val indented: Boolean = false, val groupName: String? = null) : Row

  private data class SettledHeader(val count: Int, val expanded: Boolean) : Row

  private data class GroupHeader(val key: String, val name: String, val count: Int, val expanded: Boolean) : Row

  private data class ThreadGroup(val key: String, val name: String, val threads: List<T3Thread>)

  private class ThreadRenderer : JPanel(BorderLayout(JBUI.scale(6), 0)), ListCellRenderer<Row> {
    private val header = HeaderRenderer()
    private val statusIcon = JLabel().apply { verticalAlignment = SwingConstants.TOP }
    private val title = JLabel().apply {
      horizontalTextPosition = SwingConstants.LEADING
      putClientProperty("html.disable", true)
    }
    private val detail = JLabel().apply { putClientProperty("html.disable", true) }

    init {
      add(statusIcon, BorderLayout.LINE_START)
      add(JPanel(BorderLayout()).apply {
        isOpaque = false
        add(title, BorderLayout.CENTER)
        add(detail, BorderLayout.SOUTH)
      }, BorderLayout.CENTER)
    }

    override fun getListCellRendererComponent(
      list: JList<out Row>,
      value: Row,
      index: Int,
      selected: Boolean,
      hasFocus: Boolean,
    ): Component {
      if (value !is ThreadRow) return header.getListCellRendererComponent(list, value, index, selected, hasFocus)

      val thread = value.thread
      val threadStatus = ThreadStatus.from(thread.status)
      val statusText = threadStatus.bundleKey?.let { T3CodeBundle.message(it) } ?: thread.status
      val pinText = if (thread.pinned) T3CodeBundle.message("thread.pinned") else null
      val time = thread.updatedAt?.let { DateFormatUtil.formatPrettyDateTime(it.toEpochMilli()) }
      val detailParts = listOfNotNull(value.groupName, time, statusText.takeIf { threadStatus.showText })

      val focused = RenderingUtil.isFocused(list)
      val hovered = index == ListHoverListener.getHoveredIndex(list)
      val hoverBackground = if (!selected && hovered) RenderingUtil.getHoverBackground(list) else null
      background = hoverBackground ?: UIUtil.getListBackground(selected, focused)
      border = JBUI.Borders.empty(4, if (value.indented) 6 + INDENT else 6, 4, 6)
      statusIcon.icon = threadStatus.icon
      title.text = thread.title
      title.icon = if (thread.pinned) AllIcons.General.Pin else null
      title.font = list.font.deriveFont(Font.PLAIN)
      title.foreground = UIUtil.getListForeground(selected, focused)
      detail.text = detailParts.joinToString(" · ").ifEmpty { " " }
      detail.font = JBUI.Fonts.smallFont()
      detail.foreground = if (selected) title.foreground else UIUtil.getContextHelpForeground()
      getAccessibleContext().accessibleName = listOfNotNull(thread.title, value.groupName, time, statusText, pinText).joinToString(" · ")
      return this
    }
  }

  private enum class ThreadStatus(val icon: Icon, val bundleKey: String?, val showText: Boolean = false) {
    RUNNING(AnimatedIcon.Default.INSTANCE, "thread.status.running"),
    COMPLETED(AllIcons.RunConfigurations.TestPassed, "thread.status.completed"),
    IDLE(AllIcons.RunConfigurations.TestPassed, "thread.status.idle"),
    FAILED(AllIcons.General.Error, "thread.status.failed"),
    WAITING(AllIcons.General.Warning, "thread.status.waiting", showText = true),
    OTHER(T3_CODE_ICON, null, showText = true);

    companion object {
      fun from(status: String): ThreadStatus {
        val normalized = status.lowercase()
        return when {
          normalized == "running" -> RUNNING
          normalized == "completed" -> COMPLETED
          normalized == "idle" -> IDLE
          normalized == "failed" || normalized == "error" -> FAILED
          "wait" in normalized || "input" in normalized || "approval" in normalized -> WAITING
          else -> OTHER
        }
      }
    }
  }

  private class HeaderRenderer : ColoredListCellRenderer<Row>() {
    override fun customizeCellRenderer(list: JList<out Row>, value: Row, index: Int, selected: Boolean, hasFocus: Boolean) {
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
        is ThreadRow -> Unit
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
    // The service's launcher may first unpack its runtime, which took about a minute on first install.
    private val SERVICE_START_TIMEOUT = 90.seconds
    private val PROJECT_ADDED = Key.create<Boolean>("LightJet.T3Code.ProjectAdded")
    private const val INDENT = 14
  }
}
