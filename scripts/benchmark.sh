#!/usr/bin/env bash
# Headless benchmark run.
#
# Boots the real 1.8.9 client under Xvfb, loads a deterministic superflat
# world and records a frame/rebuild/GC report into run/benchmarks/. The
# client exits on its own once the report is written.
#
# Configuration (environment):
#   BENCH_FRAMES    frame budget for the measure window   (default 300)
#   BENCH_SECONDS   wall-clock budget, whichever comes first (default 20)
#   BENCH_SETTLE_MS settle time after world load         (default 20000)
set -u

DISPLAY_ID="${SMOKE_DISPLAY:-99}"
OUT_LOG="run/benchmark-output.log"

fail() {
  echo "benchmark: $1" >&2
  exit 1
}

for cmd in Xvfb xrandr; do
  command -v "$cmd" > /dev/null 2>&1 || fail "required command not found: $cmd"
done

if [ -z "${JAVA_HOME:-}" ]; then
  fail "JAVA_HOME is not set; the legacy toolchain requires JDK 8"
fi

mkdir -p run/benchmarks
rm -f run/benchmarks/benchmark-*.json
rm -f "$OUT_LOG"
rm -rf run/saves/oldium-bench

Xvfb :"$DISPLAY_ID" -screen 0 1280x720x24 > /dev/null 2>&1 &
XVFB_PID=$!
trap 'kill "$XVFB_PID" 2> /dev/null' EXIT

export DISPLAY=":$DISPLAY_ID"
xrandr > /dev/null 2>&1 || true

GRADLE_ARGS=(-Pbench)
[ -n "${BENCH_FRAMES:-}" ] && GRADLE_ARGS+=("-Pbench.frames=$BENCH_FRAMES")
[ -n "${BENCH_SECONDS:-}" ] && GRADLE_ARGS+=("-Pbench.seconds=$BENCH_SECONDS")
[ -n "${BENCH_SETTLE_MS:-}" ] && GRADLE_ARGS+=("-Pbench.settle_ms=$BENCH_SETTLE_MS")

echo "benchmark: launching client on :$DISPLAY_ID"
./gradlew runClient "${GRADLE_ARGS[@]}" --no-daemon > "$OUT_LOG" 2>&1
GRADLE_EXIT=$?

REPORT=$(ls -t run/benchmarks/benchmark-*.json 2> /dev/null | head -1)
if [ -z "$REPORT" ]; then
  echo "benchmark: FAIL - no report written (gradle exit $GRADLE_EXIT)"
  grep -E "Exception|ERROR|crash" "$OUT_LOG" 2> /dev/null | tail -20
  exit 1
fi

echo "benchmark: PASS - report at $REPORT"
grep -E "\[Oldium\] benchmark result" "$OUT_LOG" | tail -1
exit 0
