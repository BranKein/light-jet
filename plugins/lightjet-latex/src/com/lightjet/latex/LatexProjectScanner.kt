package com.lightjet.latex

import java.nio.file.InvalidPathException
import java.nio.file.Path

internal data class LatexPdfProject(
  val main: Path,
  val name: String,
  val compilerOverride: LatexCompiler?,
)

internal enum class LatexReferenceKind(val extension: String) {
  TEX(".tex"), SUBFILE(".tex"), GRAPHIC(""), BIB(".bib"),
}

internal data class LatexReference(val kind: LatexReferenceKind, val name: String)

internal data class LatexSource(
  val hasDocumentClass: Boolean,
  val references: Set<LatexReference>,
  val root: String?,
  val hasDocumentBody: Boolean = false,
)

private val rootDirective = Regex("""^\s*%\s*!TEX\s+root\s*=\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)
private val documentClass = Regex("""(?<!\\)\\documentclass(?![a-zA-Z])""")
private val beginDocument = Regex("""(?<!\\)\\begin\s*\{document}""")
private val reference = Regex(
  """(?<!\\)\\(includegraphics|addbibresource|bibliography|subfile|include|input)(?![a-zA-Z])\*?\s*(?:\[[^\]]*]\s*)*\{([^{}]+)}|(?<!\\)\\(input)\s+([^\s{}\\]+)"""
)
private val unfinishedReference = Regex(
  """(?<!\\)\\(?:includegraphics|addbibresource|bibliography|subfile|include|input)\*?\s*(?:\[[^\]]*]\s*)*(?:\{[^{}]*|\[[^\]]*)?$"""
)

internal fun parseLatexSource(lines: Sequence<String>): LatexSource {
  var hasDocumentClass = false
  var hasDocumentBody = false
  var root: String? = null
  var pending = ""
  val references = linkedSetOf<LatexReference>()
  for (rawLine in lines) {
    val line = rawLine.removePrefix("\uFEFF")
    if (root == null && line.trimStart().startsWith('%')) root = rootDirective.matchEntire(line)?.groupValues?.get(1)?.trim('"')
    if (pending.isEmpty() && '\\' !in line) continue
    val code = pending + withoutLatexComment(line)
    if (!hasDocumentClass) hasDocumentClass = documentClass.containsMatchIn(code)
    if (!hasDocumentBody) hasDocumentBody = beginDocument.containsMatchIn(code)
    reference.findAll(code).forEach { match ->
      val command = match.groupValues[1].ifEmpty { match.groupValues[3] }
      val argument = match.groupValues[2].ifEmpty { match.groupValues[4] }
      val kind = when (command) {
        "includegraphics" -> LatexReferenceKind.GRAPHIC
        "bibliography", "addbibresource" -> LatexReferenceKind.BIB
        "subfile" -> LatexReferenceKind.SUBFILE
        else -> LatexReferenceKind.TEX
      }
      val names = if (command == "bibliography") argument.split(',') else listOf(argument)
      names.map { it.trim().trim('"') }.filter { it.isNotBlank() }.mapTo(references) { LatexReference(kind, it) }
    }
    pending = unfinishedReference.find(code.takeLast(4096))?.value?.plus("\n").orEmpty()
  }
  return LatexSource(hasDocumentClass, references, root, hasDocumentBody)
}

private fun withoutLatexComment(line: String): String {
  var escaped = false
  for ((index, char) in line.withIndex()) {
    if (char == '%' && !escaped) return line.substring(0, index)
    escaped = char == '\\' && !escaped
  }
  return line
}

internal fun resolveLatexPath(directory: Path, value: String): Path? = try {
  directory.resolve(value).normalize()
}
catch (_: InvalidPathException) {
  null
}

internal fun Path.isLatexSource(): Boolean = fileName?.toString()?.endsWith(".tex", ignoreCase = true) == true

internal fun defaultLatexProjectName(main: Path): String {
  val stem = main.fileName.toString().substringBeforeLast('.')
  return if (stem.equals("main", ignoreCase = true)) main.parent.fileName?.toString() ?: stem else stem
}

internal data class LatexProjectGraph(
  val filesByMain: Map<Path, Set<Path>> = emptyMap(),
  val detectedMains: Set<Path> = emptySet(),
)

internal fun buildLatexProjectGraph(sources: Map<Path, LatexSource>, configuredMains: Set<Path>): LatexProjectGraph {
  val directedChildren = mutableMapOf<Path, MutableList<Path>>()
  for ((file, source) in sources) {
    val root = source.root?.let { resolveLatexPath(file.parent, if (it.endsWith(".tex", ignoreCase = true)) it else "$it.tex") }
    if (root != null && root != file && root in sources) directedChildren.getOrPut(root, ::mutableListOf).add(file)
  }
  val directedFiles = directedChildren.values.flatten().toSet()
  // A document split into a preamble file with \documentclass and a body file with \begin{document} has the including file as its main.
  val includedBy = mutableMapOf<Path, MutableList<LatexSource>>()
  for ((file, source) in sources) {
    for ((kind, name) in source.references) {
      if (kind != LatexReferenceKind.TEX) continue
      val target = resolveLatexPath(file.parent, if (name.endsWith(".tex", ignoreCase = true)) name else "$name.tex") ?: continue
      includedBy.getOrPut(target, ::mutableListOf).add(source)
    }
  }
  fun isDocumentPart(file: Path, source: LatexSource): Boolean = includedBy[file].orEmpty().any {
    if (source.hasDocumentClass) !source.hasDocumentBody && it.hasDocumentBody else it.hasDocumentClass
  }
  val candidates = sources.keys.filter {
    val source = sources.getValue(it)
    (source.hasDocumentClass || source.hasDocumentBody) && it !in directedFiles && !isDocumentPart(it, source)
  }
  val filesByMain = linkedMapOf<Path, Set<Path>>()
  val subfiles = mutableSetOf<Path>()
  for (main in (candidates + configuredMains.filter { it in sources }).distinct().sorted()) {
    val visited = mutableSetOf<Path>()
    val pending = ArrayDeque<Path>()
    pending.add(main)
    while (pending.isNotEmpty()) {
      val file = pending.removeLast()
      if (!visited.add(file)) continue
      directedChildren[file]?.let(pending::addAll)
      for ((kind, name) in sources[file]?.references.orEmpty()) {
        val path = resolveLatexPath(main.parent, name) ?: continue
        val target = when {
          kind == LatexReferenceKind.GRAPHIC -> {
            if ('.' !in path.fileName.toString()) {
              for (extension in graphicExtensions) resolveLatexPath(main.parent, name + extension)?.let(pending::add)
            }
            path
          }
          (kind == LatexReferenceKind.TEX || kind == LatexReferenceKind.SUBFILE) && !path.isLatexSource() ->
            resolveLatexPath(main.parent, name + kind.extension) ?: continue
          kind == LatexReferenceKind.BIB && !name.endsWith(kind.extension, ignoreCase = true) ->
            resolveLatexPath(main.parent, name + kind.extension) ?: continue
          else -> path
        }
        if (kind == LatexReferenceKind.SUBFILE && target != main) subfiles.add(target)
        pending.add(target)
      }
    }
    filesByMain[main] = visited
  }
  val detectedMains = candidates.filterTo(linkedSetOf()) { it !in subfiles }
  return LatexProjectGraph(filesByMain.filterKeys { it in detectedMains || it in configuredMains }, detectedMains)
}

private val graphicExtensions = listOf(".pdf", ".png", ".jpg", ".jpeg", ".eps", ".svg")
