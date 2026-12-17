# Allotrope

A Fabric performance optimization mod for Minecraft Java **26.4** (Java 25+, Fabric Loader >= 0.19). Allotrope runs standalone or alongside Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, and VMP.

It targets CPU rendering bottlenecks left behind by standard optimization stacks — **entity geometry, static block entities, entity extraction, and per-frame 2D HUD rebuilding**.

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
| `cube_instances` | `true` | Parallel 112-byte GPU cuboid instancing (`P0, EX, EY, EZ` — 7.7x smaller than expanded CPU vertices) decoded in a specialized entity vertex shader, with work-stealing per-`Model` worker threads and per-model off-heap cache shards assembling draws in exact original order. |
| `static_be` | `true` | GPU-resident static block-entity batching for chests, signs, beds, bells, banners, skulls, and more, retaining meshes across frames with automatic fallback for animated/dynamic instances and runtime-gated Sodium integration. |
| `hud_cache` | `true` | Intra-tick 2D HUD extract & GPU mesh cache: retains uploaded `GuiRenderer` buffers across frames within the same 20 Hz client tick when no screen/overlay or continuous HUD animation is active, while replaying `GuiRenderer.draw()` directly for bit-exact crosshair blending. |
| `model_cache` | `true` | Hashes non-instanced entity/block-entity models and single-RenderType item submits (`ENTITY` and `BLOCK` formats) and replays cached vertex bytes in a single copy when unchanged. |
| `entity_extract` | `true` | Identity-mapped entity renderer dispatch, cached `Attributes.SCALE`, primitive cached `Entity` shared flags & `Pose` + `AgeableMob.isBaby()`, intra-tick / `LightEpoch`-invalidated entity light caching, and zero-alloc frustum bounds checks. |
| `render_fast` | `true` | Stream-free `FrontendRenderPass` setup, reused scratch quaternions in `SingleQuadParticle.extract`, and deduplicated visible animated sprite ticking when Sodium is loaded. |
| `be_extract` | `true` | Single chests skip redundant level lookups during extraction, block-entity light lookups reuse live cached block states (falling back safely to the level for removed entities), and item frames skip resolving unused item models. |
| `model_iter` | `true` | Allocation-free `ModelPart` child traversal, inline initial-pose `ModelPart.resetPose`, and direct-array `Model.resetPose`. |
| `nametag_attr`, `memoize`, `effects` | `true` | Lazy name-tag distance attribute checks (skipped when nameplates are hidden), zero-alloc `Util.memoize` lookups, and empty-map fast paths for `LivingEntity` status effect checks and ticking. |
| `alloc_frame`, `alloc_tick` | `false` | Optional frame and tick allocation pooling (overlapping tick mixins automatically step aside when Lithium is loaded). |
| `present`, `thread_priority`, `fast_startup` | `false` | Optional swapchain controls (when VSync is off), thread priority tuning, and startup optimizations (fast Unifont loader, splash dismissal, async initial save). |

Debug flags: `-Dallotrope.model_cache.exact=true` (keys on translation too for bit-exact output), `-Dallotrope.parallel_cubes.off=true`, `-Dallotrope.cube_instances.stats=true`, `-Dallotrope.hud_cache.stats=true`, `-Dallotrope.model_cache.stats=true`, `-Dallotrope.be_extract.verify=true`.

![Entity & Block-Entity Render Pipeline](docs/03-pipeline-diagram.png)

## Benchmarks & When You See FPS Jumps

Intel Core i5-14600K, NVIDIA RTX 3070, Windows 11, Minecraft 26.4 (Fabric), offscreen uncapped present (2 interleaved rounds per cell on headline scenes).  
**Optimized stack:** Fabric API, Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, VMP.

| Scenario | What It Represents | Vanilla | Allotrope Only | Optimized Stack | Stack + Allotrope | Gain vs. Stack |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: |
| **Normal Play (rd12)** | Walking across chunks, 6 chests + ~74 scattered mobs + HUD | 2,264 FPS | **2,617 FPS** (+16%) | 2,601 FPS | **2,916 FPS** | **+12.1% FPS** (-14% CPU) |
| **Survival Base (rd12)** | Walking across chunks around a base (~90 mixed BEs + ~142 animals/villagers + HUD) | 1,649 FPS | **2,305 FPS** (+40%) | 2,097 FPS | **2,492 FPS** | **+18.8% FPS** (-18% CPU) |
| **~945 Mobs (rd16)** | Heavy mob farm / villager trading hall | 219 FPS | **743 FPS** (3.39x) | 244 FPS | **782 FPS** | **+221% FPS** (3.21x · -69% CPU) |
| **~5,100 Chests (rd16)** | Large storage room | — | — | 310 FPS | **2,238 FPS** | **+622% FPS** (7.22x · -93% CPU) |
| **Mixed Block Entities (rd16)** | Chests, signs, beds, bells, banners, skulls | — | — | 228 FPS | **2,124 FPS** | **+834% FPS** (9.33x · -92% CPU) |
| **Chunk Flight (rd24)** / **Terrain Sweep (rd32)** | Fast empty-terrain flight / GPU-bound rotation | — | — | 1,414 / 1,174 | **1,393 / 1,170** | **Parity** *(chunk/GPU-bound)* |

![Benchmarks — Render-Thread CPU & 1% Lows](docs/02-frametime-and-lows.png)

- **Visual parity:** Verified with paired same-tick frame captures across 6 camera poses on `stack+allotrope` (`-Dallotrope.model_cache.exact=true` produces **0 differing pixels** out of 1.44M pixels per pose).

## Licensing

Allotrope is licensed under **LGPL-3.0-only** (see [LICENSE](LICENSE)). It is an original implementation; no code from companion mods is copied or bundled. Sodium is a compile-only dependency with runtime-gated compatibility hooks.
