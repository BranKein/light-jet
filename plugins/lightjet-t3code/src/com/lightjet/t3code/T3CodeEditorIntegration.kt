package com.lightjet.t3code

import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import org.cef.browser.CefFrame
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.UUID
import javax.swing.JComponent
import javax.swing.TransferHandler

internal class AddToT3CodeAction : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = e.project != null && selectedFiles(e).isNotEmpty()
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val files = selectedFiles(e)
    if (files.isEmpty()) return
    val editor = e.getData(CommonDataKeys.HOST_EDITOR) ?: e.getData(CommonDataKeys.EDITOR)
    val file = files.singleOrNull()
    val mention = if (file != null && editor != null && editor.virtualFile == file && editor.selectionModel.hasSelection() &&
                      e.place != ActionPlaces.EDITOR_TAB_POPUP && e.place != ActionPlaces.PROJECT_VIEW_POPUP) {
      val startLine = editor.document.getLineNumber(editor.selectionModel.selectionStart) + 1
      val endLine = editor.document.getLineNumber(editor.selectionModel.selectionEnd - 1) + 1
      fileMention(file.name, file.path + "#L$startLine-$endLine")
    }
    else {
      files.joinToString(" ") { fileMention(it.name, it.path) }
    }
    selectedT3ThreadEditor(project)?.let {
      it.addMention(mention)
      return
    }
    val projectPath = project.basePath ?: return
    ApplicationManager.getApplication().executeOnPooledThread {
      val thread = T3Cli.threads(projectPath)?.firstOrNull { it.parentThreadId == null }
      ApplicationManager.getApplication().invokeLater {
        if (project.isDisposed) return@invokeLater
        if (thread != null) {
          val file = openThread(project, thread)
          FileEditorManager.getInstance(project).getEditors(file).filterIsInstance<T3ThreadEditor>().firstOrNull()?.addMention(mention)
        }
        else {
          CopyPasteManager.getInstance().setContents(StringSelection(mention))
          ToolWindowManager.getInstance(project)
            .notifyByBalloon(T3_CODE_TOOL_WINDOW_ID, com.intellij.openapi.ui.MessageType.INFO, T3CodeBundle.message("status.mention.copied"))
        }
      }
    }
  }

  private fun selectedFiles(e: AnActionEvent): List<VirtualFile> {
    val selected = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.asList()
                   ?: listOfNotNull(e.getData(CommonDataKeys.VIRTUAL_FILE) ?: e.getData(CommonDataKeys.EDITOR)?.virtualFile)
    return selected.filter { it.isValid && !it.isDirectory && it.isInLocalFileSystem }
  }
}

private fun fileMention(name: String, target: String): String = "[$name]($target)"

internal class T3CodeEditorBridge(
  private val project: Project,
  private val scope: CoroutineScope,
  private val browser: JBCefBrowser,
  private val baseUrl: URI,
  copyMention: (String) -> Unit,
) {
  // JBCefJSQuery handlers do not receive the sending frame. Only scripts injected into
  // the local, main frame have these request prefixes.
  private val requestToken = UUID.randomUUID().toString()
  private val openPrefix = "$requestToken:open:"
  private val copyPrefix = "$requestToken:copy:"
  private val query = JBCefJSQuery.create(browser as JBCefBrowserBase)

  init {
    query.addHandler { request ->
      when {
        request.startsWith(openPrefix) -> scope.launch { openLink(request.removePrefix(openPrefix)) }
        request.startsWith(copyPrefix) -> scope.launch { copyMention(request.removePrefix(copyPrefix)) }
      }
      null
    }
  }

  fun installFileLinks(frame: CefFrame) {
    if (!isLocalPage(frame) || query.isDisposed) return
    val script = """
      document.addEventListener('click', event => {
        if (!event.isTrusted || event.button !== 0 || event.metaKey || event.altKey || event.ctrlKey || event.shiftKey) return;
        const anchor = event.target instanceof Element && event.target.closest('a.chat-markdown-file-link');
        const href = anchor && anchor.getAttribute('href');
        if (!href) return;
        event.preventDefault();
        event.stopPropagation();
        ${query.inject("${JsonPrimitive(openPrefix)} + href")}
      }, true);
    """.trimIndent()
    frame.executeJavaScript(script, baseUrl.toString(), 0)
  }

  fun dropMention(text: String): Boolean {
    val frame = browser.cefBrowser.mainFrame ?: return false
    if (!isLocalPage(frame) || query.isDisposed) return false
    val script = """
      (() => {
        const mention = ${JsonPrimitive(text)};
        const selector = '[data-chat-composer-form="true"] :is([contenteditable="true"], textarea)';
        const target = document.activeElement?.closest(selector) ?? Array.from(document.querySelectorAll(selector)).at(-1);
        if (target) {
          const dataTransfer = new DataTransfer();
          dataTransfer.setData('application/x-t3code-composer-mention', mention);
          const options = { bubbles: true, cancelable: true, dataTransfer };
          target.dispatchEvent(new DragEvent('dragenter', options));
          target.dispatchEvent(new DragEvent('dragover', options));
          if (!target.dispatchEvent(new DragEvent('drop', options))) return;
        }
        ${query.inject("${JsonPrimitive(copyPrefix)} + mention")}
      })();
    """.trimIndent()
    frame.executeJavaScript(script, baseUrl.toString(), 0)
    return true
  }

  fun installFileDrop(addMention: (String) -> Unit) {
    val surface = browser.cefBrowser.uiComponent as? JComponent ?: return
    if (surface.dropTarget != null || surface.transferHandler != null) return
    surface.transferHandler = object : TransferHandler() {
      override fun canImport(support: TransferSupport): Boolean =
        support.isDrop && support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)

      override fun importData(support: TransferSupport): Boolean {
        if (!canImport(support)) return false
        val dropped = try {
          support.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>
        }
        catch (_: UnsupportedFlavorException) {
          return false
        }
        catch (_: IOException) {
          return false
        }
        val files = dropped.orEmpty().filterIsInstance<File>().filterNot { it.isDirectory }
        if (files.isEmpty()) return false
        addMention(files.joinToString(" ") { fileMention(it.name, it.absolutePath) })
        return true
      }
    }
  }

  private fun isLocalPage(frame: CefFrame): Boolean {
    if (!frame.isValid) return false
    val url = try {
      URI(frame.url ?: return false)
    }
    catch (_: URISyntaxException) {
      return false
    }
    return url.scheme == baseUrl.scheme && url.host.equals(baseUrl.host, ignoreCase = true) && url.port == baseUrl.port
  }

  private suspend fun openLink(href: String) {
    val location = parseFileLink(href, project.basePath)
    val file = location?.let { withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it.path) } }
    if (location == null || file == null || !file.isValid || file.isDirectory) {
      LOG.warn("Could not resolve a T3 Code chat file link")
      return
    }
    if (!project.isDisposed) OpenFileDescriptor(project, file, location.line, location.column).navigate(true)
  }

  companion object {
    private val LOG = logger<T3CodeEditorBridge>()
  }
}

private data class FileLink(val path: Path, val line: Int, val column: Int)

private val LINE_RANGE = Regex("""#L([1-9]\d*)(?:-L?[1-9]\d*)?$""")
private val LINE_COLUMN = Regex(""":([1-9]\d*)(?::([1-9]\d*))?$""")

private fun parseFileLink(href: String, projectPath: String?): FileLink? {
  val location = LINE_RANGE.find(href) ?: LINE_COLUMN.find(href)
  val target = location?.let { href.substring(0, it.range.first) } ?: href
  if (target.isEmpty()) return null
  val path = try {
    if (target.startsWith("file://", ignoreCase = true)) {
      val uri = URI(target)
      Path.of(if (uri.host.equals("localhost", ignoreCase = true)) URI("file", null, uri.path, null) else uri)
    }
    else {
      Path.of(target)
    }
  }
  catch (_: URISyntaxException) {
    return null
  }
  catch (_: IllegalArgumentException) {
    return null
  }
  val absolutePath = try {
    if (path.isAbsolute) path else Path.of(projectPath ?: return null).resolve(path)
  }
  catch (_: InvalidPathException) {
    return null
  }
  val line = location?.groupValues?.getOrNull(1)?.toIntOrNull()?.minus(1) ?: 0
  val column = location?.groupValues?.getOrNull(2)?.toIntOrNull()?.minus(1) ?: 0
  return FileLink(absolutePath.normalize(), line, column)
}
