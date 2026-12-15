# Performance comparison (baseline vs stress)

Source: Gatling reports in `benchmarks/*/index.html`.
Generated: 2026-12-15T10:32:54.274891800Z

## Baseline summary

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 9,240 | 9,240 | 0 | 0.00% | 95 | 269 | 474 | 288.75 |
| Native + Virtual Threads | 9,240 | 9,240 | 0 | 0.00% | 30 | 52 | 61 | 288.75 |
| JVM + Virtual Threads | 9,240 | 9,240 | 0 | 0.00% | 148 | 468 | 692 | 288.75 |

## Stress summary

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s total |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 36,960 | 36,960 | 0 | 0.00% | 1,505 | 2,888 | 3,878 | 513.33 |
| Native + Virtual Threads | 36,960 | 36,960 | 0 | 0.00% | 34 | 67 | 123 | 859.53 |
| JVM + Virtual Threads | 36,960 | 32,129 | 4,831 | 13.07% | 1,451 | 7,977 | 8,001 | 499.46 |

## How to read it

1. Baseline compares the steady behaviour of each runtime under the same load.
2. Stress shows degradation under pressure: latency, KO and throughput are the reference.
3. Base decisions on p95/p99 + KO, not only on mean latency.
