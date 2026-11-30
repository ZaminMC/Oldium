# Oldium development progress

Overall: ~14% (Phase 2 — baseline and architecture)

Current phase: Baseline measurements and architecture work on top of the
verified foundation. Next phase: rendering engine implementation (Phase 3).

## Foundation

- [done] Repository established (ZaminMC/Oldium, public, work on `develop`)
- [done] Licensing research and inventory (LGPL-3.0 chosen; see docs/RESEARCH.md)
- [done] Forge 1.8.9 toolchain: ForgeGradle 2.1, Gradle 2.14.1 wrapper, JDK 8, MCP stable_22
- [done] Reproducible local build verified: `./gradlew build` produces reobfuscated `oldium-0.1.0.jar`
- [done] Mixin integration: coremod bootstrap, annotation processor refmap generation, verified loading in the headless client
- [done] Build workflow: CI green on all runs, jar artifact published
- [done] Mod initialization: verified loading in a real 1.8.9 client
- [todo] Release artifact publication on CI

## Rendering

- [done] Baseline profile of the client game loop (docs/BENCHMARKS.md)
- [todo] Chunk rebuild scheduling improvements
- [todo] Chunk mesh generation improvements
- [todo] GPU buffer management improvements

## Culling

- [todo] Hidden block-face elimination
- [done] Entity occlusion culling (same conservative ray test as tile
  entities, per-entity cache; verified in-game: open terrain 2013 rendered /
  0 culled, enclosed stand 131 culled in the covered benchmark window)
- [done] Tile entity occlusion culling (rays to render-box corners, cached;
  verified in-game: open terrain 2013 rendered / 0 culled, enclosed chest
  131 culled in the covered benchmark window)

## Memory

- [done] Allocation and GC instrumentation in the benchmark harness
- [todo] Allocation and retention analysis
- [todo] Demonstrated memory optimizations

## Simulation

- [todo] Client-local simulation optimizations (multiplayer-safe only)

## GUI and miscellaneous rendering

- [todo] GUI/text batching investigation
- [todo] Particle rendering optimization

## Validation

- [done] Local headless smoke harness (scripts/smoke-test.sh; real client, log assertions)
- [done] Client smoke test wired into CI (smoke job green on GitHub Actions, runs 46324185347 and 46326910929)
- [done] Benchmark harness and first baseline (scripts/benchmark.sh, docs/BENCHMARKS.md)
- [todo] Moving-camera benchmark scenarios (chunk rebuild exercise)
- [todo] In-game rendering correctness verification
- [todo] Multiplayer connectivity verification
- [todo] OptiFine and common mod compatibility testing

## Status details

- Latest verified build: local `./gradlew build` green (compile, reobf, source jar); CI green
  on the build job with artifact upload, 2026-11-30.
- Latest verified test status: mod loading and the Mixin subsystem verified in-game; the
  headless smoke harness runs the real client under Xvfb and asserts the load log
  (`Forge Mod Loader has successfully loaded 4 mods`, `Oldium 0.1.0 initialized`).
- Latest benchmark status: baseline recorded for `superflat-static-spectator`
  (97.83 fps avg, 35.77 fps 1% low, frame p50 8.44 ms / p99 27.07 ms on llvmpipe, 2 cores;
  0 rebuilds in window, 82.3 MB client-thread allocation). See docs/BENCHMARKS.md for
  metric definitions and the variance caution.
- Known blockers: none. Rendering correctness and multiplayer checks still need scripted
  in-game assertions or a human looking at the screen.
