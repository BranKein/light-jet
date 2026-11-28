package com.lightjet.t3code

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.ui.jcef.JBCefBrowser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandler
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.network.CefRequest
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.net.URI
import kotlin.time.Duration.Companion.seconds

internal const val T3_CODE_PAIRED_PROPERTY = "lightjet.t3code.paired"

internal class T3CodeBrowser(
  private val project: com.intellij.openapi.project.Project,
  private val scope: CoroutineScope,
  private val baseUrl: URI,
  private val copyMention: (String) -> Unit,
  private val pageStarted: () -> Unit,
  private val pageLoaded: (Boolean) -> Unit,
) {
  private var lastRefresh = System.nanoTime() - REFRESH_INTERVAL_NANOS
  private var bridge: T3CodeEditorBridge? = null

  fun dropMention(text: String): Boolean = bridge?.dropMention(text) == true

  fun create(parent: Disposable, url: String, addMention: (String) -> Unit): JBCefBrowser {
    val view = JBCefBrowser.createBuilder().setUrl(url).build()
    Disposer.register(parent, view)
    val bridge = T3CodeEditorBridge(project, scope, view, baseUrl, copyMention)
    this.bridge = bridge
    bridge.installFileDrop(addMention)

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
    return view
  }

  companion object {
    private val REFRESH_INTERVAL_NANOS = 2.seconds.inWholeNanoseconds
  }
}
