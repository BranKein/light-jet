package com.lightjet.latex

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.annotations.Nls
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JPanel

/** Keeps the latest compilation visible even if it started before the tool window opened. */
internal class LatexCompileLog {
  data class Snapshot(
    val compilation: Long,
    val firstLine: Long,
    val nextLine: Long,
    val newLines: List<String>,
    val status: @Nls String,
  )

  private var main: Path? = null
  private var compilation = 0L
  private var nextLine = 0L
  private var status = LatexBundle.message("compile.status.idle")
  private val lines = ArrayDeque<String>()
  private val changes = MutableStateFlow(0L)

  @Synchronized
  fun started(main: Path) {
    this.main = main
    compilation++
    nextLine = 0L
    lines.clear()
    status = LatexBundle.message("compile.status.running", main.fileName)
    changes.value++
  }

  @Synchronized
  fun output(main: Path, line: String) {
    if (main != this.main) return
    if (lines.size == MAX_LINES) lines.removeFirst()
    lines.addLast(line)
    nextLine++
    changes.value++
  }

  @Synchronized
  fun finished(result: LatexCompileResult) {
    if (result.main != main) return
    status = result.status()
    changes.value++
  }

  fun observe(scope: CoroutineScope, update: (Snapshot) -> Unit) {
    scope.launch {
      var compilation = -1L
      var nextLine = 0L
      changes.collect {
        val snapshot = snapshot(compilation, nextLine)
        update(snapshot)
        compilation = snapshot.compilation
        nextLine = snapshot.nextLine
      }
    }
  }

  @Synchronized
  private fun snapshot(previousCompilation: Long, previousNextLine: Long): Snapshot {
    val firstLine = nextLine - lines.size
    val skip = if (compilation == previousCompilation) (previousNextLine - firstLine).coerceAtLeast(0).toInt() else 0
    return Snapshot(compilation, firstLine, nextLine, lines.drop(skip), status)
  }

  companion object {
    private const val MAX_LINES = 5000
  }
}

internal class LatexLogPanel(log: LatexCompileLog, scope: CoroutineScope) : JPanel(BorderLayout()) {
  val textArea = JBTextArea().apply {
    isEditable = false
    accessibleContext.accessibleName = LatexBundle.message("compile.log.accessible.name")
  }
  private val status = JBLabel(LatexBundle.message("compile.status.idle"))
  private var compilation = -1L
  private var firstLine = 0L
  private var nextLine = 0L

  init {
    add(JBScrollPane(textArea), BorderLayout.CENTER)
    add(status, BorderLayout.SOUTH)
    log.observe(scope, ::update)
  }

  private fun update(snapshot: LatexCompileLog.Snapshot) {
    val followOutput = textArea.caretPosition == textArea.document.length
    if (snapshot.compilation != compilation || snapshot.firstLine >= nextLine) {
      if (textArea.document.length != 0) textArea.text = ""
    }
    else if (snapshot.firstLine > firstLine) {
      val removedLines = (snapshot.firstLine - firstLine).toInt()
      textArea.document.remove(0, textArea.getLineStartOffset(removedLines))
    }
    if (snapshot.newLines.isNotEmpty()) textArea.append(snapshot.newLines.joinToString("\n", postfix = "\n"))
    if (followOutput) textArea.caretPosition = textArea.document.length
    status.text = snapshot.status
    compilation = snapshot.compilation
    firstLine = snapshot.firstLine
    nextLine = snapshot.nextLine
  }
}
