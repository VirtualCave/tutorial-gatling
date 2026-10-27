# Performance comparison (baseline vs stress)

Source: Gatling reports in `benchmarks/*/index.html`.
Generated: 2026-10-27T09:35:22.058257100Z

## Baseline summary

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 9,240 | 9,240 | 0 | 0.00% | 93 | 265 | 403 | 288.75 |
| Native + Virtual Threads | 9,240 | 9,240 | 0 | 0.00% | 29 | 50 | 56 | 288.75 |
| JVM + Virtual Threads | 9,240 | 9,240 | 0 | 0.00% | 61 | 224 | 287 | 288.75 |

## Stress summary

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s total |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 36,960 | 36,960 | 0 | 0.00% | 1,129 | 1,821 | 2,482 | 586.67 |
| Native + Virtual Threads | 36,960 | 36,960 | 0 | 0.00% | 31 | 55 | 84 | 859.53 |
| JVM + Virtual Threads | 36,960 | 33,829 | 3,131 | 8.47% | 1,052 | 2,347 | 8,001 | 568.62 |

## How to read it

1. Baseline compares the steady behaviour of each runtime under the same load.
2. Stress shows degradation under pressure: latency, KO and throughput are the reference.
3. Base decisions on p95/p99 + KO, not only on mean latency.
