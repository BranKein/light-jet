package com.lightjet.latex

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Path

internal data class LatexProjectEdit(
  val name: String? = null,
  val compilerId: String? = null,
  val hidden: Boolean = false,
) {
  val compiler: LatexCompiler?
    get() = LatexCompiler.entries.firstOrNull { it.id == compilerId }
}

@OptIn(ExperimentalSerializationApi::class)
private val configJson = Json {
  prettyPrint = true
  prettyPrintIndent = "  "
}

internal fun readLatexProjectConfig(root: Path, text: String): Map<Path, LatexProjectEdit> {
  val config = configJson.parseToJsonElement(text).jsonObject
  val projects = config["projects"]?.jsonArray.orEmpty()
  return buildMap {
    for (element in projects) {
      val entry = element.jsonObject
      val main = entry.string("main") ?: throw IllegalArgumentException("Missing main")
      val path = resolveLatexPath(root, main)?.takeIf(Path::isLatexSource) ?: throw IllegalArgumentException("Invalid main")
      val ignore = entry["ignore"]?.jsonPrimitive?.boolean ?: false
      put(path, LatexProjectEdit(entry.string("name"), entry.string("compiler"), ignore))
    }
  }
}

private fun JsonObject.string(key: String): String? {
  val value = get(key) ?: return null
  require(value is JsonPrimitive && value.isString)
  return value.content
}

internal fun writeLatexProjectConfig(root: Path, entries: Map<Path, LatexProjectEdit>): String {
  val content = buildJsonObject {
    put("projects", buildJsonArray {
      for ((main, entry) in entries.toSortedMap()) {
        add(buildJsonObject {
          put("main", root.relativize(main).joinToString("/"))
          entry.name?.let { put("name", it) }
          entry.compilerId?.let { put("compiler", it) }
          if (entry.hidden) put("ignore", true)
        })
      }
    })
  }
  return configJson.encodeToString(content) + "\n"
}
