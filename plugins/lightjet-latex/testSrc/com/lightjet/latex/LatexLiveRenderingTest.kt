package com.lightjet.latex

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.file.Path

class LatexLiveRenderingTest {
  private val root = Path.of("/work/thesis")
  private val main = root.resolve("main.tex")

  private fun inline(vararg files: Pair<String, String>): String? {
    val texts = files.associate { (name, text) -> root.resolve(name) to text }
    return inlineLatexInputs(main, texts::get)
  }

  @Test
  fun `inlines nested inputs relative to the main directory`() {
    assertEquals(
      "A [B [C] b] a",
      inline(
        "main.tex" to """A [\input{chapters/b.tex}] a""",
        "chapters/b.tex" to """B [\input{parts/c.tex}] b""",
        "parts/c.tex" to "C",
      ),
    )
  }

  @Test
  fun `inlines include and adds tex to a name without an extension`() {
    assertEquals(
      "start one two end",
      inline("main.tex" to """start \include{one} \input { sub/two } end""", "one.tex" to "one", "sub/two.tex" to "two"),
    )
    assertEquals("x", inline("main.tex" to """\input{data.v2}""", "data.v2" to "x"))
  }

  @Test
  fun `keeps missing files and commented commands as written`() {
    assertEquals("""a \input{missing} b""", inline("main.tex" to """a \input{missing} b"""))
    assertEquals(
      "% \\input{one}\n\\% one",
      inline("main.tex" to "% \\input{one}\n\\% \\input{one}", "one.tex" to "one"),
    )
  }

  @Test
  fun `stops at a cycle`() {
    assertEquals(
      """main [a [b [\input{a}]]]""",
      inline("main.tex" to """main [\input{a}]""", "a.tex" to """a [\input{b}]""", "b.tex" to """b [\input{a}]"""),
    )
    assertEquals("""m \input{main}""", inline("main.tex" to """m \input{main}"""))
  }

  @Test
  fun `stops at the depth limit`() {
    val files = (0..40).map { "f$it.tex" to """$it \input{f${it + 1}}""" } + ("main.tex" to """\input{f0}""")
    val text = checkNotNull(inline(*files.toTypedArray()))
    assertEquals(true, text.contains("""\input{f"""), text)
  }

  @Test
  fun `maps each inlined line to its file and line`() {
    val chapter = root.resolve("chapter.tex")
    val source = inlineLatexSource(main, mapOf(
      main to "a\n  \\input{chapter}\nb [\\input{chapter}]\nc",
      chapter to "x\ny",
    )::get)!!
    assertEquals("a\n  x\ny\nb [x\ny]\nc", source.text)
    val expected = listOf(main to 1, chapter to 1, chapter to 2, main to 3, chapter to 2, main to 4)
    assertEquals(expected.map { (file, line) -> LatexSourceLine(file, line) }, (1..6).map { source.origin(it) })
    assertEquals(4, source.lineOf(main, 3))
    assertEquals(1, source.lineOf(main, 2))
    assertEquals(3, source.lineOf(chapter, 2))
    assertNull(source.lineOf(root.resolve("other.tex"), 1))
  }

  @Test
  fun `returns null when the main cannot be read`() {
    assertNull(inline())
  }

  @Test
  fun `edits during the delay run the action once after the last edit`() = runBlocking {
    val runs = Channel<String>(Channel.UNLIMITED)
    val debouncer = LatexDebouncer<String>(this, DELAY) { runs.send(it) }
    repeat(5) {
      debouncer.restart("main.tex")
      delay(DELAY / 5)
    }
    assertEquals("main.tex", withTimeout(TIMEOUT) { runs.receive() })
    delay(DELAY * 2)
    assertNull(runs.tryReceive().getOrNull())
  }

  @Test
  fun `each key has its own delay`() = runBlocking {
    val runs = Channel<String>(Channel.UNLIMITED)
    val debouncer = LatexDebouncer<String>(this, DELAY) { runs.send(it) }
    debouncer.restart("a.tex")
    debouncer.restart("b.tex")
    val received = withTimeout(TIMEOUT) { setOf(runs.receive(), runs.receive()) }
    assertEquals(setOf("a.tex", "b.tex"), received)
  }

  @Test
  fun `cancelling all pending keys skips their actions`() = runBlocking {
    val runs = Channel<String>(Channel.UNLIMITED)
    val debouncer = LatexDebouncer<String>(this, DELAY) { runs.send(it) }
    debouncer.restart("a.tex")
    debouncer.restart("b.tex")
    debouncer.cancelAll()
    delay(DELAY * 2)
    assertNull(runs.tryReceive().getOrNull())
  }

  private companion object {
    const val DELAY = 200L
    const val TIMEOUT = 5000L
  }
}
