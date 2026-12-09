#!/usr/bin/env bash
# The measured matrix, one JVM at a time, frameworks alternating within every round:
# three rounds of single and concurrent, three soaks, one fault run, all without virtual-thread
# event recording (it taxes the framework that uses virtual threads); then one concurrent run each
# with the events on, used only for thread counts.
#
# Loopback ACKs are made immediate for the duration (route option quickack, needs root). Without
# it, a client that writes a request in more than one TCP segment with Nagle's algorithm on (OkHttp
# on plain HTTP/1.1, for a body over 8 KB) waits about 41 ms per request for the server's delayed
# ACK: an artefact of plain HTTP on loopback that would be charged to the frameworks built on it.
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tag="${1:-runs-2026-12c}"
out="$here/raw/$tag"
threads="$here/raw/${tag}-threads"
frameworks="helios langchain4j langgraph4j springai embabel adk"
mkdir -p "$out" "$threads"
route="local 127.0.0.1 dev lo table local proto kernel scope host src 127.0.0.1"
sudo -n ip route change $route quickack 1 || { echo "cannot set quickack" >&2; exit 1; }
trap 'sudo -n ip route change $route quickack 0' EXIT
ip route show table local | grep "local 127.0.0.1" > "$out/loopback-route.txt"
{
  echo "date: $(date -u +%FT%TZ)"
  echo "uname: $(uname -a)"
  java -version 2>&1
  echo "nproc: $(nproc)"
  echo "cpu.max: $(cat /sys/fs/cgroup/cpu.max 2>/dev/null || echo n/a)"
  echo "memory.max: $(cat /sys/fs/cgroup/memory.max 2>/dev/null || echo n/a)"
  lscpu | grep -E "Model name|On-line CPU|CPU\(s\)|Thread\(s\)|Core\(s\)|NUMA"
  free -h
} > "$out/environment.txt"
one() {
  [ -f "$4/$1-$2-$3.json" ] && return
  echo "$(date -u +%FT%TZ) start $1 $2 $3" >> "$out/progress.log"
  timeout 45m "$here/run-one.sh" "$1" "$2" "$3" "$4" >> "$out/progress.log" 2>&1 || echo "$1-$2-$3 FAILED $?" >> "$out/progress.log"
}
export JAVA_EXTRA="-DnoVirtualThreadEvents=true"
shuffled() {
  printf '%s\n' $frameworks | shuf
}
for run in 1 2 3; do
  for w in single concurrent; do
    for f in $(shuffled); do one "$f" "$w" "$run" "$out"; done
  done
done
for run in 1 2 3; do
  for f in $(shuffled); do one "$f" soak "$run" "$out"; done
done
for f in $frameworks; do one "$f" smoke-faults 1 "$out"; done
export JAVA_EXTRA=""
for f in $(shuffled); do one "$f" concurrent 1 "$threads"; done
echo "$(date -u +%FT%TZ) MATRIX DONE" >> "$out/progress.log"
