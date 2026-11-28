package com.lightjet.t3code

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandler
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.network.CefRequest
import org.jetbrains.annotations.Nls
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.datatransfer.StringSelection
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.net.URI
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import kotlin.time.Duration.Companion.seconds

internal class T3CodePanel(private val project: Project) : JPanel(BorderLayout()), Disposable, UiDataProvider {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
  private val jcefSupported = JBCefApp.isSupported()
  private val body = JPanel(BorderLayout())
  private val status = JLabel()
  private val openButton = JButton(T3CodeBundle.message("button.open.app"))
  private var state: T3Server.State? = null
  private var browser: JBCefBrowser? = null
  private var editorBridge: T3CodeEditorBridge? = null
  private var pageReady: Boolean? = null
  private val pendingMentions = ArrayList<String>()
  private var operation: Job? = null
  private var pairing = false
  private var lastRefresh = System.nanoTime() - REFRESH_INTERVAL_NANOS

  val canReload: Boolean get() = jcefSupported && operation?.isActive != true && !pairing
  val canPair: Boolean get() = canReload && browser != null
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

    if (jcefSupported) reload()
    else showStatus(T3CodeBundle.message("status.jcef.unavailable"))
  }

  fun preferredFocusComponent(): JComponent? = browser?.component ?: openButton.takeIf { it.isShowing }

  override fun uiDataSnapshot(sink: DataSink) {
    sink[DATA_KEY] = this
  }

  fun reload() {
    val currentBrowser = browser
    if (currentBrowser != null) {
      showProjectStatus()
      pageReady = null
      currentBrowser.cefBrowser.reload()
    }
    else {
      showStatus(T3CodeBundle.message("status.checking"))
      operation = scope.launch { showState(discover()) }
    }
  }

  fun openApp() {
    if (!canOpenApp) return
    val waitForServer = state == T3Server.State.NotRunning && jcefSupported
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
    val currentBrowser = browser ?: return
    operation = scope.launch {
      val pairingUrl = withContext(Dispatchers.IO) { T3Cli.pairingUrl() }
      if (pairingUrl == null) {
        showStatus(T3CodeBundle.message("status.pairing.failed"))
      }
      else {
        pairing = true
        pageReady = null
        showStatus(T3CodeBundle.message("status.checking"))
        // JBCefBrowser.loadURL logs the complete URL at debug level.
        currentBrowser.cefBrowser.loadURL(pairingUrl)
      }
    }
  }

  fun addMention(text: String) {
    pendingMentions.add(text)
    deliverMentions()
  }

  private fun deliverMentions() {
    if (pendingMentions.isEmpty()) return
    if (jcefSupported && (state == null || state is T3Server.State.Ready && pageReady == null)) return
    val mention = pendingMentions.joinToString(" ")
    pendingMentions.clear()
    if (pageReady != true || editorBridge?.dropMention(mention) != true) copyMention(mention)
  }

  private fun copyMention(text: String) {
    CopyPasteManager.getInstance().setContents(StringSelection(text))
    ToolWindowManager.getInstance(project)
      .notifyByBalloon(T3_CODE_TOOL_WINDOW_ID, MessageType.INFO, T3CodeBundle.message("status.mention.copied"))
  }

  private suspend fun discover(): T3Server.State = runInterruptible(Dispatchers.IO) { T3Server.discover() }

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
        val needsPairing = !PropertiesComponent.getInstance().isTrueValue(PAIRED_PROPERTY)
        val pairingUrl = if (needsPairing) withContext(Dispatchers.IO) { T3Cli.pairingUrl() } else null
        pairing = pairingUrl != null
        showBrowser(pairingUrl ?: newState.baseUrl.toString(), newState.baseUrl)
        if (needsPairing && pairingUrl == null) showStatus(T3CodeBundle.message("status.pairing.failed"))
        else showProjectStatus()
      }
    }
    deliverMentions()
  }

  private fun showBrowser(url: String, baseUrl: URI) {
    val view = JBCefBrowser.createBuilder().setUrl(url).build()
    Disposer.register(this, view)
    browser = view
    val bridge = T3CodeEditorBridge(project, scope, view, baseUrl, ::copyMention)
    editorBridge = bridge
    bridge.installFileDrop(::addMention)

    // The default load handler logs failed URLs. Use a handler on this browser's private client
    // that reports only the outcome, since a failed navigation can contain a pairing token.
    val client = view.jbCefClient.cefClient
    client.removeLoadHandler()
    client.addLoadHandler(object : CefLoadHandlerAdapter() {
      override fun onLoadStart(browser: CefBrowser, frame: CefFrame, transitionType: CefRequest.TransitionType) {
        if (frame.isMain) scope.launch { pageReady = null }
      }

      override fun onLoadEnd(browser: CefBrowser, frame: CefFrame, httpStatusCode: Int) {
        if (!frame.isMain) return
        val success = httpStatusCode in 200..399
        if (success) bridge.installFileLinks(frame)
        scope.launch { pageLoaded(success) }
      }

      override fun onLoadError(
        browser: CefBrowser,
        frame: CefFrame,
        errorCode: CefLoadHandler.ErrorCode,
        errorText: String,
        failedUrl: String,
      ) {
        if (frame.isMain && errorCode != CefLoadHandler.ErrorCode.ERR_ABORTED) scope.launch { pageLoaded(false) }
      }
    })

    view.cefBrowser.uiComponent.addFocusListener(object : FocusAdapter() {
      override fun focusLost(e: FocusEvent) {
        val now = System.nanoTime()
        if (now - lastRefresh >= REFRESH_INTERVAL_NANOS) {
          lastRefresh = now
          VirtualFileManager.getInstance().asyncRefresh(null)
        }
      }
    })
    body.removeAll()
    body.add(view.component, BorderLayout.CENTER)
    body.revalidate()
    body.repaint()
  }

  private fun pageLoaded(success: Boolean) {
    pageReady = success
    if (pairing) {
      pairing = false
      if (success) {
        PropertiesComponent.getInstance().setValue(PAIRED_PROPERTY, true)
        showProjectStatus()
      }
      else {
        LOG.warn("pairing failed")
        showStatus(T3CodeBundle.message("status.pairing.failed"))
      }
    }
    else if (!success) showStatus(T3CodeBundle.message("status.load.failed"))
    deliverMentions()
  }

  private fun showProjectStatus() {
    val failed = project.getUserData(PROJECT_ADDED) == false
    showStatus(if (failed) T3CodeBundle.message("status.project.add.failed") else null)
  }

  private fun showStatus(@Nls message: String?, offerLaunch: Boolean = false) {
    status.text = message
    status.isVisible = message != null
    if (browser == null) {
      body.removeAll()
      if (offerLaunch) {
        val buttons = JPanel(FlowLayout(FlowLayout.LEADING))
        buttons.add(openButton)
        body.add(buttons, BorderLayout.NORTH)
      }
      body.revalidate()
      body.repaint()
    }
  }

  override fun dispose() {
    scope.cancel()
  }

  companion object {
    val DATA_KEY: DataKey<T3CodePanel> = DataKey.create("LightJet.T3Code.Panel")
    private val LOG = logger<T3CodePanel>()
    private val PROJECT_ADDED = Key.create<Boolean>("LightJet.T3Code.ProjectAdded")
    private const val PAIRED_PROPERTY = "lightjet.t3code.paired"
    private val REFRESH_INTERVAL_NANOS = 2.seconds.inWholeNanoseconds
  }
}
