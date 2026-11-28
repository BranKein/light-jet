// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.idea.customization.base.lightjet.icons

import com.intellij.ide.plugins.cl.PluginAwareClassLoader
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.IconPathPatcher
import org.w3c.dom.Element
import java.util.concurrent.ConcurrentHashMap
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

internal class LightJetAtomIconPathPatcher : IconPathPatcher() {
  private val resourceLoader = LightJetAtomIconPathPatcher::class.java.classLoader
  private val rules = loadRules()
  private val patchedPaths = ConcurrentHashMap<String, String>()

  override fun patchPath(path: String, classLoader: ClassLoader?): String? {
    if ((classLoader as? PluginAwareClassLoader)?.pluginDescriptor?.name == "Randomness") return null
    return patchedPaths.computeIfAbsent(path) { findReplacement(it) ?: NO_REPLACEMENT }.takeUnless { it == NO_REPLACEMENT }
  }

  override fun getContextClassLoader(path: String, originalClassLoader: ClassLoader?): ClassLoader? {
    return if (patchPath(path, originalClassLoader) != null) resourceLoader else originalClassLoader
  }

  private fun findReplacement(path: String): String? {
    val trySvg = path.endsWith(".png") || path.endsWith(".gif")
    for ((remove, append) in rules) {
      val candidate = REPEATED_SLASHES.replace("$RESOURCE_ROOT/$append/${path.replaceFirst(remove, "")}", "/")
      if (trySvg) {
        val svg = candidate.dropLast(4) + ".svg"
        if (resourceLoader.getResource(svg) != null) return "/$svg"
      }
      if (resourceLoader.getResource(candidate) != null) return "/$candidate"
    }
    return null
  }

  private fun loadRules(): List<Rule> {
    val stream = resourceLoader.getResourceAsStream("lightjet/atom/icon_patchers.xml")
    if (stream == null) {
      logger<LightJetAtomIconPathPatcher>().warn("Missing Atom icon path patcher rules")
      return emptyList()
    }

    val factory = DocumentBuilderFactory.newDefaultInstance()
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    val document = stream.use { factory.newDocumentBuilder().parse(it) }
    return buildList {
      for (tag in listOf("iconPatcher", "glyphPatcher", "filePatcher")) {
        val rules = document.getElementsByTagName(tag)
        for (index in 0 until rules.length) {
          val element = rules.item(index) as Element
          // Arrows and Checkboxes are opt-in settings in the Atom plugin, off by default; keep the platform icons.
          if (element.getAttribute("name") !in OPT_IN_PATCHERS) {
            add(Rule(element.getAttribute("remove"), element.getAttribute("append")))
          }
        }
      }
    }
  }

  private data class Rule(val remove: String, val append: String)

  private companion object {
    private const val RESOURCE_ROOT = "lightjet/atom/ui"
    private const val NO_REPLACEMENT = ""
    private val OPT_IN_PATCHERS = setOf("Arrows", "Checkboxes")
    private val REPEATED_SLASHES = Regex("/{2,}")
  }
}
