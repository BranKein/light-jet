package com.lightjet.latex

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LatexLiveRenderingTest {
  @Test
  fun `compiles only an unsaved LaTeX project source with live rendering on`() {
    assertEquals(LiveRenderStep.COMPILE, liveRenderStep(enabled = true, inLatexProject = true, unsaved = true, editing = false))
    assertEquals(LiveRenderStep.SKIP, liveRenderStep(enabled = false, inLatexProject = true, unsaved = true, editing = false))
    assertEquals(LiveRenderStep.SKIP, liveRenderStep(enabled = true, inLatexProject = false, unsaved = true, editing = false))
    assertEquals(LiveRenderStep.SKIP, liveRenderStep(enabled = true, inLatexProject = true, unsaved = false, editing = false))
  }

  @Test
  fun `waits for the next pause while a lookup or template is active`() {
    assertEquals(LiveRenderStep.WAIT, liveRenderStep(enabled = true, inLatexProject = true, unsaved = true, editing = true))
    assertEquals(LiveRenderStep.SKIP, liveRenderStep(enabled = true, inLatexProject = true, unsaved = false, editing = true))
  }

  @Test
  fun `edits during the delay run the action once after the last edit`() = runBlocking {
    val runs = Channel<String>(Channel.UNLIMITED)
    val debouncer = LatexDebouncer<String>(this, DELAY) { runs.send(it); true }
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
    val debouncer = LatexDebouncer<String>(this, DELAY) { runs.send(it); true }
    debouncer.restart("a.tex")
    debouncer.restart("b.tex")
    val received = withTimeout(TIMEOUT) { setOf(runs.receive(), runs.receive()) }
    assertEquals(setOf("a.tex", "b.tex"), received)
  }

  @Test
  fun `an action that returns false runs again after another pause`() = runBlocking {
    val runs = Channel<Int>(Channel.UNLIMITED)
    var attempts = 0
    val debouncer = LatexDebouncer<String>(this, DELAY) {
      attempts++
      runs.send(attempts)
      attempts == 2
    }
    debouncer.restart("main.tex")
    assertEquals(listOf(1, 2), withTimeout(TIMEOUT) { listOf(runs.receive(), runs.receive()) })
    delay(DELAY * 2)
    assertNull(runs.tryReceive().getOrNull())
  }

  @Test
  fun `cancelling all pending keys skips their actions`() = runBlocking {
    val runs = Channel<String>(Channel.UNLIMITED)
    val debouncer = LatexDebouncer<String>(this, DELAY) { runs.send(it); true }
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
