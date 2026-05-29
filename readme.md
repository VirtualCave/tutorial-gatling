# Tutorial de rendimiento en Java / Spring Boot

> **Tip comercial**: sin pruebas de rendimiento, la "solucion" suele ser subir CPU/RAM y aceptar el coste. Medir primero (profiling + carga + metricas) evita sobreaprovisionar y ayuda a justificar decisiones tecnicas con datos.

Este repositorio crea un laboratorio practico para comparar 3 escenarios de ejecucion de un servicio Spring Boot:

1. JVM tradicional (sin virtual threads)
2. JVM con virtual threads
3. Imagen nativa (GraalVM) + virtual threads

Incluye una API CRUD in-memory con simulación de acceso a base de datos, observabilidad con `Actuator + Micrometer + Prometheus + Grafana`, y APM gratuito (`OpenTelemetry Java Agent + Jaeger`) para ver trazas en tiempo real.

## 1) Herramientas de analisis de rendimiento (alto nivel)

### Gratuitas del ecosistema Java

- `JVisualVM`: heap, clases, hilos, CPU sampler/profiler y plugins.
- `JConsole`: vista rapida JMX (memoria, hilos, MBeans).
- `JFR (Java Flight Recorder)`: bajo overhead para analisis en produccion.
- `JDK Mission Control (JMC)`: analisis avanzado de recordings JFR.
- `jcmd`, `jstat`, `jmap`, `jstack`: diagnostico puntual desde CLI.

### Comerciales

- `YourKit Java Profiler`
- `JProfiler`

### Carga

- Historica: `Apache JMeter`.
- Actual y muy usada en pipelines: `Gatling` (incluida en este proyecto).

### Metricas con Spring Boot 4

En Spring Boot 4, el patron recomendado en este tutorial sigue siendo:

- `spring-boot-starter-actuator`
- `micrometer-registry-prometheus`
- Scrape con `Prometheus`
- Dashboards/alertas con `Grafana`

## 2) Arquitectura del ejemplo

- API REST CRUD sin dependencias externas (almacenamiento en memoria).
- `POST /api/crud/items/{id}` crea/reemplaza un registro con ID determinista (útil para benchmark).
- `GET /api/crud/items/{id}` consulta por ID.
- `GET /api/crud/items` lista paginada + filtro por categoría.
- `PUT/PATCH/DELETE /api/crud/items/...` actualiza, ajusta stock y elimina.
- `GET /api/crud/stats` expone estado del pool simulado.

Archivos clave:

- `src/main/java/com/example/tutorialgatling/api/CrudController.java`
- `src/main/java/com/example/tutorialgatling/service/FakeDbService.java`
- `src/test/java/com/example/tutorialgatling/load/CrudSimulation.java`
- `src/main/resources/application.yml`
- `src/main/resources/application-vt.yml`
- `docker-compose.yml`
- `infra/otel/otel-collector-config.yaml`

## 3) Baseline unico del tutorial

Todo el laboratorio (codigo, tests, Docker y comandos) usa este baseline:

- `Java 25`
- `Spring Boot 4.0.6`
- `Maven 3.9+`

Notas de alineacion:

- `pom.xml` compila con `maven.compiler.release=25`.
- `Dockerfile.jvm` usa `eclipse-temurin:25-jre`.
- `Dockerfile.native` usa `ghcr.io/graalvm/native-image-community:25`.
- Los `Dockerfile` usan cache de dependencias Maven y `maven.test.skip=true` para no compilar tests dentro de la imagen.
- El perfil nativo usa `quickBuild=true` para acelerar la compilacion del binario en escenarios de laboratorio.

## 4) Ejecucion local rapida

### Matriz de ejecucion manual

| Escenario | Arranque manual | URL base | Objetivo |
|---|---|---|---|
| JVM clasica | `mvn spring-boot:run` | `http://localhost:8080` | Baseline sin virtual threads |
| JVM + virtual threads | `mvn spring-boot:run -Dspring-boot.run.profiles=vt` | `http://localhost:8080` | Medir impacto de VT |
| Nativo + virtual threads | `docker run --rm -p 8082:8080 --memory=256m --cpus=0.5 tutorial-gatling:native` | `http://localhost:8082` | Menor huella y arranque rapido |

### Compilar y testear

```powershell
mvn clean test
```

### Arrancar en JVM sin virtual threads

```powershell
mvn spring-boot:run
```

### Arrancar en JVM con virtual threads

```powershell
mvn spring-boot:run -Dspring-boot.run.profiles=vt
```

### Probar endpoints CRUD manualmente

```powershell
curl -X POST "http://localhost:8080/api/crud/items/demo-1" -H "Content-Type: application/json" -d "{\"name\":\"Demo\",\"description\":\"Producto demo\",\"price\":19.99,\"category\":\"books\",\"stock\":10}"
curl "http://localhost:8080/api/crud/items/demo-1"
curl "http://localhost:8080/api/crud/stats"
```

## 5) Docker con limite de recursos

El `docker-compose.yml` define servicios con `mem_limit` y `cpus` para forzar escenarios de presion:

- `app-classic` en `http://localhost:8080`
- `app-vt` en `http://localhost:8081`
- `jaeger` (APM/tracing) en `http://localhost:16686`
- `prometheus` en `http://localhost:9090`
- `grafana` en `http://localhost:3000` (`admin/admin`)

```powershell
docker compose up --build app-classic app-vt otel-collector jaeger prometheus grafana
```

## 6) Carga con Gatling

Simulacion incluida en:

- `src/test/java/com/example/tutorialgatling/load/CrudSimulation.java`

La simulacion CRUD esta pensada para comparacion justa entre los 3 entornos:

- misma secuencia de peticiones en todos los casos
- mismo numero total de usuarios inyectados
- mismo numero de iteraciones por usuario
- mismo feed de datos determinista
- sin `maxDuration` que pueda recortar unos tests antes que otros

La forma recomendada en este repo es ejecutar Gatling desde los tests de rendimiento automáticos (seccion `6.1`).

Ejecutar solo un escenario:

```powershell
mvn clean install "-Dit.test=ClassicPerformanceIT"
```

Opciones configurables de inyeccion/carga (propiedades `-D...`):

| Propiedad | Que controla |
|---|---|
| `gatling.atOnceUsers` | Usuarios que entran de golpe al inicio (pico inicial). |
| `gatling.rampUsers` | Usuarios que se añaden durante la fase de rampa. |
| `gatling.rampSeconds` | Cuanto dura la rampa (segundos). |
| `gatling.iterationsPerUser` | Veces que cada usuario repite el bloque de requests. |
| `gatling.pauseMinMillis` | Pausa minima entre requests dentro del bloque. |
| `gatling.pauseMaxMillis` | Pausa maxima entre requests dentro del bloque. |

Perfil recomendado para comparativas reproducibles (baseline estable):

```powershell
mvn clean install "-Dit.test=ClassicPerformanceIT" "-Dgatling.atOnceUsers=40" "-Dgatling.rampUsers=400" "-Dgatling.rampSeconds=30" "-Dgatling.iterationsPerUser=3" "-Dgatling.pauseMinMillis=20" "-Dgatling.pauseMaxMillis=60"
```

> Si subes mucho `atOnceUsers`/`rampUsers` en modelo abierto, puedes medir saturacion del entorno de pruebas (timeouts, `Address already in use`, `Connection refused`) en lugar de comportamiento real de la app.

## 6.1) Pruebas de rendimiento automaticas como tests

Se incluyen tests de integracion que hacen este flujo automaticamente para cada escenario:

1. Levantar el contenedor Docker correspondiente.
2. Esperar `actuator/health` en estado `UP`.
3. Ejecutar Gatling desde el propio test.
4. Parar y limpiar contenedores.

Los tres tests (`ClassicPerformanceIT`, `VirtualThreadsPerformanceIT` y `NativeVirtualThreadsPerformanceIT`) ejecutan la misma simulacion (`CrudSimulation`) con la misma secuencia de requests, por lo que el numero total de peticiones es comparable entre resultados.

Cada test registra automáticamente en consola:

- Totales Gatling (`total`, `ok`, `ko`).
- Conteo de trazas en Jaeger/APM (cuando aplica: `classic` y `virtual threads`).

Tests incluidos:

- `src/test/java/com/example/tutorialgatling/perf/ClassicPerformanceIT.java`
- `src/test/java/com/example/tutorialgatling/perf/VirtualThreadsPerformanceIT.java`
- `src/test/java/com/example/tutorialgatling/perf/NativeVirtualThreadsPerformanceIT.java`

Adicionalmente, el proyecto separa suites explicitas de baseline y stress:

- Baseline (comparativa estable):
  - `ClassicBaselinePerformanceIT`
  - `VirtualThreadsBaselinePerformanceIT`
  - `NativeVirtualThreadsBaselinePerformanceIT`
- Stress (prueba de saturacion):
  - `ClassicStressPerformanceIT`
  - `VirtualThreadsStressPerformanceIT`
  - `NativeVirtualThreadsStressPerformanceIT`

Ejecucion:

```powershell
mvn clean install
```

Ejecutar solo baseline:

```powershell
mvn "-Dtest=none" "-Dit.test=ClassicBaselinePerformanceIT,VirtualThreadsBaselinePerformanceIT,NativeVirtualThreadsBaselinePerformanceIT" failsafe:integration-test
```

Ejecutar solo stress:

```powershell
mvn "-Dtest=none" "-Dit.test=ClassicStressPerformanceIT,VirtualThreadsStressPerformanceIT,NativeVirtualThreadsStressPerformanceIT" failsafe:integration-test
```

Resultados de Gatling:

- Se generan directamente en `target/gatling`.
- Cada ejecucion se renombra con el test ejecutado:
  - `ClassicPerformance`
  - `VirtualThreadsPerformance`
  - `NativeVirtualThreadsPerformance`
- Los totales se leen desde `js/global_stats.json` para análisis posterior.
- Ademas, cada ejecucion genera:
  - `kpi-summary.md`: resumen legible con KPIs globales, desglose por request y top errores.
  - `kpi-summary.json`: los mismos datos en formato maquina para automatizar comparativas.
- Gatling sigue generando su HTML completo (`index.html`, requests individuales, `stats.json`, `simulation.log`) y el resumen extra se apoya en esos artefactos.

## 7) JMeter (opcional)

Si prefieres JMeter, replica la secuencia principal del benchmark CRUD:

- `POST /api/crud/items/{id}`
- `GET /api/crud/items/{id}`
- `GET /api/crud/items?page=0&size=20&category=...`
- `PUT /api/crud/items/{id}`
- `PATCH /api/crud/items/{id}/stock?delta=...`
- `DELETE /api/crud/items/{id}`

## 8) Escenario 3: nativo + virtual threads

Se incluye `Dockerfile.native` como base para pruebas nativas:

```powershell
docker build -f Dockerfile.native -t tutorial-gatling:native .
docker run --rm -p 8082:8080 --memory=256m --cpus=0.5 tutorial-gatling:native
```

> Nota: en binario nativo no se usa `javaagent` igual que en JVM. Para nativo es habitual instrumentacion via SDK OpenTelemetry + metricas/logs.

## 9) Plan de comparativa recomendado

1. Ejecuta baseline: `ClassicBaselinePerformanceIT`, `VirtualThreadsBaselinePerformanceIT`, `NativeVirtualThreadsBaselinePerformanceIT`.
2. Ejecuta stress: `ClassicStressPerformanceIT`, `VirtualThreadsStressPerformanceIT`, `NativeVirtualThreadsStressPerformanceIT`.
3. Guarda resultados en `target/gatling/*BaselinePerformance` y `target/gatling/*StressPerformance`.
4. Compara:
   - p95/p99 de latencia
   - throughput (req/s)
   - estabilidad (errores OOM o timeouts)

Con este flujo obtienes evidencia objetiva para decidir entre escalar recursos, activar virtual threads o avanzar a binario nativo.

