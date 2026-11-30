package com.lightjet.t3code

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.guessCurrentProject
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import java.nio.file.Files
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel

internal class T3CodeConfigurable : BoundConfigurable(T3CodeBundle.message("settings.display.name")) {
  override fun createPanel(): DialogPanel {
    val settings = service<T3CodeSettings>()
    val lifetime = checkNotNull(disposable)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.UI + ModalityState.any().asContextElement())
    Disposer.register(lifetime) { scope.cancel() }

    lateinit var statusLabel: JLabel
    lateinit var refreshLink: JComponent
    lateinit var installButton: JButton
    lateinit var uninstallButton: JButton

    fun setControlsEnabled(cliAvailable: Boolean, busy: Boolean) {
      refreshLink.isEnabled = !busy
      statusLabel.icon = if (busy) AnimatedIcon.Default.INSTANCE else null
      installButton.isEnabled = cliAvailable && !busy
      uninstallButton.isEnabled = cliAvailable && !busy
    }

    fun refreshStatus() {
      setControlsEnabled(cliAvailable = false, busy = true)
      statusLabel.text = T3CodeBundle.message("settings.service.status.checking")
      scope.launch {
        val (cliAvailable, status) = withContext(Dispatchers.IO) {
          val available = Files.exists(T3Server.cli)
          available to if (available) T3Cli.serviceStatus() else null
        }
        statusLabel.text = T3CodeBundle.message(
          "settings.service.status",
          status ?: T3CodeBundle.message("settings.service.status.unknown"),
        )
        setControlsEnabled(cliAvailable, busy = false)
      }
    }

    fun updateService(install: Boolean) {
      setControlsEnabled(cliAvailable = true, busy = true)
      val title = T3CodeBundle.message(if (install) "settings.service.installing" else "settings.service.uninstalling")
      statusLabel.text = title
      object : Task.Backgroundable(guessCurrentProject(statusLabel), title, false) {
        private var error: String? = null

        override fun run(indicator: ProgressIndicator) {
          error = if (install) {
            val serviceLogStart = T3Cli.serviceLogSize()
            // Installing again only repairs a service that already runs or waits, so there is no fresh start to wait for.
            val alreadyInstalled = T3Server.isServiceInstalled()
            service<T3ServeProcess>().withServerStopped { T3Cli.updateService(install = true) } ?: if (alreadyInstalled) null else run {
              fun showProgress(text: @Nls String) {
                indicator.text = text
                scope.launch { statusLabel.text = text }
              }
              showProgress(T3CodeBundle.message("settings.service.starting"))
              T3Cli.waitForServiceStart(serviceLogStart) { busy ->
                showProgress(T3CodeBundle.message(if (busy) "settings.service.waiting.home" else "settings.service.starting"))
              }
            }
          }
          else {
            T3Cli.updateService(install = false)
          }
        }

        override fun onSuccess() {
          error?.let {
            val parent = statusLabel.takeUnless { Disposer.isDisposed(lifetime) }
            Messages.showErrorDialog(parent, it, T3CodeBundle.message("settings.service.error.title"))
          }
        }

        override fun onFinished() {
          reconnectT3Views(serviceInstalled = install)
          if (!Disposer.isDisposed(lifetime)) refreshStatus()
        }
      }.queue()
    }

    return panel {
      row {
        checkBox(T3CodeBundle.message("settings.auto.start.server")).bindSelected(settings::autoStartServer)
      }
      group(T3CodeBundle.message("settings.service.group")) {
        row {
          statusLabel = label(T3CodeBundle.message("settings.service.status.checking")).component
          refreshLink = link(T3CodeBundle.message("settings.service.refresh")) { refreshStatus() }.component
        }
        row {
          installButton = button(T3CodeBundle.message("settings.service.install")) { updateService(install = true) }.component
          uninstallButton = button(T3CodeBundle.message("settings.service.uninstall")) { updateService(install = false) }.component
        }
        row {
          comment(T3CodeBundle.message("settings.service.desktop.warning"))
        }
      }
    }.also { refreshStatus() }
  }
}
