package com.lightjet.latex.math

import com.intellij.codeInsight.hint.TooltipController
import com.intellij.codeInsight.hint.TooltipGroup
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.event.EditorMouseMotionListener
import com.intellij.openapi.editor.ex.EditorMarkupModel
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.HintHint
import com.intellij.ui.awt.RelativePoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class LatexMathDiagnostics(
  private val browser: LatexMathBrowser,
  private val scope: CoroutineScope,
  private val editor: Editor,
  private val file: VirtualFile,
  lifetime: Disposable,
) {
  private var update: Job? = null
  private var snapshot: Snapshot? = null
  private var validThrough = Int.MAX_VALUE
  private var cachedMacros: Map<String, String>? = null
  private val checked = mutableMapOf<LatexFormula, LatexMathError?>()
  private val highlighters = mutableListOf<RangeHighlighter>()
  private val tooltipGroup = TooltipGroup("lightjet.latex.math", 0)

  init {
    editor.document.addDocumentListener(object : DocumentListener {
      override fun documentChanged(event: DocumentEvent) {
        validThrough = minOf(validThrough, event.offset)
        removeHighlighters()
        schedule()
      }
    }, lifetime)
    editor.addEditorMouseMotionListener(object : EditorMouseMotionListener {
      override fun mouseMoved(event: EditorMouseEvent) = showTooltip(event)
    }, lifetime)
    editor.addEditorMouseListener(object : EditorMouseListener {
      override fun mouseExited(event: EditorMouseEvent) = hideTooltip()
    }, lifetime)
    Disposer.register(lifetime) {
      update?.cancel()
      removeHighlighters()
    }
    schedule()
  }

  fun caretLookup(stamp: Long, offset: Int): (CharSequence) -> LatexMathRegion? {
    val previous = snapshot
    if (previous?.stamp == stamp) return { previous.index.findAtCaret(offset) }
    val safeStart = previous?.index?.safeStart(minOf(validThrough, offset)) ?: 0
    return { text -> LatexMathRegions.findAtCaret(text, offset, safeStart) }
  }

  private fun schedule() {
    update?.cancel()
    update = scope.launch(Dispatchers.EDT) {
      delay(300)
      val document = editor.document
      val stamp = document.modificationStamp
      val text = document.immutableCharSequence
      val (index, formulas) = withContext(Dispatchers.Default) {
        val index = LatexMathRegions.index(text)
        index to index.regions.map {
          LatexFormula(text.subSequence(it.contentStart, it.contentEnd).toString(), it.display)
        }
      }
      if (document.modificationStamp != stamp) return@launch
      snapshot = Snapshot(stamp, index)
      validThrough = Int.MAX_VALUE
      removeHighlighters()
      if (formulas.isEmpty()) {
        checked.clear()
        cachedMacros = null
        return@launch
      }
      val macros = readAction { LatexMacroCollector.collect(file, document) }
      if (document.modificationStamp != stamp) return@launch
      if (cachedMacros != macros) {
        checked.clear()
        cachedMacros = macros
      }
      val current = formulas.toSet()
      checked.keys.retainAll(current)
      // Small batches let a new popup render between diagnostic calls in the shared page.
      for (batch in current.filterNot { checked.containsKey(it) }.chunked(64)) {
        val results = browser.check(batch, macros) ?: break
        if (document.modificationStamp != stamp) return@launch
        for ((formula, result) in batch.zip(results)) checked[formula] = result
      }
      if (document.modificationStamp != stamp) return@launch
      for ((region, formula) in index.regions.zip(formulas)) {
        checked[formula]?.let { highlight(region, it) }
      }
    }
  }

  private fun highlight(region: LatexMathRegion, error: LatexMathError) {
    val length = region.contentEnd - region.contentStart
    if (error.start !in 0 until length || error.end !in (error.start + 1)..length) return
    val highlighter = editor.markupModel.addRangeHighlighter(
      CodeInsightColors.ERRORS_ATTRIBUTES,
      region.contentStart + error.start,
      region.contentStart + error.end,
      HighlighterLayer.ERROR,
      HighlighterTargetArea.EXACT_RANGE,
    )
    highlighter.errorStripeTooltip = "<html>${StringUtil.escapeXmlEntities(error.message)}</html>"
    highlighters.add(highlighter)
  }

  private fun showTooltip(event: EditorMouseEvent) {
    if (highlighters.isEmpty()) return
    val offset = event.offset
    val position = highlighters.binarySearch { it.startOffset.compareTo(offset) }
    val marker = highlighters.getOrNull(if (position >= 0) position else -position - 2)
    val tooltip = marker?.errorStripeTooltip as? String
    if (!event.isOverText || marker == null || !marker.isValid || offset >= marker.endOffset || tooltip == null) {
      hideTooltip()
      return
    }
    val model = editor.markupModel as? EditorMarkupModel ?: return
    val renderer = model.errorStripTooltipRendererProvider.calcTooltipRenderer(tooltip)
    val mouse = event.mouseEvent
    TooltipController.getInstance().showTooltipByMouseMove(
      editor, RelativePoint(mouse), renderer, false, tooltipGroup, HintHint(mouse).setAwtTooltip(true),
    )
  }

  private fun hideTooltip() {
    TooltipController.getInstance().cancelTooltip(tooltipGroup, null, true)
  }

  private fun removeHighlighters() {
    if (highlighters.isEmpty()) return
    hideTooltip()
    for (highlighter in highlighters) {
      if (highlighter.isValid) editor.markupModel.removeHighlighter(highlighter)
    }
    highlighters.clear()
  }

  private data class Snapshot(val stamp: Long, val index: LatexMathRegions.Index)
}
