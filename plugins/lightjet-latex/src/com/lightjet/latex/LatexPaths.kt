package com.lightjet.latex

import com.intellij.openapi.application.PathManager
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

internal fun latexPathKey(path: Path): String {
  val digest = MessageDigest.getInstance("SHA-256").digest(path.toAbsolutePath().normalize().toString().toByteArray())
  return HexFormat.of().formatHex(digest, 0, 8)
}

internal fun latexProjectConfigPath(root: Path): Path =
  PathManager.getConfigDir().resolve("lightjet-latex/projects/${latexPathKey(root)}.json")

internal fun latexOutputDir(main: Path): Path =
  PathManager.getSystemDir().resolve("lightjet-latex/out/${latexPathKey(main)}")
