# Codex brief: LightJet T3 Code panel plugin

Plan: `docs/lightjet-t3-plugin.md` (Korean). This brief covers plan steps 1–6. Step 0 (spike) is skipped by the user's choice.

## 1. Goal

Add a bundled plugin with a right-side tool window "T3 Code" that shows the local T3 Code web UI in a JCEF browser for the current project.

## 2. Files to create or change

New module `plugins/lightjet-t3code/`:
- `plugins/lightjet-t3code/intellij.lightjet.t3code.iml`
- `plugins/lightjet-t3code/resources/META-INF/plugin.xml` (plugin id `com.lightjet.t3code`, name `T3 Code`, vendor `LightJet`)
- `plugins/lightjet-t3code/resources/messages/T3CodeBundle.properties` (all user-visible strings)
- `plugins/lightjet-t3code/src/com/lightjet/t3code/*.kt`:
  - `T3CodeBundle.kt` (DynamicBundle)
  - `T3Server.kt`: server discovery
  - `T3Cli.kt`: runs `~/.t3/bin/t3`
  - `T3CodeToolWindowFactory.kt` and `T3CodePanel.kt`

Registration:
- `.idea/modules.xml`: add the module line next to `plugins/markdown/jcef/intellij.markdown.jcef.iml` (line ~1143), same format.
- `build/src/org/jetbrains/intellij/build/IdeaCommunityProperties.kt`, line ~121: in the LightJet product, add `"intellij.lightjet.t3code"` to `productLayout.bundledPluginModules`. Keep the existing `removeAll(LIGHTJET_EXCLUDED_PLUGINS)`.
- Run `./build/jpsModelToBazel.cmd`. It generates `plugins/lightjet-t3code/BUILD.bazel` and updates other BUILD files. Do not write BUILD.bazel by hand.

## 3. Patterns to follow

- Module dependencies (iml): copy the relevant `orderEntry` lines from `plugins/markdown/jcef/intellij.markdown.jcef.iml`. You need `intellij.libraries.jcef`, `intellij.platform.ui.jcef`, `intellij.platform.core`, `intellij.platform.core.ui`, `intellij.platform.ide`, `intellij.platform.ide.core`, `intellij.platform.projectModel`, `intellij.platform.util.ui`, `intellij.libraries.kotlinx.coroutines.core`, `kotlin-stdlib`. Add `intellij.libraries.kotlinx.serialization.json` or jackson only if needed for JSON.
- plugin.xml dependencies: same as `plugins/markdown/jcef/resources/intellij.markdown.jcef.xml`, i.e. `<plugin id="com.intellij.modules.jcef"/>`, `<module name="intellij.libraries.jcef"/>`, `<module name="intellij.platform.ui.jcef"/>`. Look at another simple bundled plugin's `plugin.xml` for the top-level `<idea-plugin>` form and `<dependencies>`.
- Browser API: `com.intellij.ui.jcef.JBCefApp.isSupported()`, `JBCefBrowser.createBuilder().setUrl(...).build()`, `Disposer.register(...)`. See `platform/ui.jcef/jcef/JBCefBrowserBuilder.java`.
- Process runs: `com.intellij.execution.configurations.GeneralCommandLine` + `ExecUtil.execAndGetOutput` (or `CapturingProcessHandler`), off the EDT (`Dispatchers.IO` or `ApplicationManager.getApplication().executeOnPooledThread`).

## 4. Behavior

**Server discovery (`T3Server`):**
- Home is `$T3CODE_HOME`, or `~/.t3` when unset.
- Read `<home>/userdata/server-runtime.json`. Fields: `host` (e.g. 127.0.0.1), `port` (3773), `pid`, `origin`.
- Report one of three states:
  - **NotInstalled**: neither `<home>/bin/t3` nor `/Applications/T3 Code (Beta).app` exists.
  - **NotRunning**: the json file is missing, the pid is not alive (`ProcessHandle.of(pid).isPresent`), or `GET http://host:port/` does not return 200 within 2 s.
  - **Ready(baseUrl)**.

**Tool window:**
- id `T3 Code`, anchor right, `secondary=false`. Use a generic icon such as `AllIcons.Toolwindows.ToolWindowMessages`. Implement it as `DumbAware`.
- Create the JCEF browser lazily, only when the tool window content is first shown. Register a `ToolWindowManagerListener` or build the content in `createToolWindowContent`. Do not start JCEF at IDE startup.
- Dispose the browser with the tool window content / project.
- If `JBCefApp.isSupported()` is false, show a label with the message.
- Show the state in a panel:
  - **NotInstalled**: show a message.
  - **NotRunning**: show a button "Open T3 Code". It runs `t3 app <projectBasePath>` (or `open -a "T3 Code (Beta)"`), then polls the state every 1 s for up to 30 s.
  - **Ready**: show the browser.
- Add a toolbar on the tool window with:
  - **Reload**: browser reload.
  - **Pair again**: runs pairing.
  - **Open in T3 Code app**: `t3 app <path>`.

**Pairing:**
- When Ready and the user has never paired in this IDE, run `t3 pair --ttl 5m --label LightJet` to pair. Track this with a `PropertiesComponent.getInstance()` application-level flag `lightjet.t3code.paired`.
- Parse the stdout line starting with `Pairing URL:` and load that URL in the browser.
- Set the flag after loading.
- **Never log, print or store the URL or token.** Only log "pairing started/failed".
- After the first pairing, load `baseUrl` directly.
- "Pair again" ignores the flag.

**Project mapping:**
- Before loading, run `t3 project add <projectBasePath>` once per project. Ignore an "already exists" error and continue.
- Then load `baseUrl + "/"`. The web UI's routes are `/projects/$projectKey` and `/threads/$environmentId/$threadId`. The projectKey is computed client-side, so do not try to build it. The root URL is enough.

**Sync:** when the tool window loses focus (`ToolWindowManagerListener.stateChanged`, or a focus listener on the browser component), call `VirtualFileManager.getInstance().asyncRefresh(null)`. Throttle it to at most once per 2 s.

## 4b. Editor integration (user approved both)

These facts come from the T3 web bundle (`/Applications/T3 Code (Beta).app/Contents/Resources/app.asar`, web client assets).

**A. Open T3 file links in the LightJet editor.**
- In chat, file links render as `<a class="chat-markdown-file-link" href="...">`. React's onClick on them opens T3's own preview panel.
- After each page load (`CefLoadHandler.onLoadEnd`, main frame), inject JS that adds a capture-phase listener: `document.addEventListener('click', h, true)`. When `e.target.closest('a.chat-markdown-file-link')` matches, the listener calls `preventDefault()` and `stopPropagation()`, then sends the `href` to Kotlin through a `JBCefJSQuery`. Look at existing uses of `JBCefJSQuery.create` in the repo for the pattern.
- In Kotlin, parse the href:
  - It is a plain absolute path, a `file://` URL, or a path relative to the project base.
  - It may end with a line suffix: `#L12`, `#L12-20`, `:12` or `:12:5`.
- Resolve the path with `LocalFileSystem.getInstance().refreshAndFindFileByNioFile`. Open it on the EDT with `OpenFileDescriptor(project, vf, line-1, col-1).navigate(true)`.
- If the file does not resolve, do nothing in Kotlin and let the normal T3 behavior run. To make that possible, the JS asks Kotlin first, and Kotlin replies through the query callback. If that is too complex, keep it simple: always intercept, and log a warning when the file is missing.
- Only plain left clicks are intercepted. Clicks with a modifier key keep T3's behavior.

**B. Add LightJet code to the T3 composer as a mention.**
- The composer accepts drops whose `dataTransfer` has the type `application/x-t3code-composer-mention`. Its value is mention text, and the composer calls `insertMentionAtEnd(value + " ")`.
- T3's own mention text for a file is a markdown link: `[<file name>](<absolute path>)`. Several files are joined with a space.
- Add an action `LightJet.T3Code.AddToChat` with the text "Add to T3 Code" in the bundle.
  - Put it in `EditorPopupMenu`, `ProjectViewPopupMenu` and `EditorTabPopupMenu`.
  - Default shortcut: `meta alt K` in the `$default` keymap.
  - Follow the `actions` skill rules: `ActionUpdateThread.BGT` and DumbAware.
- What the action builds:
  - For the selected file(s), the mention text described above.
  - For an editor selection, the same text with `#L<start>-<end>` appended inside the parentheses. Example: `[Foo.kt](/abs/Foo.kt#L10-20)`.
- After building the text, the action opens and activates the T3 Code tool window and creates the browser if needed. It then runs JS that finds the composer and dispatches synthetic `dragenter`, `dragover` and `drop` events at it, carrying `new DataTransfer()` with `setData('application/x-t3code-composer-mention', text)`.
  - The composer is the focused `[contenteditable="true"]` or `textarea` inside the chat composer form. Use the last one on the page if none is focused.
  - Pass `text` through a JSON string literal; never concatenate raw text into JS.
- If the drop finds no composer (no thread open), copy the text to the clipboard. Then show a balloon: "Open a thread in T3 Code first; the mention was copied."
- Drag and drop: set a Swing `DropTarget` / `TransferHandler` on the browser's component. It accepts `DataFlavor.javaFileListFlavor`, which project view drags provide. On drop, insert the files as mentions the same way. If JCEF's OSR component already consumes drops and this cannot work cleanly, skip drag and report it. The action is the required part.

## 5. Out of scope

- Do not touch any other plugin, platform module, or `docs/` file except this module, `.idea/modules.xml`, `IdeaCommunityProperties.kt`, and the BUILD files generated by `jpsModelToBazel`.
- No Run/Debug code, no new registry keys, no Marketplace changes.
- Keep `.iml` files canonical: IDE format, no comments, no trailing newline at EOF.
- Do not run the installer build (`installers.cmd`); the lead does it.
- Do not launch or control LightJet.

## 6. Done when

1. `./build/jpsModelToBazel.cmd` succeeds.
2. `bazel build //plugins/lightjet-t3code/...` succeeds. Use the repo's bazel wrapper (`./bazel.cmd`) if plain `bazel` is not on PATH.
3. `git status` shows only the files listed in section 2 plus the generated BUILD changes.
4. Commit in two commits: `- feat: add the T3 Code tool window plugin` (sections 2–4), then `- feat: open T3 Code file links in the editor and add code mentions` (section 4b). Stage files by explicit path. No push.

## 7. If blocked

If anything is blocked, stop and report. Examples: a dependency name does not resolve, the Bazel build fails for reasons outside this module, or the plugin.xml form is unclear. Do not guess or widen the scope.
