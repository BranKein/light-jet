// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.lightjet

import com.intellij.openapi.application.PathMacroContributor
import java.nio.file.Path

/**
 * LightJet ships without the Maven plugin, which normally defines `$MAVEN_REPOSITORY$`.
 * Without it, projects such as intellij-community report the macro as undefined and may save library paths expanded.
 */
internal class LightJetMavenRepositoryMacroContributor : PathMacroContributor {
  override fun registerPathMacros(macros: MutableMap<String, String>, legacyMacros: MutableMap<String, String>) {
    val repository = System.getProperty("maven.repo.local") ?: Path.of(System.getProperty("user.home"), ".m2", "repository").toString()
    macros.putIfAbsent("MAVEN_REPOSITORY", repository)
  }
}
