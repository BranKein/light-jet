package com.lightjet.t3code

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@Service(Service.Level.APP)
@State(name = "LightJetT3CodeSettings", storages = [Storage("lightjet-t3code.xml", roamingType = RoamingType.DISABLED)])
internal class T3CodeSettings : SimplePersistentStateComponent<T3CodeSettings.SettingsState>(SettingsState()) {
  var autoStartServer: Boolean
    get() = state.autoStartServer
    set(value) {
      state.autoStartServer = value
    }

  class SettingsState : BaseState() {
    var autoStartServer by property(true)
  }
}
