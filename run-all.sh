#!/usr/bin/env bash
# The timed matrix: every workload 5 times per version, alternating v2, v3, each run a fresh JVM
# and a fresh scripted server. Reliability runs once per version (40 long sessions, 5 at a time).
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out=$here/raw/runs
mkdir -p "$out"
for workload in ${WORKLOADS:-single concurrent faults}; do
  for run in 1 2 3 4 5; do
    for version in v2 v3; do
      [ -f "$out/$version-$workload-$run.json" ] && continue
      echo "$(date -u +%FT%TZ) start $version $workload $run" >> "$out/progress.log"
      "$here/run-one.sh" "$version" "$workload" "$run" "$out" >> "$out/progress.log" 2>&1
    done
  done
done
for version in v2 v3; do
  [ -f "$out/$version-reliability-1.json" ] || "$here/run-one.sh" "$version" reliability 1 "$out" >> "$out/progress.log" 2>&1
done
for run in 1 2 3 4 5; do
  for version in v2 v3; do
    [ -f "$out/$version-soak-$run.json" ] && continue
    echo "$(date -u +%FT%TZ) start $version soak $run" >> "$out/progress.log"
    "$here/run-one.sh" "$version" soak "$run" "$out" >> "$out/progress.log" 2>&1
  done
done
echo "$(date -u +%FT%TZ) matrix done" >> "$out/progress.log"
