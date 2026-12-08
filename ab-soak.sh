#!/usr/bin/env bash
# A/B soak of a Helios change against the released Helios the app builds with: one smoke run of
# the variant, then three 3-minute soaks each, alternating. <jarsDir> holds the variant's module
# jars (helios-core.jar, helios-anthropic.jar, ...), swapped into the classpath by run-variant.sh.
# usage: ab-soak.sh <jarsDir> <outDir>
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
jars=$1 out=$2
route="local 127.0.0.1 dev lo table local proto kernel scope host src 127.0.0.1"
sudo -n ip route change $route quickack 1 || { echo "cannot set quickack" >&2; exit 1; }
trap 'sudo -n ip route change $route quickack 0' EXIT
export JAVA_EXTRA="-DsoakSeconds=180 -DnoVirtualThreadEvents=true"
timeout 300 "$here/run-variant.sh" "$jars" variant smoke 0 "$out"
i=0
for v in base variant base variant base variant; do
  i=$((i + 1))
  j=$jars
  [ "$v" = base ] && j=base
  timeout 400 "$here/run-variant.sh" "$j" "$v" soak "$i" "$out"
done
