# rsjet

rsjet is a from-scratch rewrite of LightJet in Rust and [GPUI](https://www.gpui.rs/).
The goal is a fast, native editor that looks and feels like IntelliJ's New UI.

## Approach

- **Editor model:** extracted from [RSCode](https://github.com/rokartur/rscode)'s editor engine
  (a Rust port of VS Code's editor), together with its tests and performance limits.
- **Shell and editor view:** main frame, project tree, editor tabs, tool windows and status bar,
  drawn directly with GPUI to match IntelliJ.
- **Verification:** measure the reference IntelliJ CE (UI Inspector, Remote-Robot)
  and compare screenshots pixel by pixel until they match.

Language analysis (PSI, indexes), plugins and run configurations are out of scope.
Language features, if added, come through LSP.

## MVP

1. Static shell: main frame, project tree, editor tabs, status bar.
2. Editor view on the extracted model: open, edit, save, syntax highlighting, Korean IME.
3. One theme (New UI Dark).
4. Then tool window resizing and a Search Everywhere popup.

## Docs

- [RSCode analysis and IntelliJ comparison](docs/rscode-analysis-and-intellij-comparison.md)

## License and trademarks

Code taken from RSCode and intellij-community is Apache 2.0; keep their NOTICE and attribution.
"IntelliJ" and JetBrains logos are trademarks and are not used here.
