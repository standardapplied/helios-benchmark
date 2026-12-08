
## single

runs: 

| metric |  |
|---|
| latency p50 short (ms) |  |
| latency p95 short (ms) |  |
| latency p99 short (ms) |  |
| latency p50 long (ms) |  |
| latency p95 long (ms) |  |
| latency p99 long (ms) |  |
| sessions per minute |  |
| CPU per session (ms) |  |
| allocated per session (MiB) |  |
| retained heap after full GC (MiB) |  |
| peak RSS (MiB) |  |
| GC count |  |
| GC total pause (ms) |  |
| GC pause per 1,000 sessions (ms) |  |
| peak platform threads |  |
| peak virtual threads |  |
| virtual threads started per session |  |
| pinned events |  |
| sessions |  |
| unexpected outcomes |  |
| warnings logged |  |
| platform threads before → after |  |

## concurrent

runs: helios 1, langchain4j 1, langgraph4j 1, springai 1, embabel 1, adk 1

| metric | helios | langchain4j | langgraph4j | springai | embabel | adk |
|---|---|---|---|---|---|---|
| latency p50 short (ms) | 13.4 | 10.5 | 32.6 | 19.8 | 40.8 | 21.9 |
| latency p95 short (ms) | 28.3 | 21.2 | 67.1 | 36.3 | 67.2 | 42.7 |
| latency p99 short (ms) | 32.5 | 25.4 | 89.7 | 47.5 | 79.3 | 54.2 |
| latency p50 long (ms) | 136 | 101 | 304 | 230 | 279 | 181 |
| latency p95 long (ms) | 157 | 136 | 393 | 307 | 343 | 243 |
| latency p99 long (ms) | 167 | 146 | 429 | 327 | 377 | 274 |
| sessions per minute | 75,949 | 93,313 | 31,153 | 45,181 | 32,823 | 51,724 |
| CPU per session (ms) | 3.29 | 3.07 | 11.7 | 7.87 | 9.59 | 6.27 |
| allocated per session (MiB) | 2.09 | 3.25 | 13.9 | 8.02 | 12.0 | 5.32 |
| retained heap after full GC (MiB) | 14.7 | 11.3 | 11.4 | 46.7 | 65.7 | 46.5 |
| peak RSS (MiB) | 827 | 601 | 975 | 927 | 908 | 872 |
| GC count | 14.0 | 17.0 | 46.0 | 31.0 | 42.0 | 21.0 |
| GC total pause (ms) | 112 | 42.0 | 200 | 141 | 156 | 122 |
| GC pause per 1,000 sessions (ms) | 112 | 42.0 | 200 | 141 | 156 | 122 |
| peak platform threads | 83.0 | 79.0 | 128 | 110 | 138 | 50.0 |
| peak virtual threads | 309 | 102 | 101 | 102 | 101 | 100 |
| virtual threads started per session | 29.4 | 1.05 | 1.05 | 1.05 | 1.05 | 1.05 |
| pinned events | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| sessions | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 |
| unexpected outcomes | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| warnings logged | 0.00 | 1.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| platform threads before → after | 45 → 14 | 49 → 19 | 44 → 17 | 108 → 105 | 63 → 33 | 28 → 24 |

## soak

runs: 

| metric |  |
|---|
| latency p50 short (ms) |  |
| latency p95 short (ms) |  |
| latency p99 short (ms) |  |
| latency p50 long (ms) |  |
| latency p95 long (ms) |  |
| latency p99 long (ms) |  |
| sessions per minute |  |
| CPU per session (ms) |  |
| allocated per session (MiB) |  |
| retained heap after full GC (MiB) |  |
| peak RSS (MiB) |  |
| GC count |  |
| GC total pause (ms) |  |
| GC pause per 1,000 sessions (ms) |  |
| peak platform threads |  |
| peak virtual threads |  |
| virtual threads started per session |  |
| pinned events |  |
| sessions |  |
| unexpected outcomes |  |
| warnings logged |  |
| platform threads before → after |  |
| soak heap first five → last (MiB) |  |
