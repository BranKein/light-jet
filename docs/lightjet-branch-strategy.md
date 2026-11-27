# LightJet branch strategy and release updates

| Ref | Purpose |
| --- | --- |
| `upstream` | JetBrains source repository. Fetch the exact IDEA release tag from here. |
| `origin/master` | Fork mirror of upstream `master`. Keep LightJet commits on the development branch. |
| `lightjet-dev` | Main development branch for LightJet. Base it on IDEA releases. |
| `lightjet-sync/<version>` | Temporary branch for a release update and its checks. |

GitHub Sync fork can update the fork's `master` with upstream `master`.
Fetch `origin` to see that change locally. Fast-forward local `master` separately if needed.
Use the JetBrains release tag as the input to each LightJet update.
The initial release tag is outside the history of the current mirror tip.
Merging the mirror can bring in work for a different release and omit fixes made on the release branch.

1. For each new IDEA release, confirm the exact `idea/<version>` tag and fetch it directly from `upstream`.
2. Start with a clean checkout. Record the last accepted release SHA, the candidate SHA, and the current LightJet SHA.
3. Review changes to product fragments, plugin dependencies, build entry points, and the retained workflows.
4. Check whether the previous release SHA is an ancestor of the candidate with `git merge-base --is-ancestor <previous-sha> <candidate-sha>`.
5. For a descendant release, merge the new tag on the temporary branch. Preserve the merge commit when bringing the result into `lightjet-dev`.
6. For a divergent release, inspect both histories. Start from the new tag and replay the LightJet patches if a merge would retain old release-only changes.
7. If replay requires a non-fast-forward update of a shared branch, keep the candidate separate and agree how to switch branches.
8. Keep upstream fixes where LightJet uses the code. Preserve exclusions when upstream adds or moves modules.
9. Compare the resolved product and package with the feature decisions. Check for returns of excluded features even when Git reports no conflicts.
10. Run the acceptance checks before advancing the recorded release. Keep the prior working package and revision for rollback.

For each update, record the upstream tag and SHA, the LightJet SHA, the affected modules, the checks, and unresolved items.
