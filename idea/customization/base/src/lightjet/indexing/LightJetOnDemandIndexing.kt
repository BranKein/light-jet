// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.idea.customization.base.lightjet.indexing

import com.intellij.idea.customization.base.lightjet.LightJetBundle
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.impl.ProgressSuspender
import com.intellij.openapi.project.DumbModeBlockedListener
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.InitialVfsRefreshService
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.UnindexedFilesScannerExecutor
import com.intellij.openapi.project.UnindexedFilesScannerExecutor.Companion.LIGHTJET_INDEXING_START_GATE
import com.intellij.openapi.startup.InitProjectActivity
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.registry.RegistryManager
import com.intellij.openapi.wm.WindowManager
import com.intellij.openapi.wm.ex.StatusBarEx
import com.intellij.util.indexing.IndexingBundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private val LOG = logger<LightJetOnDemandIndexing>()

internal class LightJetIndexingPreInit : InitProjectActivity {
  override val isEssential: Boolean
    get() = false

  override suspend fun run(project: Project) {
    val app = ApplicationManager.getApplication()
    if (app.isUnitTestMode || app.isHeadlessEnvironment || app.isCommandLine) return
    if (!RegistryManager.getInstance().`is`("lightjet.indexing.on.demand")) return

    // Initialize both services before starting so the executor's async DumbService lookup cannot suspend.
    DumbService.getInstance(project)
    val scanner = UnindexedFilesScannerExecutor.getInstance(project)
    project.service<LightJetOnDemandIndexing>().pause(scanner)
  }
}

/**
 * The scanner normally starts the initial VFS refresh after it finishes. While scanning is held, start it here instead:
 * Git waits for it before it lists unversioned files.
 */
internal class LightJetInitialVfsRefreshActivity : ProjectActivity {
  override suspend fun execute(project: Project) {
    if (project.service<LightJetOnDemandIndexing>().isHoldingPause) {
      project.service<InitialVfsRefreshService>().scheduleInitialVfsRefresh()
    }
  }
}

@Service(Service.Level.PROJECT)
internal class LightJetOnDemandIndexing(private val project: Project, private val scope: CoroutineScope) {
  private val requested = CompletableDeferred<Unit>()

  /** True while LightJet holds scanning and indexing paused for this project. */
  @Volatile
  var isHoldingPause: Boolean = false
    private set

  fun pause(scanner: UnindexedFilesScannerExecutor) {
    // The executor records both pause requests before entering this block.
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      scanner.suspendScanningAndIndexingThenExecute(LightJetBundle.message("lightjet.indexing.paused.reason")) {
        project.messageBus.connect(this).subscribe(DumbModeBlockedListener.TOPIC, object : DumbModeBlockedListener {
          override fun functionalityBlocked() {
            requestIndexing("feature blocked")
          }
        })

        val app = ApplicationManager.getApplication()
        app.messageBus.connect(this).subscribe(ProgressSuspender.TOPIC, object : ProgressSuspender.SuspenderListener {
          override fun suspendedStatusChanged(suspender: ProgressSuspender) {
            // The status bar button publishes synchronously on the EDT. The progress bridge also mirrors background state changes.
            if (suspender.isSuspended || !app.isDispatchThread || project.isDisposed) return
            val statusBar = WindowManager.getInstance().getStatusBar(project) as? StatusBarEx ?: return
            val indexingTitle = IndexingBundle.message("progress.indexing")
            val resumedIndexing = statusBar.backgroundProcessModels.any { (info, model) ->
              info.title == indexingTitle && ProgressSuspender.getSuspender(model.getProgressIndicator()) === suspender
            }
            if (resumedIndexing) {
              requestIndexing("status bar resume")
            }
          }
        })

        project.putUserData(LIGHTJET_INDEXING_START_GATE, requested)
        LOG.info("LightJet on-demand indexing: paused")
        isHoldingPause = true
        try {
          requested.await()
        }
        finally {
          isHoldingPause = false
        }
      }
    }
  }

  fun requestIndexing(reason: String) {
    if (requested.complete(Unit)) {
      LOG.info("LightJet on-demand indexing: resumed ($reason)")
    }
  }
}
