# Oldium development progress

Overall: ~10% (Phase 1 — repository, research, toolchain)

Current phase: Foundation — toolchain verified, build automation pending first green CI run.
Next phase: Mod initialization and baseline work (Phase 2).

## Foundation

- [done] Repository established (ZaminMC/Oldium, public, work on `develop`)
- [done] Licensing research and inventory (LGPL-3.0 chosen; see docs/RESEARCH.md)
- [done] Forge 1.8.9 toolchain: ForgeGradle 2.1, Gradle 2.14.1 wrapper, JDK 8, MCP stable_22
- [done] Reproducible local build verified: `./gradlew build` produces reobfuscated `oldium-0.1.0.jar`
- [working] Build workflow: first CI run pending verification
- [working] Mod initialization: skeleton compiles and packages; in-game load verification pending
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

- [todo] In-game rendering correctness verification
- [todo] Multiplayer connectivity verification
- [todo] Benchmark harness and representative benchmarks
- [todo] OptiFine and common mod compatibility testing

## Status details

- Latest verified build: local `./gradlew build` green (compile, reobf, source jar), 2026-11-29.
- Latest verified test status: no test suite yet; compile and artifact generation verified.
- Latest benchmark status: none collected yet.
- Known blockers: this build environment has no GPU or display, so in-game verification
  (startup, rendering correctness, multiplayer) cannot be performed here yet; it requires a
  machine with graphics output. No other blockers.
