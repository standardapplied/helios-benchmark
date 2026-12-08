#!/usr/bin/env bash
# Runs one workload of one framework in a fresh JVM against a fresh scripted server.
# usage: run-one.sh <framework> <workload> <run> [outDir]
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
version=$1 workload=$2 run=$3 out=${4:-$here/raw/runs}
mkdir -p "$out"
port=$((20000 + RANDOM % 20000))
server_cp="$here/common/target/common-1.jar"
java -Xmx512m -Dsun.net.httpserver.nodelay=true -cp "$server_cp" comparison.ScriptServer "$port" > "$out/server-$version-$workload-$run.log" 2>&1 &
server=$!
trap 'kill $server 2>/dev/null || true' EXIT
until (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; do read -rt 0.2 <> <(:) || true; done
cp="$here/app-$version/target/app-$version-1.jar:$(cat "$here/app-$version/target/classpath.txt")"
cd "$out"
java -Xmx1g ${JAVA_EXTRA:-} -cp "$cp" "comparison.${version}.MatchAgent" "$workload" "$run" "$out" "http://127.0.0.1:$port/v1/messages" \
  > "$out/$version-$workload-$run.log" 2>&1
tail -1 "$out/$version-$workload-$run.log"
