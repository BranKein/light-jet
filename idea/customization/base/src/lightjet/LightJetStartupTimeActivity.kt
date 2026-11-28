// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.idea.customization.base.lightjet

import com.intellij.idea.customization.base.lightjet.indexing.LightJetOnDemandIndexing
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.UnindexedFilesScannerExecutor
import com.intellij.openapi.startup.ProjectActivity
import kotlinx.coroutines.delay
import java.time.Instant
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val LOG = logger<LightJetStartupTimeActivity>()

/** Scanning and indexing must stay idle this long before startup counts as finished. */
private val SETTLE_TIME = 5.seconds
private val POLL_INTERVAL = 100.milliseconds

/** Report only once per app run, for the first opened project. */
private val reported = AtomicBoolean(false)

/**
 * LightJet: shows how long the app took from process start until the first project finished scanning and indexing,
 * similar to a shell printing its startup time.
 */
internal class LightJetStartupTimeActivity : ProjectActivity, DumbAware {
  override suspend fun execute(project: Project) {
    if (!reported.compareAndSet(false, true)) return
    val processStart = ProcessHandle.current().info().startInstant().orElse(null) ?: return

    val scanner = UnindexedFilesScannerExecutor.getInstance(project)
    val dumbService = DumbService.getInstance(project)
    val onDemandIndexing = project.service<LightJetOnDemandIndexing>()
    // While on-demand indexing holds the pause, the project stays dumb on purpose; count that as idle.
    fun isBusy() = !onDemandIndexing.isHoldingPause && (dumbService.isDumb || scanner.isRunning.value || scanner.hasQueuedTasks)

    var idleSince: Instant? = null
    while (true) {
      val now = Instant.now()
      if (isBusy()) {
        idleSince = null
      }
      else if (idleSince == null) {
        idleSince = now
      }
      else if (now.toEpochMilli() - idleSince.toEpochMilli() >= SETTLE_TIME.inWholeMilliseconds) {
        break
      }
      delay(POLL_INTERVAL)
    }

    val total = formatSeconds(processStart, idleSince!!)
    LOG.info("LightJet startup time: ${total}s")
    NotificationGroupManager.getInstance()
      .getNotificationGroup("LightJet Startup Time")
      .createNotification(LightJetBundle.message("notification.startup.time", total), NotificationType.INFORMATION)
      .notify(project)
  }

  private fun formatSeconds(from: Instant, to: Instant): String {
    val millis = (to.toEpochMilli() - from.toEpochMilli()).coerceAtLeast(0)
    return String.format(Locale.ROOT, "%.3f", millis / 1000.0)
  }
}
