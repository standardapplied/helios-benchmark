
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
| latency p50 short (ms) | 58.9 | 45.4 | 113 | 106 | 103 | 106 |
| latency p95 short (ms) | 183 | 135 | 283 | 291 | 384 | 431 |
| latency p99 short (ms) | 225 | 190 | 354 | 408 | 677 | 678 |
| latency p50 long (ms) | 485 | 363 | 747 | 976 | 1,614 | 555 |
| latency p95 long (ms) | 1,190 | 787 | 1,921 | 2,160 | 2,722 | 1,390 |
| latency p99 long (ms) | 1,260 | 867 | 2,240 | 2,477 | 3,069 | 1,752 |
| sessions per minute | 16,584 | 22,556 | 9,864 | 8,913 | 6,285 | 11,671 |
| CPU per session (ms) | 10.4 | 7.00 | 18.7 | 22.0 | 32.7 | 15.6 |
| allocated per session (MiB) | 3.31 | 3.06 | 14.0 | 8.19 | 12.1 | 5.44 |
| retained heap after full GC (MiB) | 14.4 | 11.3 | 11.4 | 40.4 | 65.6 | 54.1 |
| peak RSS (MiB) | 425 | 422 | 843 | 721 | 590 | 609 |
| GC count | 32.0 | 20.0 | 59.0 | 61.0 | 85.0 | 52.0 |
| GC total pause (ms) | 147 | 115 | 449 | 376 | 424 | 294 |
| GC pause per 1,000 sessions (ms) | 147 | 115 | 449 | 376 | 424 | 294 |
| peak platform threads | 75.0 | 81.0 | 121 | 64.0 | 141 | 32.0 |
| peak virtual threads | 313 | 101 | 101 | 101 | 101 | 105 |
| virtual threads started per session | 29.4 | 1.05 | 1.05 | 1.05 | 1.05 | 1.05 |
| pinned events | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| sessions | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 |
| unexpected outcomes | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| warnings logged | 0.00 | 1.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| platform threads before → after | 18 → 13 | 15 → 13 | 15 → 15 | 20 → 17 | 32 → 33 | 13 → 16 |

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
