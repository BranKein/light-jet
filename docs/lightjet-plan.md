# LightJet preparation plan

Status: Draft. The user requested preparation before product changes.

## Product intent

Use two product variants. Keep Java in both variants for the first build.
Keep DevKit Runtime in `light-jet-dev`. Exclude it from the daily-use variant, `light-jet`.
Use the same source branch for both variants.
The Community build uses LightJet as its display name. The two variants still need separate package settings.

LightJet is a personal desktop app for reading and editing files in the IntelliJ layout.
Keep the project view, keymap, syntax highlighting, Find in Files, Git, and the terminal.
Git must support logs, diffs, commits, and branches. Check the exact themes and icons the user wants to install.

Remove general IDE workflows for project import, build, run, debug, and test when the retained workflows permit it.
Treat the agent panel and the LaTeX plugin as later projects.
They may need JCEF or an external process. Keep those needs separate from the general Run action.
Use the attached plan as context for future decisions. Its performance targets, Marketplace assumptions, and preview design need evidence.

## Checkout and build map

The development branch is `lightjet-dev`.
Its initial base is the JetBrains tag `idea/2026.2.4` at `32cd543bd4ee8e36118f392f28d07da04078849d`.
The initial source inventory came from `d6212e4524ad` on `master`. Recheck the full inventory on each release baseline before exclusion.

| Area | Source and role |
| --- | --- |
| Desktop runtime | [platform](../platform) contains the JVM desktop platform. Kotlin and Java are the principal languages. Swing supports the main UI. |
| Product definition | [IdeaCommunityProperties.kt](../build/src/org/jetbrains/intellij/build/IdeaCommunityProperties.kt) sets the product fragments, plugin list, and package customizers. |
| Bundled plugins | [BaseIdeaProperties.kt](../platform/build-scripts/src/org/jetbrains/intellij/build/BaseIdeaProperties.kt) defines IDEA's list over the platform defaults. The product adds more entries. |
| Other products | [PyCharmCommunityProperties.kt](../python/build/src/org/jetbrains/intellij/build/pycharm/PyCharmCommunityProperties.kt) gives another example of product composition. |
| Module build | The `.iml` files define modules. Bazel builds the source during the migration described in the [README](../README.md). |
| Launch and package | The release README gives the `IDEA` run configuration and `./installers.cmd -Dintellij.build.target.os=current`. |
| Package build | The [installer target](../build/src/OpenSourceCommunityInstallersBuildTarget.kt) also compiles modules and builds standalone JPS. Measure package size and source build cost separately. |

Start with a local package for the user's OS and architecture. Give LightJet its own config, cache, plugins, logs, and launcher identity.
Test both IDEs side by side. Decide the product code separately from the name and local paths.

## Feature inventory

See the [bundled plugin list](lightjet-bundled-plugins.md) for the entries in the 2026.2.4 build configuration.
The table groups features by decision and source ownership. The source lists show configured inputs.
Capture the resolved module graph, the installed plugin IDs, and the actual package contents in the first baseline.
A source directory alone does not establish that a feature ships.

| Feature group | Source evidence | Initial direction and effect |
| --- | --- | --- |
| Project view, tabs, editor, keymap, search | `platform/platform-impl`, `platform/lang-*`, product customization | Keep. Check folder opening, navigation, editing, and Find in Files. |
| Git, diff, commit, branches, log | `intellij.vcs.git`, `intellij.vcs.git.commit.modal`, `platform/vcs-*` | Keep and test with a local repository. GitHub and GitLab integrations have separate entries. Ask whether to keep them. |
| Terminal | `intellij.terminal` | Keep. Verify shell startup, working directory, and process cleanup. |
| Syntax and documents | TextMate, Markdown, JSON, YAML, TOML, Shell, HTML tools, Properties, EditorConfig, Mermaid | Keep the requested formats and exact editor behaviors. TextMate can supply syntax colors. Rich format plugins can also add completion or validation. |
| Core indexing and file model | `platform/indexing-*`, `platform/lang-*` | Keep initially. Removing language analysis can reduce work. Removing shared indexing needs separate evidence for file search, navigation, and plugin compatibility. |
| Java, Kotlin, Groovy | Java plugin entries, Kotlin plugin builder, Groovy entries, and the Java product fragment | Keep Java for the first build. Review Kotlin and Groovy exclusions separately. |
| Project import and build | Maven, Gradle, Gradle Java, and Android Gradle modules in the IDEA list, plus JPS in the build system | Remove IDE import and build integrations by dependency group. Keep the tools needed to compile LightJet itself. |
| Run, debug, test, and coverage | `platform/execution*`, `platform/xdebugger-*`, JUnit, TestNG, and coverage entries | Remove user-facing work in stages. Shared execution APIs may serve retained plugins. Test the terminal and future external process needs. |
| Java utilities and optional tools | JavaFX, decompiler, bytecode viewer, Eclipse import, Compose, Features Trainer, Grazie, MCP server, extra keymaps | Review by group. Check plugin entry points and any shared dependencies before exclusion. |
| Database tools and JetBrains AI | The reviewed Community IDEA lists have no Database Tools and SQL, Junie, or AI Assistant entry | Check the package and installed plugins before scheduling removal. Review the bundled MCP server separately. |
| Agent panel and LaTeX | Proposed LightJet plugins | Defer implementation. Check JCEF runtime support and the external process contract before changing shared modules. |

Use the [product definition](../build/src/org/jetbrains/intellij/build/IdeaCommunityProperties.kt) and the
[IDEA bundle list](../platform/build-scripts/src/org/jetbrains/intellij/build/BaseIdeaProperties.kt) as the owners of product selection.
The first LightJet change should reuse those mechanisms after it checks the resolved dependencies. This plan adds no runtime owner.

### Checks before plugin exclusion

- The current application metadata marks Java and Java IDE customization as essential. Keep both in the first build.
- The Java backend requires the Java UI, implementation, and type migration modules.
- Keep the artifact resolver, TODO, and Structural Search available in both variants until a build validates a different configuration.
- Check the Java execution modules before excluding the platform test runner.
- Check the retained plugin and its optional parts separately. Terminal has Shell Script integration. Markdown has Java and TOML integrations.
- Images has Copyright integration. Git has Performance Testing integration. Check that the base features still load after exclusion.
- DevKit Runtime has separate Java, Groovy, and Kotlin parts. Check which parts load in the development variant.

## Order of work

1. Build and launch the selected upstream revision with a separate profile. Record the build command, package, runtime, architecture, plugin list, and launch log.
2. Use a second profile to disable a small group of optional plugins. Record the plugins that also disable and compare the retained workflows and performance.
3. Choose the first product exclusion after the trial. Start with a low-coupling group the user confirms, such as Features Trainer and optional integrations.
4. Apply changes in groups that share dependencies. Move from optional tooling to project import, build, test, and debug integrations. Evaluate the Java and Kotlin product boundary separately.
5. Add a LightJet product definition if the trial shows a need for package changes. Reuse upstream fragments where they fit. Keep exclusions explicit.
6. Leave shared indexing, the JVM runtime, and common process APIs in place until checks show a viable replacement or removal path.
7. Use the smallest scope that meets the performance goal. If disabling plugins meets it, the user can defer custom packaging.

The [plugin removal plan](lightjet-plugin-removal.md) lists the exclusion stages, the checks for each stage, and the release tags.
Plan the full exclusion list first. Apply and verify one dependency group at a time.
Use one reversible commit per group when the user requests commits. Keep sync changes and feature work in separate commits.

## macOS baseline build

On an Apple Silicon Mac, run the existing installer command from the repository root.
The command builds for the current OS and architecture.
Set up the Android sources at the matching `idea/2026.2.4` tag first, as described in the [README](../README.md).

```sh
./installers.cmd -Dintellij.build.target.os=current -Dintellij.build.target.arch=current
```

## Acceptance checks

- Use the same project, machine, JVM options, and test steps for all profiles. Record clean-cache and warm runs separately.
- Measure time to an editable file, time until indexing settles, steady heap and RSS, idle CPU, and package size. Use repeated runs and report the median.
- Open a plain folder and a representative existing project. Check the layout, keymap, file tree, editing, highlighting, and content search.
- Check Java syntax colors, Find in Files, and Java symbol navigation. Check Find Usages in Java and other supported file types.
- Check Git log, diff, commit, and branch operations in a local test repository. Open a terminal and verify its working directory.
- Install the user's exact theme and icon plugins. Record the plugin ID, version, declared dependencies, build range, and observed behavior.
- For each exclusion, verify its agreed result. Disabled, absent from the package, and absent from the UI are different results.
- Inspect the resolved product, installed package, startup errors, and missing dependencies. Check menu actions, shortcuts, context actions, and settings.
- Check build, launch, and package paths for the affected change. Run the tests required by the repository guide.
- Record skipped checks and their reasons. A successful source build provides no package or workflow results.

Complete plugin compatibility requires the actual plugin and build. Keeping the IC product code alone cannot establish compatibility.
Check build ranges, plugin and module dependencies, API use, and the plugin's behavior.
Complete removal of file indexing while retaining all IntelliJ navigation and plugin behavior has no verified path in this baseline.
A functional editor with syntax colors and less language analysis remains a candidate.

## Branch strategy

Read the [branch strategy](lightjet-branch-strategy.md) before you plan a branch change or release update.

## Decisions before the baseline

- Use macOS on Apple Silicon for the first build. Use `~/IdeaProjects/yometeku` as the sample project for both baseline and comparison runs.
- Use the [Marketplace plugin review](lightjet-marketplace-plugins.md) for the selected plugins.
- Decide whether to keep completion and language warnings for Markdown and common config formats.
- Confirm the first exclusion group and which performance result would justify custom packaging.
