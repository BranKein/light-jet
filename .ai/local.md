# LightJet project rules

At the start of every LightJet session, read both the [LightJet plan](../docs/lightjet-plan.md) and the [branch strategy](../docs/lightjet-branch-strategy.md).
Use its feature decisions and acceptance checks when you plan, review, or merge a change.
For names, versions and data folders, follow [lightjet-versioning.md](../docs/lightjet-versioning.md). For building and installing, follow [lightjet-build-and-install.md](../docs/lightjet-build-and-install.md).
For bundled plugin removal, follow the [plugin removal plan](../docs/lightjet-plugin-removal.md). Its status table shows the next release to work on.

LightJet is a personal IntelliJ fork. Keep the IntelliJ workflow for browsing files, using Git, searching, and working in the terminal.
Keep fork changes close to the product definition and bundled plugin list. Test a product exclusion before you consider deleting upstream source.

The current phase is bundled plugin removal. The user chose the plugins to remove. Follow the stage order in the removal plan.
Record the upstream revision, feature decision, affected modules, and evidence for each change.
After an upstream merge, verify the retained workflows and check that excluded features stay absent.
Escalate a conflict that requires a new feature decision.
