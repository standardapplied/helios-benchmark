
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
| latency p50 short (ms) | 70.5 | 47.6 | 121 | 83.9 | 82.8 | 37.4 |
| latency p95 short (ms) | 209 | 139 | 363 | 331 | 338 | 303 |
| latency p99 short (ms) | 250 | 225 | 455 | 468 | 484 | 387 |
| latency p50 long (ms) | 574 | 390 | 791 | 1,320 | 1,947 | 899 |
| latency p95 long (ms) | 1,249 | 917 | 4,635 | 2,117 | 5,680 | 1,919 |
| latency p99 long (ms) | 1,332 | 1,046 | 4,840 | 2,328 | 6,368 | 2,043 |
| sessions per minute | 14,713 | 20,950 | 6,999 | 7,724 | 4,382 | 10,180 |
| CPU per session (ms) | 11.9 | 7.34 | 28.8 | 20.4 | 48.6 | 17.1 |
| allocated per session (MiB) | 3.32 | 3.04 | 14.0 | 8.11 | 12.2 | 5.45 |
| retained heap after full GC (MiB) | 15.0 | 11.9 | 11.9 | 45.9 | 66.0 | 59.6 |
| peak RSS (MiB) | 488 | 416 | 816 | 591 | 723 | 574 |
| GC count | 35.0 | 20.0 | 64.0 | 68.0 | 93.0 | 50.0 |
| GC total pause (ms) | 183 | 126 | 439 | 360 | 476 | 296 |
| GC pause per 1,000 sessions (ms) | 183 | 126 | 439 | 360 | 476 | 296 |
| peak platform threads | 71.0 | 69.0 | 129 | 64.0 | 140 | 29.0 |
| peak virtual threads | 308 | 101 | 100 | 101 | 101 | 106 |
| virtual threads started per session | 29.4 | 1.05 | 1.05 | 1.05 | 1.05 | 1.05 |
| pinned events | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| sessions | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 |
| unexpected outcomes | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| warnings logged | 0.00 | 1.00 | 0.00 | 0.00 | 0.00 | 0.00 |
| platform threads before → after | 18 → 13 | 15 → 14 | 14 → 14 | 20 → 17 | 32 → 33 | 13 → 16 |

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
