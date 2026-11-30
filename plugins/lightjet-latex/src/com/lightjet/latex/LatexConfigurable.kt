package com.lightjet.latex

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Disposer
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.lightjet.latex.math.LatexMathBrowser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.JComponent
import javax.swing.JLabel

internal class LatexConfigurable : BoundConfigurable(LatexBundle.message("settings.display.name")) {
  override fun createPanel(): DialogPanel {
    val settings = service<LatexSettings>().getState()
    val toolchain = service<LatexToolchain>()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.UI + ModalityState.any().asContextElement())
    Disposer.register(checkNotNull(disposable)) { scope.cancel() }
    val pathFields = mutableMapOf<LatexTool, TextFieldWithBrowseButton>()
    val toolStatuses = mutableMapOf<LatexTool, JLabel>()
    lateinit var detectLink: JComponent
    var detection: Job? = null

    fun updateTools(refresh: Boolean = false) {
      detection?.cancel()
      val overrides = LatexTool.entries.associateWith { pathFields.getValue(it).text }
      detectLink.isEnabled = false
      toolStatuses.values.forEach { it.text = LatexBundle.message("settings.tool.detecting") }
      detection = scope.launch {
        for ((tool, path) in overrides) {
          val executable = withContext(Dispatchers.IO) { toolchain.detect(tool, path, refresh) }
          toolStatuses.getValue(tool).text = if (executable == null) LatexBundle.message("settings.tool.not.found")
          else LatexBundle.message(
            "settings.tool.found",
            executable.path,
            executable.version ?: LatexBundle.message("settings.tool.version.unknown"),
          )
        }
        detectLink.isEnabled = true
      }
    }

    return panel {
      row(LatexBundle.message("settings.compiler")) {
        comboBox(LatexCompiler.entries, SimpleListCellRenderer.create("") { it.displayName })
          .bindItem({ LatexCompiler.fromId(settings.defaultCompiler) }, { settings.defaultCompiler = it?.id })
      }
      for (tool in LatexTool.entries) {
        row(tool.pathLabel) {
          pathFields[tool] = textFieldWithBrowseButton(LatexBundle.message("settings.path.browse.title"))
            .align(AlignX.FILL)
            .bindText({ tool.overridePath.get(settings).orEmpty() }, { tool.overridePath.set(settings, it) })
            .component
        }
        row("") {
          toolStatuses[tool] = label(LatexBundle.message("settings.tool.detecting")).component
        }
      }
      row {
        detectLink = link(LatexBundle.message("settings.tool.detect")) { updateTools(refresh = true) }.component
      }
      row {
        checkBox(LatexBundle.message("settings.compile.on.save")).bindSelected({ settings.compileOnSave }, { enabled ->
          settings.compileOnSave = enabled
          ApplicationManager.getApplication().messageBus.syncPublisher(LatexSettingsListener.TOPIC).settingsChanged()
        })
      }
      row {
        checkBox(LatexBundle.message("settings.sync.on.double.click")).bindSelected(settings::syncOnDoubleClick)
      }
      row {
        checkBox(LatexBundle.message("settings.live.rendering")).bindSelected({ settings.liveRendering }, { enabled ->
          settings.liveRendering = enabled
          ApplicationManager.getApplication().messageBus.syncPublisher(LatexSettingsListener.TOPIC).settingsChanged()
        }).comment(LatexBundle.message("settings.live.rendering.comment"))
      }
      row {
        checkBox(LatexBundle.message("settings.invert.pdf")).bindSelected({ settings.invertPdfInDarkTheme }, { invert ->
          settings.invertPdfInDarkTheme = invert
          ApplicationManager.getApplication().messageBus.syncPublisher(LatexSettingsListener.TOPIC).settingsChanged()
        })
      }
      row {
        checkBox(LatexBundle.message("settings.math.preview")).bindSelected({ settings.mathPreview }, { enabled ->
          settings.mathPreview = enabled
          serviceIfCreated<LatexMathBrowser>()?.settingChanged(enabled)
        })
      }
      row(LatexBundle.message("settings.extra.args")) {
        textField().align(AlignX.FILL).bindText({ settings.extraArgs.orEmpty() }, { settings.extraArgs = it })
      }
      onReset { updateTools() }
      onApply { updateTools() }
    }
  }
}
