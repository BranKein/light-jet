# LightJet measurements

## Method

Use this method for every measurement, so that results from different builds can be compared.
The script is `docs/lightjet-measure.sh`.

### What is measured

| Value | Meaning | Source |
| --- | --- | --- |
| Startup time | From the moment the app process starts until scanning and indexing of the project have finished. This is the number in the LightJet startup notification. | `LightJet startup time:` line in `idea.log` |
| JVM → project open | From JVM start until the project window opens. The launcher's time before the JVM starts (about 0.5 s) is not included. | `[ms]` column of the line `was added to the list of open projects` in `idea.log` |
| Idle CPU | Average CPU use during 60 s of idle. 100% means one full core. | Process CPU time from `ps -o time=`, divided by wall time |
| Footprint | Memory the process uses, on the same basis as the Memory column in Activity Monitor. This is the main RAM number. | `phys_footprint` from `footprint -p <pid>` |
| RSS | Resident memory, including shared pages. For reference. | `ps -o rss=` |
| Heap used / committed | Java heap in use, and heap reserved from the OS. | `jcmd <pid> GC.heap_info` |
| Max heap | The `-Xmx` value actually in effect. | `jcmd <pid> VM.flags` (`MaxHeapSize`) |

How the startup timer decides that indexing has finished: it checks every 0.1 s whether the IDE is in dumb mode or the scanner is running or has queued tasks. When all of these have stayed quiet for 5 s, the start of that quiet period is the end point. The 5 s wait only delays the notification and is not included in the number.

### Conditions

- Machine: Apple M1 Pro, 8 cores, 32 GB RAM, on power.
- Project: `~/IdeaProjects/yometeku`, with indexes already built (warm start).
- Plugins: the bundled plugins of the build plus the Marketplace plugins in `docs/lightjet-marketplace-plugins.md`.
- Settings: `confirmExit=false` in `options/ide.general.xml`, so the script can quit the app without a dialog.
- Nobody touches the screen during the run. Other apps may stay open, but avoid starting builds or heavy work.
- Run 1 is a warm-up and is left out. Runs 2–6 are measured and the median is reported.

### Steps per run

1. Launch with `open -na LightJet.app --args <project>`.
2. Wait for the `LightJet startup time:` line in `idea.log`.
3. Wait 60 s so that startup background work can finish.
4. Sample idle CPU for 60 s.
5. Read footprint, RSS, heap and max heap.
6. Quit with AppleScript, wait for the process to end, and wait 5 s more.

### Max heap

The default in the build is `-Xmx4096m` (`bin/idea.vmoptions`), since commit `6b0a774b3c62`. Baseline 2 was measured before that, when the default was 2048m.
To try another value without rebuilding, create a user vmoptions file that overrides the build's file:

```
~/Library/Application Support/JetBrains/IdeaIC2026.2/idea.vmoptions
```

Copy the build's `bin/idea.vmoptions` into it and change `-Xmx`. Delete the file to go back to the default.
Check the `max_heap_mb` column of the results to confirm which value was in effect.

## Built-in Atom icons vs r7 (2026-11-28)

Build: r7 + commits `5e50a58e950a`..`7fe619237513` (Atom Material Icons 210.0.2 ported into `intellij.idea.customization.base`). The Marketplace plugin Atom Material Icons was removed (moved to `~/LightJet-builds/removed-plugins/`). `docs/lightjet-measure.sh 4`, run 1 is warm-up, median of runs 2–4. Logs: `~/LightJet-builds/measure-icons/`.

| Stage | Startup time | JVM → project open | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| r7 | 5.811 s | 1.757 s | 1,271 MB | 1,597 MB | 537 / 792 MB | 4.10% |
| icons | 3.167 s | 1.793 s | 850 MB | 1,143 MB | 212 / 300 MB | 1.62% |
| change | -45.5% | +2.0% | -33.1% | -28.4% | -60.5% / -62.1% | -60.5% |

- Every run has exactly one scan (`Reason: On project open`) and no `File type change` line. Runs 2–4 skip the full startup scan. Run 1 did a full scan because the app changed.
- The memory and CPU drop is larger than the scan alone explains. Removing the plugin also removed its own classes, caches and background work (javassist hacks, tree listeners, the 12 MB common.jar). Not split further.
- ERROR lines: 0 in all runs.

## r7 vs r0: after all removal stages (2026-11-28)

- Builds: r7 = `lightjet-r7` (33 bundled plugins), r0 = rebuilt from tag `lightjet-r0` on 2026-11-28 (installer exit 0, same 62 plugin folders as the earlier r0 list). DMG r0 832,866,995 bytes, app 2471 MiB; r7 549,346,268 bytes, 1644 MiB.
- Max heap 4096 MB in every run (default `-Xmx4096m`, checked with `jcmd`). Same script (`docs/lightjet-measure.sh` from `lightjet-dev`), project `~/IdeaProjects/yometeku`, 3 Marketplace plugins. No settings changed.
- Conditions: the user quit every app except T3 Code. Background helpers (JetBrains Toolbox, Headroom, Karabiner, Logi Options+) were still running.
- Output: `~/LightJet-builds/measure-r7` (21:02–21:16) and `~/LightJet-builds/measure-r0` (21:28–21:42). Every run log has ERROR 0 and no plugin loading problems.
- The first r0 attempt (`~/LightJet-builds/measure-r0-failed`) stopped at run 2 with "no startup notification": it used the older measure script from the r0 checkout, which does not follow the idea.log roll-over. The IDE had started (6.967 s). Not used.
- Medians of runs 2–6:

| Stage | Startup time | JVM → project open | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| r0 | 5.664 s | 1.587 s | 1,850 MB | 2,195 MB | 523 / 1,204 MB | 4.58% |
| r7 | 5.811 s | 1.757 s | 1,271 MB | 1,597 MB | 537 / 792 MB | 4.10% |
| change | +2.6% | +10.7% | -31.3% | -27.2% | +2.7% / -34.2% | -10.5% |

- Reading: memory dropped by about a third (footprint -579 MB, committed heap -412 MB) and idle CPU by about 10%. Startup time did not improve; the difference is inside the run-to-run spread (r0 runs 2–6: 5.52–6.73 s, r7: 5.55–5.97 s). The second full scan (`File type change`) still runs on every start and is the next lead for startup time.

## r6: Kotlin (2026-11-28)

측정은 r7 이후로 미룸 (사용자 결정). 측정 스크립트는 실행하지 않았습니다.
DMG 550,007,774 bytes (r5 대비 -154,545,216 bytes), 앱 1647 MiB (r5 대비 -384 MiB).
실행 로그 검증은 통과했으며 성능 중앙값으로 사용하지 않습니다.

## r5: Groovy and Properties (2026-11-28)

측정은 r7 이후로 미룸 (사용자 결정). 측정 스크립트는 실행하지 않았습니다.
DMG 704,552,990 bytes (r4 대비 -11,306,120 bytes), 앱 2031 MiB (r4 대비 -44 MiB).
실행 로그 검증은 통과했으며 성능 중앙값으로 사용하지 않습니다.

## r4: test framework integration (2026-11-28)

측정은 r7 이후로 미룸 (사용자 결정). 측정 스크립트는 실행하지 않았습니다.
DMG 715,859,110 bytes (r3 대비 -1,822,781 bytes), 앱 2075 MiB (r3 대비 -6 MiB).
실행 로그 검증은 통과했으며 성능 중앙값으로 사용하지 않습니다.

## r3: build tool integration (2026-11-28)

Performance measurement was deferred until after r7 by the user's decision. The running script was stopped; partial output is preserved at `~/LightJet-builds/measure-r3-skipped` and is not used for comparison.

## r2: Java optional tools (2026-11-28)

- Build: `lightjet/remove-r2` at `8f37be7c3e68`. Removed: Bytecode Viewer, Java Decompiler, Java internationalization, Java Coverage, Eclipse integration, JavaFX.
- Max heap 4096 MB in all six runs. Same measurement script and Marketplace plugins as r1. No settings changed.
- Output: `~/LightJet-builds/measure-r2`. The previous failed-quit output directory was renamed and excluded. All six fresh runs completed; each log has ERROR 0 and no plugin loading problem matches.
- Medians of runs 2–6:

| Stage | Startup time | JVM → project open | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| r1 | 5.810 s | 1.889 s | 1,434 MB | 1,767 MB | 464 / 768 MB | 4.10% |
| r2 | 5.038 s | 1.507 s | 1,591 MB | 1,863 MB | 458 / 868 MB | 4.13% |
| Change | -0.772 s | -0.382 s | +157 MB | +96 MB | -6 / +100 MB | +0.03 pt |

Per-run values:

| Run | Startup | Project open | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| 1 (warm-up) | 5.501 s | 1.624 s | 1,614 MB | 1,874 MB | 351 / 776 MB | 3.80% |
| 2 | 4.940 s | 1.515 s | 1,674 MB | 1,918 MB | 479 / 868 MB | 3.93% |
| 3 | 5.122 s | 1.507 s | 1,591 MB | 1,863 MB | 449 / 1,240 MB | 4.28% |
| 4 | 4.939 s | 1.462 s | 1,589 MB | 1,840 MB | 458 / 802 MB | 4.13% |
| 5 | 5.201 s | 1.525 s | 1,161 MB | 1,413 MB | 223 / 364 MB | 5.74% |
| 6 | 5.038 s | 1.467 s | 1,712 MB | 1,959 MB | 570 / 906 MB | 3.90% |

Startup and project opening were faster than r1. Median footprint, RSS and committed heap increased. Run 5 had lower memory and higher idle CPU than the other measured runs; the cause was not checked. These results do not establish a memory improvement.

## r1: learning, keymaps, optional tools (2026-11-28)

- Build: `lightjet/remove-r1` at `9cbe69121890`. Removed: Features Trainer, Eclipse, Visual Studio and NetBeans keymaps, Performance Testing, Grazie, Copyright, GitLab.
- Max heap 4096m (build default, no user vmoptions). Same Marketplace plugins as Baseline 2.
- Medians of runs 2–6. The comparison is with the Baseline 2 4096m row (r0).

| Stage | Startup time | JVM → project open | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| r0 (Baseline 2, 4096m) | 6.237 s | 2.020 s | 1,717 MB | 2,058 MB | 518 / 1,066 MB | 4.16% |
| r1 | 5.810 s | 1.889 s | 1,434 MB | 1,767 MB | 464 / 768 MB | 4.10% |
| Change | -0.427 s | -0.131 s | -283 MB | -291 MB | -54 / -298 MB | -0.06 pt |

Per-run values:

| Run | Startup | Project open | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| 1 (warm-up) | 7.484 s | 2.322 s | 1,427 MB | 1,774 MB | 510 / 768 MB | 4.20% |
| 2 | 8.125 s | 3.038 s | 1,356 MB | 1,704 MB | 608 / 704 MB | 4.10% |
| 3 | 5.923 s | 1.795 s | 1,437 MB | 1,769 MB | 453 / 768 MB | 4.31% |
| 4 | 5.766 s | 1.925 s | 1,525 MB | 1,850 MB | 389 / 854 MB | 4.11% |
| 5 | 5.705 s | 1.871 s | 1,434 MB | 1,767 MB | 497 / 1,162 MB | 4.08% |
| 6 | 5.810 s | 1.889 s | 1,414 MB | 1,743 MB | 464 / 738 MB | 3.95% |

Findings:

- Footprint and RSS dropped by about 290 MB, more than the spread between runs.
- Startup is about 0.4 s faster. Run 2 was slow again (8.1 s), as in Baseline 2 (8.4 s).
- Idle CPU did not change.
- A first attempt stopped at run 3 because idea.log rolled over; the script was fixed and all six runs were measured again. The stopped attempt is not used.

## Baseline 2: max heap 2048m vs 4096m (2026-11-28)

- Build: `lightjet-dev` at `da5f59e56bc7` plus the LightJet SVG icon, installed at `/Applications/LightJet.app`. Java and all original bundled plugins are still included.
- Marketplace plugins: Material Theme UI Lite `26.0.0`, Atom Material Icons `210.0.2`, plantuml4idea `7.15.0-IJ2023.2`.
- 4096m was set with a user vmoptions file. The IntelliJ IDEA the user uses day to day also runs with `-Xmx4096m`.
- Medians of runs 2–6, measured with the method above. Run 1 is the warm-up and is left out.

| Max heap | Startup time | JVM → project open | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| 2048m (default) | 6.485 s | 2.002 s | 1,689 MB | 2,027 MB | 514 / 1,012 MB | 4.35% |
| 4096m | 6.237 s | 2.020 s | 1,717 MB | 2,058 MB | 518 / 1,066 MB | 4.16% |

Per-run values:

| Max heap | Run | Startup | Project open | Footprint | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| 2048m | 1 (warm-up) | 9.763 s | 2.292 s | 1,888 MB | 513 / 1,227 MB | 4.70% |
| 2048m | 2 | 7.522 s | 1.905 s | 1,703 MB | 440 / 1,027 MB | 4.50% |
| 2048m | 3 | 6.485 s | 2.136 s | 1,814 MB | 525 / 1,116 MB | 4.31% |
| 2048m | 4 | 6.855 s | 2.064 s | 1,538 MB | 422 / 857 MB | 4.36% |
| 2048m | 5 | 6.193 s | 2.002 s | 1,689 MB | 514 / 1,012 MB | 4.01% |
| 2048m | 6 | 6.236 s | 1.930 s | 1,677 MB | 569 / 992 MB | 4.35% |
| 4096m | 1 (warm-up) | 7.670 s | 2.146 s | 1,884 MB | 384 / 1,218 MB | 4.08% |
| 4096m | 2 | 8.390 s | 1.987 s | 1,731 MB | 518 / 1,066 MB | 4.23% |
| 4096m | 3 | 6.237 s | 2.028 s | 1,650 MB | 674 / 988 MB | 4.10% |
| 4096m | 4 | 6.135 s | 2.020 s | 1,789 MB | 505 / 1,374 MB | 4.01% |
| 4096m | 5 | 6.333 s | 2.010 s | 1,717 MB | 535 / 1,558 MB | 4.65% |
| 4096m | 6 | 6.217 s | 2.075 s | 1,648 MB | 443 / 994 MB | 4.16% |

Findings:

- At idle, max heap makes almost no difference. The differences are smaller than the spread between runs. `-Xmx` is only a ceiling: the heap stays at about 1 GB committed either way. A larger max heap matters only under load, where it lets the heap grow further before memory runs short.
- Idle CPU is about 4%, twice the 2.11% of Baseline 1. Baseline 1 waited longer after startup before sampling (indexing end + 10 s + 60 s, measured on the first dumb-mode task), so some startup background work may still be running 60 s after the notification. Not yet checked.
- Startup time includes a second full scan on every launch (`File type change`, see `docs/lightjet-todo.md`).

## Baseline 1: before lightweighting (2026-11-28, earlier method)

This set used an earlier method: "indexing done" was the end of the first dumb-mode task in `idea.log`, which misses the second scan, and idle sampling started 60 s after indexing done + 10 s of quiet. Its startup numbers cannot be compared with Baseline 2.

- Build: `LightJet-262.11879.SNAPSHOT-aarch64.dmg` without the startup timer. Same plugins as Baseline 2. Max heap 2048m.

| Run | Launch → project open | Launch → indexing done | Footprint | RSS | Heap used / committed | Idle CPU |
| --- | --- | --- | --- | --- | --- | --- |
| 1 (warm-up) | 5.08 s | 7.62 s | 1,883 MB | 2,169 MB | 619 / 1,104 MB | 2.16% |
| 2 | 3.71 s | 4.21 s | 1,755 MB | 1,997 MB | 669 / 928 MB | 1.89% |
| 3 | 3.55 s | 4.74 s | 1,881 MB | 2,147 MB | 433 / 1,075 MB | 2.74% |
| 4 | 3.65 s | 4.44 s | 1,696 MB | 1,938 MB | 399 / 849 MB | 2.11% |
| **Median 2–4** | **3.65 s** | **4.44 s** | **1,755 MB** | **1,997 MB** | **433 / 928 MB** | **2.11%** |

An earlier set mistakenly loaded the full Material Theme UI `14.1.0` (`com.chrisrm.idea.MaterialThemeUI`) instead of Lite. That set used about 1.2 GB footprint and about 260 MB heap at similar times, so Material Theme UI Lite appears to add about 0.5 GB at idle. This needs a check with the plugin disabled.
