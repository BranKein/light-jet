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
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.ui.jcef.utils.JBCefStreamResourceHandler
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexCompileListener
import com.lightjet.latex.LatexCompileService
import com.lightjet.latex.LatexDiagnostics
import com.lightjet.latex.LatexDiagnosticsListener
import com.lightjet.latex.LatexProjectsService
import com.lightjet.latex.LatexResources
import com.lightjet.latex.LatexSettings
import com.lightjet.latex.LatexSettingsListener
import com.lightjet.latex.LatexLiveSource
import com.lightjet.latex.liveRenderingEnabled
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.cef.misc.IntRef
import org.cef.misc.StringRef
import org.cef.network.CefResponse
import java.awt.BorderLayout
import java.awt.event.HierarchyEvent
import java.nio.file.Path
import javax.swing.JPanel

private val LOG = logger<LatexPreviewEditor>()
private const val INDEX = "viewer/index.html"

/** The PDF component of a visible preview pane of [source], which belongs to the LaTeX project of [main]. */
internal class LatexPreviewEditor(private val project: Project, main: Path, private val source: VirtualFile) : Disposable {
  private val main: Path = main.toAbsolutePath().normalize()
  private val service = project.service<LatexPreviewService>()
  private val compiler = project.service<LatexCompileService>()
  private val key = latexPreviewKey(main)
  val component = JPanel(BorderLayout())
  private val banner = EditorNotificationPanel(EditorNotificationPanel.Status.Error).apply { isVisible = false }
  private val browser: JBCefBrowser
  val preferredFocusedComponent get() = browser.component
  private val page = LatexPreviewPage()
  private var theme: LatexPreviewTheme? = null
  private var logsRequested = false
  // The Live state last sent to the page, or null before the page is ready.
  private var liveSent: Boolean? = null
  private var liveVersion = 0L
  // The last Live sources sent, newest last, to map a double-click in a page that still shows an older one.
  private val liveSources = ArrayDeque<Pair<Long, LatexLiveSource>>()
  private var view = "pdf"
  @Volatile private var disposed = false

  init {
    component.add(banner, BorderLayout.NORTH)
    browser = createBrowser()
    component.add(browser.component, BorderLayout.CENTER)
    ApplicationManager.getApplication().messageBus.connect(this).apply {
      subscribe(LafManagerListener.TOPIC, LafManagerListener { sendTheme() })
      subscribe(EditorColorsManager.TOPIC, EditorColorsListener { sendTheme() })
      subscribe(LatexSettingsListener.TOPIC, LatexSettingsListener {
        sendTheme()
        sendCompileState()
        sendLiveState()
      })
    }
    project.messageBus.connect(this).apply {
      subscribe(LatexCompileListener.TOPIC, object : LatexCompileListener {
        override fun compilingChanged(main: Path) {
          if (main == this@LatexPreviewEditor.main) {
            ApplicationManager.getApplication().invokeLater({ sendCompileState() }, ModalityState.any()) { disposed }
          }
        }
      })
      subscribe(LatexDiagnosticsListener.TOPIC, LatexDiagnosticsListener { if (it == main) sendLog() })
    }
    // A hidden pane gets no Live source, so catch up when it shows again.
    component.addHierarchyListener { event ->
      if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && component.isShowing) service.updateLiveSource(main)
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
        view = "pdf"
        theme = null
        execute("setLabels(${latexViewerLabelsJson()})")
        sendTheme()
        latexZoomJson(settings().previewZoom)?.let { execute("setZoom($it)") }
        sendCompileState()
        sendLog()
        liveSent = null
        sendLiveState()
        if (logsRequested) execute("showLogs(true)")
        logsRequested = false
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
      // Like the Compile LaTeX action: save the edited file without a second compile on save.
      LatexViewerMessage.Recompile -> project.service<LatexProjectsService>()
        .compileManually(source.toNioPath(), FileDocumentManager.getInstance().getCachedDocument(source), main)
      LatexViewerMessage.StopCompile -> compiler.cancel(main)
      LatexViewerMessage.Download -> service.download(main)
      is LatexViewerMessage.SetCompileOnSave -> updateSettings { it.compileOnSave = message.value }
      is LatexViewerMessage.SetInvertPages -> updateSettings { it.invertPdfInDarkTheme = message.value }
      is LatexViewerMessage.OpenSource -> service.openSource(message.file, message.line)
      is LatexViewerMessage.ZoomChanged -> settings().previewZoom = message.zoom
      is LatexViewerMessage.ShowLive -> execute("showLive(${message.value})")
      is LatexViewerMessage.ViewChanged -> view = message.view
      is LatexViewerMessage.LiveDoubleClicked -> {
        if (!service<LatexSettings>().state.syncOnDoubleClick) return
        val origin = liveSources.lastOrNull { it.first == message.version }?.second?.origin(message.line) ?: return
        service.openSource(origin.file.toString(), origin.line, if (origin.line == message.line) message.column else 1)
      }
    }
  }

  /** Called on the EDT. */
  fun showLogs() {
    if (page.isReady) execute("showLogs(true)") else logsRequested = true
  }

  /** Called on the EDT. Whether this pane shows a ready page that takes Live sources. */
  fun wantsLiveSource(): Boolean = !disposed && page.isReady && component.isShowing && liveRenderingEnabled()

  /** Called on the EDT with the source from [LatexPreviewService.updateLiveSource]. */
  fun setLiveSource(source: LatexLiveSource) {
    val json = buildJsonObject {
      put("text", source.text)
      put("version", ++liveVersion)
    }
    liveSources.addLast(liveVersion to source)
    if (liveSources.size > 4) liveSources.removeFirst()
    execute("setLiveSource($json)")
  }

  /** Called on the EDT. Whether this pane shows the Live view. */
  fun isShowingLive(): Boolean = !disposed && page.isReady && view == "live" && component.isShowing

  /** Called on the EDT. Scrolls the Live view to the 1-based [line] of [file]. */
  fun scrollLiveTo(file: Path, line: Int) {
    val target = liveSources.lastOrNull()?.second?.lineOf(file, line) ?: return
    execute("scrollLiveTo($target)")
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

  private fun settings(): LatexSettings.SettingsState = service<LatexSettings>().state

  private fun updateSettings(update: (LatexSettings.SettingsState) -> Unit) {
    update(settings())
    // Other previews and this one pick the new values up from the listener.
    ApplicationManager.getApplication().messageBus.syncPublisher(LatexSettingsListener.TOPIC).settingsChanged()
  }

  private fun sendCompileState() {
    if (disposed || !page.isReady) return
    val state = buildJsonObject {
      put("compiling", compiler.isCompiling(main))
      put("compileOnSave", settings().compileOnSave)
    }
    execute("setCompileState($state)")
  }

  /** Opens the Live view with a fresh source when live rendering turns on, and returns to the PDF when it turns off. */
  private fun sendLiveState() {
    if (disposed || !page.isReady) return
    val enabled = liveRenderingEnabled()
    if (enabled == liveSent) return
    liveSent = enabled
    execute("setLiveAvailable($enabled)")
    execute("showLive($enabled)")
    if (enabled) service.updateLiveSource(main)
  }

  private fun sendLog() {
    if (disposed || !page.isReady) return
    val report = project.service<LatexDiagnostics>().report(main)
    val raw = compiler.recentLog(main)?.text()
    if (report == null && raw == null) return
    val entries = report?.let { latexLogEntries(it.result, it.problems) }.orEmpty()
    execute("setLog(${latexLogJson(entries, raw.orEmpty())})")
  }

  private fun sendTheme() {
    if (disposed || !page.isReady) return
    val next = LatexPreviewTheme.of(
      dark = !JBColor.isBright(),
      invertInDarkTheme = settings().invertPdfInDarkTheme,
      background = EditorColorsManager.getInstance().globalScheme.defaultBackground,
      foreground = UIUtil.getLabelForeground(),
      accent = JBUI.CurrentTheme.Focus.focusColor(),
      fontFamily = UIUtil.getLabelFont().family,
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

  internal class PdfHandler(private val bytes: ByteArray, parent: Disposable)
    : JBCefStreamResourceHandler(bytes.inputStream(), "application/pdf", parent) {
    override fun getResponseHeaders(response: CefResponse, responseLength: IntRef, redirectUrl: StringRef) {
      super.getResponseHeaders(response, responseLength, redirectUrl)
      responseLength.set(bytes.size)
    }
  }
}
