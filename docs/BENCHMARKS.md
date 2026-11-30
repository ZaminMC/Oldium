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
  so every run exercises the tile entity render and culling path.
- 20 s settle after world load, then one measure window capped at 600 frames
  or 20 s, whichever comes first.
- After the measure window the chest is enclosed in stone one block past its
  render bounding box and the report records a short covered window: the
  culler must drop the tile entity there, while the open-terrain window must
  never cull it.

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
- `gc`: JVM-wide collection counts and times, plus the delta across the
  measure window.
- `allocation`: bytes allocated on the client thread across the measure
  window.

## Baseline

Environment: Linux 6.x (Debian 13), 2 cores, JDK 1.8.0_514 (Temurin),
llvmpipe (LLVM 19.1.7, 256 bits), ForgeGradle 2.1 dev client.
Recorded 2026-11-30 (scenario revision with the tile entity legs); raw
report in `benchmarks/baseline-superflat-static.json`.

| Metric | Value |
| --- | --- |
| Frames | 604 |
| fps_avg | 65.18 |
| fps_1pct_low | 29.43 |
| Tile entities open | 1948 rendered, 0 culled |
| Tile entities covered | 23 rendered, 119 culled |
| frame_ms p50 / p99 / max | 9.930 / 28.215 / 42.292 |
| work_ms p50 / p99 | 2.650 / 17.943 |
| Chunk rebuilds (window) | 3 (33.8 ms total, 23.1 ms max) |
| GC collections (window) | 1 (13 ms) |
| Client thread allocation | 105.2 MB |
| Heap used at report | 239.8 MB |

The static-camera superflat scene performs almost no chunk rebuilds in the
measure window (the few recorded come from the occlusion shell placement at
the window's end); sustained rebuild behavior is exercised separately when
movement scenarios are added to the harness. Run-to-run variance in this
environment is roughly ±10% on `fps_avg` (two consecutive runs measured 86.06 and 97.83);
treat small deltas as noise and compare distributions, not single numbers.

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
