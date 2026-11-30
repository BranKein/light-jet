package com.lightjet.latex.preview

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.nio.file.Path

class LatexSynctexTest {
  private val directory = Path.of("workspace", "thesis").toAbsolutePath()

  @Test
  fun `parses the first edit record`() {
    val output = """
      This is SyncTeX command line utility, version 1.5
      SyncTeX result begin
      Output:/out/main.pdf
      Input:/workspace/thesis/./chap/one.tex
      Line:3
      Column:-1
      Offset:0
      Context:
      Input:/workspace/thesis/main.tex
      Line:9
      Column:4
      SyncTeX result end
    """.trimIndent()
    assertEquals(LatexSynctexSource("/workspace/thesis/./chap/one.tex", 3, null), parseSynctexEdit(output))
    assertEquals(LatexSynctexSource("main.tex", 1, 5), parseSynctexEdit("Input:main.tex\nLine:0\nColumn:5"))
  }

  @Test
  fun `turns the first view box into a top-left viewer target`() {
    val output = """
      This is SyncTeX command line utility, version 1.5
      SyncTeX result begin
      Output:/out/main.pdf
      Page:1
      x:171.128296
      y:134.764618
      h:133.768356
      v:136.701797
      W:343.711060
      H:8.855677
      before:
      offset:-1
      middle:
      after:
      Page:2
      h:1
      v:2
      W:3
      H:4
      SyncTeX result end
    """.trimIndent()
    val target = parseSynctexView(output)!!
    assertEquals(1, target.page)
    assertEquals(133.768356, target.x, 1e-9)
    assertEquals(136.701797 - 8.855677, target.y, 1e-9)
    assertEquals(343.711060, target.w, 1e-9)
    assertEquals(8.855677, target.h, 1e-9)
  }

  @Test
  fun `ignores output without a result`() {
    val empty = "This is SyncTeX command line utility, version 1.5\nSyncTeX result begin\nSyncTeX result end\n"
    assertNull(parseSynctexEdit(empty))
    assertNull(parseSynctexView(empty))
    assertNull(parseSynctexView("Page:1\nh:1\nv:2\nW:3"))
    assertNull(parseSynctexEdit("Input:main.tex\nLine:x"))
  }

  @Test
  fun `resolves input names against the main folder`() {
    val one = directory.resolve("chap/one.tex")
    val files = setOf(one, directory.resolve("intro.tex"))
    assertEquals(one, resolveSynctexInput("${directory}/./chap/one.tex", directory, files::contains))
    assertEquals(one, resolveSynctexInput("./chap/one.tex", directory, files::contains))
    assertEquals(directory.resolve("intro.tex"), resolveSynctexInput("intro", directory, files::contains))
    assertNull(resolveSynctexInput("missing", directory, files::contains))
  }
}
