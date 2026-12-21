# Allotrope

A Fabric performance optimization mod for Minecraft Java **26.4** (Java 25+, Fabric Loader >= 0.19). Allotrope runs standalone or alongside Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, and VMP.

It targets CPU rendering bottlenecks left behind by standard optimization stacks — **async multi-order parallel entity extraction & zero-copy GPU instancing, static block entities, pose-independent item rendering, bulk particle emission, 64-slot render-pass/pipeline fast paths, and intra-tick 2D HUD caching**.

![Benchmarks — Mean Frame Rate](docs/01-fps-benchmarks.png)

## Install & Build

1. Download or build `build/libs/allotrope-0.1.0.jar`.
2. Drop it into `.minecraft/mods/` (no required dependencies; Fabric API is optional).
3. On first launch, `config/allotrope.properties` is created so each module can be toggled individually. JVM flags override the config file (`-Dallotrope.<module>=true|false`, or `-Dallotrope.disable=true` to disable every module).

Build from source (requires JDK 25):

```bash
./gradlew build
```

## Modules

| Module | Default | Description |
| :--- | :---: | :--- |
| `parallel_entities` | `true` | Async multi-order parallel entity pipeline using per-worker `EntityRenderer` replicas, a cached flat `EntityLookup` snapshot, and dense `EntityType` renderer/order metadata. Stage 1 runs visibility & `createRenderState` across generation-tagged home-lane work-stealing chunks; Stage 2 launches asynchronously across render orders `0..3` (including multi-layer sheep wool and 4-layer villagers) to overlap `submit` + single-pass `setupAnim` + 112-byte cuboid emission with block entities, particles, HUD, dropped items, and shadows until `ModelFeatureRenderer`. |
| `cube_instances` | `true` | Zero-copy 112-byte GPU cuboid instancing (`P0, EX, EY, EZ` — 7.7x smaller than expanded CPU vertices) decoded in a specialized entity vertex shader. Precomputed spans attach directly to `StagedVertexBuffer.Draw` and stream straight from lane buffers into the mapped Vulkan staging buffer via `MemoryUtil.memCopy`, with a bucket-completion work-stealing fallback (`ParallelCubeBatch`). |
| `static_be` | `true` | GPU-resident static block-entity batching for chests, signs, beds, bells, banners, skulls, and more, retaining meshes across frames with automatic fallback for animated/dynamic instances and runtime-gated Sodium integration. |
| `hud_cache` | `true` | Intra-tick 2D HUD extract & GPU mesh cache: retains uploaded `GuiRenderer` buffers across frames within the same 20 Hz client tick when no screen/overlay or continuous HUD animation is active, while replaying `GuiRenderer.draw()` directly for bit-exact crosshair blending. |
| `model_cache` | `true` | Model vertex memoization and pose-independent `ItemTemplate` emission (precomputed 6-axis normals, single `reserve()`, deduplicated Sodium sprite marking) for both stationary and rotating/bobbing items. |
| `entity_extract` | `true` | Direct `EntityType` cached renderer slots, bitmask `EntityEquipment` fast paths, primitive cached `LivingEntity.getScale()` / shared flags / `Pose` / `DATA_CUSTOM_NAME_VISIBLE` / `AgeableMob.isBaby()`, zero-alloc interpolated frustum culling boxes, intra-tick `LightEpoch`-invalidated entity light caching, and skipping duplicate parent `setupAnim` for stock pigs/sheep. |
| `render_fast` | `true` | 64-slot `long`-bitmask `UniformSlots` + `PooledUniformMap`, direct-mapped `PipelineCache` identity lookup, compact `FeatureRendererMap.values()`, lock-free single-layer item model AABB cache, cached `SubmitNodeStorage.order(0)` + allocation-free `drainPhases`, single-reserve bulk `QuadParticleRenderState` emission with cached billboard basis vectors, intra-tick `Particle.getLightCoords` caching, and runtime-gated Sodium fast paths (zero-alloc `isEntityVisible`, MRU `VisibleChunkCollector` region cache, flat pass-indexed `RenderRegion` arrays, 20 Hz `ClonedChunkSectionCache.cleanup`, and 20 Hz deduplicated animated sprite ticks). |
| `be_extract` | `true` | Single chests skip redundant level lookups during extraction, block-entity light lookups reuse live cached block states (falling back safely to the level for removed entities), and item frames skip resolving unused item models. |
| `model_iter` | `true` | Allocation-free `ModelPart` child traversal, inline initial-pose `ModelPart.resetPose`, and direct-array `Model.resetPose`. |
| `nametag_attr`, `memoize`, `effects` | `true` | Lazy name-tag distance attribute checks (skipped when nameplates are hidden), zero-alloc `Util.memoize` lookups, and empty-map fast paths for `LivingEntity` status effect checks and ticking. |
| `alloc_frame`, `alloc_tick` | `false` | Optional frame and tick allocation pooling (overlapping mixins automatically step aside when Lithium or `render_fast` are enabled). |
| `present`, `thread_priority`, `fast_startup` | `false` | Optional swapchain controls (when VSync is off), thread priority tuning, and startup optimizations (fast Unifont loader, splash dismissal, async initial save). |

Debug flags: `-Dallotrope.model_cache.exact=true` (keys on translation too for bit-exact output), `-Dallotrope.parallel_entities.off=true`, `-Dallotrope.parallel_cubes.off=true`, `-Dallotrope.item_template.off=true`, `-Dallotrope.cube_instances.stats=true`, `-Dallotrope.hud_cache.stats=true`, `-Dallotrope.model_cache.stats=true`, `-Dallotrope.be_extract.verify=true`.

![Entity & Block-Entity Render Pipeline](docs/03-pipeline-diagram.png)

## Benchmarks & When You See FPS Jumps

Intel Core i5-14600K, NVIDIA RTX 3070, Windows 11, Minecraft 26.4 (Fabric), offscreen uncapped present.  
**Optimized stack:** Fabric API, Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, VMP.

### On Top of the Full 10-Mod Optimization Stack (`1600x900`, `rd12`/`rd16`)

| Scenario | What It Represents | Optimized Stack | Stack + Allotrope | Gain vs. Stack | 1% Low FPS |
| :--- | :--- | :---: | :---: | :---: | :---: |
| **Normal Play (rd12)** | Walking across chunks, 6 chests + ~75 scattered mobs + HUD | 2,534 FPS | **2,988 FPS** | **+17.9% FPS** (-20% CPU) | 594 -> **724** (+22%) |
| **Survival Base (rd12)** | Walking across chunks around a base (~90 mixed BEs + ~143 animals/villagers + HUD) | 2,037 FPS | **2,802 FPS** | **+37.6% FPS** (-32% CPU) | 470 -> **662** (+41%) |
| **~945 Mobs (rd16)** | Heavy mob farm / villager trading hall | 232 FPS | **1,487 FPS** | **+540% FPS (6.40x)** | 101 -> **414** (+310%) |
| **~5,100 Chests (rd16)** | Large storage room | 272 FPS | **2,269 FPS** | **+735% FPS (8.35x)** | 143 -> **1,066** (+647%) |
| **Mixed Block Entities (rd16)** | Chests, signs, beds, bells, banners, skulls | 209 FPS | **2,165 FPS** | **+936% FPS (10.36x)** | 98 -> **664** (+578%) |
| **Chunk Flight (rd24)** / **Terrain Sweep (rd32)** | Fast empty-terrain flight / GPU-bound rotation | 1,440 / 1,114 | **1,424 / 1,117** | **Parity** *(chunk/GPU-bound)* | — |

### Standalone (`Vanilla` vs. `Allotrope Only`, `rd8` CPU-bound)

| Scenario | Vanilla | Allotrope Only | FPS Gain | Render CPU / Frame |
| :--- | :---: | :---: | :---: | :---: |
| **Normal Play** | 3,119 FPS | **4,509 FPS** | **+44.6%** *(1% low 728 -> 877)* | 0.315 -> **0.214 ms** (-32%) |
| **Survival Base** | 1,981 FPS | **3,724 FPS** | **+88.0%** *(1% low 441 -> 689)* | 0.488 -> **0.258 ms** (-47%) |
| **~945 Mobs** | 449 FPS | **2,211 FPS** | **+392% (4.92x)** *(1% low 230 -> 546)* | 2.205 -> **0.449 ms** (-80%) |

![Benchmarks — Render-Thread CPU & 1% Lows](docs/02-frametime-and-lows.png)

- **Visual parity:** Verified with paired same-tick frame captures across 6 camera poses on `stack+allotrope` (`-Dallotrope.model_cache.exact=true` produces **0 differing pixels** out of 1.44M pixels on every pose).

## Licensing

Allotrope is licensed under **LGPL-3.0-only** (see [LICENSE](LICENSE)). It is an original implementation; no code from companion mods is copied or bundled. Sodium is a compile-only dependency with runtime-gated compatibility hooks.
