# Java agent framework benchmark

One agent, written once per framework, run on one identical workload against a scripted Anthropic
Messages API server on localhost, so the numbers measure framework and provider-client overhead,
not model inference time.

| Module | Framework |
|---|---|
| `app-helios` | Helios 3.2.2 |
| `app-langchain4j` | LangChain4j 1.24.1 |
| `app-adk` | Google ADK for Java 1.16.0 |
| `app-springai` | Spring AI 2.1.0 (Spring Boot 4.2.0) |
| `app-langgraph4j` | LangGraph4j 1.9.11 (LangChain4j 1.24.0) |
| `app-embabel` | Embabel 1.5.4 (Spring AI 2.0.1, Spring Boot 4.1.1) |

`BRIEF.md` is the contract every agent implements (system prompt, two tools, the turns, what
counts as an unexpected outcome); `common/` holds the harness (`Harness`, `Probe`, `RunStats`),
the scripted server (`ScriptServer`), the workload (`Scripts`) and the tools' data (`Profiles`).

## Headline results (December 2026)

Three alternating 10-minute soaks per framework at 50 concurrent sessions (80% short / 20% long,
11.7M soak sessions total, zero unexpected outcomes), Temurin JDK 25.0.5.1, `-Xmx1g`, 8 online
CPUs (AMD Ryzen 9 7950X3D). Read the [published write-up on standardapplied.com](https://standardapplied.com/field-intelligence/benchmarking-six-java-agent-frameworks/),
the standalone HTML report in [`report.html`](report.html), or the raw `median (min–max)` tables in
[`raw/tables-2026-12d.md`](raw/tables-2026-12d.md).

| Framework | Soak sessions/min | CPU / session | Alloc / session | GC pause / 1k | Peak RSS | Faults passed | Classpath (excl. harness) |
|---|---:|---:|---:|---:|---:|---:|---:|
| **Helios 3.2.2** | **107,434** | **2.51 ms** | **2.08 MiB** | **35.2 ms** | **1,082 MiB** | **4 / 4** | **9 jars (3.7 MiB)** |
| LangChain4j 1.24.1 | 103,924 | 2.64 ms | 3.22 MiB | 56.2 ms | 1,126 MiB | 1 / 4 | 14 jars (5.3 MiB) |
| Google ADK 1.16.0 | 61,921 | 5.11 ms | 5.32 MiB | 92.1 ms | 1,314 MiB | 3 / 4 | 207 jars (194.2 MiB) |
| Spring AI 2.1.0 | 52,582 | 6.80 ms | 8.03 MiB | 123 ms | 1,322 MiB | 3 / 4 | 57 jars (68.3 MiB) |
| LangGraph4j 1.9.11 | 36,405 | 10.4 ms | 13.9 MiB | 148 ms | 1,274 MiB | 1 / 4 | 21 jars (6.1 MiB) |
| Embabel 1.5.4 | 36,367 | 7.95 ms | 12.0 MiB | 107 ms | 1,454 MiB | 1 / 4 | 128 jars (69.1 MiB) |

## Workloads

- `single`: 2,500 sessions one at a time (configurable via `-DsingleSessions`), 80% short
  (3 model calls, 2 tool calls) and 20% long (25 model calls, 40 tool calls).
- `concurrent`: 1,000 sessions, 50 at a time, same 80/20 mix.
- `soak`: a fixed time (`-DsoakSeconds=600`), 50 at a time, for steady-state throughput, CPU,
  allocation, live heap, and GC per session.
- `faults`: a stalled stream/response (2 s), an HTTP 529 followed by success, mid-stream
  cancellation, and a tool that never returns (5 s cap); tests built-in framework safeguards (not
  custom external wrappers), and each framework must end every session cleanly within 3 min.

## Running

Java 25, Maven 3.9, Linux. Runs need nothing else on the machine (no live LLM API calls or keys).

```bash
./build.sh                                   # every app, against the local repository m2/
./run-one.sh helios soak 1 raw/try           # one framework, one workload, one run
./run-matrix2.sh runs-2026-12d               # the measured matrix, frameworks alternating
python3 analyze.py raw/runs-2026-12d         # median (min–max) tables
```

`run-matrix2.sh` shuffles framework order within each round and sets loopback ACKs immediate
(`ip route ... quickack 1`, needs passwordless sudo) for the duration and restores them. Without
it, a client that writes a request in more than one TCP segment with Nagle on waits about 41 ms per
request for the server's delayed ACK, an artefact of plain HTTP on loopback that would be charged
to the frameworks built on OkHttp. Measured runs pass `-DnoVirtualThreadEvents=true`: recording
virtual-thread events taxes the framework that uses virtual threads; one extra concurrent run per
framework with them on gives the thread counts (`*-threads`). Each measured workload (`single`,
`concurrent`, `soak`, `reliability`) runs a 10-second mixed short+long warm-up (at least 200
sessions) before sampling starts. `RunStats` aggregates latencies in a fixed-size log-linear
histogram with zero per-session heap retention and enforces work equivalence on every normal
session (exact tool count, at least the expected model calls, and exact expected shortlist IDs).
Soak live-heap trajectories are captured passively from JFR `jdk.GCHeapSummary` after natural GCs
without calling `System.gc()` mid-soak (`-DsampleSoakHeapGc=true` opts into explicit periodic
full-GC sampling).

To measure a Helios change against the release the app builds with, build the changed modules'
jars into a folder and run `./ab-soak.sh <jarsDir> <outDir>`: one smoke run, then three 3-minute
soaks each, alternating (`run-variant.sh` swaps the jars into the classpath).

## Results

- [`report.html`](report.html): standalone HTML report covering all six frameworks on Helios 3.2.2
  (throughput, soak/concurrent/single tables, fault matrix, classpath footprint, feature matrix,
  trade-offs, and fairness notes).
- [`raw/tables-2026-12d.md`](raw/tables-2026-12d.md): full `median (min–max)` tables for the
  six-framework matrix on Helios 3.2.2 (exact hardware/JDK/cgroup capture in
  [`raw/runs-2026-12d/environment.txt`](raw/runs-2026-12d/environment.txt)), and
  [`raw/tables-2026-12d-threads.md`](raw/tables-2026-12d-threads.md) for the thread-count run.
  Earlier rounds: `tables-2026-12b*.md` (Helios 3.2.0), `tables-2026-12*.md`, `tables.md`.
- `raw/pr219-encodings/`: Helios 3.2.0 against the message-encoding reuse released in 3.2.1
  (CPU per session 2.54–2.59 → 2.11–2.13 ms, allocation 3.20 → 2.08 MiB).

Each run's summary JSON is kept; the raw logs, per-session JSONL and JFR recordings are not in git
(`.gitignore`) and come back with a re-run.
