# LightJet versioning

LightJet is versioned by its own release month. The IntelliJ base is recorded next to it, not mixed into it.

## Names at a glance

| Item | Rule | Example (first release under this scheme) |
| --- | --- | --- |
| Product version | `YYYY.M`, then `YYYY.M.N` for later releases in the same month | `2026.11`, `2026.11.1` |
| IntelliJ base | The upstream release tag LightJet is built on | `idea/2026.2.4` |
| About dialog | `LightJet <version>` plus the base | `LightJet 2026.11 (IntelliJ IDEA 2026.2.4 base)` |
| Build number | Upstream branch and build, then the LightJet release counter | `IC-262.11879.10` |
| Git tag | `lightjet/<version>` on `lightjet-dev` | `lightjet/2026.11` |
| Installer | `LightJet-<version>-<arch>.dmg` | `LightJet-2026.11-aarch64.dmg` |
| Dev installer | `LightJet-Dev-<version>-<short sha>-<arch>.dmg` | `LightJet-Dev-2026.11-7326436-aarch64.dmg` |
| Settings name (selector) | `LightJet<version without patch>` | `LightJet2026.11` |
| Bundle id | Daily `com.lightjet.app`, Dev `com.lightjet.dev` | |

## Rules

- **Product version.** Use the year and month of the release. The first release in a month has no patch number. Each later release that month adds `.1`, `.2`, and so on. A new month starts again without a patch number.
- **Build number.** Keep the upstream branch and build (`262.11879`) unchanged. Marketplace plugins check compatibility against it, so a LightJet-only number here would break plugin installs. The third part is the LightJet release counter. It goes up by one for every release and never resets. `r9` was the 9th release, so the first release under this scheme is `10`. Local and Dev builds keep `SNAPSHOT`.
- **IntelliJ base.** Change it only through a release update (see `lightjet-branch-strategy.md`). A base update always ships as a new product version.
- **Git tags.** Tag the release commit on `lightjet-dev` with `lightjet/<version>`, matching the upstream `idea/<version>` style. The old `lightjet-r0` … `lightjet-r9` tags stay for history. Never move or delete a pushed tag; ship a new patch version instead.
- **Release counter and tags.** Write the counter in the tag message, for example `LightJet 2026.11 (build 10, base idea/2026.2.4)`.

## Folders

Everything LightJet stores lives under one folder in the home directory, not in `~/Library/...` and not inside project folders.

| Folder | Daily | Dev |
| --- | --- | --- |
| Root | `~/.lightjet` | `~/.lightjet-dev` |
| Settings, recent projects, keymaps | `config/` | `config/` |
| Installed plugins | `plugins/` | `plugins/` |
| Caches and indexes | `system/` | `system/` |
| Logs | `logs/` | `logs/` |
| Per-project settings (was `<project>/.idea`) | `projects/<folder name>-<hash>/` | `projects/<folder name>-<hash>/` |

- The root has no version in its name, so updates keep settings without a migration step.
- `<hash>` comes from the project's absolute path, so two folders with the same name stay apart. Moving or renaming a project folder starts it with fresh settings.
- LightJet never reads or writes `<project>/.idea`, even when the folder has one.
- On the first start after this change, LightJet copies settings from the old folder (`~/Library/Application Support/JetBrains/IdeaIC2026.2`, or `LightJetDev2026.2` for Dev) into `config/`. It never changes or deletes the old folders.

## Release checklist

1. Pick the version: `YYYY.M`, or the next `.N` if this month already has a release.
2. Set the version in `IdeaApplicationInfo.xml` and the build counter in the build settings.
3. Build the daily installer and check that the About dialog, the dmg name and the settings folder show the new version.
4. Tag the release commit: `git tag -a lightjet/<version> -m "LightJet <version> (build <counter>, base idea/<base>)"`.
5. Push the tag only when asked.
