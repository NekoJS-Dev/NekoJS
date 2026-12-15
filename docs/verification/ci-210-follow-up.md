# NekoJS targeted game checks after CI #210

The **original** results use the [nine-JAR baseline](ci-210.md#matrix) at `8e6329d9`. The **candidates** below are local variants of those JARs, not new CI artifacts. Results from different candidates do not establish that one combined build passed every test. Clients ran on Linux with offscreen software rendering.

## Dashboard and regions

On the original NeoForge 1.21.1 and Fabric 26.1.2 / 26.2 clients, the JSX dashboard grouped three occurrences into two entries. Search, clearing, case-insensitive filtering and source details worked. An isolated recorder confirmed one editor request for the expected file and line; no external editor ran. After repair and reload, the dashboard matched the clean reference pixel for pixel.

Each client passed all 13 markers and three 296 × 80 pixel readbacks from `ClientUI.region`. The region handled focus, resize, input and disposal. All three clients returned to the title screen and exited normally.

`NekoJS-CI210-OI09-dashboard.zip` SHA-256: `18065a4d3287ceb1a66ec83a0d8f8ccaadd7ba84e6d17eb93788c203f1e6144a`.

## Tags and block properties

In single-player worlds, the original NeoForge 1.21.1 and Fabric 26.1.2 / 26.2 builds restored the first modified hardness and light level instead of the original values when a declaration was removed. The client had replayed a change already applied by its integrated server to their shared registries.

The local routing candidates skipped this duplicate operation on in-memory connections. NeoForge 1.21.1 (`d817abe499ed`), Fabric 26.1.2 (`1c70fa161ab0`) and Fabric 26.2 (`e605e0f3a77e`) passed nine stages each. Both sides agreed on all 54 readings: changing the declaration took effect, a rejected update left the last good values intact and removal restored the original properties. Tag membership followed the native data reload. The identifiers in parentheses are JAR SHA-256 prefixes.

These three candidate runs and the three original dashboard runs cover **OI-09**. [NetworkMessageHandler](../../src/main/java/com/tkisor/nekojs/network/NetworkMessageHandler.java) routes modification updates separately from general script messages. Remote disconnects are a separate check.

`NekoJS-OI09-World.zip` contains 108 readings across the six original and candidate world runs. SHA-256: `3f5f4d2edd29d54485f7cdeedeb75b2473024a5d3440170b2765579ddf5108c5`.

## Client startup

On NeoForge 26.4 the cumulative top-level execution count after startup, resource reload and explicit client reload was **2 → 3 → 4** on the original. It was **1 → 2 → 3** on local NeoForge candidates for 1.21.1, 26.1.2, 26.2, 26.3 and 26.4. Each kept one key binding and generated assets and translations. [NeoForgeClientResourceReload](../../src/main/java/com/tkisor/nekojs/client/NeoForgeClientResourceReload.java) reuses a successful early load for the initial resource pass.

The 26.1.2 result is a rerun after the first fixture timed out during resource reload. `NekoJS-client-lifecycle.zip` SHA-256: `5e92d3393a90ade5e761a0528d0f9dce69f18ff5febc4df7884dcb8ecf69183c`.

## Loopback networking

Each original 26.4 loader ran a dedicated server and two graphical clients over local TCP. Across eight sessions and 16 checks, signed packs activated, targeted ClientData reached only its recipient and broadcasts reached both clients. Remote packs and data keys cleared on exit. Both loaders retained the previous cache and trust records when an update did not take effect. Both clients picked up the new version after reconnecting.

**NeoForge passed. Fabric failed the recovery check:** the interface once took about 30 seconds to recover despite correct final data. The [Fabric scheduling change](../../src/fabric/java/com/tkisor/nekojs/fabric/FabricPackSync.java) passed 100 isolated queue checks and 18 bridge and registration tests on each of 26.1.2, 26.2, 26.3 and 26.4.

A separate Fabric 26.4 candidate (`05fd282ff0c7`) passed four normal sessions and eight checks. When one client rejoined with v2, the other stayed on v1 until it reconnected. Both cleared remote packs and data keys on logout. After the server stopped, a simulated notice appeared at the first observed tick about 11 ms after dispatch. This offline check did not measure live recovery time (OI-13).

The two fixture packs contained only a manifest and client script. Excluding startup, client logs showed one resource reload and one block atlas rebuild during each of the four joins and four logouts. [FabricClientPackResources](../../src/fabric/java/com/tkisor/nekojs/fabric/resource/FabricClientPackResources.java) handles the reload request on a later tick. This observation does not show that reloading was unnecessary (OI-15).

| Evidence archive | SHA-256 |
| --- | --- |
| `NekoJS-26.4-TCP-CI210-evidence.zip` | `acc01b2ae5ca363945ffb455c7ef09fb5db4a5d94b0de2da248f093af16e34ca` |
| `NekoJS-26.4-Fabric-play-clean01.zip` | `640c73ce04840df3166fbb32433fc0dfb9376e97bac60dddcf6ba74748b255d4` |

## Combined local checks

On Fabric 26.4, two local builds (`71f8460f4ad3` and `05fd282ff0c7`) carried remote block properties into a single-player world in the same client process. Unlike the shared state in OI-09, a remote client owns a separate baseline.

With [connection-scoped cleanup](../../src/main/java/com/tkisor/nekojs/wrapper/event/server/ModificationSyncWire.java) and [Fabric's end-of-tick check](../../src/fabric/java/com/tkisor/nekojs/fabric/FabricPlayNetwork.java), the revised local build (`63c9df603469`) restored the original properties on disconnect. The client and integrated server both saw the original values in the next world, without a restart (OI-14). This same-process game test covered Fabric 26.4 only.

Across nine local variants, all seven changed production sources matched the build manifest. Each JAR differed from its #210 counterpart by four compiled classes. The same 21 focused checks passed on all nine classpaths: four new Fabric runs and five reused NeoForge results with identical sources and JARs. `guardLint` checked 640 guards across 911 files with no exemptions or warnings. These are not nine further in-game runs.

`NekoJS-Fabric-26.4-disconnect-evidence.zip` SHA-256: `e3397029b8c69d9d9a1d1591c4550f6ffeb34d8c4d34e95e53c6524418169c84`.

## Generated client translations (OI-15)

On local builds matching the production sources at `acf30e4`, Fabric and NeoForge 26.4 wrote the merged `assets/lang/en_us.json` export but did not display its translations. Copying the same bytes under a pack namespace made them visible. NeoForge also read directly generated translations one resource load late.

The Fabric `5b113d88de31` and NeoForge `b0093d8a3783` candidates displayed the first translation on startup, the replacement without its retired key after one resource reload, and no generated keys after removing the listener. The compatibility export still merges entries. Minecraft reads only the current generation from `assets/nekojs_generated/lang/<code>.json`; publication leaves pre-existing and edited files there untouched. The model check read resource JSON, not rendered items. Unrelated assets were not cleared.

After switching to the equivalent Gson API available on 1.21.1, the final NeoForge 1.21.1 candidate (`b511cea01a2d`) displayed the expected translation on startup and after F3+T. In both NeoForge lifecycle runs, startup, F3+T and manual script reload executed scripts once each and retained one working key binding. Manual script reload did not regenerate resources. The 26.4 graphical runs preceded the Gson compatibility change.

Each of nine final local classpaths passed three translation and 14 publication checks. Five NeoForge classpaths also checked repeated opens and server-side isolation. These are focused checks, not new CI builds. OI-15 remains open: no resource reload was skipped.

`NekoJS-26.4-Language-generation.zip` SHA-256: `b3eb73bdb22f487a34f6b316234848bc681139e6e09fee994682feec9ab644e6`.
