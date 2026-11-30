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
- 20 s settle after world load, then one measure window capped at 600 frames
  or 20 s, whichever comes first.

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
- `gc`: JVM-wide collection counts and times, plus the delta across the
  measure window.
- `allocation`: bytes allocated on the client thread across the measure
  window.

## Baseline

Environment: Linux 6.x (Debian 13), 2 cores, JDK 1.8.0_514 (Temurin),
llvmpipe (LLVM 19.1.7, 256 bits), ForgeGradle 2.1 dev client.
Recorded 2026-11-30; raw report in `benchmarks/baseline-superflat-static.json`.

| Metric | Value |
| --- | --- |
| Frames | 602 |
| fps_avg | 97.83 |
| fps_1pct_low | 35.77 |
| frame_ms p50 / p99 / max | 8.443 / 27.069 / 30.139 |
| work_ms p50 / p99 | 2.082 / 15.843 |
| Chunk rebuilds (window) | 0 |
| GC collections (window) | 1 (8 ms) |
| Client thread allocation | 82.3 MB |
| Heap used at report | 277.5 MB |

The static-camera superflat scene performs no chunk rebuilds in the measure
window by design; rebuild behavior is exercised separately when movement
scenarios are added to the harness. Run-to-run variance in this environment
is roughly ±10% on `fps_avg` (two consecutive runs measured 86.06 and 97.83);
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
