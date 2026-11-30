package com.lightjet.latex.math

internal data class LatexMathRegion(
  val start: Int,
  val end: Int,
  val contentStart: Int,
  val contentEnd: Int,
  val display: Boolean,
  val closed: Boolean,
) {
  fun containsCaret(offset: Int): Boolean = offset in contentStart..contentEnd && (offset < end || !closed)
}

internal object LatexMathRegions {
  private val mathEnvironments = setOf("equation", "align", "gather", "multline", "eqnarray", "math", "displaymath", "alignat", "flalign")

  fun findAll(text: CharSequence): List<LatexMathRegion> = scan(text, 0).toList()

  /** Use a paragraph boundary from [Index.safeStart], or zero when there is no previous index. */
  fun findAtCaret(text: CharSequence, offset: Int, safeStart: Int): LatexMathRegion? =
    scan(text, safeStart, stopOpeningAt = offset).firstOrNull { it.containsCaret(offset) }

  fun index(text: CharSequence): Index {
    val checkpoints = arrayListOf(0)
    val regions = scan(text, 0, checkpoint = checkpoints::add).toList()
    return Index(regions, checkpoints)
  }

  class Index(val regions: List<LatexMathRegion>, private val checkpoints: List<Int>) {
    fun findAtCaret(offset: Int): LatexMathRegion? =
      regions.getOrNull(atOrBefore(regions.binarySearchBy(offset) { it.start }))?.takeIf { it.containsCaret(offset) }

    fun safeStart(offset: Int): Int = checkpoints[atOrBefore(checkpoints.binarySearch(offset))]

    private fun atOrBefore(result: Int): Int = if (result >= 0) result else -result - 2
  }

  private fun scan(
    text: CharSequence,
    start: Int,
    stopOpeningAt: Int = text.length,
    checkpoint: ((Int) -> Unit)? = null,
  ): Sequence<LatexMathRegion> = sequence {
    var index = start
    var opening: Opening? = null
    var environmentDepth = 0
    while (index < text.length) {
      if (opening == null && index > stopOpeningAt) break
      val skipped = LatexMathSyntax.skipLiteral(text, index)
      if (skipped != index) {
        index = skipped
        continue
      }
      val token = when (text[index]) {
        '$' -> if (text.startsAt(index, "$$") && opening?.close != "$") "$$" else "$"
        '\\' -> text.subSequence(index, LatexMathSyntax.commandEnd(text, index)).toString()
        else -> ""
      }
      val environment = if (token == "\\begin" || token == "\\end")
        LatexMathSyntax.environment(text, index + token.length) else null
      val next = environment?.end ?: index + token.length.coerceAtLeast(1)
      val active = opening
      if (active == null) {
        opening = when (token) {
          "$", "$$" -> Opening(index, next, token, token == "$$")
          "\\(" -> Opening(index, next, "\\)", false)
          "\\[" -> Opening(index, next, "\\]", true)
          "\\begin" -> environment?.takeIf { it.name.removeSuffix("*") in mathEnvironments }?.let {
            environmentDepth = 1
            Opening(index, index, "\\end", true, it.name)
          }
          else -> null
        }
      }
      else if (active.environment != null && environment?.name == active.environment) {
        environmentDepth += if (token == "\\begin") 1 else -1
        if (environmentDepth == 0) {
          yield(active.region(next, next, closed = true))
          opening = null
        }
      }
      else if (active.environment == null && token == active.close) {
        yield(active.region(next, index, closed = true))
        opening = null
      }
      else if (active.close == "$" && text[index] == '\n' && isParagraphEnd(text, index)) {
        yield(active.region(index, index, closed = false))
        opening = null
      }
      if (checkpoint != null && opening == null && text[index] == '\n' && endsBlankLine(text, index)) checkpoint(next)
      index = next
    }
    opening?.let { yield(it.region(text.length, text.length, closed = false)) }
  }

  private fun isParagraphEnd(text: CharSequence, offset: Int): Boolean {
    var next = offset + 1
    while (next < text.length && isHorizontalSpace(text[next])) next++
    return next == text.length || text[next] == '\n'
  }

  private fun endsBlankLine(text: CharSequence, offset: Int): Boolean {
    var previous = offset - 1
    while (previous >= 0 && isHorizontalSpace(text[previous])) previous--
    return previous < 0 || text[previous] == '\n'
  }

  private fun isHorizontalSpace(character: Char): Boolean = character == ' ' || character == '\t' || character == '\r'

  private data class Opening(
    val start: Int,
    val contentStart: Int,
    val close: String,
    val display: Boolean,
    val environment: String? = null,
  ) {
    fun region(end: Int, contentEnd: Int, closed: Boolean): LatexMathRegion =
      LatexMathRegion(start, end, contentStart, contentEnd, display, closed)
  }
}

internal object LatexMathSyntax {
  private val literalEnvironments = setOf("verbatim", "lstlisting", "minted")

  data class Environment(val name: String, val end: Int)

  fun commandEnd(text: CharSequence, start: Int): Int {
    var end = (start + 1).coerceAtMost(text.length)
    if (end < text.length && text[end].isLetter()) {
      while (end < text.length && text[end].isLetter()) end++
    }
    else if (end < text.length && text[end] != '\n') end++
    return end
  }

  fun environment(text: CharSequence, afterCommand: Int): Environment? {
    var start = afterCommand
    while (start < text.length && text[start].isWhitespace()) start++
    if (text.getOrNull(start) != '{') return null
    var end = start + 1
    while (end < text.length && (text[end].isLetter() || text[end] == '*')) end++
    if (text.getOrNull(end) != '}') return null
    return Environment(text.subSequence(start + 1, end).toString(), end + 1)
  }

  fun skipLiteral(text: CharSequence, start: Int): Int {
    if (text[start] == '%') return lineEnd(text, start)
    if (text[start] != '\\') return start
    if (text.startsAt(start, "\\verb") && text.getOrNull(start + 5)?.isLetter() != true) {
      var delimiter = start + 5
      if (text.getOrNull(delimiter) == '*') delimiter++
      val marker = text.getOrNull(delimiter) ?: return text.length
      if (marker.isWhitespace()) return delimiter
      val end = lineEnd(text, delimiter)
      var next = delimiter + 1
      while (next < end && text[next] != marker) next++
      return (next + 1).coerceAtMost(end)
    }
    if (!text.startsAt(start, "\\begin")) return start
    val environment = environment(text, start + 6) ?: return start
    if (environment.name.removeSuffix("*") !in literalEnvironments) return start
    for (index in environment.end until text.length) {
      if (text.startsAt(index, "\\end")) {
        val close = environment(text, index + 4)
        if (close?.name == environment.name) return close.end
      }
    }
    return text.length
  }

  private fun lineEnd(text: CharSequence, offset: Int): Int {
    var end = offset
    while (end < text.length && text[end] != '\n') end++
    return end
  }
}

internal fun CharSequence.startsAt(offset: Int, token: String): Boolean =
  offset + token.length <= length && regionMatches(offset, token, 0, token.length)
