package com.lightjet.latex

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.messages.Topic

/** Published on the EDT after the LaTeX settings were applied. */
internal fun interface LatexSettingsListener {
  fun settingsChanged()

  companion object {
    @Topic.AppLevel
    @JvmField
    val TOPIC = Topic("LaTeX settings", LatexSettingsListener::class.java, Topic.BroadcastDirection.NONE)
  }
}

@Service(Service.Level.APP)
@State(name = "LightJetLatexSettings", storages = [Storage("lightjet-latex.xml", roamingType = RoamingType.DISABLED)])
internal class LatexSettings : SimplePersistentStateComponent<LatexSettings.SettingsState>(SettingsState()) {
  class SettingsState : BaseState() {
    var defaultCompiler by string(LatexCompiler.TECTONIC.id)
    var tectonicPath by string()
    var latexmkPath by string()
    var synctexPath by string()
    var compileOnSave by property(true)
    var syncOnDoubleClick by property(true)
    var liveRendering by property(false)
    var invertPdfInDarkTheme by property(false)
    var extraArgs by string()
    var mathPreview by property(true)
    /** The PDF preview zoom: "fit-width", "fit-page" or a scale where 1 is 100%. */
    var previewZoom by string()
  }
}
