# Allotrope

A Fabric performance optimization mod for Minecraft Java **26.4** (Java 25+, Fabric Loader >= 0.19). Allotrope runs standalone or alongside Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, and VMP.

It focuses on CPU bottlenecks left behind by standard optimization stacks—primarily **entity and block-entity rendering**, where vanilla rebuilds every visible model's geometry on the CPU every frame.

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
| `model_cache` | `true` | Hashes visible entity & block-entity model inputs (pose rotation/normal matrix, animated part transforms, light, overlay, tint, atlas sprite) and replays cached vertex bytes in a single copy when unchanged. Camera-relative translation is factored out so moving cameras keep hitting. Stores keys seen in two consecutive frames and evicts entries unused for 2 s. Works on both vanilla and Sodium paths. |
| `be_extract` | `true` | Single chests skip redundant level lookups during extraction, block-entity light lookups reuse live cached block states (falling back safely to the level for removed entities), and item frames skip resolving unused item models. |
| `model_iter` | `true` | Allocation-free `ModelPart` child traversal and `Model.resetPose`. |
| `nametag_attr`, `memoize`, `effects` | `true` | Allocation and iteration reductions for name-tag distance checks, `Util.memoize` lookups, and status-effect ticking on entities with no active effects. |
| `static_be` | `false` | Experimental GPU-resident geometry batching for supported static block entities, with automatic fallback and optional Sodium hook. |
| `alloc_frame`, `alloc_tick` | `false` | Experimental frame and tick allocation pooling (overlapping tick mixins automatically step aside when Lithium is loaded). |
| `present`, `thread_priority`, `fast_startup` | `false` | Optional swapchain controls (when VSync is off), thread priority tuning, and startup optimizations (fast Unifont loader, splash dismissal, async initial save). |

Debug flags for `model_cache`: `-Dallotrope.model_cache.exact=true` (keys on translation as well for bit-exact output), `-Dallotrope.model_cache.stats=true`, `-Dallotrope.model_cache.verify=true`.

![Entity & Block-Entity Render Path](docs/03-pipeline-diagram.png)

## Benchmarks

Intel Core i5-14600K, RTX 3070, Windows 11, Minecraft 26.4 (Fabric), render distance 16, offscreen uncapped present, 2 runs per cell.  
**Optimized stack:** Fabric API, Sodium, Lithium, ImmediatelyFast, EntityCulling, MoreCulling, FerriteCore, Krypton, C2ME, ScalableLux, VMP.

| Scenario | Vanilla | Allotrope Only | Optimized Stack | Stack + Allotrope | Gain vs. Stack |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **941-Mob Arena (rd16)** | 268 / 258 FPS | 301 / 293 FPS | 300 / 295 FPS | **349 / 346 FPS** | **+17% FPS** (-14% CPU) |
| **~5,100 Chests (rd16)** | 316 / 260 FPS | **529 / 523 FPS** | 362 / 367 FPS | **503 / 500 FPS** | **+37% FPS** (-28% CPU) |

![Benchmarks — Render-Thread CPU & 1% Lows](docs/02-frametime-and-lows.png)

- Terrain-only scenes (rd32 rotation, rd24 flight) show no regression.
- Visual parity was verified with paired same-tick frame captures on both vanilla and Sodium paths.

## Licensing

Allotrope is licensed under **LGPL-3.0-only** (see [LICENSE](LICENSE)). It is an original implementation; no code from companion mods is copied or bundled. Sodium is a compile-only dependency used solely for the optional, runtime-gated `static_be` compatibility hook.
