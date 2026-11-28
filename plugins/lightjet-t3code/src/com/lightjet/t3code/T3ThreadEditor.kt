package com.lightjet.t3code

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileTypes.ex.FakeFileType
import com.intellij.openapi.fileEditor.FileEditorLocation
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.beans.PropertyChangeListener
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

internal class T3ThreadVirtualFile(val threadId: String, title: String) : LightVirtualFile(title, T3_THREAD_FILE_TYPE, "")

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
  private var pairing = false
  private var threadUrl: String? = null
  private val pendingMentions = ArrayList<String>()

  init {
    if (JBCefApp.isSupported()) scope.launch { loadThread() }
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
    project.putUserData(LAST_THREAD_EDITOR, this)
  }

  fun addMention(text: String) {
    pendingMentions.add(text)
    deliverMentions()
  }

  private suspend fun loadThread() {
    when (val server = withContext(Dispatchers.IO) { T3Server.discover() }) {
      T3Server.State.NotInstalled -> showStatus(T3CodeBundle.message("status.not.installed"))
      T3Server.State.NotRunning -> showStatus(T3CodeBundle.message("status.not.running"))
      is T3Server.State.Ready -> {
        val environmentId = withContext(Dispatchers.IO) { T3Server.environmentId(server.baseUrl) }
        if (environmentId == null) {
          showStatus(T3CodeBundle.message("status.environment.not.found"))
          return
        }
        val url = threadUrl(server.baseUrl, environmentId, file.threadId)
        threadUrl = url
        val needsPairing = !PropertiesComponent.getInstance().isTrueValue(T3_CODE_PAIRED_PROPERTY)
        val pairingUrl = if (needsPairing) withContext(Dispatchers.IO) { T3Cli.pairingUrl() } else null
        if (needsPairing && pairingUrl == null) {
          showStatus(T3CodeBundle.message("status.pairing.failed"))
          return
        }
        pairing = pairingUrl != null
        showBrowser(pairingUrl ?: url, server.baseUrl)
      }
    }
  }

  private fun showBrowser(url: String, baseUrl: URI) {
    val setup = T3CodeBrowser(project, scope, baseUrl, ::copyMention, { pageReady = false }, ::pageLoaded)
    val view = setup.create(this, url, ::addMention)
    browserSetup = setup
    browser = view
    body.removeAll()
    body.add(view.component, BorderLayout.CENTER)
    body.revalidate()
    body.repaint()
    showStatus(null)
  }

  private fun pageLoaded(success: Boolean) {
    pageReady = success
    if (pairing) {
      pairing = false
      if (success) {
        PropertiesComponent.getInstance().setValue(T3_CODE_PAIRED_PROPERTY, true)
        browser?.cefBrowser?.loadURL(threadUrl ?: return)
      }
      else {
        showStatus(T3CodeBundle.message("status.pairing.failed"))
      }
      return
    }
    if (!success) showStatus(T3CodeBundle.message("status.load.failed"))
    deliverMentions()
  }

  private fun deliverMentions() {
    if (pendingMentions.isEmpty() || !pageReady) return
    val mention = pendingMentions.joinToString(" ")
    pendingMentions.clear()
    if (browserSetup?.dropMention(mention) != true) copyMention(mention)
  }

  private fun copyMention(text: String) {
    com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(java.awt.datatransfer.StringSelection(text))
  }

  private fun showStatus(message: String?) {
    status.text = message
    status.isVisible = message != null
  }

  override fun dispose() {
    if (project.getUserData(LAST_THREAD_EDITOR) === this) project.putUserData(LAST_THREAD_EDITOR, null)
    scope.cancel()
  }
}

internal fun openThread(project: Project, thread: T3Thread) {
  val manager = FileEditorManager.getInstance(project)
  val existing = manager.openFiles.filterIsInstance<T3ThreadVirtualFile>().firstOrNull { it.threadId == thread.threadId }
  manager.openFile(existing ?: T3ThreadVirtualFile(thread.threadId, thread.title.ifBlank { T3CodeBundle.message("thread.default.title") }), true)
}

internal fun selectedT3ThreadEditor(project: Project): T3ThreadEditor? {
  val selected = project.getUserData(LAST_THREAD_EDITOR)
  return selected?.takeIf { it.isValid }
}

internal class OpenLatestT3ThreadAction : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabled = e.project?.basePath != null
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val projectPath = project.basePath ?: return
    ApplicationManager.getApplication().executeOnPooledThread {
      val thread = T3Cli.threads(projectPath)?.firstOrNull { it.parentThreadId == null } ?: return@executeOnPooledThread
      ApplicationManager.getApplication().invokeLater {
        if (!project.isDisposed) openThread(project, thread)
      }
    }
  }
}

private fun threadUrl(baseUrl: URI, environmentId: String, threadId: String): String =
  baseUrl.resolve("${encodePathSegment(environmentId)}/${encodePathSegment(threadId)}").toString()

private fun encodePathSegment(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

internal val T3_CODE_ICON: Icon = IconLoader.getIcon("/icons/t3code.svg", T3ThreadEditor::class.java)

private val LAST_THREAD_EDITOR = Key.create<T3ThreadEditor>("LightJet.T3Code.LastThreadEditor")

private object T3_THREAD_FILE_TYPE : FakeFileType() {
  override fun getName(): String = "T3Thread"

  override fun getDescription(): String = "T3 Code thread"

  override fun getIcon(): Icon = T3_CODE_ICON

  override fun isMyFileType(file: VirtualFile): Boolean = file is T3ThreadVirtualFile
}
