"""Reads raw/runs/*.json and prints one markdown table per workload: median (min–max) per framework.

usage: python3 -I analyze.py [raw/runs] > raw/tables.md
"""
import glob
import json
import os
import statistics
import sys

RUNS = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "raw", "runs")
FRAMEWORKS = ["helios", "langchain4j", "langgraph4j", "springai", "embabel", "adk"]
WORKLOADS = ["single", "concurrent", "soak"]

METRICS = [
    ("latency p50 short (ms)", lambda d: d["latencyMs"]["short"]["p50"]),
    ("latency p95 short (ms)", lambda d: d["latencyMs"]["short"]["p95"]),
    ("latency p99 short (ms)", lambda d: d["latencyMs"]["short"]["p99"]),
    ("latency p50 long (ms)", lambda d: d["latencyMs"]["long"]["p50"]),
    ("latency p95 long (ms)", lambda d: d["latencyMs"]["long"]["p95"]),
    ("latency p99 long (ms)", lambda d: d["latencyMs"]["long"]["p99"]),
    ("sessions per minute", lambda d: d["sessionsPerMinute"]),
    ("CPU per session (ms)", lambda d: d["cpuMsPerSession"]),
    ("allocated per session (MiB)", lambda d: d["allocBytesPerSession"] / 2**20),
    ("retained heap after full GC (MiB)", lambda d: d["retainedHeapBytes"] / 2**20),
    ("peak RSS (MiB)", lambda d: d["peakRssBytes"] / 2**20),
    ("GC count", lambda d: d["gcCount"]),
    ("GC total pause (ms)", lambda d: d["gcPauseMs"]),
    ("GC pause per 1,000 sessions (ms)", lambda d: d["gcPauseMs"] / d["sessions"] * 1000),
    ("peak platform threads", lambda d: d["peakPlatformThreads"]),
    ("peak virtual threads", lambda d: d["peakVirtualThreads"]),
    ("virtual threads started per session", lambda d: d["virtualThreadsStarted"] / d["sessions"]),
    ("pinned events", lambda d: d["pinnedEvents"]),
    ("sessions", lambda d: d["sessions"]),
    ("unexpected outcomes", lambda d: d["unexpected"]),
    ("warnings logged", lambda d: d["warningsLogged"]),
    ("platform threads before → after", None),
    ("soak heap first five → last (MiB)", None),
]


def load(workload):
    runs = {}
    for path in sorted(glob.glob(os.path.join(RUNS, f"*-{workload}-*.json"))):
        if path.endswith(".hang.json"):
            continue
        d = json.load(open(path))
        runs.setdefault(d["version"], []).append(d)
    return runs


def fmt(x):
    if abs(x) >= 100:
        return f"{x:,.0f}"
    if abs(x) >= 10:
        return f"{x:.1f}"
    return f"{x:.2f}"


def cell(values):
    if len(values) == 1:
        return fmt(values[0])
    return f"{fmt(statistics.median(values))} ({fmt(min(values))}–{fmt(max(values))})"


def threads(ds):
    return "; ".join(
        f"{d['leaks']['before']['platformThreads']} → {d['leaks']['after']['platformThreads']}" for d in ds)


def soak_heap(ds):
    s = [x / 2**20 for x in ds[0]["soakHeapSamples"]]
    if len(s) < 6:
        return "—"
    return f"{min(s[:5]):.1f}–{max(s[:5]):.1f} → {s[-1]:.1f} (max {max(s):.1f}, n={len(s)})"


def main():
    for workload in WORKLOADS:
        runs = load(workload)
        present = [f for f in FRAMEWORKS if f in runs]
        print(f"\n## {workload}\n")
        print("runs: " + ", ".join(f"{f} {len(runs[f])}" for f in present) + "\n")
        print("| metric | " + " | ".join(present) + " |")
        print("|---|" + "---|" * len(present))
        for label, get in METRICS:
            if label.startswith("platform threads before"):
                row = [threads(runs[f]) for f in present]
            elif label.startswith("soak heap"):
                if workload != "soak":
                    continue
                row = [soak_heap(runs[f]) for f in present]
            else:
                row = [cell([get(d) for d in runs[f]]) for f in present]
            print(f"| {label} | " + " | ".join(row) + " |")


main()
