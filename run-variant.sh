#!/usr/bin/env bash
# usage: run-variant.sh <jarsDir|base> <label> <workload> <run> <outDir>
set -euo pipefail
here=$HOME/workspace/helios-benchmark
jars=$1 label=$2 workload=$3 run=$4 out=$5
mkdir -p "$out"
port=$((20000 + RANDOM % 20000))
java -Xmx512m -Dsun.net.httpserver.nodelay=true -cp "$here/common/target/common-1.jar" comparison.ScriptServer "$port" > "$out/server-$label-$workload-$run.log" 2>&1 &
server=$!
trap 'kill $server 2>/dev/null || true' EXIT
until (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; do read -rt 0.2 <> <(:) || true; done
cp="$here/app-helios/target/app-helios-1.jar:$(cat "$here/app-helios/target/classpath.txt")"
if [ "$jars" != base ]; then
  for j in "$jars"/*.jar; do n=$(basename "$j" .jar); cp=$(echo "$cp" | sed -E "s#[^:]*/$n-[0-9.]+\.jar#$j#"); done
fi
cd "$out"
java -Xmx1g ${JAVA_EXTRA:-} -cp "$cp" comparison.helios.MatchAgent "$workload" "$run" "$out" "http://127.0.0.1:$port/v1/messages" > "$out/$label-$workload-$run.log" 2>&1
mv "$out/helios-$workload-$run.json" "$out/$label-$workload-$run.json"
python3 -I -c "
import json,sys
d=json.load(open('$out/$label-$workload-$run.json'))
print('$label', '$run', 'sess/min %.0f'%d['sessionsPerMinute'], 'cpu %.3f'%d['cpuMsPerSession'], 'alloc MiB %.2f'%(d['allocBytesPerSession']/2**20), 'gcPause/1k %.1f'%(d['gcPauseMs']*1000/d['sessions']), 'retained MiB %.0f'%(d['retainedHeapBytes']/2**20), 'rss %.0f'%(d['peakRssBytes']/2**20), 'p50long %.0f'%d['latencyMs']['long']['p50'] if 'long' in d['latencyMs'] else '', 'unexpected', d['unexpected'])
"
