# Comparativa de rendimiento (Baseline vs Stress)

Fuente: informes Gatling en `C:/Users/rvill/IdeaProjects/tutorial-gatling/benchmarks/*/js/stats.json`.
Generado: 2026-06-01T11:22:39.521373300Z

## Resumen baseline

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 9.240 | 9.240 | 0 | 0,00% | 102 | 134 | 330 | 288,75 |
| Native + Virtual Threads | 9.240 | 9.240 | 0 | 0,00% | 27 | 32 | 47 | 288,75 |
| JVM + Virtual Threads | 9.240 | 9.240 | 0 | 0,00% | 146 | 215 | 546 | 288,75 |

## Resumen stress

| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s total |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Classic JVM | 36.960 | 36.960 | 0 | 0,00% | 539 | 742 | 985 | 821,33 |
| Native + Virtual Threads | 36.960 | 36.960 | 0 | 0,00% | 307 | 423 | 907 | 880,00 |
| JVM + Virtual Threads | 36.960 | 35.240 | 1.720 | 4,65% | 840 | 819 | 1.950 | 637,24 |

## Conclusiones finales

1. Baseline compara el comportamiento estable de cada runtime con misma carga.
2. Stress muestra degradación bajo presión: latencia, KO y throughput son la referencia.
3. Prioriza decisiones con p95/p99 + KO, no solo con la media de latencia.
