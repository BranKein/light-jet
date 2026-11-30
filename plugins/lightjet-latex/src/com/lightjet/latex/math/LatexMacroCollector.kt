package com.lightjet.latex.math

import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import java.io.IOException

internal object LatexMacroCollector {
  private val cacheKey = Key.create<ParsedFile>("lightjet.latex.macros")

  // Keep include resolution here so it can be replaced by the LaTeX project graph.
  fun collect(file: VirtualFile, document: Document): Map<String, String> {
    val documents = FileDocumentManager.getInstance()
    val macros = LinkedHashMap<String, String>()
    val active = HashSet<VirtualFile>()
    fun collectFrom(current: VirtualFile, source: Document?) {
      ProgressManager.checkCanceled()
      if (!active.add(current)) return
      for (directive in directives(current, source)) {
        when (directive) {
          is LatexMacroParser.Definition -> applyDefinition(macros, directive)
          is LatexMacroParser.Include -> {
            val relativePath = directive.path.let { if (it.endsWith(".tex", ignoreCase = true)) it else "$it.tex" }
            val included = current.parent?.findFileByRelativePath(relativePath) ?: continue
            if (!included.isDirectory) collectFrom(included, documents.getCachedDocument(included))
          }
        }
      }
      active.remove(current)
    }
    collectFrom(file, document)
    return macros
  }

  private fun directives(file: VirtualFile, document: Document?): List<LatexMacroParser.Directive> {
    val version = Version(file.modificationStamp, document?.modificationStamp)
    val cached = file.getUserData(cacheKey)
    if (cached?.version == version) return cached.directives
    val text = document?.immutableCharSequence ?: try {
      VfsUtilCore.loadText(file)
    }
    catch (_: IOException) {
      return emptyList()
    }
    return LatexMacroParser.parse(text).also { file.putUserData(cacheKey, ParsedFile(version, it)) }
  }

  private data class Version(val fileStamp: Long, val documentStamp: Long?)
  private data class ParsedFile(val version: Version, val directives: List<LatexMacroParser.Directive>)
}

internal object LatexMacroParser {
  sealed interface Directive
  data class Definition(val name: String, val body: String, val provide: Boolean = false) : Directive
  data class Include(val path: String) : Directive

  fun macros(text: CharSequence): Map<String, String> {
    val macros = LinkedHashMap<String, String>()
    parse(text).filterIsInstance<Definition>().forEach { applyDefinition(macros, it) }
    return macros
  }

  fun parse(text: CharSequence): List<Directive> = buildList {
    val reader = Reader(text)
    while (reader.offset < text.length) {
      val skipped = LatexMathSyntax.skipLiteral(text, reader.offset)
      if (skipped != reader.offset) {
        reader.offset = skipped
        continue
      }
      if (text[reader.offset] != '\\') {
        reader.offset++
        continue
      }
      val command = reader.command() ?: continue
      val afterCommand = reader.offset
      val directive = when (command) {
        "\\newcommand", "\\renewcommand", "\\providecommand" -> reader.definition(command == "\\providecommand")
        "\\def" -> reader.def()
        "\\DeclareMathOperator" -> reader.operator()
        "\\input", "\\include" -> reader.include()
        else -> null
      }
      if (directive != null) add(directive)
      else reader.offset = afterCommand
    }
  }

  private class Reader(private val text: CharSequence) {
    var offset = 0

    fun command(): String? {
      if (text.getOrNull(offset) != '\\') return null
      val start = offset
      offset = LatexMathSyntax.commandEnd(text, start)
      return text.subSequence(start, offset).toString().takeIf { it.length > 1 }
    }

    fun definition(provide: Boolean): Definition? {
      take('*')
      val name = name() ?: return null
      if (at('[')) {
        val arity = group('[', ']')?.trim()?.toIntOrNull()?.takeIf { it in 0..9 } ?: return null
        // KaTeX string macros do not accept optional defaults.
        if (arity > 0 && at('[') && group('[', ']') == null) return null
      }
      return group('{', '}')?.let { Definition(name, it, provide) }
    }

    fun def(): Definition? {
      space()
      val name = command() ?: return null
      space()
      var parameter = '1'
      while (text.getOrNull(offset) == '#' && text.getOrNull(offset + 1) == parameter && parameter <= '9') {
        offset += 2
        parameter++
      }
      return group('{', '}')?.let { Definition(name, it) }
    }

    fun operator(): Definition? {
      val operator = if (take('*')) "\\operatorname*" else "\\operatorname"
      val name = name() ?: return null
      return group('{', '}')?.let { Definition(name, "$operator{$it}") }
    }

    fun include(): Include? {
      space()
      val path = if (at('{')) group('{', '}') else {
        val start = offset
        while (offset < text.length && !text[offset].isWhitespace() && text[offset] !in "%\\{}") offset++
        text.subSequence(start, offset).toString()
      }
      return path?.trim()?.takeIf { it.isNotEmpty() && '\\' !in it && '\n' !in it }?.let(::Include)
    }

    private fun name(): String? {
      if (!take('{')) return command()
      space()
      val name = command() ?: return null
      return name.takeIf { take('}') }
    }

    private fun group(open: Char, close: Char): String? {
      if (!take(open)) return null
      val body = StringBuilder()
      var depth = 1
      var braces = 0
      while (offset < text.length) {
        val character = text[offset]
        if (character == '%') {
          offset = LatexMathSyntax.skipLiteral(text, offset)
          if (text.getOrNull(offset) == '\n') offset++
          continue
        }
        if (character == '\\') {
          val end = LatexMathSyntax.commandEnd(text, offset)
          body.append(text, offset, end)
          offset = end
          continue
        }
        offset++
        if (open == '[') {
          if (character == '{') braces++
          if (character == '}') braces--
        }
        if (braces == 0) {
          if (character == close && --depth == 0) return body.toString()
          if (character == open) depth++
        }
        body.append(character)
      }
      return null
    }

    private fun at(character: Char): Boolean {
      space()
      return text.getOrNull(offset) == character
    }

    private fun take(character: Char): Boolean {
      if (!at(character)) return false
      offset++
      return true
    }

    private fun space() {
      while (offset < text.length) {
        when {
          text[offset].isWhitespace() -> offset++
          text[offset] == '%' -> offset = LatexMathSyntax.skipLiteral(text, offset)
          else -> return
        }
      }
    }
  }
}

private fun applyDefinition(macros: MutableMap<String, String>, definition: LatexMacroParser.Definition) {
  if (!definition.provide || definition.name !in macros) macros[definition.name] = definition.body
}
