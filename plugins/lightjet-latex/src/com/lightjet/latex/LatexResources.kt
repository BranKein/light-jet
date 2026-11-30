package com.lightjet.latex

import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.utils.JBCefLocalRequestHandler
import com.intellij.ui.jcef.utils.JBCefStreamResourceHandler
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefResourceHandler
import org.cef.handler.CefResourceRequestHandler
import org.cef.handler.CefResourceRequestHandlerAdapter
import org.cef.misc.BoolRef
import org.cef.network.CefRequest
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

internal class LatexResources(private val browser: JBCefBrowser) : JBCefLocalRequestHandler(PROTOCOL, AUTHORITY) {
  private val routes = CopyOnWriteArrayList<Route>()
  private val resources = object : CefResourceRequestHandlerAdapter() {
    override fun getResourceHandler(browser: CefBrowser?, frame: CefFrame?, request: CefRequest): CefResourceHandler? {
      val path = localPath(request) ?: return null
      // Stay within the plugin resource directories even for percent-encoded paths.
      if (path.split('/').any { it == "." || it == ".." } || '\\' in path) return null
      for (route in routes) {
        if (path == route.prefix || path.startsWith(route.prefix + "/")) {
          route.handler(path)?.let { return it }
        }
      }
      if (!path.startsWith("math/") && !path.startsWith("viewer/")) return null
      val mime = when (path.substringAfterLast('.')) {
        "html" -> "text/html"
        "js", "mjs" -> "text/javascript"
        "css" -> "text/css"
        "woff2" -> "font/woff2"
        "json" -> "application/json"
        "bcmap" -> "application/octet-stream"
        else -> return null
      }
      return LatexResources::class.java.getResourceAsStream("/$path")?.let {
        JBCefStreamResourceHandler(it, mime, this@LatexResources.browser)
      }
    }
  }

  init {
    browser.jbCefClient.addRequestHandler(this, browser.cefBrowser)
  }

  /** Routes get the full decoded path, without its leading slash or query, on the CEF IO thread. */
  fun addRoute(prefix: String, handler: (path: String) -> CefResourceHandler?) {
    routes.add(0, Route(prefix.trim('/'), handler))
  }

  override fun getResourceRequestHandler(
    browser: CefBrowser?,
    frame: CefFrame?,
    request: CefRequest?,
    isNavigation: Boolean,
    isDownload: Boolean,
    requestInitiator: String?,
    disableDefaultHandling: BoolRef?,
  ): CefResourceRequestHandler {
    if (request != null && localPath(request) != null) disableDefaultHandling?.set(true)
    return resources
  }

  private data class Route(val prefix: String, val handler: (String) -> CefResourceHandler?)

  companion object {
    // Chromium recognizes HTTPS as a standard origin for ES module and font requests.
    private const val PROTOCOL = "https"
    private const val AUTHORITY = "lightjet-latex.local"

    fun url(path: String): String = "$PROTOCOL://$AUTHORITY/${path.trimStart('/')}"

    private fun localPath(request: CefRequest): String? {
      val uri = runCatching { URI(request.url) }.getOrNull() ?: return null
      return uri.path?.trimStart('/')?.takeIf { uri.scheme == PROTOCOL && uri.rawAuthority == AUTHORITY }
    }
  }
}
