// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.idea.customization.base.lightjet.icons

import com.intellij.openapi.diagnostic.logger
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

internal object LightJetAtomRules {
  private val fileRules by lazy { loadRules("file_rules.tsv", allowFileTypes = true) }
  private val folderRules by lazy { loadRules("folder_rules.tsv", allowFileTypes = false) }

  fun fileIconPath(name: String, path: String, fileTypeName: String): String? {
    return matchIconPath(fileRules, name, path, fileTypeName)
  }

  fun folderIconPath(name: String, path: String): String? {
    return matchIconPath(folderRules, name, path, fileTypeName = null)
  }

  private fun matchIconPath(rules: List<Rule>, name: String, path: String, fileTypeName: String?): String? {
    for (rule in rules) {
      if (rule.matches(name, path, fileTypeName)) return rule.iconPath
    }
    return null
  }

  private fun loadRules(table: String, allowFileTypes: Boolean): List<Rule> {
    val stream = LightJetAtomRules::class.java.getResourceAsStream("/lightjet/atom/$table")
    if (stream == null) {
      logger<LightJetAtomRules>().warn("Missing Atom icon rule table $table")
      return emptyList()
    }

    val rules = ArrayList<Rule>()
    stream.bufferedReader().useLines { lines ->
      for (line in lines.drop(1)) {
        val columns = line.split('\t', limit = 6)
        if (columns.size < 5) continue
        val (name, kind, pattern, _, iconPath) = columns
        when (kind) {
          "regex" -> {
            try {
              rules.add(RegexRule(Pattern.compile(pattern), '/' in pattern, iconPath))
            }
            catch (e: PatternSyntaxException) {
              logger<LightJetAtomRules>().warn("Invalid Atom icon rule '$name' in $table", e)
            }
          }
          "type" -> if (allowFileTypes) rules.add(TypeRule(pattern, iconPath))
        }
      }
    }
    return rules
  }

  private sealed interface Rule {
    val iconPath: String

    fun matches(name: String, path: String, fileTypeName: String?): Boolean
  }

  private class RegexRule(
    private val pattern: Pattern,
    private val matchPath: Boolean,
    override val iconPath: String,
  ) : Rule {
    override fun matches(name: String, path: String, fileTypeName: String?): Boolean {
      return pattern.matcher(if (matchPath) path else name).find()
    }
  }

  private class TypeRule(private val typeName: String, override val iconPath: String) : Rule {
    override fun matches(name: String, path: String, fileTypeName: String?): Boolean {
      return typeName == fileTypeName
    }
  }
}
