#!/usr/bin/env bash
# Headless client smoke test.
#
# Boots a real 1.8.9 client under Xvfb with software GL, runs it for a bounded
# time and verifies from the logs that Forge loaded the mod stack and Oldium
# initialized. Used locally and as the CI smoke job; no human or GPU required.
set -u

TIMEOUT_MIN="${SMOKE_TIMEOUT_MIN:-12}"
DISPLAY_ID="${SMOKE_DISPLAY:-99}"
OUT_LOG="run/smoke-output.log"
LOG_DIR="run/logs"
GRADLE_GROUP=""

# Classes loaded by the mod that must appear before the run counts as passed.
MARKERS=(
  "Forge Mod Loader has successfully loaded [0-9]+ mods"
  "Oldium [0-9.]+ initialized"
)

fail() {
  echo "smoke-test: $1" >&2
  exit 1
}

for cmd in Xvfb xrandr; do
  command -v "$cmd" > /dev/null 2>&1 || fail "required command not found: $cmd"
done

if [ -z "${JAVA_HOME:-}" ]; then
  fail "JAVA_HOME is not set; the legacy toolchain requires JDK 8"
fi

mkdir -p "$LOG_DIR"

Xvfb :"$DISPLAY_ID" -screen 0 1280x720x24 > /dev/null 2>&1 &
XVFB_PID=$!
trap 'kill "$XVFB_PID" 2> /dev/null
  [ -n "$GRADLE_GROUP" ] && pkill -TERM -g "$GRADLE_GROUP" 2> /dev/null' EXIT

export DISPLAY=":$DISPLAY_ID"
# Xvfb reports a single fixed RandR mode; without a display mode LWJGL 2
# cannot set the initial display mode and aborts before GL context creation.
xrandr > /dev/null 2>&1 || true

echo "smoke-test: launching client on :$DISPLAY_ID (timeout ${TIMEOUT_MIN}m)"

rm -f "$OUT_LOG" "$LOG_DIR"/fml-client-latest.log

setsid env JAVA_HOME="$JAVA_HOME" \
  ./gradlew runClient --no-daemon > "$OUT_LOG" 2>&1 &
GRADLE_PID=$!
GRADLE_GROUP=$(ps -o pgid= -p "$GRADLE_PID" | tr -d ' ')

check_markers() {
  for marker in "${MARKERS[@]}"; do
    grep -Eq "$marker" "$OUT_LOG" 2> /dev/null \
      || grep -Eq "$marker" "$LOG_DIR"/fml-client-latest.log 2> /dev/null \
      || return 1
  done
  return 0
}

PASSED=0
ELAPSED=0
LIMIT=$((TIMEOUT_MIN * 60))
while kill -0 "$GRADLE_PID" 2> /dev/null; do
  if check_markers; then
    PASSED=1
    break
  fi
  if [ "$ELAPSED" -ge "$LIMIT" ]; then
    echo "smoke-test: timeout reached without observing all markers"
    break
  fi
  sleep 5
  ELAPSED=$((ELAPSED + 5))
done

if [ "$PASSED" -eq 0 ] && ! kill -0 "$GRADLE_PID" 2> /dev/null; then
  # The client exited on its own; decide from the logs whether that was a
  # clean pass or a crash.
  check_markers && PASSED=1
fi

# The client runs indefinitely at the menu; stop the whole process group.
[ -n "$GRADLE_GROUP" ] && kill -TERM -"$GRADLE_GROUP" 2> /dev/null
wait "$GRADLE_PID" 2> /dev/null

if [ "$PASSED" -eq 1 ]; then
  echo "smoke-test: PASS - mod stack loaded and Oldium initialized"
  exit 0
fi

echo "smoke-test: FAIL - see $OUT_LOG and $LOG_DIR for details"
grep -E "Exception|ERROR|crash" "$OUT_LOG" 2> /dev/null | tail -20
exit 1
