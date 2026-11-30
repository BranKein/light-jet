package com.lightjet.latex.math

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ScreenUtil
import com.intellij.ui.scale.JBUIScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.awt.Point
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import javax.swing.JComponent
import javax.swing.SwingUtilities

internal class LatexMathPopup(
  private val browser: LatexMathBrowser,
  private val scope: CoroutineScope,
  val editor: Editor,
  private val file: VirtualFile,
  private val caretLookup: (Long, Int) -> (CharSequence) -> LatexMathRegion?,
  lifetime: Disposable,
) {
  private var update: Job? = null
  private var popup: JBPopup? = null
  private var popupSize: Dimension? = null
  private var region: LatexMathRegion? = null
  private var regionStamp = -1L

  val isVisible: Boolean get() = popup?.isVisible == true

  init {
    editor.caretModel.addCaretListener(object : CaretListener {
      override fun caretPositionChanged(event: CaretEvent) {
        if (regionStamp == editor.document.modificationStamp && region?.containsCaret(editor.caretModel.offset) == false) hide()
        schedule()
      }
    }, lifetime)
    editor.document.addDocumentListener(object : DocumentListener {
      override fun documentChanged(event: DocumentEvent) = schedule()
    }, lifetime)
    editor.scrollingModel.addVisibleAreaListener({
      val size = popupSize
      if (!caretIsVisible()) hide()
      else if (size != null && isVisible && editor.contentComponent.isShowing) popup?.setLocation(placement(size))
    }, lifetime)
    val focusListener = object : FocusAdapter() {
      override fun focusGained(e: FocusEvent) = schedule()
      override fun focusLost(e: FocusEvent) = hide()
    }
    editor.contentComponent.addFocusListener(focusListener)
    Disposer.register(lifetime) {
      editor.contentComponent.removeFocusListener(focusListener)
      hide()
    }
    schedule()
  }

  fun schedule() {
    update?.cancel()
    if (!editor.contentComponent.isFocusOwner) return
    update = scope.launch(Dispatchers.EDT) {
      delay(80)
      if (!canShow()) return@launch
      val document = editor.document
      val text = document.immutableCharSequence
      val stamp = document.modificationStamp
      val offset = editor.caretModel.offset
      val lookup = caretLookup(stamp, offset)
      val preview = withContext(Dispatchers.Default) {
        val found = lookup(text) ?: return@withContext null
        if (found.contentStart == found.contentEnd) return@withContext null
        found to LatexFormula(text.subSequence(found.contentStart, found.contentEnd).toString(), found.display)
      }
      if (preview == null) {
        close()
        return@launch
      }
      val (found, formula) = preview
      val macros = readAction { LatexMacroCollector.collect(file, document) }
      if (document.modificationStamp != stamp || editor.caretModel.offset != offset || !canShow()) return@launch
      region = found
      regionStamp = stamp
      browser.render(this@LatexMathPopup, found, formula, macros)
    }
  }

  fun show(component: JComponent, width: Int, height: Int) {
    if (!canShow() || width <= 0 || height <= 0) return
    val anchor = caretOnScreen()
    val screen = ScreenUtil.getScreenRectangle(anchor)
    val border = JBUIScale.scale(2)
    val size = Dimension(width.coerceAtMost(screen.width - border) + border, height.coerceAtMost(screen.height - border) + border)
    val location = placement(size)
    val previousSize = popupSize
    popupSize = size
    val existing = popup?.takeIf { it.isVisible }
    if (existing != null) {
      if (previousSize == size) {
        existing.setLocation(location)
        return
      }
      // Resizing the open window left the shared browser at its first size; reopen it at the new size instead.
      existing.cancel()
      popup = null
    }
    component.background = editor.colorsScheme.defaultBackground
    component.preferredSize = Dimension(size.width - border, size.height - border)
    popup = JBPopupFactory.getInstance().createComponentPopupBuilder(component, null)
      .setFocusable(false)
      .setRequestFocus(false)
      .setCancelKeyEnabled(false)
      .setCancelOnClickOutside(false)
      .setBelongsToGlobalPopupStack(false)
      .setShowBorder(true)
      .createPopup()
      .also { it.showInScreenCoordinates(editor.contentComponent, location) }
  }

  fun hide() {
    update?.cancel()
    update = null
    close()
  }

  private fun close() {
    popup?.cancel()
    popup = null
    popupSize = null
    region = null
    browser.hidden(this)
  }

  private fun caretIsVisible(): Boolean =
    editor.scrollingModel.visibleArea.contains(editor.visualPositionToXY(editor.caretModel.visualPosition))

  private fun canShow(): Boolean =
    !editor.isDisposed && editor.contentComponent.isShowing && editor.contentComponent.isFocusOwner && caretIsVisible()

  private fun caretOnScreen(): Point = editor.visualPositionToXY(editor.caretModel.visualPosition).also {
    SwingUtilities.convertPointToScreen(it, editor.contentComponent)
  }

  private fun placement(size: Dimension): Point {
    val caret = caretOnScreen()
    val screen = ScreenUtil.getScreenRectangle(caret)
    val gap = JBUIScale.scale(3)
    val above = caret.y - size.height - gap
    val y = if (above >= screen.y) above else caret.y + editor.lineHeight + gap
    return Point(
      caret.x.coerceIn(screen.x, maxOf(screen.x, screen.x + screen.width - size.width)),
      y.coerceIn(screen.y, maxOf(screen.y, screen.y + screen.height - size.height)),
    )
  }
}

internal class LatexMathEscapeHandler(private val original: EditorActionHandler) : EditorActionHandler() {
  override fun isEnabledForCaret(editor: Editor, caret: Caret, dataContext: DataContext?): Boolean =
    serviceIfCreated<LatexMathBrowser>()?.isVisible(editor) == true || original.isEnabled(editor, caret, dataContext)

  override fun doExecute(editor: Editor, caret: Caret?, dataContext: DataContext?) {
    if (serviceIfCreated<LatexMathBrowser>()?.dismiss(editor) != true) original.execute(editor, caret, dataContext)
  }

  override fun executeInCommand(editor: Editor, dataContext: DataContext?): Boolean = original.executeInCommand(editor, dataContext)
}
