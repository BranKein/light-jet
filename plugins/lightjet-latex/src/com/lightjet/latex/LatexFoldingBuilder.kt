package com.lightjet.latex

import com.intellij.lang.ASTNode
import com.intellij.lang.folding.FoldingBuilderEx
import com.intellij.lang.folding.FoldingDescriptor
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement

/** Folds each multi-line `\begin{name}` ... `\end{name}` environment in a .tex file. */
internal class LatexFoldingBuilder : FoldingBuilderEx(), DumbAware {
  override fun buildFoldRegions(root: PsiElement, document: Document, quick: Boolean): Array<FoldingDescriptor> {
    if (root.containingFile?.virtualFile?.extension?.equals("tex", ignoreCase = true) != true) return FoldingDescriptor.EMPTY_ARRAY
    val node = root.node ?: return FoldingDescriptor.EMPTY_ARRAY
    return latexEnvironmentFolds(document.charsSequence).map { FoldingDescriptor(node, it) }.toTypedArray()
  }

  override fun getPlaceholderText(node: ASTNode): String = "..."

  override fun isCollapsedByDefault(node: ASTNode): Boolean = false
}

private val environmentToken = Regex("""%[^\n]*|\\\\|\\%|\\(begin|end)\s*\{([^{}]*)}""")
private val verbatimEnvironments = setOf("verbatim", "verbatim*", "lstlisting", "minted", "comment")

/** Returns the ranges from the end of each `\begin` line to its matching `\end`. */
internal fun latexEnvironmentFolds(text: CharSequence): List<TextRange> {
  val open = ArrayList<Pair<String, Int>>()
  val folds = ArrayList<TextRange>()
  for (match in environmentToken.findAll(text)) {
    val kind = match.groupValues[1]
    if (kind.isEmpty()) continue
    val name = match.groupValues[2].trim()
    val inVerbatim = open.lastOrNull()?.first in verbatimEnvironments
    if (kind == "begin") {
      if (inVerbatim) continue
      val lineEnd = text.indexOf('\n', match.range.last + 1).takeIf { it >= 0 } ?: continue
      open.add(name to lineEnd)
      continue
    }
    val index = open.indexOfLast { it.first == name }
    if (index < 0 || inVerbatim && index != open.lastIndex) continue
    val start = open[index].second
    while (open.size > index) open.removeLast()
    if (start < match.range.first) folds.add(TextRange(start, match.range.first))
  }
  return folds.sortedBy { it.startOffset }
}
