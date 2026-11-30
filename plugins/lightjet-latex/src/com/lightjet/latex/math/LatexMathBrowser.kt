package com.lightjet.latex.math

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ColorUtil
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.ui.jcef.utils.JBCefStreamResourceHandler
import com.intellij.ui.scale.JBUIScale
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexResources
import com.lightjet.latex.LatexSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal data class LatexFormula(val tex: String, val display: Boolean)

internal data class LatexMathError(val message: String, val start: Int, val end: Int)

@Service(Service.Level.APP)
internal class LatexMathBrowser(private val scope: CoroutineScope) : Disposable {
  private val editors = mutableMapOf<Editor, OpenEditor>()
  private var session: BrowserSession? = null
  private var activePopup: LatexMathPopup? = null

  init {
    ApplicationManager.getApplication().messageBus.connect(this).subscribe(
      EditorColorsManager.TOPIC,
      EditorColorsListener {
        scope.launch(Dispatchers.EDT) {
          session?.updateTheme(activePopup?.editor?.colorsScheme ?: EditorColorsManager.getInstance().globalScheme)
          activePopup?.schedule()
        }
      },
    )
  }

  fun editorOpened(editor: Editor, file: VirtualFile) {
    val entry = OpenEditor(file)
    editors[editor] = entry
    if (service<LatexSettings>().getState().mathPreview) attach(editor, entry)
  }

  fun editorClosed(editor: Editor) {
    editors.remove(editor)?.let(::detach)
    if (editors.isEmpty()) closeBrowser()
  }

  fun settingChanged(enabled: Boolean) {
    if (enabled) {
      editors.forEach(::attach)
    }
    else {
      editors.values.forEach(::detach)
      closeBrowser()
    }
  }

  private fun attach(editor: Editor, entry: OpenEditor) {
    if (entry.lifetime != null || !JBCefApp.isSupported() || !JBCefApp.isOffScreenRenderingModeEnabled()) return
    val lifetime = Disposer.newDisposable("LaTeX math editor")
    entry.lifetime = lifetime
    val diagnostics = LatexMathDiagnostics(this, scope, editor, entry.file, lifetime)
    LatexMathPopup(this, scope, editor, entry.file, diagnostics::caretLookup, lifetime)
  }

  private fun detach(entry: OpenEditor) {
    entry.lifetime?.let(Disposer::dispose)
    entry.lifetime = null
  }

  private fun browser(): BrowserSession = session ?: BrowserSession(scope).also { session = it }

  private fun closeBrowser() {
    session?.let(Disposer::dispose)
    session = null
  }

  suspend fun render(popup: LatexMathPopup, region: LatexMathRegion, formula: LatexFormula, macros: Map<String, String>) {
    if (activePopup !== popup) {
      activePopup?.hide()
      activePopup = popup
    }
    val browser = browser()
    browser.render(popup, region.start, formula, macros)
  }

  fun hidden(popup: LatexMathPopup) {
    if (activePopup !== popup) return
    activePopup = null
    session?.clearRenderOwner()
  }

  fun isVisible(editor: Editor): Boolean = activePopup?.let { it.editor === editor && it.isVisible } == true

  fun dismiss(editor: Editor): Boolean {
    val popup = activePopup?.takeIf { it.editor === editor && it.isVisible } ?: return false
    popup.hide()
    return true
  }

  suspend fun check(formulas: List<LatexFormula>, macros: Map<String, String>): List<LatexMathError?>? =
    browser().check(formulas, macros)

  override fun dispose() {
    editors.values.forEach(::detach)
    editors.clear()
    closeBrowser()
  }

  private class OpenEditor(val file: VirtualFile, var lifetime: Disposable? = null)

  private class BrowserSession(private val scope: CoroutineScope) : Disposable {
    private val browser = JBCefBrowser.createBuilder()
      .setOffScreenRendering(true)
      .setMouseWheelEventEnable(false)
      .build()
    private val ready = CompletableDeferred<Unit>()
    private val requests = mutableMapOf<Long, CompletableDeferred<JsonObject>>()
    private var nextId = 0L
    private var renderOwner: LatexMathPopup? = null
    private var renderStart = -1
    private var currentMacros: Map<String, String>? = null
    private var theme: Theme = Theme.from(EditorColorsManager.getInstance().globalScheme)

    init {
      Disposer.register(this, browser)
      browser.setProperty(JBCefBrowserBase.Properties.NO_CONTEXT_MENU, true)
      browser.component.isFocusable = false
      browser.cefBrowser.uiComponent.isFocusable = false

      val query = JBCefJSQuery.create(browser as JBCefBrowserBase)
      query.addHandler { message ->
        scope.launch {
          val reply = runCatching { Json.parseToJsonElement(message) as? JsonObject }.getOrNull()
          if (reply != null) withContext(Dispatchers.EDT) { receive(reply) }
        }
        null
      }
      // Include the bridge in the served document so module startup cannot race CEF load callbacks.
      val bridge = "<script>window.lightjetBridge = { post: json => { ${query.inject("json")} } };</script>"
      val index = "math/index.html"
      val html = checkNotNull(LatexResources::class.java.getResource("/$index")).readText()
        .replaceFirst("<head>", "<head>$bridge").toByteArray(Charsets.UTF_8)
      LatexResources(browser).addRoute(index) {
        JBCefStreamResourceHandler(html.inputStream(), "text/html", browser)
      }
      browser.loadURL(LatexResources.url(index))
      browser.createImmediately()
    }

    fun updateTheme(scheme: EditorColorsScheme) {
      val next = Theme.from(scheme)
      if (theme == next) return
      theme = next
      if (ready.isCompleted && !browser.isDisposed) sendTheme()
    }

    fun clearRenderOwner() {
      renderOwner = null
    }

    suspend fun render(popup: LatexMathPopup, start: Int, formula: LatexFormula, macros: Map<String, String>) {
      if (!awaitReady()) return
      updateTheme(popup.editor.colorsScheme)
      if (renderOwner !== popup || renderStart != start) {
        renderOwner = popup
        renderStart = start
        execute("render(${++nextId}, \"\", false)")
      }
      val reply = request { id ->
        setMacros(macros)
        execute("render($id, ${JsonPrimitive(formula.tex)}, ${formula.display})")
      } ?: return
      val width = reply.field("width")?.intOrNull ?: return
      val height = reply.field("height")?.intOrNull ?: return
      popup.show(browser.component, width, height)
    }

    suspend fun check(formulas: List<LatexFormula>, macros: Map<String, String>): List<LatexMathError?>? {
      if (!awaitReady()) return null
      val items = JsonArray(formulas.mapIndexed { index, formula ->
        buildJsonObject {
          put("id", index)
          put("tex", formula.tex)
          put("display", formula.display)
        }
      })
      val reply = request { id ->
        setMacros(macros)
        execute("check($id, $items)")
      } ?: return null
      val results = reply["results"] as? JsonArray ?: return null
      if (results.size != formulas.size) return null
      return results.mapIndexed { index, item ->
        val result = item as? JsonObject ?: return null
        if (result.field("id")?.intOrNull != index) return null
        val error = result["error"] as? JsonObject ?: return@mapIndexed null
        LatexMathError(
          error.field("message")?.contentOrNull ?: return null,
          error.field("start")?.intOrNull ?: return null,
          error.field("end")?.intOrNull ?: return null,
        )
      }
    }

    private suspend fun awaitReady(): Boolean = withTimeoutOrNull(10_000) { ready.await() } != null

    private suspend fun request(send: (Long) -> Unit): JsonObject? {
      val id = ++nextId
      val reply = CompletableDeferred<JsonObject>()
      requests[id] = reply
      try {
        send(id)
        return withTimeoutOrNull(10_000) { reply.await() }
      }
      finally {
        requests.remove(id)
      }
    }

    private fun receive(reply: JsonObject) {
      if (browser.isDisposed) return
      when (reply.field("type")?.contentOrNull) {
        "ready" -> {
          if (ready.isCompleted) return
          sendTheme()
          val labels = buildJsonObject {
            put("unsupported", LatexBundle.message("math.preview.unsupported", "{0}"))
          }
          execute("setLabels($labels)")
          ready.complete(Unit)
        }
        "rendered" -> reply.field("id")?.longOrNull?.let { requests[it]?.complete(reply) }
        "checked" -> reply.field("batchId")?.longOrNull?.let { requests[it]?.complete(reply) }
      }
    }

    private fun sendTheme() {
      val colors = buildJsonObject {
        put("foreground", theme.foreground)
        put("background", theme.background)
        put("fontSizePx", theme.fontSizePx)
      }
      execute("setTheme($colors)")
    }

    private fun setMacros(macros: Map<String, String>) {
      if (currentMacros == macros) return
      currentMacros = macros
      execute("setMacros(${JsonObject(macros.mapValues { JsonPrimitive(it.value) })})")
    }

    private fun execute(call: String) {
      val cef = browser.cefBrowser
      cef.executeJavaScript("window.lightjetMath.$call", LatexResources.url("math/index.html"), 0)
    }

    override fun dispose() {
      ready.cancel()
      requests.values.forEach { it.cancel() }
      requests.clear()
    }
  }

  private data class Theme(val foreground: String, val background: String, val fontSizePx: Float) {
    companion object {
      fun from(scheme: EditorColorsScheme): Theme = Theme(
        "#${ColorUtil.toHex(scheme.defaultForeground)}",
        "#${ColorUtil.toHex(scheme.defaultBackground)}",
        JBUIScale.scale(scheme.editorFontSize2D),
      )
    }
  }
}

internal class LatexMathEditorListener : EditorFactoryListener {
  override fun editorCreated(event: EditorFactoryEvent) {
    val editor = event.editor
    if (editor.editorKind != EditorKind.MAIN_EDITOR || editor.isViewer) return
    val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
    if (file.extension.equals("tex", ignoreCase = true)) service<LatexMathBrowser>().editorOpened(editor, file)
  }

  override fun editorReleased(event: EditorFactoryEvent) {
    serviceIfCreated<LatexMathBrowser>()?.editorClosed(event.editor)
  }
}

private fun JsonObject.field(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
