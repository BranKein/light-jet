package com.lightjet.latex.preview

import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.debug
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.ui.jcef.utils.JBCefStreamResourceHandler
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexResources
import com.lightjet.latex.LatexSettings
import com.lightjet.latex.LatexSettingsListener
import kotlinx.serialization.json.JsonPrimitive
import org.cef.misc.IntRef
import org.cef.misc.StringRef
import org.cef.network.CefResponse
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JPanel

private val LOG = logger<LatexPreviewEditor>()
private const val INDEX = "viewer/index.html"

/** The PDF component of a visible preview pane. */
internal class LatexPreviewEditor(private val project: Project, private val main: Path) : Disposable {
  private val service = project.service<LatexPreviewService>()
  private val key = latexPreviewKey(main)
  val component = JPanel(BorderLayout())
  private val banner = EditorNotificationPanel(EditorNotificationPanel.Status.Error).apply { isVisible = false }
  private val browser: JBCefBrowser
  val preferredFocusedComponent get() = browser.component
  private val page = LatexPreviewPage()
  private var theme: LatexPreviewTheme? = null
  @Volatile private var disposed = false

  init {
    component.add(banner, BorderLayout.NORTH)
    browser = createBrowser()
    component.add(browser.component, BorderLayout.CENTER)
    ApplicationManager.getApplication().messageBus.connect(this).apply {
      subscribe(LafManagerListener.TOPIC, LafManagerListener { sendTheme() })
      subscribe(EditorColorsManager.TOPIC, EditorColorsListener { sendTheme() })
      subscribe(LatexSettingsListener.TOPIC, LatexSettingsListener { sendTheme() })
    }
    service.editorOpened(main, this)
  }

  private fun createBrowser(): JBCefBrowser {
    // A native view like the T3 tab: no offscreen copy of every frame.
    val browser = JBCefBrowser.createBuilder().setOffScreenRendering(false).build()
    Disposer.register(this, browser)
    browser.setProperty(JBCefBrowserBase.Properties.NO_CONTEXT_MENU, true)
    // The browser's client disposes the query with the browser.
    val query = JBCefJSQuery.create(browser as JBCefBrowserBase)
    query.addHandler { json ->
      val message = parseLatexViewerMessage(json)
      if (message != null) {
        ApplicationManager.getApplication().invokeLater({ receive(message) }, ModalityState.any()) { disposed }
      }
      null
    }
    // Put the bridge in the served document so module startup cannot race CEF load callbacks.
    val bridge = "<script>window.lightjetBridge = { post: json => { ${query.inject("json")} } };</script>"
    val html = checkNotNull(LatexResources::class.java.getResource("/$INDEX")).readText()
      .replaceFirst("<head>", "<head>$bridge").toByteArray(Charsets.UTF_8)
    val resources = LatexResources(browser)
    resources.addRoute(INDEX) { JBCefStreamResourceHandler(html.inputStream(), "text/html", browser) }
    resources.addRoute("$PDF_ROUTE/$key") { path ->
      val route = parseLatexPdfRoute(path)?.takeIf { it.key == key } ?: return@addRoute null
      // Old versions are gone; the page only asks for the version it was told to show.
      val pdf = service.pdf(main)?.takeIf { it.version == route.version } ?: return@addRoute null
      PdfHandler(pdf.bytes, browser)
    }
    browser.loadURL(LatexResources.url(INDEX))
    return browser
  }

  private fun receive(message: LatexViewerMessage) {
    if (disposed) return
    when (message) {
      LatexViewerMessage.Ready -> {
        page.ready()
        theme = null
        sendTheme()
        pdfChanged()
      }
      is LatexViewerMessage.Rendered -> {
        LOG.debug { "Rendered $main version ${message.version} in ${message.ms} ms" }
        banner.isVisible = false
        page.rendered(message.version, currentVersion())?.let(::execute)
      }
      is LatexViewerMessage.Error -> {
        LOG.debug { "Preview error in $main: ${message.message}" }
        banner.text = LatexBundle.message("preview.error", message.message)
        banner.isVisible = true
        page.failed()?.let(::execute)
      }
      is LatexViewerMessage.DoubleClicked -> project.messageBus.syncPublisher(LatexPreviewListener.TOPIC)
        .pdfDoubleClicked(main, message.page, message.x, message.y, message.word)
    }
  }

  /** Called on the EDT when the service has a new PDF version for this project. */
  fun pdfChanged() {
    val version = page.offer(currentVersion()) ?: return
    execute("show(${JsonPrimitive(LatexResources.url(latexPdfRoute(key, version)))}, $version)")
  }

  /** Called on the EDT. Waits for the page to show the current version. */
  fun scrollTo(target: LatexScrollTarget) {
    page.scroll(target, currentVersion())?.let(::execute)
  }

  private fun execute(target: LatexScrollTarget) = execute(target.call())

  private fun currentVersion(): Long = service.pdf(main)?.version ?: 0

  private fun sendTheme() {
    if (disposed || !page.isReady) return
    val next = LatexPreviewTheme.of(
      dark = !JBColor.isBright(),
      invertInDarkTheme = service<LatexSettings>().getState().invertPdfInDarkTheme,
      background = EditorColorsManager.getInstance().globalScheme.defaultBackground,
    )
    if (next == theme) return
    theme = next
    execute("setTheme(${next.toJson()})")
  }

  private fun execute(call: String) {
    if (disposed || browser.isDisposed) return
    browser.cefBrowser.executeJavaScript("window.lightjetViewer.$call", LatexResources.url(INDEX), 0)
  }

  override fun dispose() {
    disposed = true
    service.editorClosed(main, this)
  }

  private class PdfHandler(private val bytes: ByteArray, parent: Disposable)
    : JBCefStreamResourceHandler(bytes.inputStream(), "application/pdf", parent) {
    override fun getResponseHeaders(response: CefResponse, responseLength: IntRef, redirectUrl: StringRef) {
      super.getResponseHeaders(response, responseLength, redirectUrl)
      responseLength.set(bytes.size)
    }
  }
}
