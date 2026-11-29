package com.lightjet.t3code

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.ui.jcef.JBCefBrowser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.callback.CefMediaAccessCallback
import org.cef.callback.CefMediaAccessCallback.MediaPermissionFlags
import org.cef.handler.CefLoadHandler
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.handler.CefPermissionHandler
import org.cef.network.CefRequest
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.net.URI
import kotlin.time.Duration.Companion.seconds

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

  fun create(parent: Disposable, url: String): JBCefBrowser {
    // Use a native view for drag-and-drop, cursors, and focus like the T3 desktop app.
    val view = JBCefBrowser.createBuilder().setOffScreenRendering(false).setUrl(url).build()
    Disposer.register(parent, view)
    val bridge = T3CodeEditorBridge(project, scope, view, baseUrl, copyMention)
    this.bridge = bridge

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

  private fun isT3Origin(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme == baseUrl.scheme && uri.host == baseUrl.host && uri.port == baseUrl.port
  }

  companion object {
    private val REFRESH_INTERVAL_NANOS = 2.seconds.inWholeNanoseconds
  }
}
