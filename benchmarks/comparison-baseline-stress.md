# Performance comparison (baseline vs stress)

Source: Gatling reports in `benchmarks/*/index.html`.
Generated: 2026-10-20T09:59:54.919219400Z

## Baseline summary

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 9,240 | 9,240 | 0 | 0.00% | 61 | 178 | 286 | 288.75 |
| Native + Virtual Threads | 9,240 | 9,240 | 0 | 0.00% | 29 | 50 | 57 | 288.75 |
| JVM + Virtual Threads | 9,240 | 9,240 | 0 | 0.00% | 56 | 195 | 314 | 288.75 |

## Stress summary

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s total |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 36,960 | 36,960 | 0 | 0.00% | 563 | 955 | 1,439 | 821.33 |
| Native + Virtual Threads | 36,960 | 36,960 | 0 | 0.00% | 32 | 57 | 98 | 859.53 |
| JVM + Virtual Threads | 36,960 | 36,960 | 0 | 0.00% | 149 | 446 | 622 | 880.00 |

## How to read it

1. Baseline compares the steady behaviour of each runtime under the same load.
2. Stress shows degradation under pressure: latency, KO and throughput are the reference.
3. Base decisions on p95/p99 + KO, not only on mean latency.
