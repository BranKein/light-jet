package com.lightjet.latex.preview

import com.intellij.icons.AllIcons
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.ui.jcef.utils.JBCefStreamResourceHandler
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.lightjet.latex.LatexBundle
import com.lightjet.latex.LatexResources
import com.lightjet.latex.LatexSettings
import com.lightjet.latex.LatexSettingsListener
import kotlinx.serialization.json.JsonPrimitive
import java.awt.BorderLayout
import java.beans.PropertyChangeListener
import java.nio.file.Files
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

private const val INDEX = "viewer/index.html"
private const val FILE_ROUTE = "file"

/** Takes `.pdf` over from the platform's Native type, which opens it in another app. */
internal object LatexPdfFileType : FileType {
  override fun getName(): String = "PDF"
  override fun getDescription(): String = LatexBundle.message("pdf.file.type.description")
  override fun getDefaultExtension(): String = "pdf"
  override fun getIcon(): Icon = AllIcons.FileTypes.Any_type
  override fun isBinary(): Boolean = true
  override fun isReadOnly(): Boolean = true
}

internal class LatexPdfEditorProvider : FileEditorProvider, DumbAware {
  override fun accept(project: Project, file: VirtualFile): Boolean =
    file.isInLocalFileSystem && file.extension.equals("pdf", ignoreCase = true)

  override fun createEditor(project: Project, file: VirtualFile): FileEditor = LatexPdfEditor(file)

  override fun getEditorTypeId(): String = "lightjet-pdf"

  override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

/** Shows a PDF file in the LaTeX viewer page, without the compile controls. */
private class LatexPdfEditor(private val file: VirtualFile) : UserDataHolderBase(), FileEditor {
  private val panel = JPanel(BorderLayout())
  private val banner = EditorNotificationPanel(EditorNotificationPanel.Status.Error).apply { isVisible = false }
  private val browser: JBCefBrowser?
  private var ready = false
  private var version = 0L
  private var theme: LatexPreviewTheme? = null
  @Volatile private var disposed = false

  init {
    panel.add(banner, BorderLayout.NORTH)
    browser = if (JBCefApp.isSupported()) createBrowser() else null
    panel.add(browser?.component ?: JBLabel(LatexBundle.message("preview.unsupported"), SwingConstants.CENTER), BorderLayout.CENTER)
    ApplicationManager.getApplication().messageBus.connect(this).apply {
      subscribe(LafManagerListener.TOPIC, LafManagerListener { sendTheme() })
      subscribe(EditorColorsManager.TOPIC, EditorColorsListener { sendTheme() })
      subscribe(LatexSettingsListener.TOPIC, LatexSettingsListener { sendTheme() })
      subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
        override fun after(events: List<VFileEvent>) {
          if (events.any { it is VFileContentChangeEvent && it.file == file }) {
            ApplicationManager.getApplication().invokeLater({ showFile() }, ModalityState.any()) { disposed }
          }
        }
      })
    }
  }

  private fun createBrowser(): JBCefBrowser {
    val browser = JBCefBrowser.createBuilder().setOffScreenRendering(false).build()
    Disposer.register(this, browser)
    browser.setProperty(JBCefBrowserBase.Properties.NO_CONTEXT_MENU, true)
    val query = JBCefJSQuery.create(browser as JBCefBrowserBase)
    query.addHandler { json ->
      val message = parseLatexViewerMessage(json)
      if (message != null) {
        ApplicationManager.getApplication().invokeLater({ receive(message) }, ModalityState.any()) { disposed }
      }
      null
    }
    val bridge = "<script>window.lightjetBridge = { post: json => { ${query.inject("json")} } };</script>"
    val html = checkNotNull(LatexResources::class.java.getResource("/$INDEX")).readText()
      .replaceFirst("<head>", "<head>$bridge").toByteArray(Charsets.UTF_8)
    val resources = LatexResources(browser)
    resources.addRoute(INDEX) { JBCefStreamResourceHandler(html.inputStream(), "text/html", browser) }
    // Read on the CEF IO thread, so a large file does not block the EDT.
    resources.addRoute(FILE_ROUTE) {
      val bytes = runCatching { Files.readAllBytes(file.toNioPath()) }.getOrNull() ?: return@addRoute null
      LatexPreviewEditor.PdfHandler(bytes, browser)
    }
    browser.loadURL(LatexResources.url(INDEX))
    return browser
  }

  private fun receive(message: LatexViewerMessage) {
    if (disposed) return
    when (message) {
      LatexViewerMessage.Ready -> {
        ready = true
        theme = null
        execute("setStandalone()")
        execute("setLabels(${latexViewerLabelsJson()})")
        sendTheme()
        latexZoomJson(settings().previewZoom)?.let { execute("setZoom($it)") }
        showFile()
      }
      is LatexViewerMessage.Rendered -> banner.isVisible = false
      is LatexViewerMessage.Error -> {
        banner.text = LatexBundle.message("preview.error", message.message)
        banner.isVisible = true
      }
      is LatexViewerMessage.SetInvertPages -> {
        settings().invertPdfInDarkTheme = message.value
        ApplicationManager.getApplication().messageBus.syncPublisher(LatexSettingsListener.TOPIC).settingsChanged()
      }
      is LatexViewerMessage.ZoomChanged -> settings().previewZoom = message.zoom
      else -> {}
    }
  }

  private fun showFile() {
    if (!ready) return
    // A new URL per version, so the page never gets an old copy from its cache.
    val url = LatexResources.url("$FILE_ROUTE/${++version}.pdf")
    execute("show(${JsonPrimitive(url)}, $version)")
  }

  private fun settings(): LatexSettings.SettingsState = service<LatexSettings>().state

  private fun sendTheme() {
    if (disposed || !ready) return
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
    val browser = browser ?: return
    if (disposed || browser.isDisposed) return
    browser.cefBrowser.executeJavaScript("window.lightjetViewer.$call", LatexResources.url(INDEX), 0)
  }

  override fun getComponent(): JComponent = panel
  override fun getPreferredFocusedComponent(): JComponent? = browser?.component
  override fun getName(): String = LatexBundle.message("pdf.editor.name")
  override fun getFile(): VirtualFile = file
  override fun setState(state: FileEditorState) {}
  override fun isModified(): Boolean = false
  override fun isValid(): Boolean = file.isValid && !disposed
  override fun addPropertyChangeListener(listener: PropertyChangeListener) {}
  override fun removePropertyChangeListener(listener: PropertyChangeListener) {}

  override fun dispose() {
    disposed = true
  }
}
