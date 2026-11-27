# LightJet Marketplace plugins

Baseline: `idea/2026.2.4`, with source build number `262.11879.SNAPSHOT`.
The table uses the dependencies in the Marketplace ZIP files.
Install candidates in a separate LightJet profile after the first package is available.
Test their features before adding any plugin to the product bundle.

The first install targets are Atom Material Icons, Material Theme UI Lite, and plantuml4idea.
Exclude Rainbow Brackets, Oxc, and Prettier from the first build.

| Plugin | Reviewed version | Required dependencies and result |
| --- | --- | --- |
| [Atom Material Icons](https://plugins.jetbrains.com/plugin/10044-atom-material-icons) | `210.0.2` | Requires the platform. Git support is optional. Test file and Git icons. |
| [Material Theme UI Lite](https://plugins.jetbrains.com/plugin/12124-material-theme-ui-lite) | `26.0.0` | Requires the platform. The plugin ID is `com.mallowigi.idea`; do not confuse it with the paid Material Theme UI (`com.chrisrm.idea.MaterialThemeUI`). Test theme selection and persistence after restart. |
| [plantuml4idea](https://plugins.jetbrains.com/plugin/7017-plantuml4idea) | `7.15.0-IJ2023.2` | Requires the platform. Images and Grazie integrations are optional. The plugin ID is `PlantUML integration`. Test a local diagram preview. |
| [Rainbow Brackets](https://plugins.jetbrains.com/plugin/10080-rainbow-brackets) | `2026.2.3` | Excluded. Requires language support, XML, and `com.intellij.marketplace`. The required Marketplace plugin is absent from the reviewed Community configuration. |
| [Oxc](https://plugins.jetbrains.com/plugin/27061-oxc) | `0.0.45` | Requires `JavaScript`, LSP, JSON, and the platform. The reviewed Community product has no JavaScript plugin. Version `0.1.0` also requires build 263 or later. |
| [Prettier](https://plugins.jetbrains.com/plugin/10456-prettier) | `262.9437.195` | Requires the JavaScript analysis, backend, common, parser, and PSI modules, plus JSON. The reviewed Community product lacks those JavaScript modules. |

The Marketplace download endpoint returned builds for Atom Material Icons, Material Theme UI Lite, plantuml4idea, and Rainbow Brackets for `IC-262.11879`.
This response confirms ZIP selection. The installed product still needs a load and behavior check.
The current Community build cannot satisfy the reviewed Oxc, Prettier, and Rainbow Brackets dependencies.
Use project CLI commands in the terminal for Oxc and Prettier if needed.
