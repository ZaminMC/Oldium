# Benchmarks

Oldium benchmarks measure the real client, headless, under a deterministic
scenario. Absolute numbers are bound to the machine that produced them; they
exist to quantify relative changes before and after an optimization on the
same hardware. Software rendering (llvmpipe) dominates the rasterization
cost, so numbers from this environment say nothing about GPU-bound gameplay
on real hardware — they isolate CPU-side rendering and game-loop work.

## Scenario

`superflat-static-spectator`

- Fresh superflat world, seed 0, spectator mode, no map features.
- Daylight cycle and mob spawning disabled, time fixed at noon.
- Camera pinned at (0.5, 40, 0.5), yaw 0, pitch 25, zero motion.
- Default render distance (12 chunks).
- A chest tile entity placed in the visible ground band south of the camera
  and a static armor stand floating in the visible band, so every run
  exercises the tile entity and entity culling paths.
- 20 s settle after world load, then one measure window capped at 600 frames
  or 20 s, whichever comes first.
- After the measure window the chest and the stand are enclosed in stone one
  block past their render bounding boxes and the report records a short
  covered window: the cullers must drop them there, while the open-terrain
  window must never cull them.

## Metrics

- `fps_avg`: frames divided by the wall-clock length of the measure window.
- `fps_1pct_low`: 1000 divided by the mean of the worst 1% of frame
  intervals.
- `frame_ms`: interval between successive render calls. This spans the whole
  frame, including the swap and everything outside the hooked methods; it is
  the frame-pacing metric.
- `work_ms`: sum of the tick and render hook durations per frame. This covers
  CPU-side submission work only; under llvmpipe the rasterization cost lands
  in the swap and is not part of it.
- `chunk_rebuilds`: count, total and max duration of `RenderChunk` rebuilds
  inside the measure window (all compiler threads).
- `tile_entities`: lifetime `canRender` counters, split into the open window
  (`rendered`, `culled`) and the covered window deltas
  (`occlusion_check.covered_culled > 0` is the culling correctness signal;
  `open_culled == 0` is the false-cull signal).
- `entities`: the same counters and occlusion check for the entity path.
- `gc`: JVM-wide collection counts and times, plus the delta across the
  measure window.
- `allocation`: bytes allocated on the client thread across the measure
  window.

## Baseline

Environment: Linux 6.x (Debian 13), 2 cores, JDK 1.8.0_514 (Temurin),
llvmpipe (LLVM 19.1.7, 256 bits), ForgeGradle 2.1 dev client.
Recorded 2026-11-30 (scenario revision with the tile entity and entity
legs); raw report in `benchmarks/baseline-superflat-static.json`.

| Metric | Value |
| --- | --- |
| Frames | 603 |
| fps_avg | 64.34 |
| fps_1pct_low | 31.05 |
| Tile entities open | 2013 rendered, 0 culled |
| Tile entities covered | 7 rendered, 131 culled |
| Entities open | 2013 rendered, 0 culled |
| Entities covered | 7 rendered, 131 culled |
| frame_ms p50 / p99 / max | 9.947 / 29.143 / 43.456 |
| work_ms p50 / p99 | 2.326 / 12.202 |
| Chunk rebuilds (window) | 23 (125.5 ms total, 49.7 ms max) |
| GC collections (window) | 1 (33 ms) |
| Client thread allocation | 110.1 MB |
| Heap used at report | 289.1 MB |

The static-camera superflat scene performs almost no chunk rebuilds in the
measure window (the few recorded come from the occlusion shell placement at
the window's end); sustained rebuild behavior is exercised separately when
movement scenarios are added to the harness. Run-to-run variance in this
environment is roughly ±15% on `fps_avg`; treat small deltas as noise and
compare distributions, not single numbers.

## Reproducing

```sh
bash scripts/benchmark.sh
```

Requirements: JDK 8 (`JAVA_HOME`), Xvfb, xrandr, software or hardware GL.
The report lands in `run/benchmarks/benchmark-<timestamp>.json`. The window
budget can be tuned with `BENCH_FRAMES`, `BENCH_SECONDS` and
`BENCH_SETTLE_MS` environment variables, or `-Pbench.*` properties directly.

The harness is gated behind `-Doldium.benchmark=true`; a normally launched
client registers none of the benchmark mixins and pays none of this cost.
