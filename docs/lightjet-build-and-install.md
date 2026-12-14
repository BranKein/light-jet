# LightJet build and install

How agents build and install LightJet on macOS and Windows (see [Windows](#windows)). Names and folders follow [lightjet-versioning.md](lightjet-versioning.md).

## Build

| Variant | Command | Output |
| --- | --- | --- |
| Dev | `./installers.cmd -Dintellij.build.target.os=current -Dintellij.build.target.arch=current -Dlightjet.variant=dev` | `out/idea-ce/artifacts/LightJet-Dev-<version>-aarch64.dmg` |
| Daily | the same without `-Dlightjet.variant=dev`; add `-Dbuild.number=262.11879.<counter>` for a release | `out/idea-ce/artifacts/LightJet-<version>-aarch64.dmg` |

- A build takes several minutes. Run it in the background and write the log to `~/LightJet-builds/<name>.log`.
- `installers.cmd` exits 0 even when the build fails. Check that the dmg exists and search the log for `Exception`.
- To check only that code compiles, build the module targets, for example `./bazel.cmd build //platform/configuration-store-impl:configurationStore-impl //platform/platform-impl:ide-impl`. Target names come from `name = "…"` in each `BUILD.bazel`, not from the folder name.
- Codex cannot run the build or the install steps (its sandbox blocks the log folder, quitting apps and `/Applications`). The lead session does them.

## Install

1. Quit the app: `osascript -e 'tell application id "com.lightjet.dev" to quit'` (daily: `com.lightjet.app`). Wait until the process is gone.
2. `hdiutil attach -nobrowse <dmg>`, `rm -rf "/Applications/LightJet Dev.app"` (daily: `LightJet.app`), `ditto` the app from the volume, `hdiutil detach`.
3. `lsregister -f` the installed app, then `open` it.
4. Check `bin/idea.properties` in the app for the `~/.lightjet…` paths and `Info.plist` for the bundle id and version.
5. Look for new `ERROR` or `SEVERE` lines in `~/.lightjet-dev/logs/idea.log` (daily: `~/.lightjet/logs/idea.log`).

Known issues:

- The first `open` after a reinstall sometimes does nothing. Check with `pgrep -f "<app>/Contents/MacOS"` and open it again.
- A quit sent by `osascript` can return "user canceled (-128)" when the app shows an exit confirmation. The app then keeps running.
- A JCEF SEVERE at startup ("JBCefApp$Holder <clinit> requests ProxyMigrationService") is old and harmless.

## Windows

The daily build is installed per user in `%LOCALAPPDATA%\Programs\LightJet` (process `idea64.exe`). Data lives in `%USERPROFILE%\.lightjet`, as on macOS.

### Full build and install

- Build with the same `installers.cmd` command. Output: `out/idea-ce/artifacts/LightJet-<version>.exe`. It takes about 10 minutes even when Bazel compiles everything from cache: most of the time goes to the distribution layout (documentation, searchable options, Maven artifacts) and the NSIS installer.
- The installer asks for elevation (UAC). From an agent session, `LightJet-<version>.exe /S /D=<dir>` ends with exit code 1223 (cancelled) because nobody can approve the prompt. Ask the user to run the installer, or use the quick plugin update below when only bundled plugins changed.

### Quick update of one bundled plugin

When a change touches only the code or resources of a plugin with a single jar (for example `plugins/lightjet-t3code`), skip the installer:

1. Quit LightJet and wait until `idea64.exe` from the install folder is gone.
2. `powershell -ExecutionPolicy Bypass -File tools/lightjet-patch-plugin.ps1 -Plugin lightjet-t3code` (pass `-Target` when the Bazel target name differs from the folder name). It compiles the plugin with Bazel (seconds with a warm cache), builds the jar from the Bazel output plus `META-INF/plugin.xml` and the searchable options of the last full build in `out/idea-ce/dist.all`, and replaces the installed jar. The previous jar stays next to it as `<name>.jar.bak`.
3. Start `idea64.exe` again and check `~/.lightjet/logs/idea.log`.

Limits: changes to `plugin.xml`, to the plugin's dependencies, or to any platform module still need a full build. The script needs one earlier full build for `out/idea-ce/dist.all`.

## Version checks the build skips

The upstream build checks that the major and minor version in `IdeaApplicationInfo.xml` match the build number (2026.2 ↔ 262). LightJet versions by month, so this check is removed in `ApplicationInfoPropertiesImpl.kt` (`computeAppInfoXml`). Keep it removed after upstream merges.

## Project settings outside the project folder

- `lightjet.project.config.path` in `bin/idea.properties` turns on the external store. `lightJetStoreDirectory()` in `platform/configuration-store-impl/src/NestedProjectStorePathManager.kt` maps a project folder to `<path>/<folder name>-<8 hex of SHA-256 of the absolute path>/.idea`.
- Almost every caller gets the store folder through `ProjectStoreDescriptor.dotIdea`, so that is the only place to change. `createModule.kt` had one hardcoded `<root>/.idea` fallback, which now also goes through the descriptor.
- The store folder must still be named `.idea`: `doGetJpsBridgeAwareStorageSpec` checks the parent folder name.
- Known gap: an external JPS build (Build Project in a plain Java project) still looks for `<project>/.idea`.
- Plugins: the old default plugin folder was `config/plugins`. With `idea.plugins.path` set, plugins live in `~/.lightjet/plugins`, so a copied config needs its `plugins` folder moved there.

## Splash

The splash comes from the Figma frame "splash S1 · Clean white" (node `5:168`, 640×400). Change the version text, then export the frame at 1x and a 2x clone to `community-resources/resources/idea_community_logo.png` and `idea_community_logo@2x.png`.

## Disk

- Each worktree gets its own Bazel output base under `~/Library/Caches/JetBrains/MonorepoBazel/`. Removing the worktree leaves it behind (hundreds of MB to a few GB each). The shared download cache is `monorepo-bazel-cache/`.
- `du` overstates the savings, because output bases hardlink into the shared cache.
- The old app folders (`IdeaIC2026.2`, `LightJetDev2026.2` under `~/Library/Application Support|Caches|Logs/JetBrains/`) were deleted on 2026-11-30 after the move to `~/.lightjet`. The other folders there belong to other JetBrains apps or the Bazel build; leave them alone.
- Delete any of these only after the user says yes.
