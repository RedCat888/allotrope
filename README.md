# Allotrope

A Fabric performance optimization mod for Minecraft Java **26.4** (Java 25+, Fabric Loader >= 0.19). Allotrope runs standalone or alongside Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, and VMP.

It targets CPU rendering bottlenecks left behind by standard optimization stacks — primarily **entity and block-entity rendering**, where vanilla rebuilds every visible model's geometry on the CPU every frame.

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
| `cube_instances` | `true` | GPU-instanced cuboid entity rendering with a specialized vertex shader (160 B/cuboid, 5.4x smaller than expanded CPU vertices), paired with an off-heap frame-coherent instance cache (`CubeCache`) and allocation-free pre-allocated matrix traversal (`CubeModel`). |
| `static_be` | `true` | GPU-resident static block-entity batching for chests, signs, beds, bells, banners, skulls, and more, retaining meshes across frames with automatic fallback for animated/dynamic instances and runtime-gated Sodium integration. |
| `model_cache` | `true` | Hashes non-instanced entity/block-entity models and single-RenderType item submits and replays cached vertex bytes in a single copy when unchanged. Camera-relative translation is factored out so moving cameras keep hitting; 2-frame admission prevents thrashing and unused entries are freed after 2 s. |
| `entity_extract` | `true` | Identity-mapped entity renderer dispatch (`Reference2ReferenceOpenHashMap`), cached `Attributes.SCALE` on `AttributeMap` with full invalidation hooks, and zero-allocation frustum culling bounds checks. |
| `render_fast` | `true` | Eliminates stream allocations in `FrontendRenderPass`, reuses scratch quaternions in `SingleQuadParticle.extract`, and deduplicates visible animated sprite ticks when Sodium is loaded. |
| `be_extract` | `true` | Single chests skip redundant level lookups during extraction, block-entity light lookups reuse live cached block states (falling back safely to the level for removed entities), and item frames skip resolving unused item models. |
| `model_iter` | `true` | Allocation-free `ModelPart` child traversal and direct-array `Model.resetPose`. |
| `nametag_attr`, `memoize`, `effects` | `true` | Lazy name-tag distance attribute checks (skipped when nameplates are hidden), zero-alloc `Util.memoize` lookups, and empty-map fast paths for `LivingEntity` status effect checks and ticking. |
| `alloc_frame`, `alloc_tick` | `false` | Optional frame and tick allocation pooling (overlapping tick mixins automatically step aside when Lithium is loaded). |
| `present`, `thread_priority`, `fast_startup` | `false` | Optional swapchain controls (when VSync is off), thread priority tuning, and startup optimizations (fast Unifont loader, splash dismissal, async initial save). |

Debug flags: `-Dallotrope.model_cache.exact=true` (keys on translation too for bit-exact output), `-Dallotrope.cube_instances.stats=true`, `-Dallotrope.model_cache.stats=true`, `-Dallotrope.be_extract.verify=true`.

![Entity & Block-Entity Render Pipeline](docs/03-pipeline-diagram.png)

## Benchmarks

Intel Core i5-14600K, NVIDIA RTX 3070, Windows 11, Minecraft 26.4 (Fabric), offscreen uncapped present (2 interleaved rounds per cell for full-stack comparisons).  
**Optimized stack:** Fabric API, Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, VMP.

| Scenario | Vanilla | Allotrope Only | Optimized Stack | Stack + Allotrope | Gain vs. Stack |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **~945 Mobs (rd16)** | 206 FPS | **491 FPS** | 238 FPS | **540 FPS** | **+127% FPS** (2.27x · -56% CPU) |
| **~5,100 Chests (rd16)** | 217 FPS | **1,949 FPS** | 281 FPS | **2,172 FPS** | **+672% FPS** (7.72x · -93% CPU) |
| **Mixed Block Entities (rd16)** | — | — | 207 FPS | **2,061 FPS** | **+895% FPS** (9.95x · -93% CPU) |
| **Normal Gameplay (rd12)** | 2,201 FPS | **2,290 FPS** | 2,487 FPS | **2,489 FPS** | **Parity** (-2% CPU; +4% standalone) |
| **Terrain Sweep (rd32, GPU-bound)** | — | — | 1,130 FPS | **1,131 FPS** | **Zero regression** (-7% CPU) |

![Benchmarks — Render-Thread CPU & 1% Lows](docs/02-frametime-and-lows.png)

- **Visual parity:** Verified with paired same-tick frame captures across 6 camera poses on both vanilla and Sodium (`-Dallotrope.model_cache.exact=true` produces **0 differing pixels** out of 1.44M pixels per pose on both standalone and full-stack).

## Licensing

Allotrope is licensed under **LGPL-3.0-only** (see [LICENSE](LICENSE)). It is an original implementation; no code from companion mods is copied or bundled. Sodium is a compile-only dependency with runtime-gated compatibility hooks.
