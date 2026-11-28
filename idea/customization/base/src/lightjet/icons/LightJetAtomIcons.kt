// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.idea.customization.base.lightjet.icons

import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vfs.VirtualFile
import java.util.concurrent.ConcurrentHashMap
import javax.swing.Icon

internal object LightJetAtomIcons {
  private val icons = ConcurrentHashMap<String, Icon>()

  fun getIcon(file: VirtualFile): Icon? {
    val iconPath = if (file.isDirectory) {
      LightJetAtomRules.folderIconPath(file.name, file.path)
    }
    else {
      LightJetAtomRules.fileIconPath(file.name, file.path, file.fileType.name)
    }
    return iconPath?.let {
      icons.computeIfAbsent(it) { path ->
        IconLoader.getIcon("/lightjet/atom/$path", LightJetAtomIcons::class.java.classLoader)
      }
    }
  }
}
