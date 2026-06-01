# Tutorial práctico de rendimiento con Gatling (Java clásico, Virtual Threads y Nativo)

Este proyecto está pensado para aprender, desde cero, a ejecutar pruebas de rendimiento con Gatling y comparar 3 formas de ejecutar una API Java:

- **JVM clásica**
- **JVM + Virtual Threads**
- **Binario nativo**

La idea es que puedas clonar el repositorio, ejecutar los tests y entender qué mirar en los informes para tomar decisiones técnicas con datos.

> En este tutorial no buscamos "el ganador absoluto". Buscamos entender los **trade-offs**: latencia, throughput, estabilidad y porcentaje de error bajo diferentes niveles de carga.

---

## Gatling en este proyecto: qué es, cómo funciona y qué puedes hacer

### Qué es Gatling (en una frase)

Gatling es un generador de carga HTTP que simula muchos usuarios concurrentes y te devuelve métricas de rendimiento para detectar límites, cuellos de botella y degradación.

### Cómo funciona (flujo mental simple)

1. Defines una **simulación** (escenario de peticiones, validaciones y ritmo de carga).
2. Gatling ejecuta esa simulación con usuarios virtuales siguiendo tu perfil (`baseline` o `stress`).
3. Registra tiempos, errores y throughput durante toda la prueba.
4. Genera un informe HTML con gráficos y percentiles para analizar resultados.

### Qué puedes hacer con Gatling

- Probar endpoints REST con secuencias reales (crear, leer, actualizar, borrar).
- Modelar diferentes patrones de carga (estable, ramp-up, picos, estrés).
- Validar respuestas para detectar KO por lógica, timeouts o errores HTTP.
- Comparar versiones de una app (por ejemplo, cambio de runtime o configuración).
- Automatizar pruebas en Maven/CI para detectar regresiones de rendimiento.

### Ejemplo con la configuración actual del proyecto

En este repositorio, Gatling está montado para comparar 3 runtimes bajo la misma carga:

- Simulación única: `src/test/java/com/example/tutorialgatling/load/CrudSimulation.java`
- Escenarios de ejecución: `baseline` y `stress` (clases `*BaselinePerformanceIT` y `*StressPerformanceIT` en `src/test/java/com/example/tutorialgatling/perf/`)
- Mismo flujo CRUD para todos los runtimes: Classic, Virtual Threads y Native
- Informes HTML en `benchmarks/<Escenario>/index.html`
- Comparativa consolidada en `benchmarks/comparativa-baseline-stress.md` al terminar `mvn verify`

Lectura rápida de resultados en este setup:

- Primero revisa `KO` (estabilidad).
- Luego mira `p95/p99` (cola de latencia real de usuarios).
- Finalmente mira `req/s` (capacidad), siempre condicionado a KO y p99.

---

## Qué vas a aprender

Al terminar este tutorial sabrás:

1. Qué diferencia hay entre una prueba **baseline** y una prueba **stress**.
2. Cómo lanzar pruebas de rendimiento en Maven con Gatling.
3. Dónde encontrar los resultados y cómo compararlos.
4. Qué métricas importan de verdad (latencia, throughput y errores).
5. Cómo interpretar si un runtime "aguanta" mejor que otro.

Además, aprenderás un enfoque reproducible para no caer en comparaciones injustas (por ejemplo, medir dos runtimes con perfiles de carga distintos).

---

## Conceptos básicos

### ¿Qué es Gatling?

Gatling es una herramienta para simular usuarios concurrentes haciendo peticiones HTTP. No prueba la lógica de negocio (para eso están los tests funcionales), sino el **comportamiento bajo carga**.

En este repositorio, Gatling se ejecuta desde tests de integración para automatizar el ciclo completo (levantar contenedores, esperar health, ejecutar carga y guardar informes).

### ¿Qué es una prueba baseline?

Una prueba **baseline** representa carga normal o esperada. Sirve para responder: "¿Cómo se comporta mi app en condiciones razonables?"

Qué esperamos normalmente en baseline:

- KO cercano a 0%
- p95/p99 controlados
- throughput estable

### ¿Qué es una prueba stress?

Una prueba **stress** empuja el sistema hacia límites más altos. Sirve para responder: "¿Dónde empieza a degradarse?" y "¿cuándo aparecen errores?"

En stress no solo miras si "pasa o falla"; miras **cómo** falla:

- si sube latencia gradualmente
- si aparecen errores puntuales
- si hay degradación brusca (cola de peticiones, timeouts)

### ¿Qué comparas exactamente?

Comparas **la misma API** (mismos endpoints, misma secuencia de requests y misma carga), cambiando solo la forma en la que se ejecuta Java.

Qué es cada opción:

- **Classic (JVM clásica):** modelo tradicional de hilos de plataforma. Suele ser la referencia base porque es el despliegue Java más común.
- **Virtual Threads (JVM + VT):** sigue siendo JVM, pero usa hilos virtuales (más ligeros) para gestionar mucha concurrencia con menos coste de hilos del sistema.
- **Native (binario nativo):** la app se compila como ejecutable nativo (sin JVM en runtime), normalmente con menor tiempo de arranque y menor huella de memoria.

Diferencias prácticas que estás midiendo:

- **Latencia (mean/p95/p99):** qué tan rápido responde cada runtime, especialmente en la cola (p95/p99).
- **Estabilidad (KO):** cuál mantiene menos errores cuando sube la carga.
- **Throughput (req/s):** cuántas peticiones por segundo aguanta sin degradar demasiado.
- **Comportamiento bajo estrés:** dónde empieza a saturarse cada opción y cómo se degrada.

Esto hace la comparación justa: si no mantienes fija la simulación y la carga, no sabrás si las diferencias vienen del runtime o de un test distinto.

---

## Métricas clave e interpretación

Cuando abras un informe de Gatling, céntrate en estas métricas:

### Number of requests / KO

- `OK`: peticiones correctas
- `KO`: peticiones con error

Regla práctica:

- Baseline debería estar en **0% KO**
- En stress, cuantos menos KO mejor

Si KO sube mucho, prioriza primero estabilidad antes de buscar más throughput.

### Mean response time

Tiempo medio de respuesta. Útil para una visión general, pero no suficiente por sí solo.

La media puede ocultar colas largas; por eso siempre complétala con percentiles.

### p95 / p99 (percentiles)

Estas métricas indican la cola de latencias:

- `p95`: el 95% de peticiones tardó ese tiempo o menos
- `p99`: el 99% de peticiones tardó ese tiempo o menos

Si p99 se dispara, hay usuarios que están sufriendo mucha latencia aunque la media parezca aceptable.

### Requests/sec (throughput)

Cuántas peticiones por segundo procesa el sistema. Mayor throughput es mejor, siempre que no suban KO y latencias de forma descontrolada.

Buena señal: throughput sube y KO sigue bajo.  
Mala señal: throughput sube pero KO/p99 empeoran mucho.

### Ejemplo mental para decidir

Supón que comparas dos runtimes:

- Runtime A: p95 bajo, 0% KO, req/s alto
- Runtime B: req/s alto pero KO elevado y p99 muy alto

Normalmente A es más fiable en producción, porque rendimiento no es solo velocidad: también importa la estabilidad.

También es clave el contexto de negocio:

- Si tu API es crítica, prioriza KO bajo y p99 razonable.
- Si tu caso tolera colas y retries, puedes aceptar más agresividad en throughput.

---

## Glosario corto de rendimiento

- **Latency (latencia):** tiempo que tarda una petición en recibir respuesta.
- **Throughput:** cantidad de peticiones procesadas por segundo (req/s).
- **KO:** peticiones fallidas en Gatling (errores/timeout/validaciones).
- **p95 / p99:** percentiles de latencia; describen la cola de tiempos.
- **Saturation (saturación):** punto donde la carga supera la capacidad y el sistema degrada.
- **Backpressure:** mecanismos para limitar admisión de carga y evitar colapsos.
- **Steady state:** fase estable del sistema tras arranque/calentamiento.
- **Regression (regresión):** empeoramiento de rendimiento respecto a una referencia anterior.

---

## Estructura del proyecto

Si quieres ubicarte rápido, estos son los archivos clave:

- `src/main/java/com/example/tutorialgatling/api/CrudController.java`
- `src/main/java/com/example/tutorialgatling/service/FakeDbService.java`
- `src/test/java/com/example/tutorialgatling/load/CrudSimulation.java`
- `src/test/java/com/example/tutorialgatling/perf/ClassicBaselinePerformanceIT.java`
- `src/test/java/com/example/tutorialgatling/perf/VirtualThreadsBaselinePerformanceIT.java`
- `src/test/java/com/example/tutorialgatling/perf/NativeVirtualThreadsBaselinePerformanceIT.java`
- `src/test/java/com/example/tutorialgatling/perf/ClassicStressPerformanceIT.java`
- `src/test/java/com/example/tutorialgatling/perf/VirtualThreadsStressPerformanceIT.java`
- `src/test/java/com/example/tutorialgatling/perf/NativeVirtualThreadsStressPerformanceIT.java`
- `docker-compose.yml`

Cómo leer esta estructura:

- `load/CrudSimulation` define el tráfico Gatling.
- `perf/*Baseline*` y `perf/*Stress*` orquestan cada escenario de runtime.
- `FakeDbService` simula latencia/pool para hacer el benchmark más realista.

---

## Requisitos mínimos

- Java 26
- Maven
- Docker Desktop (o Docker Engine) levantado

Si Docker no está disponible, los tests de integración de rendimiento no podrán levantar los contenedores.

Recomendación práctica para resultados más consistentes:

- Cierra procesos pesados (IDE indexando, descargas, etc.)
- Evita ejecutar otras pruebas de carga al mismo tiempo
- Repite una misma prueba 2-3 veces si quieres validar estabilidad

---

## Cómo ejecutar las pruebas en este proyecto

> **Importante para la comparativa:** las aplicaciones se ejecutan en Docker con límites de recursos (CPU y memoria) definidos en `docker-compose.yml`.  
> Esto asegura que los tres runtimes (Classic, Virtual Threads y Native) se midan bajo condiciones equivalentes, evitando comparativas sesgadas por diferencias de hardware o consumo libre de recursos.

### Ejecutar baseline + stress (recomendado)

```powershell
mvn clean verify
```

Qué hace este comando, en resumen:

1. Levanta el contenedor del escenario correspondiente.
2. Espera a `actuator/health` en estado `UP`.
3. Lanza Gatling con el perfil de carga (`baseline` o `stress`).
4. Guarda el informe en `benchmarks/`.
5. Repite para cada runtime.

Si es tu primera ejecución, puede tardar más por construcción de imágenes Docker y descarga de dependencias.

### Ejecutar solo baseline

```powershell
mvn -Dit.test=ClassicBaselinePerformanceIT,VirtualThreadsBaselinePerformanceIT,NativeVirtualThreadsBaselinePerformanceIT failsafe:integration-test
```

### Ejecutar solo stress

```powershell
mvn -Dit.test=ClassicStressPerformanceIT,VirtualThreadsStressPerformanceIT,NativeVirtualThreadsStressPerformanceIT failsafe:integration-test
```

### Ejecutar un solo runtime (ejemplo)

```powershell
mvn -Dit.test=VirtualThreadsBaselinePerformanceIT failsafe:integration-test
```

---

## Dónde ver resultados

Los informes HTML de Gatling quedan en:

- `benchmarks/ClassicBaselinePerformance/`
- `benchmarks/VirtualThreadsBaselinePerformance/`
- `benchmarks/NativeVirtualThreadsBaselinePerformance/`
- `benchmarks/ClassicStressPerformance/`
- `benchmarks/VirtualThreadsStressPerformance/`
- `benchmarks/NativeVirtualThreadsStressPerformance/`

Abre cada `index.html` para ver gráficos y tablas.

También tienes una comparativa resumida en:

- `benchmarks/comparativa-baseline-stress.md` (se autogenera al final de `mvn verify`)

Tip: si compartes este proyecto con otra persona, esa persona puede abrir esos HTML directamente sin lanzar Maven.

---

## Flujo recomendado de aprendizaje

1. Ejecuta baseline y revisa los 3 informes.
2. Anota mean, p95, p99, KO y req/s.
3. Ejecuta stress y repite la anotación.
4. Usa `benchmarks/comparativa-baseline-stress.md` como resumen.
5. Saca una conclusión por runtime:
   - "rápido pero inestable"
   - "estable pero más lento"
   - "mejor balance"

Plantilla útil para cada runtime:

- Baseline: `KO=?, mean=?, p95=?, p99=?, req/s=?`
- Stress: `KO=?, mean=?, p95=?, p99=?, req/s=?`
- Conclusión: `¿Mantiene estabilidad? ¿Dónde degrada?`

---

## FAQ

### ¿Cuánto tarda una ejecución completa?

Depende del equipo y de si Docker tiene que reconstruir imágenes. En general, `mvn clean verify` puede tardar varios minutos.

### ¿Qué hago si Docker no está levantado?

Los tests de rendimiento necesitan contenedores. Si Docker no está activo, los tests fallarán al arrancar servicios.

### ¿Por qué en mi máquina los números no coinciden exactamente con los del repositorio?

Es normal. Cambian CPU, disco, memoria, carga del sistema y versión de runtime. Quédate con la **tendencia comparativa** entre runtimes, no con el número absoluto.

### ¿Qué métrica miro primero: mean, p95 o p99?

Empieza por KO y p95/p99. La media (`mean`) ayuda, pero puede ocultar colas de latencia.

### ¿Qué significa KO?

Peticiones que fallan en la simulación (timeouts, códigos de error, validaciones fallidas, etc.).

### ¿Se puede usar esto como prueba de capacidad real de producción?

Sirve como base muy buena para comparar runtimes, pero para capacidad real deberías replicar más fielmente el entorno productivo (misma infraestructura, red, almacenamiento y patrón de tráfico).

### ¿Por qué guardar informes en `benchmarks/` y no en `target/`?

Para que quien clone el repo pueda abrir comparativas sin esperar a ejecutar toda la suite.

---

## Troubleshooting (casos reales)

### Caso: `Connection refused` durante stress

**Síntoma:** KO sube con errores de conexión.  
**Causa típica:** saturación del runtime o del conector HTTP.

**Qué revisar:**

1. Si Docker está levantado y estable.
2. Límites de recursos en `docker-compose.yml` (CPU/RAM).
3. Si hay puertos ocupados por ejecuciones anteriores.

**Acción recomendada:**

- Reejecutar solo el escenario fallido para confirmar tendencia.
- Bajar temporalmente `gatling.rampUsers` para validar si el fallo es por saturación.

### Caso: `Request timeout` (KO con tiempos altos)

**Síntoma:** p99 se dispara y aparecen timeouts.  
**Causa típica:** cola interna larga, latencia acumulada o presión de CPU.

**Qué revisar:**

1. p95/p99 en el informe.
2. Si el KO aparece solo en stress o también en baseline.
3. Si el runtime tiene límites demasiado agresivos.

**Acción recomendada:**

- Mantener baseline como referencia de salud.
- Ajustar carga de stress de forma progresiva para encontrar el punto de quiebre.

### Caso: resultados muy distintos entre corridas

**Síntoma:** una corrida sale bien y otra no, con mismos tests.  
**Causa típica:** ruido del entorno local (procesos en segundo plano, I/O, red, calentamiento de imágenes).

**Acción recomendada:**

- Repetir 2-3 veces el mismo escenario y mirar tendencia (no un único dato).

### Caso: baseline ya tiene KO

**Síntoma:** en teoría carga normal, pero ya hay errores.  
**Interpretación:** antes de comparar runtimes, primero hay que estabilizar el entorno/carga.

**Acción recomendada:**

- Reducir carga baseline hasta recuperar KO cercano a 0%.
- Repetir comparativa solo cuando baseline sea estable en los 3 runtimes.

### Caso: no aparece el HTML del informe

**Qué revisar:**

1. Ruta actual configurada: `benchmarks/`.
2. Que el test realmente se haya ejecutado (`failsafe` output).
3. Que no haya fallado antes de terminar Gatling.

**Acción recomendada:**

- Ejecutar primero un solo test baseline y validar salida de `index.html`.

---

## Tabla de decisión final por escenario

Usa esta tabla como guía rápida al cerrar una comparativa.

| Escenario / Prioridad | Qué debería pesar más | Señal de "aceptable" | Opción que suele encajar mejor |
|---|---|---|---|
| API crítica (pagos, stock, auth) | Estabilidad y KO bajo | KO ~ 0% y p99 controlado | Runtime más estable en stress |
| APIs internas con picos fuertes | Throughput + estabilidad | req/s alto sin crecer KO | Runtime con mejor balance stress |
| Endpoints sensibles a latencia | p95 / p99 bajos | p95/p99 bajos y consistentes | Runtime con mejor cola de latencia |
| Coste operativo simple | Predictibilidad | Comportamiento estable y repetible | Runtime con menor variabilidad |
| Arranque rápido / footprint | Tiempo de inicio y uso de memoria | Menor huella con KO bajo | Native (si mantiene estabilidad) |

Regla práctica:

- Si dos opciones tienen KO parecido, decide por p95/p99.
- Si una opción tiene mejor media pero peor KO/p99, suele ser peor para usuario real.

---
