package com.lightjet.t3code

import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileTypes.ex.FakeFileType
import com.intellij.openapi.fileEditor.FileEditorLocation
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileSystem
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.util.messages.Topic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import java.awt.BorderLayout
import java.beans.PropertyChangeListener
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [threadId] follows the page: a tab started as a draft (or a thread tab where the user starts a new chat) switches to the
 * thread T3 navigates to. Until then a draft tab still holds its source thread, only for T3's project context.
 */
internal class T3ThreadVirtualFile(
  @Volatile var threadId: String?,
  title: String,
  @Volatile var isDraft: Boolean = false,
) : LightVirtualFile(title, T3_THREAD_FILE_TYPE, "") {
  // A path T3ThreadFileSystem can read back lets the IDE reopen the tab after a restart.
  override fun getFileSystem(): VirtualFileSystem = T3ThreadFileSystem.getInstance()

  override fun getPath(): String = T3ThreadFileSystem.path(threadId, name, isDraft)

  override fun getPresentableUrl(): String = name
}

internal class T3ThreadEditorProvider : FileEditorProvider, DumbAware {
  override fun accept(project: Project, file: VirtualFile): Boolean = file is T3ThreadVirtualFile

  override fun createEditor(project: Project, file: VirtualFile): FileEditor = T3ThreadEditor(project, file as T3ThreadVirtualFile)

  override fun getEditorTypeId(): String = "lightjet-t3-thread"

  override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

internal class T3ThreadEditor(
  private val project: Project,
  private val file: T3ThreadVirtualFile,
) : UserDataHolderBase(), FileEditor, Disposable {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
  private val body = JPanel(BorderLayout())
  private val status = JLabel(T3CodeBundle.message("status.checking"))
  private val component = JPanel(BorderLayout()).apply {
    add(body, BorderLayout.CENTER)
    add(status, BorderLayout.SOUTH)
  }
  private var browser: JBCefBrowser? = null
  private var browserSetup: T3CodeBrowser? = null
  private var pageReady = false
  private var forcePairing = false
  private var pairingLoaded: CompletableDeferred<Boolean>? = null
  private val pendingMentions = ArrayList<String>()
  private var pageUrl: String? = null
  private var pendingShortcut: String? = null
  private var shortcutNavigating = false
  private var environmentId: String? = null

  val isSettings: Boolean get() = file.threadId == null

  init {
    val connection = ApplicationManager.getApplication().messageBus.connect(this)
    connection.subscribe(LafManagerListener.TOPIC, LafManagerListener { scope.launch { applyPageStyle() } })
    connection.subscribe(EditorColorsManager.TOPIC, EditorColorsListener { scope.launch { applyPageStyle() } })
    if (JBCefApp.isSupported()) scope.launch { loadPage() }
    else showStatus(T3CodeBundle.message("status.jcef.unavailable"))
  }

  override fun getComponent(): JComponent = component

  override fun getPreferredFocusedComponent(): JComponent? = browser?.component

  override fun getName(): String = "T3 Code"

  override fun setState(state: FileEditorState) {}

  override fun isModified(): Boolean = false

  override fun isValid(): Boolean = file.isValid

  override fun addPropertyChangeListener(listener: PropertyChangeListener) {}

  override fun removePropertyChangeListener(listener: PropertyChangeListener) {}

  override fun getCurrentLocation(): FileEditorLocation? = null

  override fun getFile(): VirtualFile = file

  override fun selectNotify() {
    if (!isSettings) project.putUserData(LAST_THREAD_EDITOR, this)
  }

  fun addMention(text: String) {
    pendingMentions.add(text)
    deliverMentions()
  }

  fun newThread() {
    if (isSettings || pendingShortcut != null) return
    // T3's "Chat: New Local" (mod+shift+n) starts a draft in the current thread's project; mod+n opens a project picker.
    pendingShortcut = "n"
    deliverShortcut()
  }

  fun reload(pairAgain: Boolean = false) {
    forcePairing = pairAgain
    pageReady = false
    scope.launch { loadPage() }
  }

  private suspend fun loadPage() {
    when (val server = withContext(Dispatchers.IO) { T3Server.discover() }) {
      T3Server.State.NotInstalled -> showStatus(T3CodeBundle.message("status.not.installed"))
      T3Server.State.NotRunning -> showStatus(T3CodeBundle.message("status.not.running"))
      is T3Server.State.Ready -> {
        val threadId = file.threadId
        val url = if (threadId == null) server.baseUrl.resolve("/settings").toString()
        else {
          val environmentId = withContext(Dispatchers.IO) { T3Server.environmentId(server.baseUrl) }
          if (environmentId == null) {
            showStatus(T3CodeBundle.message("status.environment.not.found"))
            return
          }
          this.environmentId = environmentId
          threadUrl(server.baseUrl, environmentId, threadId)
        }
        val paired = PAIRING_LOCK.withLock {
          val authenticated = !forcePairing && withContext(Dispatchers.IO) { isAuthenticated(server.baseUrl) }
          forcePairing = false
          authenticated || pair(server.baseUrl)
        }
        if (!paired) {
          showStatus(T3CodeBundle.message("status.pairing.failed"))
          return
        }
        pageUrl = url
        showBrowser(url, server.baseUrl)
      }
    }
  }

  /** Loads a fresh pairing link and waits until T3's page has turned it into a browser session. */
  private suspend fun pair(baseUrl: URI): Boolean {
    val pairingUrl = withContext(Dispatchers.IO) { T3Cli.pairingUrl() }?.let { onServerOrigin(it, baseUrl) } ?: return false
    val loaded = CompletableDeferred<Boolean>()
    pairingLoaded = loaded
    showBrowser(pairingUrl, baseUrl)
    if (withTimeoutOrNull(30.seconds) { loaded.await() } != true) return false
    repeat(30) {
      if (withContext(Dispatchers.IO) { isAuthenticated(baseUrl) }) return true
      delay(500.milliseconds)
    }
    return false
  }

  private fun showBrowser(url: String, baseUrl: URI) {
    browser?.let {
      it.cefBrowser.loadURL(url)
      showStatus(null)
      return
    }
    val setup = T3CodeBrowser(project, scope, baseUrl, ::copyMention, { pageReady = false }, ::pageLoaded, ::addressChanged, { file.name })
    val view = setup.create(this, url)
    view.setPageBackgroundColor(EditorColorsManager.getInstance().globalScheme.defaultBackground.toCssColor())
    browserSetup = setup
    browser = view
    body.removeAll()
    body.add(view.component, BorderLayout.CENTER)
    body.revalidate()
    body.repaint()
    showStatus(null)
  }

  /** Rebinds the tab when T3 navigates to another thread, so its title and Pair again follow what the tab shows. */
  private fun addressChanged(url: String) {
    if (isSettings) return
    val environment = environmentId ?: return
    val address = url.substringBefore('#').substringBefore('?')
    val segments = runCatching { URI(address).path }.getOrNull()?.trim('/')?.split('/') ?: return
    if (segments.size != 2) return
    val (environmentSegment, threadSegment) = segments.map { URLDecoder.decode(it, StandardCharsets.UTF_8) }
    if (environmentSegment != environment || threadSegment.isBlank()) return
    if (threadSegment == file.threadId && !file.isDraft) return
    if (pendingShortcut != null && threadSegment == file.threadId) return
    file.threadId = threadSegment
    file.isDraft = false
    pageUrl = address
    ApplicationManager.getApplication().messageBus.syncPublisher(T3_THREAD_TAB_REBOUND).run()
  }

  private fun pageLoaded(success: Boolean) {
    pairingLoaded?.let {
      pairingLoaded = null
      it.complete(success)
      return
    }
    pageReady = success
    if (success) {
      if (!isSettings) {
        browser?.cefBrowser?.let { it.executeJavaScript(COLLAPSE_SIDEBAR_SCRIPT, it.url, 0) }
      }
      applyPageStyle()
    }
    else {
      showStatus(T3CodeBundle.message("status.load.failed"))
    }
    deliverMentions()
    deliverShortcut()
  }

  private fun applyPageStyle() {
    if (!pageReady) return
    browser?.cefBrowser?.let { it.executeJavaScript(t3PageStyleScript(), it.url, 0) }
  }

  private fun deliverMentions() {
    if (pendingMentions.isEmpty() || !pageReady) return
    val mention = pendingMentions.joinToString(" ")
    pendingMentions.clear()
    if (browserSetup?.dropMention(mention) != true) copyMention(mention)
  }

  private fun deliverShortcut() {
    val key = pendingShortcut ?: return
    if (!pageReady) return
    val cef = browser?.cefBrowser ?: return
    val target = pageUrl ?: return
    val current = cef.url
    if (current.substringBefore('#').substringBefore('?') != target) {
      if (shortcutNavigating) {
        pendingShortcut = null
        shortcutNavigating = false
        return
      }
      shortcutNavigating = true
      pageReady = false
      cef.loadURL(target)
      return
    }
    pendingShortcut = null
    shortcutNavigating = false
    cef.executeJavaScript(shortcutScript(target, key), current, 0)
  }

  private fun copyMention(text: String) {
    com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(java.awt.datatransfer.StringSelection(text))
  }

  private fun showStatus(message: String?) {
    if (message != null) {
      pendingShortcut = null
      shortcutNavigating = false
    }
    status.text = message
    status.isVisible = message != null
  }

  override fun dispose() {
    if (project.getUserData(LAST_THREAD_EDITOR) === this) project.putUserData(LAST_THREAD_EDITOR, null)
    scope.cancel()
  }
}

/** Keeps open thread tabs titled like the list, e.g. after a rename here or in the T3 app. */
internal fun syncThreadTabTitles(project: Project, threads: Collection<T3Thread>) {
  val titles = threads.associate { it.threadId to it.title }
  val manager = FileEditorManager.getInstance(project) as? FileEditorManagerEx ?: return
  for (file in manager.openFiles.filterIsInstance<T3ThreadVirtualFile>()) {
    if (file.isDraft) continue
    val title = titles[file.threadId]?.takeIf { it.isNotBlank() && it != file.name } ?: continue
    file.rename(null, title)
    manager.updateFilePresentation(file)
  }
}

/** Opens a separate tab on [source] and starts a new chat in its project there, leaving other tabs alone. */
internal fun openDraftTab(project: Project, source: T3Thread) {
  val manager = FileEditorManager.getInstance(project)
  val file = T3ThreadVirtualFile(source.threadId, T3CodeBundle.message("thread.new"), isDraft = true)
  val editor = manager.openFile(file, true, true).filterIsInstance<T3ThreadEditor>().firstOrNull()
  editor?.newThread()
}

internal fun openThread(project: Project, thread: T3Thread): T3ThreadVirtualFile =
  openT3Tab(project, thread.threadId, thread.title.ifBlank { T3CodeBundle.message("thread.default.title") })

internal fun openT3Settings(project: Project) {
  openT3Tab(project, null, T3CodeBundle.message("action.LightJet.T3Code.Settings.text"))
}

internal fun openT3Tab(project: Project, threadId: String?, title: String): T3ThreadVirtualFile {
  val manager = FileEditorManager.getInstance(project)
  val existing = manager.openFiles.filterIsInstance<T3ThreadVirtualFile>().firstOrNull { !it.isDraft && it.threadId == threadId }
  val file = existing ?: T3ThreadVirtualFile(threadId, title)
  manager.openFile(file, true, threadId == null)
  return file
}

internal fun selectedT3ThreadEditor(project: Project): T3ThreadEditor? {
  val selected = project.getUserData(LAST_THREAD_EDITOR)
  return selected?.takeIf { it.isValid }
}

private fun isAuthenticated(baseUrl: URI): Boolean = T3Server.isAuthenticated(baseUrl, browserCookies(baseUrl))

private val PAIRING_LOCK = Mutex()

private fun shortcutScript(url: String, key: String): String {
  val modifier = if (SystemInfo.isMac) "metaKey" else "ctrlKey"
  val code = JsonPrimitive("Key${key.uppercase()}")
  // T3 lazy-loads the thread route after the main document loads. Stop when its handler consumes the shortcut.
  return """
    (() => {
      const target = new URL(${JsonPrimitive(url)});
      let attempts = 0;
      let waits = 0;
      // The shortcut needs the thread's project context, which T3 has once the composer renders; earlier it opens a project picker.
      const dispatch = () => {
        if (location.origin !== target.origin || location.pathname !== target.pathname) return;
        if (!document.querySelector('[data-chat-composer-form]')) {
          if (++waits < 100) setTimeout(dispatch, 100);
          return;
        }
        if (waits >= 0) { waits = -1; setTimeout(dispatch, 400); return; }
        const active = document.activeElement;
        if (active?.closest('[data-terminal-owner]')) active.blur();
        const event = new KeyboardEvent('keydown', {
          key: ${JsonPrimitive(key.uppercase())}, code: $code, $modifier: true, shiftKey: true, bubbles: true, cancelable: true
        });
        if (document.dispatchEvent(event) && ++attempts < 10) setTimeout(dispatch, 100);
      };
      dispatch();
    })();
  """.trimIndent()
}

/** The tool window already lists the threads, so the tab folds T3's own thread sidebar once it renders. */
private const val COLLAPSE_SIDEBAR_SCRIPT = """
(() => {
  let tries = 0;
  const timer = setInterval(() => {
    const wrapper = document.querySelector('[data-slot="sidebar-wrapper"]');
    if (wrapper || ++tries > 50) clearInterval(timer);
    if (wrapper && wrapper.getAttribute('data-sidebar-state') === 'expanded') {
      wrapper.querySelector('[data-sidebar="trigger"]')?.click();
    }
  }, 100);
})();
"""

private fun browserCookies(baseUrl: URI): List<Pair<String, String>> = try {
  JBCefBrowserBase.getGlobalJBCefCookieManager().getCookies(baseUrl.toString(), true).get(2, TimeUnit.SECONDS).map { it.name to it.value }
}
catch (e: InterruptedException) {
  Thread.currentThread().interrupt()
  emptyList()
}
catch (_: Exception) {
  emptyList()
}

/**
 * Moves a pairing link onto the server address LightJet uses. A server bound to all interfaces, such as the Windows
 * desktop app, puts its LAN address in the link; pairing there would leave the session cookie on another origin.
 */
private fun onServerOrigin(url: String, baseUrl: URI): String? = try {
  val link = URI(url)
  URI(baseUrl.scheme, null, baseUrl.host, baseUrl.port, link.path, link.query, link.fragment).toString()
}
catch (_: java.net.URISyntaxException) {
  null
}

private fun threadUrl(baseUrl: URI, environmentId: String, threadId: String): String =
  baseUrl.resolve("${encodePathSegment(environmentId)}/${encodePathSegment(threadId)}").toString()

private fun encodePathSegment(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

/** Tells thread lists to reload, so a tab that moved to a new thread gets its title right away. */
internal val T3_THREAD_TAB_REBOUND: Topic<Runnable> = Topic("LightJet T3 thread tab rebound", Runnable::class.java)

internal val T3_CODE_ICON: Icon = IconLoader.getIcon("/icons/t3code.svg", T3ThreadEditor::class.java)

private val LAST_THREAD_EDITOR = Key.create<T3ThreadEditor>("LightJet.T3Code.LastThreadEditor")

private object T3_THREAD_FILE_TYPE : FakeFileType() {
  override fun getName(): String = "T3Thread"

  override fun getDescription(): String = "T3 Code thread"

  override fun getIcon(): Icon = T3_CODE_ICON

  override fun isMyFileType(file: VirtualFile): Boolean = file is T3ThreadVirtualFile
}
