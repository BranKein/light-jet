package com.lightjet.t3code

import com.intellij.openapi.vfs.DeprecatedVirtualFileSystem
import com.intellij.openapi.vfs.NonPhysicalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Names T3 tabs as `lightjet-t3://thread/<id>/<title>` or `settings/<title>` so the IDE restores them on startup. */
internal class T3ThreadFileSystem : DeprecatedVirtualFileSystem(), NonPhysicalFileSystem {
  override fun getProtocol(): String = PROTOCOL

  override fun findFileByPath(path: String): VirtualFile? {
    val parts = path.split('/')
    val title = URLDecoder.decode(parts.last(), StandardCharsets.UTF_8)
    return when {
      parts.size == 3 && parts[0] == "thread" && parts[1].isNotEmpty() -> T3ThreadVirtualFile(parts[1], title)
      parts.size == 2 && parts[0] == "settings" -> T3ThreadVirtualFile(null, title)
      // An unsent draft has nothing to restore.
      else -> null
    }
  }

  override fun refresh(asynchronous: Boolean) {}

  override fun refreshAndFindFileByPath(path: String): VirtualFile? = findFileByPath(path)

  companion object {
    private const val PROTOCOL = "lightjet-t3"

    fun getInstance(): T3ThreadFileSystem = VirtualFileManager.getInstance().getFileSystem(PROTOCOL) as T3ThreadFileSystem

    fun path(threadId: String?, title: String, isDraft: Boolean): String {
      val encodedTitle = URLEncoder.encode(title, StandardCharsets.UTF_8)
      return when {
        isDraft -> "draft/$encodedTitle"
        threadId == null -> "settings/$encodedTitle"
        else -> "thread/$threadId/$encodedTitle"
      }
    }
  }
}
