package com.lightjet.latex

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.UI
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.ManagingFS
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.util.messages.Topic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

internal fun interface LatexProjectsListener {
  fun projectsChanged()

  companion object {
    @Topic.ProjectLevel
    @JvmField
    val TOPIC = Topic("LaTeX projects", LatexProjectsListener::class.java, Topic.BroadcastDirection.NONE)
  }
}

@Service(Service.Level.PROJECT)
internal class LatexProjectsService(private val project: Project, private val scope: CoroutineScope) {
  private data class Snapshot(
    val projects: List<LatexPdfProject> = emptyList(),
    val projectsByFile: Map<Path, List<LatexPdfProject>> = emptyMap(),
    val texFilesByMain: Map<Path, Set<Path>> = emptyMap(),
    val detectedMains: Set<Path> = emptySet(),
  )

  @Volatile private var snapshot = Snapshot()
  @Volatile private var lastViewed: Path? = null
  @Volatile private var roots = emptyList<Path>()
  private val base = project.basePath?.let { Path.of(it).toAbsolutePath().normalize() }
  private val configPath = base?.let(::latexProjectConfigPath)
  private val wakeup = Channel<Unit>(Channel.CONFLATED)
  private val pending = Changes()
  private val manualSave = ThreadLocal<Document>()

  private class Edit(val main: Path, val update: (LatexProjectEdit) -> LatexProjectEdit)

  private class Changes {
    val paths = mutableSetOf<Path>()
    val saved = mutableMapOf<Path, VirtualFile>()
    val autoCompile = mutableSetOf<Path>()
    val manual = linkedMapOf<Path, Path?>()
    val edits = mutableListOf<Edit>()
  }

  init {
    project.messageBus.connect(scope).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
      override fun after(events: List<VFileEvent>) = filesChanged(events)
    })
    scope.launch(Dispatchers.IO) {
      roots = readAction {
        ProjectRootManager.getInstance(project).contentRoots
          .filter { it.isInLocalFileSystem }.map { it.toNioPath().toAbsolutePath().normalize() }
      }.ifEmpty { listOfNotNull(base) }.distinct()
      val sources = mutableMapOf<Path, LatexSource>()
      roots.forEach { scan(it, sources) }
      var edits = loadConfig().orEmpty()
      publish(sources, edits)
      for (signal in wakeup) {
        val changes = drainChanges()
        // Wait for the VFS write action which delivered this batch to finish before reading from disk.
        readAction { }
        val saved = changes.saved.filterValues { file ->
          try {
            ManagingFS.getInstance().flushPendingUpdates(file)
            true
          }
          catch (e: IOException) {
            thisLogger().warn("Could not flush saved LaTeX file ${file.path}", e)
            false
          }
        }
        var changed = false
        for (path in changes.paths) {
          if (path in changes.saved && path !in saved) continue
          changed = refresh(path, sources) || changed
        }
        for (edit in changes.edits) {
          saveEdit(edit)?.let {
            changed = changed || edits != it
            edits = it
          }
        }
        if (changed) publish(sources, edits)
        val compile = linkedSetOf<Path>()
        for ((file, requestedMain) in changes.manual) {
          if (file in changes.saved && file !in saved) continue
          val main = requestedMain ?: preferredProject(file)?.main ?: file
          markViewed(main)
          compile.add(main)
        }
        for (file in changes.autoCompile) {
          if (file in saved && file !in changes.manual) preferredProject(file)?.main?.let(compile::add)
        }
        if (compile.isNotEmpty()) {
          val compiler = project.service<LatexCompileService>()
          compile.forEach(compiler::compile)
        }
      }
    }
  }

  fun projects(): List<LatexPdfProject> = snapshot.projects

  fun projectsFor(file: Path): List<LatexPdfProject> = snapshot.projectsByFile[file.toAbsolutePath().normalize()].orEmpty()

  fun macroFiles(main: Path): Set<Path> = snapshot.texFilesByMain[main.toAbsolutePath().normalize()].orEmpty()

  fun markViewed(main: Path) {
    lastViewed = main.toAbsolutePath().normalize()
  }

  fun preferredProject(file: Path): LatexPdfProject? {
    val available = projectsFor(file)
    val viewed = lastViewed
    return available.firstOrNull { it.main == viewed } ?: available.firstOrNull()
  }

  fun compileManually(file: Path, document: Document? = null, requestedMain: Path? = null) {
    if (document != null) {
      manualSave.set(document)
      try {
        FileDocumentManager.getInstance().saveDocument(document)
      }
      finally {
        manualSave.remove()
      }
    }
    synchronized(pending) { pending.manual[file.toAbsolutePath().normalize()] = requestedMain }
    wakeup.trySend(Unit)
  }

  fun canAddMain(file: Path): Boolean = file.isLatexSource() && inContent(file)

  fun edit(main: Path, update: (LatexProjectEdit) -> LatexProjectEdit) {
    synchronized(pending) { pending.edits.add(Edit(main.toAbsolutePath().normalize(), update)) }
    wakeup.trySend(Unit)
  }

  private fun saveEdit(edit: Edit): Map<Path, LatexProjectEdit>? {
    val path = configPath ?: return null
    val root = base ?: return null
    return try {
      val existing = readConfig(path, root)
      val entries = existing.orEmpty().toMutableMap()
      val entry = edit.update(entries[edit.main] ?: LatexProjectEdit())
      if (entry == LatexProjectEdit() && edit.main in snapshot.detectedMains) entries.remove(edit.main)
      else entries[edit.main] = entry
      if (entries != existing.orEmpty()) {
        val text = writeLatexProjectConfig(root, entries)
        Files.createDirectories(path.parent)
        val temp = Files.createTempFile(path.parent, path.fileName.toString(), ".tmp")
        try {
          Files.writeString(temp, text)
          Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
        finally {
          Files.deleteIfExists(temp)
        }
      }
      entries
    }
    catch (e: IOException) {
      showConfigError(path, e)
      null
    }
    catch (e: IllegalArgumentException) {
      showConfigError(path, e)
      null
    }
  }

  private fun showConfigError(path: Path, error: Exception) {
    thisLogger().warn("Could not update $path", error)
    scope.launch(Dispatchers.UI + ModalityState.any().asContextElement()) {
      Messages.showErrorDialog(project, LatexBundle.message("projects.config.error", path), LatexBundle.message("projects.title"))
    }
  }

  private fun loadConfig(): Map<Path, LatexProjectEdit>? {
    val path = configPath ?: return emptyMap()
    val baseDirectory = base ?: return emptyMap()
    return try {
      readConfig(path, baseDirectory)
    }
    catch (e: IOException) {
      thisLogger().warn("Could not read $path", e)
      null
    }
    catch (e: IllegalArgumentException) {
      thisLogger().warn("Invalid $path", e)
      null
    }
  }

  private fun readConfig(path: Path, root: Path): Map<Path, LatexProjectEdit>? = try {
    readLatexProjectConfig(root, Files.readString(path))
  }
  catch (_: NoSuchFileException) {
    null
  }

  private fun filesChanged(events: List<VFileEvent>) {
    var wake = false
    synchronized(pending) {
      for (event in events) {
        if (event.fileSystem !is LocalFileSystem) continue
        val directory = if (event is VFileCreateEvent) event.isDirectory else event.file?.isDirectory == true
        val oldPath = when (event) {
          is VFileMoveEvent -> event.oldPath
          is VFilePropertyChangeEvent -> if (event.isRename) event.oldPath else continue
          else -> null
        }
        val pathString = event.path
        if (!directory && !pathString.isWatchedFileName() && oldPath?.isWatchedFileName() != true) continue
        val path = Path.of(pathString).normalize()
        for (affected in listOfNotNull(oldPath?.let { Path.of(it).normalize() }, path)) {
          if ((directory || affected.isLatexSource()) && inContent(affected, directory)) {
            wake = pending.paths.add(affected) || wake
          }
        }
        val isSource = (path.isLatexSource() || path.isBibliography()) && inContent(path)
        if (event is VFileContentChangeEvent && event.isFromSave && isSource) {
          val file = event.file
          pending.saved[path] = file
          wake = true
          if (service<LatexSettings>().getState().compileOnSave &&
              manualSave.get()?.let(FileDocumentManager.getInstance()::getFile) != file) {
            pending.autoCompile.add(path)
          }
        }
      }
    }
    if (wake) wakeup.trySend(Unit)
  }

  private fun drainChanges(): Changes = synchronized(pending) {
    Changes().apply {
      paths.addAll(pending.paths)
      saved.putAll(pending.saved)
      autoCompile.addAll(pending.autoCompile)
      manual.putAll(pending.manual)
      edits.addAll(pending.edits)
      pending.paths.clear()
      pending.saved.clear()
      pending.autoCompile.clear()
      pending.manual.clear()
      pending.edits.clear()
    }
  }

  private fun inContent(path: Path, directory: Boolean = false): Boolean {
    val containingDirectory = if (directory) path else path.parent ?: return false
    return roots.ifEmpty { listOfNotNull(base) }.any { root ->
      containingDirectory.startsWith(root) &&
      (containingDirectory == root || root.relativize(containingDirectory).none { it.toString().isSkippedDirectory() })
    }
  }

  private fun refresh(path: Path, sources: MutableMap<Path, LatexSource>): Boolean {
    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
      val before = sources.filterKeys { it.startsWith(path) }
      val after = mutableMapOf<Path, LatexSource>()
      scan(path, after)
      if (before == after) return false
      sources.keys.removeAll(before.keys)
      sources.putAll(after)
      return true
    }
    if (path.isLatexSource() && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
      val source = readSource(path) ?: return false
      return sources.put(path, source) != source
    }
    return sources.keys.removeAll { it.startsWith(path) }
  }

  private fun scan(directory: Path, into: MutableMap<Path, LatexSource>) {
    try {
      Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
          scope.ensureActive()
          return if (dir != directory && dir.fileName.toString().isSkippedDirectory()) FileVisitResult.SKIP_SUBTREE
          else FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
          scope.ensureActive()
          if (attrs.isRegularFile && file.isLatexSource()) readSource(file)?.let { into[file] = it }
          return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
      })
    }
    catch (e: IOException) {
      thisLogger().warn("Could not scan LaTeX sources under $directory", e)
    }
  }

  private fun readSource(file: Path): LatexSource? = try {
    Files.newInputStream(file).bufferedReader().useLines { lines ->
      parseLatexSource(lines.onEach { scope.ensureActive() })
    }
  }
  catch (e: IOException) {
    thisLogger().warn("Could not read LaTeX source $file", e)
    null
  }

  private fun publish(sources: Map<Path, LatexSource>, edits: Map<Path, LatexProjectEdit>) {
    val graph = buildLatexProjectGraph(sources, edits.keys)
    val projects = graph.filesByMain.keys.map { main ->
      val edit = edits[main]
      LatexPdfProject(main, edit?.name ?: defaultLatexProjectName(main), edit?.compiler)
    }
    val byFile = mutableMapOf<Path, MutableList<LatexPdfProject>>()
    val texFiles = mutableMapOf<Path, Set<Path>>()
    for (pdfProject in projects) {
      val files = graph.filesByMain.getValue(pdfProject.main)
      for (file in files) byFile.getOrPut(file, ::mutableListOf).add(pdfProject)
      texFiles[pdfProject.main] = files.filterTo(linkedSetOf()) { it in sources }
    }
    val updated = Snapshot(projects, byFile, texFiles, graph.detectedMains)
    if (updated == snapshot) return
    snapshot = updated
    project.messageBus.syncPublisher(LatexProjectsListener.TOPIC).projectsChanged()
  }
}

internal class LatexProjectsStartup : ProjectActivity {
  override suspend fun execute(project: Project) {
    project.service<LatexProjectsService>()
  }
}

private fun String.isSkippedDirectory(): Boolean = startsWith('.') || this == "out" || this == "node_modules"

private fun String.isWatchedFileName(): Boolean =
  endsWith(".tex", ignoreCase = true) || endsWith(".bib", ignoreCase = true)

private fun Path.isBibliography(): Boolean = fileName?.toString()?.endsWith(".bib", ignoreCase = true) == true
