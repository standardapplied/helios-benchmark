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
    runs = [[x / 2**20 for x in d.get("soakHeapSamples", [])] for d in ds]
    runs = [s for s in runs if len(s) >= 6]
    if not runs:
        return "—"
    first_mins = [min(s[:5]) for s in runs]
    first_maxs = [max(s[:5]) for s in runs]
    lasts = [s[-1] for s in runs]
    peaks = [max(s) for s in runs]
    n = min(len(s) for s in runs)
    if len(runs) == 1:
        return f"{first_mins[0]:.1f}–{first_maxs[0]:.1f} → {lasts[0]:.1f} (max {peaks[0]:.1f}, n={n})"
    return (
        f"{min(first_mins):.1f}–{max(first_maxs):.1f} → "
        f"{statistics.median(lasts):.1f} ({min(lasts):.1f}–{max(lasts):.1f}, max {max(peaks):.1f}, {len(runs)}×{n})"
    )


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
