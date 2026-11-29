# Oldium development progress

Overall: ~10% (Phase 1 — repository, research, toolchain)

Current phase: Foundation — toolchain verified, build automation pending first green CI run.
Next phase: Mod initialization and baseline work (Phase 2).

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

- [todo] Baseline profile of the 1.8.9 terrain pipeline
- [todo] Chunk rebuild scheduling improvements
- [todo] Chunk mesh generation improvements
- [todo] GPU buffer management improvements

## Culling

- [todo] Hidden block-face elimination
- [todo] Entity occlusion culling
- [todo] Tile entity occlusion culling

## Memory

- [todo] Allocation and retention analysis
- [todo] Demonstrated memory optimizations

## Simulation

- [todo] Client-local simulation optimizations (multiplayer-safe only)

## GUI and miscellaneous rendering

- [todo] GUI/text batching investigation
- [todo] Particle rendering optimization

## Validation

- [working] Local headless smoke harness (Xvfb + software GL; runs the real client, checks the load log)
- [todo] Client smoke test wired into CI
- [todo] In-game rendering correctness verification
- [todo] Multiplayer connectivity verification
- [todo] Benchmark harness and representative benchmarks
- [todo] OptiFine and common mod compatibility testing

## Status details

- Latest verified build: local `./gradlew build` green (compile, reobf, source jar); CI green
  with artifact upload, 2026-11-29.
- Latest verified test status: mod loading and the Mixin subsystem verified in-game. A
  headless client run (Xvfb + Mesa software GL) reaches the main menu with
  `Forge Mod Loader has successfully loaded 4 mods` and `Oldium 0.1.0 initialized`;
  the mixin config loads and the smoke mixin applies without errors.
- Latest benchmark status: none collected yet.
- Known blockers: none for build and load verification. Rendering correctness and
  multiplayer checks still need a human looking at the screen or scripted in-game checks.
