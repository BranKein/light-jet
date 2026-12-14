package com.lightjet.t3code

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.callback.CefMediaAccessCallback
import org.cef.callback.CefMediaAccessCallback.MediaPermissionFlags
import org.cef.handler.CefDisplayHandlerAdapter
import org.cef.handler.CefFocusHandler
import org.cef.handler.CefFocusHandlerAdapter
import org.cef.handler.CefLifeSpanHandlerAdapter
import org.cef.handler.CefLoadHandler
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.handler.CefPermissionHandler
import org.cef.handler.CefRequestHandlerAdapter
import org.cef.network.CefRequest
import java.awt.Cursor
import java.awt.KeyboardFocusManager
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.time.Duration.Companion.seconds

internal class T3CodeBrowser(
  private val project: com.intellij.openapi.project.Project,
  private val scope: CoroutineScope,
  private val baseUrl: URI,
  private val copyMention: (String) -> Unit,
  private val pageStarted: () -> Unit,
  private val pageLoaded: (Boolean) -> Unit,
  private val addressChanged: (String) -> Unit = {},
  private val label: () -> String = { "" },
) {
  private var lastRefresh = System.nanoTime() - REFRESH_INTERVAL_NANOS
  private var bridge: T3CodeEditorBridge? = null

  fun dropMention(text: String): Boolean = bridge?.dropMention(text) == true

  fun create(parent: Disposable, url: String): JBCefBrowser {
    // Use a native view for drag-and-drop, cursors, and focus like the T3 desktop app.
    val view = JBCefBrowser.createBuilder().setOffScreenRendering(false).setUrl(url).build()
    Disposer.register(parent, view)
    val bridge = T3CodeEditorBridge(project, scope, view, baseUrl, copyMention)
    this.bridge = bridge
    // The browser client disposes the query when the editor closes.
    val terminalQuery = JBCefJSQuery.create(view as JBCefBrowserBase)
    val terminalRequest = UUID.randomUUID().toString()
    // A forced quit can leave T3's IndexedDB stuck, so the page never boots. Clear it once and reload.
    val storageQuery = JBCefJSQuery.create(view as JBCefBrowserBase)
    var storageCleared = false
    storageQuery.addHandler { result ->
      if (result == "stuck" && !storageCleared && !view.isDisposed) {
        storageCleared = true
        clearStuckStorage(view.cefBrowser)
      }
      null
    }
    // Two T3 tabs sometimes pull focus back and forth. These logs show who asks for focus.
    val focusQuery = JBCefJSQuery.create(view as JBCefBrowserBase)
    val focusRequest = UUID.randomUUID().toString()
    terminalQuery.addHandler { request ->
      if (request == terminalRequest) {
        scope.launch { ToolWindowManager.getInstance(project).getToolWindow("Terminal")?.activate(null) }
      }
      null
    }

    // The default load handler logs failed URLs. A failed pairing navigation can contain a token.
    val client = view.jbCefClient.cefClient
    client.removeLoadHandler()
    client.addLoadHandler(object : CefLoadHandlerAdapter() {
      override fun onLoadStart(browser: CefBrowser, frame: CefFrame, transitionType: CefRequest.TransitionType) {
        if (frame.isMain) scope.launch { pageStarted() }
      }

      override fun onLoadEnd(browser: CefBrowser, frame: CefFrame, httpStatusCode: Int) {
        if (!frame.isMain) return
        val success = httpStatusCode in 200..399
        if (success) {
          bridge.installFileLinks(frame)
          val url = frame.url
          if (url != null && isT3Origin(url) && !terminalQuery.isDisposed) {
            frame.executeJavaScript(terminalButtonScript(terminalQuery.inject("'$terminalRequest'")), url, 0)
          }
          if (url != null && isT3Origin(url) && !focusQuery.isDisposed) {
            frame.executeJavaScript(focusProbeScript(focusQuery.inject("'$focusRequest|' + report")), url, 0)
          }
          if (url != null && isT3Origin(url) && !storageCleared && !storageQuery.isDisposed) {
            frame.executeJavaScript(storageProbeScript(storageQuery.inject("'stuck'")), url, 0)
          }
        }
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
    // Like the T3 desktop app, web links open in the default browser instead of a CEF window or this view.
    view.jbCefClient.addLifeSpanHandler(object : CefLifeSpanHandlerAdapter() {
      override fun onBeforePopup(browser: CefBrowser, frame: CefFrame, targetUrl: String?, targetFrameName: String?): Boolean {
        if (targetUrl != null && isWebLink(targetUrl)) BrowserUtil.browse(targetUrl)
        return true
      }
    }, view.cefBrowser)
    view.jbCefClient.addRequestHandler(object : CefRequestHandlerAdapter() {
      override fun onBeforeBrowse(browser: CefBrowser, frame: CefFrame, request: CefRequest, userGesture: Boolean, isRedirect: Boolean): Boolean {
        val url = request.url ?: return false
        if (!frame.isMain || !userGesture || isRedirect || isT3Origin(url) || !isWebLink(url)) return false
        BrowserUtil.browse(url)
        return true
      }
    }, view.cefBrowser)
    // Voice input in T3 needs the microphone. Grant audio capture only to the T3 page itself.
    view.jbCefClient.addPermissionHandler(object : CefPermissionHandler {
      override fun onRequestMediaAccessPermission(
        browser: CefBrowser,
        frame: CefFrame,
        requestingUrl: String,
        requestedPermissions: Int,
        callback: CefMediaAccessCallback,
      ): Boolean {
        if (!isT3Origin(requestingUrl)) return false
        callback.Continue(requestedPermissions and MediaPermissionFlags.DEVICE_AUDIO_CAPTURE)
        return true
      }
    }, view.cefBrowser)
    view.jbCefClient.addDisplayHandler(object : CefDisplayHandlerAdapter() {
      // Fires for in-page navigations too, e.g. when a draft becomes a real thread.
      override fun onAddressChange(browser: CefBrowser, frame: CefFrame, url: String) {
        if (frame.isMain) scope.launch { addressChanged(url) }
      }

      override fun onCursorChange(browser: CefBrowser, cursorType: Int): Boolean {
        val updateCursor = Runnable {
          if (!view.isDisposed) {
            browser.uiComponent.cursor = runCatching { Cursor(cursorType) }.getOrElse { Cursor.getDefaultCursor() }
          }
        }
        if (SwingUtilities.isEventDispatchThread()) updateCursor.run()
        else SwingUtilities.invokeLater(updateCursor)
        return false
      }
    }, view.cefBrowser)
    installFocusDiagnostics(view, focusQuery, focusRequest)
    view.cefBrowser.uiComponent.addFocusListener(object : FocusAdapter() {
      override fun focusLost(e: FocusEvent) {
        val now = System.nanoTime()
        if (now - lastRefresh >= REFRESH_INTERVAL_NANOS) {
          lastRefresh = now
          VirtualFileManager.getInstance().asyncRefresh(null)
        }
      }
    })
    return view
  }

  private fun installFocusDiagnostics(view: JBCefBrowser, focusQuery: JBCefJSQuery, focusRequest: String) {
    val id = Integer.toHexString(System.identityHashCode(view))
    fun tag() = "[focus ${label()} #$id]"
    fun awtOwner(): String = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.let { "${it.javaClass.name}@${Integer.toHexString(System.identityHashCode(it))}" } ?: "none"
    val recent = ArrayDeque<Long>()
    fun noteGain(source: String) {
      val now = System.nanoTime()
      recent.addLast(now)
      while (recent.isNotEmpty() && now - recent.first() > LOOP_WINDOW_NANOS) recent.removeFirst()
      if (recent.size >= LOOP_THRESHOLD) {
        LOG.warn("${tag()} focus gained ${recent.size} times within ${LOOP_WINDOW_NANOS / 1_000_000} ms (last: $source); likely a focus tug-of-war", Throwable("focus gain trace"))
      }
    }
    focusQuery.addHandler { message ->
      val prefix = "$focusRequest|"
      if (message.startsWith(prefix)) LOG.info("${tag()} page ${message.removePrefix(prefix)}")
      null
    }
    view.jbCefClient.addFocusHandler(object : CefFocusHandlerAdapter() {
      override fun onSetFocus(browser: CefBrowser, source: CefFocusHandler.FocusSource): Boolean {
        LOG.info("${tag()} CEF onSetFocus source=$source hasFocus=${browser.uiComponent.hasFocus()} awtOwner=${awtOwner()}")
        return false
      }

      override fun onGotFocus(browser: CefBrowser) {
        LOG.info("${tag()} CEF onGotFocus awtOwner=${awtOwner()}")
      }

      override fun onTakeFocus(browser: CefBrowser, next: Boolean) {
        LOG.info("${tag()} CEF onTakeFocus next=$next awtOwner=${awtOwner()}")
      }
    }, view.cefBrowser)
    view.cefBrowser.uiComponent.addFocusListener(object : FocusAdapter() {
      override fun focusGained(e: FocusEvent) {
        val from = e.oppositeComponent?.let { "${it.javaClass.name}@${Integer.toHexString(System.identityHashCode(it))}" } ?: "none"
        LOG.info("${tag()} AWT focusGained temporary=${e.isTemporary} from=$from cause=${e.cause}")
        noteGain("AWT focusGained")
      }

      override fun focusLost(e: FocusEvent) {
        val to = e.oppositeComponent?.let { "${it.javaClass.name}@${Integer.toHexString(System.identityHashCode(it))}" } ?: "none"
        LOG.info("${tag()} AWT focusLost temporary=${e.isTemporary} to=$to cause=${e.cause}")
      }
    })
  }

  private fun clearStuckStorage(browser: CefBrowser) {
    LOG.warn("T3 page storage did not respond; clearing its IndexedDB and reloading")
    val params = buildJsonObject {
      put("origin", "${baseUrl.scheme}://${baseUrl.host}:${baseUrl.port}")
      put("storageTypes", "indexeddb")
    }
    val devTools = browser.devToolsClient ?: return
    devTools.executeDevToolsMethod("Storage.clearDataForOrigin", params.toString())
      .orTimeout(5, TimeUnit.SECONDS)
      .whenComplete { _, error ->
        if (error != null) LOG.warn("Could not clear T3 page storage", error)
        browser.reloadIgnoreCache()
      }
  }

  private fun isT3Origin(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme == baseUrl.scheme && uri.host == baseUrl.host && uri.port == baseUrl.port
  }

  private fun isWebLink(url: String): Boolean = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

  companion object {
    private val REFRESH_INTERVAL_NANOS = 2.seconds.inWholeNanoseconds
    private val LOG = logger<T3CodeBrowser>()
    private val LOOP_WINDOW_NANOS = 2.seconds.inWholeNanoseconds
    private const val LOOP_THRESHOLD = 6
  }
}

// Reports what T3's own page does with focus: window focus/blur and which element receives it.
private fun focusProbeScript(send: String): String = """
  (() => {
    if (window.lightJetFocusProbeInstalled) return;
    window.lightJetFocusProbeInstalled = true;
    const describe = el => el ? el.tagName + (el.getAttribute && el.getAttribute('data-testid') ? '[' + el.getAttribute('data-testid') + ']' : '') + (el.className && typeof el.className === 'string' ? '.' + el.className.split(' ')[0] : '') : 'none';
    const post = text => { const report = text; $send; };
    window.addEventListener('focus', () => post('window focus, active=' + describe(document.activeElement) + ' hasFocus=' + document.hasFocus()), true);
    window.addEventListener('blur', () => post('window blur'));
    document.addEventListener('focusin', e => post('focusin ' + describe(e.target) + ' trusted=' + e.isTrusted), true);
    document.addEventListener('visibilitychange', () => post('visibility ' + document.visibilityState));
  })();
""".trimIndent()

private fun terminalButtonScript(openTerminal: String): String = """
  (() => {
    if (window.lightJetTerminalButtonInstalled) return;
    window.lightJetTerminalButtonInstalled = true;
    const selector = '[data-panel-layout-controls] button[aria-label^="Toggle terminal drawer"]';
    const intercept = event => {
      if (!(event.target instanceof Element) || !event.target.closest(selector)) return;
      event.preventDefault();
      event.stopPropagation();
      if (event.type === 'click') {
        event.stopImmediatePropagation();
        $openTerminal
      }
    };
    document.addEventListener('pointerdown', intercept, true);
    document.addEventListener('click', intercept, true);
  })();
""".trimIndent()

// T3 opens this database while it boots. When the open never settles, the page stays on an empty screen.
private fun storageProbeScript(reportStuck: String): String = """
  (() => {
    if (window.lightJetStorageProbeStarted) return;
    window.lightJetStorageProbeStarted = true;
    let settled = false;
    const request = indexedDB.open('t3code:connection-runtime');
    request.onsuccess = () => { settled = true; request.result.close(); };
    request.onerror = () => { settled = true; };
    request.onblocked = () => { settled = true; };
    // A missing database is fine; T3 creates it with its own version.
    request.onupgradeneeded = () => { settled = true; request.transaction.abort(); };
    setTimeout(() => { if (!settled) { $reportStuck } }, 10000);
  })();
""".trimIndent()
