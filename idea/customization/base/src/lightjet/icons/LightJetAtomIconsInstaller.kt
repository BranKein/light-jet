// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.idea.customization.base.lightjet.icons

import com.intellij.ide.ApplicationInitializedListener
import com.intellij.openapi.util.IconLoader

internal class LightJetAtomIconsInstaller : ApplicationInitializedListener {
  override suspend fun execute() {
    IconLoader.installPathPatcher(LightJetAtomIconPathPatcher())
  }
}
