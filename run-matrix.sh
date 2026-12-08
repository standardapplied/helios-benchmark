#!/usr/bin/env bash
# The measured matrix, one JVM at a time: three rounds of single and concurrent, alternating
# frameworks, then one soak each.
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="$here/raw/runs"
frameworks="helios langchain4j langgraph4j springai embabel"
for run in 1 2 3; do
  for w in single concurrent; do
    for f in $frameworks; do
      timeout 45m "$here/run-one.sh" "$f" "$w" "$run" "$out" || echo "$f-$w-$run FAILED $?"
    done
  done
done
for f in $frameworks; do
  timeout 45m "$here/run-one.sh" "$f" soak 1 "$out" || echo "$f-soak-1 FAILED $?"
done
echo MATRIX DONE
