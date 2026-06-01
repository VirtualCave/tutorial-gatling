# Comparativa de rendimiento (Baseline vs Stress)

Fuente: informes Gatling en `C:/Users/rvill/IdeaProjects/tutorial-gatling/benchmarks/*/js/stats.json`.
Generado: 2026-06-01T11:51:13.339078600Z

## Resumen baseline

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 9.240 | 9.240 | 0 | 0,00% | 59 | 66 | 186 | 288,75 |
| Native + Virtual Threads | 9.240 | 9.240 | 0 | 0,00% | 30 | 35 | 52 | 288,75 |
| JVM + Virtual Threads | 9.240 | 9.240 | 0 | 0,00% | 88 | 94 | 352 | 288,75 |

## Resumen stress

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s total |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 36.960 | 36.960 | 0 | 0,00% | 602 | 806 | 1.140 | 821,33 |
| Native + Virtual Threads | 36.960 | 36.960 | 0 | 0,00% | 139 | 209 | 485 | 880,00 |
| JVM + Virtual Threads | 36.960 | 33.929 | 3.031 | 8,20% | 1.189 | 1.136 | 5.664 | 513,33 |

## Conclusiones finales

1. Baseline compara el comportamiento estable de cada runtime con misma carga.
2. Stress muestra degradación bajo presión: latencia, KO y throughput son la referencia.
3. Prioriza decisiones con p95/p99 + KO, no solo con la media de latencia.
