package com.lightjet.latex

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.writeIntentReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** How long typing must pause before live rendering saves and compiles the document. */
internal const val LIVE_RENDERING_DELAY_MS: Long = 1200

/**
 * Runs [action] for a key once [delayMs] passes without another [restart] of that key.
 * When [action] returns false, it runs again after another full pause.
 */
internal class LatexDebouncer<K : Any>(
  private val scope: CoroutineScope,
  private val delayMs: Long,
  private val context: CoroutineContext = EmptyCoroutineContext,
  private val action: suspend (K) -> Boolean,
) {
  private val jobs = ConcurrentHashMap<K, Job>()

  fun restart(key: K) {
    val job = scope.launch(context, CoroutineStart.LAZY) {
      do delay(delayMs) while (!action(key))
    }
    job.invokeOnCompletion { jobs.remove(key, job) }
    jobs.put(key, job)?.cancel()
    job.start()
  }

  fun cancelAll() {
    jobs.values.forEach { it.cancel() }
  }
}

internal enum class LiveRenderStep { SKIP, WAIT, COMPILE }

/** What live rendering does once typing paused; [editing] means a completion lookup or a live template is active. */
internal fun liveRenderStep(enabled: Boolean, inLatexProject: Boolean, unsaved: Boolean, editing: Boolean): LiveRenderStep = when {
  !enabled || !inLatexProject || !unsaved -> LiveRenderStep.SKIP
  editing -> LiveRenderStep.WAIT
  else -> LiveRenderStep.COMPILE
}

/** Saves and compiles a LaTeX source once typing pauses while "Live rendering" is on. */
@Service(Service.Level.APP)
internal class LatexLiveRendering(scope: CoroutineScope) {
  private val debouncer = LatexDebouncer<Document>(
    scope,
    LIVE_RENDERING_DELAY_MS,
    Dispatchers.EDT + ModalityState.nonModal().asContextElement(),
    ::render,
  )

  init {
    ApplicationManager.getApplication().messageBus.connect(scope).subscribe(LatexSettingsListener.TOPIC, LatexSettingsListener {
      if (!liveRenderingEnabled()) debouncer.cancelAll()
    })
  }

  fun documentEdited(document: Document) = debouncer.restart(document)

  private suspend fun render(document: Document): Boolean = writeIntentReadAction {
    val file = texFile(document)
    val project = file?.let(::liveRenderingProject)
    val step = liveRenderStep(
      enabled = liveRenderingEnabled(),
      inLatexProject = project != null,
      unsaved = FileDocumentManager.getInstance().isDocumentUnsaved(document),
      editing = project != null && isEditing(project, document),
    )
    if (step == LiveRenderStep.COMPILE && file != null && project != null) {
      // compileManually saves without queuing a compile-on-save, so the document is compiled once.
      project.service<LatexProjectsService>().compileManually(file.toNioPath(), document)
    }
    step != LiveRenderStep.WAIT
  }

  private fun isEditing(project: Project, document: Document): Boolean {
    val templates = TemplateManager.getInstance(project)
    return EditorFactory.getInstance().getEditors(document).any {
      LookupManager.getActiveLookup(it) != null || templates.getActiveTemplate(it) != null
    }
  }
}

internal class LatexLiveRenderingListener : DocumentListener {
  override fun documentChanged(event: DocumentEvent) {
    if (!liveRenderingEnabled()) return
    val file = texFile(event.document) ?: return
    if (liveRenderingProject(file) != null) service<LatexLiveRendering>().documentEdited(event.document)
  }
}

private fun liveRenderingEnabled(): Boolean = service<LatexSettings>().getState().liveRendering

/** The open project whose LaTeX projects include [file]. */
private fun liveRenderingProject(file: VirtualFile): Project? {
  val path = file.toNioPath()
  return ProjectManager.getInstance().openProjects.firstOrNull { project ->
    !project.isDisposed && project.serviceIfCreated<LatexProjectsService>()?.projectsFor(path)?.isNotEmpty() == true
  }
}
