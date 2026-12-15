# Fabric: empty client resource refresh (OI-15)

[FabricClientPackResources](../../src/fabric/java/com/tkisor/nekojs/fabric/resource/FabricClientPackResources.java) skips a **connection-triggered** reload only after startup, when the active resource manager has one NekoJS directory layer, the base assets directory was and remains empty, and no additional layer or generator can supply resources. Script listeners, plugin generation overrides, registered item models, block render types and spawn eggs retain the native path. The check runs on the client tick after script activation or teardown. It does not intercept F3+T.

The [directory layer](../../src/fabric/java/com/tkisor/nekojs/fabric/resource/FabricDirectoryPackResources.java) remembers its state at open. A cleared registry or a newly empty directory cannot invalidate the need to unload previously visible resources. Even **unchanged, nonempty** packs still reload: a lower-priority translation can change under the same winning file, size and timestamp. OI-15 remains open for nonempty resources.

## Fabric 26.4 loopback

One local dedicated server and one offscreen llvmpipe client per build ran the same four signed script-only sessions (v1, v1, v2, v2). Each checked the active version, targeted and broadcast data, cleanup and a working Back button. Both processes exited normally in each run. Counts exclude the single startup reload and block atlas build in each run.

| Local build, JAR SHA-256 prefix | Joins + exits | Native reloads | Block atlas rebuilds | Disconnect to first unobscured, enabled Back button, median (range) |
| --- | ---: | ---: | ---: | ---: |
| Control `6824b5ad37ad` | 4 + 4 | 8 | 8 | 6,882 ms (6,233–7,461) |
| Candidate `e8abaa780ef3` | 4 + 4 | 0 | 0 | 110 ms (79–153) |

These are local incremental builds on CI #210, not fresh CI artifacts. The control includes the fixes through `8a1a768`; the candidate replaces four compiled classes from the two Fabric resource sources above. This measures voluntary logout, not live error recovery (OI-13).

The same 43 focused JUnit checks passed on each Fabric classpath (26.1.2, 26.2, 26.3, 26.4). On 26.4 six further activation, removal and rollback tests passed. The resources-present path was checked outside the GUI: 18 observations using native pack and language readers included layer ordering, same-size edits, translation withdrawal and model retention. No nonempty GUI session is claimed here.

`NekoJS-26.4-Fabric-empty-resources-r01.zip` SHA-256: `e6764c15b5227c5e102036c7fc767c06853e8d1b3b8b78b3b19028e47127d817`.

## Separate check: failed language callbacks

A failed `ClientEvents.lang` callback is not a request to remove translations. [ClientLanguageGenerator](../../src/main/java/com/tkisor/nekojs/client/ClientLanguageGenerator.java) collects a snapshot of each locale before writing either the current pack layer or the merged export. A listener error leaves both outputs unchanged. A successful generation with the listener removed still retires its keys from the pack layer.

On Fabric 26.4, the native language reader on `6824b5ad37ad` lost the previous value when a callback failed before its first entry and exposed a partial value when it failed after adding one. The language-only candidate `c5416f82813e` retained the previous value in both cases. Its offline graphical client displayed `Stable` at startup and after the partial failure, `Recovered` after correction, and no generated key after removal. This tested the title screen, not connection reloads.

All nine local classpaths passed the same 24 focused checks: five language tests, 14 publication tests and five independent controls. These are 216 test executions, not nine graphical sessions.

`NekoJS-Fabric-26.4-Language-Recovery.zip` SHA-256: `713a040c8054ec4a233406d52e4f5a4c38637e8025cd323610083daf672f0a3d`.
