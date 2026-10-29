# Tutorial práctico de rendimiento con Gatling: JVM clásica, Virtual Threads y binario nativo

Este repositorio enseña, paso a paso, a medir el rendimiento de una API REST con **Gatling** y a comparar tres formas de ejecutar la misma aplicación Spring Boot:

| Runtime | Servicio Docker | Puerto | Qué cambia |
|---|---|---|---|
| **JVM clásica** | `app-classic` | 8080 | Hilos de plataforma (un hilo del SO por petición) |
| **JVM + Virtual Threads** | `app-vt` | 8081 | Hilos virtuales gestionados por la JVM |
| **Binario nativo + Virtual Threads** | `app-native-vt` | 8082 | Ejecutable compilado con GraalVM, sin JVM en tiempo de ejecución |

El objetivo no es encontrar un «ganador absoluto», sino aprender a razonar sobre los **trade-offs** (latencia, throughput, estabilidad y errores) con datos reproducibles.

![Arquitectura del banco de pruebas](docs/img/architecture.svg)

**Stack:** Java 27 · Spring Boot 4.1.2 · Gatling 3.16.0 · GraalVM Community 25 (solo para el binario nativo) · Docker Compose · JBang.

---

## 1. Qué vas a aprender

Al terminar el tutorial sabrás:

1. Qué diferencia hay entre una prueba **baseline** y una prueba **stress**.
2. Qué métricas importan de verdad: errores (KO), percentiles de latencia y throughput.
3. Cómo se configuran los Virtual Threads y la compilación nativa.
4. Cómo diseñar una simulación Gatling determinista y lanzarla desde JBang y desde Maven.
5. Cómo interpretar los informes y comparar los runtimes para tomar decisiones.

El recorrido va de la teoría a la práctica: primero los conceptos y el entorno, después la aplicación y los tres runtimes, luego la simulación y su ejecución (de una prueba pequeña a la suite completa), y por último el análisis de resultados y las conclusiones.

Además, aprenderás un enfoque reproducible para evitar comparaciones injustas, como medir dos runtimes con perfiles de carga distintos.

---

## 2. Conceptos básicos

### Qué es Gatling

Gatling es un generador de carga HTTP que simula muchos usuarios concurrentes y registra métricas de rendimiento para detectar límites, cuellos de botella y degradación. No valida la lógica de negocio (de eso se encargan los tests funcionales), sino el **comportamiento bajo carga**.

El flujo de trabajo con Gatling es siempre el mismo:

1. Defines una **simulación**: escenario de peticiones, validaciones y perfil de inyección de usuarios.
2. Gatling ejecuta la simulación con usuarios virtuales.
3. Registra tiempos, errores y throughput durante toda la prueba.
4. Genera un informe HTML con gráficos y percentiles.

### Baseline y stress

- **Baseline** representa la carga normal o esperada y responde a la pregunta «¿cómo se comporta mi aplicación en condiciones razonables?». Lo esperable es un KO cercano a 0 %, p95/p99 controlados y throughput estable.
- **Stress** empuja el sistema hacia sus límites y responde a «¿dónde empieza a degradarse?». Aquí no basta con ver si pasa o falla: interesa **cómo** falla (latencia que crece gradualmente, errores puntuales o colapso brusco por colas y timeouts).

| Parámetro (`-Dgatling.*`) | Baseline | Stress |
|---|---:|---:|
| `atOnceUsers` | 40 | 120 |
| `rampUsers` | 400 | 1 200 |
| `rampSeconds` | 30 | 40 |
| `iterationsPerUser` | 3 | 4 |
| `pauseMinMillis` / `pauseMaxMillis` | 20 / 80 | 20 / 80 |
| Peticiones totales | 9 240 | 36 960 |

### Qué se compara exactamente

Se compara **la misma API**, con los mismos endpoints, la misma secuencia de peticiones y la misma carga, cambiando solo la forma de ejecutar Java. Los tres servicios Docker tienen los mismos límites (`cpus: 1.0`, `mem_limit: 500m`), así que las diferencias se deben al runtime y no al hardware disponible.

- **Classic:** modelo tradicional de hilos de plataforma; es la referencia porque es el despliegue Java más habitual.
- **Virtual Threads:** sigue siendo la JVM, pero cada petición se atiende en un hilo virtual muy ligero.
- **Native:** la aplicación se compila por adelantado (AOT) a un ejecutable sin JVM, con arranque casi instantáneo y menor huella de memoria.

### Orden de lectura de las métricas

![Orden de lectura de métricas](docs/img/reading-order.svg)

1. **KO (estabilidad).** En baseline debería ser 0 %. Si el KO es alto, prioriza la estabilidad antes que el throughput.
2. **p95/p99 (cola de latencia).** `p95` es el tiempo por debajo del cual responde el 95 % de las peticiones. Si el p99 se dispara, hay usuarios sufriendo aunque la media parezca buena.
3. **req/s (capacidad).** Más throughput es mejor solo si el KO y el p99 no se degradan.
4. **Media (mean).** Úsala solo como contexto, porque oculta las colas largas.

Un ejemplo para decidir: el runtime A tiene p95 bajo, 0 % de KO y req/s alto; el B tiene req/s alto pero KO elevado y p99 muy alto. A es más fiable en producción, porque el rendimiento no es solo velocidad.

---

## 3. Glosario

- **Latencia:** tiempo que tarda una petición en recibir respuesta.
- **Throughput:** peticiones procesadas por segundo (req/s).
- **KO:** petición fallida para Gatling (error, timeout o validación).
- **p95 / p99:** percentiles de latencia; describen la cola de tiempos.
- **Saturación:** punto en el que la carga supera la capacidad y el sistema se degrada.
- **Backpressure:** mecanismos para limitar la admisión de carga y evitar el colapso.
- **Steady state:** fase estable del sistema tras el arranque y el calentamiento.
- **Regresión:** empeoramiento del rendimiento respecto a una referencia anterior.
- **Carrier thread:** hilo de plataforma sobre el que se montan los hilos virtuales.
- **Pinning:** situación en la que un hilo virtual no puede desmontarse y bloquea su carrier.
- **AOT (Ahead-Of-Time):** compilación previa a la ejecución, base de las imágenes nativas.

---

## 4. Requisitos

| Herramienta | Versión | Para qué |
|---|---|---|
| JDK | 27 | Compilar, ejecutar los tests y lanzar Gatling |
| Maven | 3.9+ | Construcción y orquestación de los benchmarks |
| Docker Desktop / Docker Engine | Reciente, con Compose v2 | Ejecutar cada runtime con los mismos límites de CPU y memoria |
| [JBang](https://www.jbang.dev) | Opcional | Lanzar simulaciones y utilidades sin Maven |

> **Nota sobre el binario nativo.** GraalVM Community no publica `native-image` para cada versión «feature» del JDK: la última disponible es la de **JDK 25 (LTS)**. Por eso el perfil Maven `native` compila con `release 25` y la imagen `Dockerfile.native` usa `ghcr.io/graalvm/native-image-community:25`. El resto del proyecto (JVM clásica, Virtual Threads, tests y Gatling) usa **Java 27**. El código no usa APIs posteriores a Java 25, así que el mismo código fuente sirve para ambos.

Para obtener resultados más consistentes:

- Cierra procesos pesados (indexación del IDE, descargas, etc.).
- No ejecutes otras pruebas de carga al mismo tiempo.
- Repite cada escenario 2 o 3 veces y fíjate en la tendencia, no en un único dato.

---

## 5. Estructura del proyecto

```text
.
├── README.md                         # this tutorial
├── pom.xml                           # Java 27, Spring Boot 4.1.2, Gatling 3.16.0, native profile
├── docker-compose.yml                # app-classic, app-vt, app-native-vt + observability
├── Dockerfile.jvm                    # JVM image (Temurin 27)
├── Dockerfile.native                 # GraalVM native image (JDK 25)
├── jbang-catalog.json                # jbang simulate | compare
├── jbang/                            # JBang scripts
├── docs/img/                         # diagrams and Gatling report screenshots
├── benchmarks/                       # versioned Gatling reports + comparison
├── infra/                            # OpenTelemetry Collector and Prometheus config
└── src/
    ├── main/java/.../api/CrudController.java
    ├── main/java/.../service/FakeDbService.java
    ├── main/resources/application*.yml
    ├── test/java/.../api/CrudControllerTest.java
    ├── test/java/.../load/CrudSimulation.java
    └── test/java/.../perf/           # *PerformanceIT + ComparisonReportGenerator
```

### Observabilidad opcional

`docker-compose.yml` incluye un OpenTelemetry Collector, Jaeger (`http://localhost:16686`), Prometheus y Grafana. Los servicios JVM se arrancan con el agente de OpenTelemetry y envían trazas al collector. Los benchmarks solo levantan el collector y Jaeger; Prometheus y Grafana puedes arrancarlos manualmente (`docker compose up -d prometheus grafana`) si quieres explorar métricas.

---

## 6. La aplicación bajo prueba

Es una API CRUD de productos (`CrudController`) que delega en `FakeDbService`, un servicio que **emula una base de datos relacional** sin necesitar una real:

| Método | Ruta | Respuesta |
|---|---|---|
| `POST` | `/api/crud/items` y `/api/crud/items/{id}` | 201 Created |
| `GET` | `/api/crud/items?page&size&category` | 200 (paginado) |
| `GET` | `/api/crud/items/{id}` | 200 / 404 |
| `PUT` | `/api/crud/items/{id}` | 200 / 404 |
| `PATCH` | `/api/crud/items/{id}/stock?delta=N` | 200 / 404 |
| `DELETE` | `/api/crud/items/{id}` | 204 / 404 |
| `DELETE` | `/api/crud/items` | 204 (truncate, para preparar pruebas) |
| `GET` | `/api/crud/stats` | Estado del pool de conexiones simulado |

`FakeDbService` aporta dos ingredientes realistas:

- **Pool de conexiones:** un `Semaphore` justo (FIFO) emula a HikariCP. Si no hay «conexión» libre en `pool-timeout-ms`, la petición devuelve 503.
- **Latencia con jitter:** cada operación duerme un tiempo base más un componente aleatorio. Es justo el tipo de espera bloqueante en el que los Virtual Threads marcan la diferencia.

Los valores se ajustan en `src/main/resources/application.yml`:

```yaml
app:
  db:
    pool-size: 1000              # avoid an artificial pool bottleneck
    pool-timeout-ms: 3000        # tolerate connection waits during peaks
    read-base-ms: 12             # base latency of a PK read (ms)
    read-jitter-ms: 10           # extra read jitter (ms)
    write-base-ms: 20            # base write latency (ms)
    write-jitter-ms: 16          # extra write jitter (ms)
    list-base-ms: 25             # base latency of a paginated SELECT (ms)
    list-per-row-micros: 150     # extra microseconds per row in a LIST
```

> **Experimento propuesto:** baja `pool-size` a 50 y repite el baseline. El pool pasa a ser el cuello de botella y verás cómo cambia el comportamiento de cada runtime.

---

## 7. Virtual Threads: de básico a avanzado

![Modelo de hilos: clásico frente a virtual](docs/img/threading-model.svg)

### Cómo se activa la configuración

La configuración de Virtual Threads se activa en cadena: Docker Compose elige el perfil `vt`, Spring Boot carga `application.yml` y `application-vt.yml` sobrescribe solo lo necesario.

![Cómo se activa la configuración de Virtual Threads](docs/img/vt-config.svg)

### 7.1 Nivel básico: activar los Virtual Threads

En `application-vt.yml`:

```yaml
spring:
  threads:
    virtual:
      enabled: true
```

Con esta propiedad, Spring Boot configura Tomcat (y los ejecutores de tareas) para atender cada petición en un hilo virtual. Ya no hay un pool fijo de hilos del SO: cuando una petición se bloquea (por ejemplo, en `Thread.sleep` o esperando el semáforo de `FakeDbService`), el hilo virtual se **desmonta** y el carrier thread queda libre para atender otra.

### 7.2 Nivel intermedio: activar el perfil en Docker

En `docker-compose.yml`:

```yaml
app-vt:
  build:
    context: .
    dockerfile: Dockerfile.jvm
  environment:
    SPRING_PROFILES_ACTIVE: vt
```

`app-classic` y `app-vt` usan exactamente la misma imagen: solo cambia la configuración.

### 7.3 Nivel avanzado: scheduler, backpressure y fail-fast

**Scheduler de Virtual Threads** (`docker-compose.yml`):

```yaml
JAVA_TOOL_OPTIONS: >-
  -Xms500m -Xmx500m
  -Djdk.virtualThreadScheduler.parallelism=1
  -Djdk.virtualThreadScheduler.maxPoolSize=256
```

- `parallelism=1`: número de carrier threads del `ForkJoinPool`. Se alinea con `cpus: 1.0` para que no haya varios carriers compitiendo por la misma cuota de CPU.
- `maxPoolSize=256`: máximo de carriers adicionales que la JVM puede crear temporalmente para **compensar** cuando un hilo virtual queda anclado (*pinned*) o hace E/S de fichero bloqueante.

> **Novedad desde JDK 24 ([JEP 491](https://openjdk.org/jeps/491)).** Los bloques `synchronized` ya **no anclan** el hilo virtual al carrier. Hoy el anclaje se produce sobre todo al ejecutar código nativo (JNI/FFM) o en inicializadores de clase. Con Java 27 ya no es necesario sustituir `synchronized` por `ReentrantLock` para evitar el pinning.

**Backpressure en Tomcat** (`application-vt.yml`):

```yaml
server:
  tomcat:
    max-connections: 600
    accept-count: 300
    connection-timeout: 10000ms
```

Con hilos de plataforma, el tamaño del pool (200 por defecto) limita de forma natural cuántas peticiones se procesan a la vez. Con Virtual Threads ese límite desaparece, y cientos de hilos virtuales pueden competir por un único carrier cuando el cuello de botella es la CPU. `max-connections` actúa como válvula de admisión en el conector NIO, y `accept-count` es el backlog TCP antes de que el SO rechace conexiones.

**Fail-fast en el pool simulado** (`application-vt.yml`; el perfil clásico usa 3000 ms):

```yaml
app:
  db:
    pool-timeout-ms: 1500
```

Con `pool-size=1000`, el semáforo no es el cuello de botella. Un timeout más corto devuelve 503 rápidamente en lugar de acumular hilos virtuales que acabarían agotando los 8 s de timeout de Gatling.

### 7.4 Comparativa de configuración

| Aspecto | Classic | Virtual Threads |
|---|---|---|
| Tipo de hilo | Plataforma (1:1 con el SO) | Virtual (N:M sobre carriers) |
| Coste por hilo | Alto (stack reservado del orden de 1 MB) | Bajo (stack en el heap, de pocos KB) |
| Espera bloqueante | Bloquea el hilo del SO | Desmonta el hilo virtual y libera el carrier |
| Límite natural de admisión | Pool de Tomcat (200) | `max-connections` (600 en este proyecto) |
| `accept-count` | 100 (por defecto) | 300 |
| Scheduler | No aplica | `parallelism=1`, `maxPoolSize=256` |
| `pool-timeout-ms` | 3000 | 1500 |

### 7.5 Guía de ajuste según CPU

Son puntos de partida que conviene validar siempre con un baseline y un stress:

| CPUs del contenedor | `parallelism` | `max-connections` | `accept-count` |
|---:|---:|---:|---:|
| 1 | 1 | 600 | 300 |
| 2–4 | igual al nº de CPUs | 1 200–2 400 | 600–1 200 |
| 8+ | igual al nº de CPUs | Hasta 600 × CPUs, validando con stress | La mitad de `max-connections` |

### 7.6 Verificación

```powershell
# Live threads: they stay low with VT, while classic grows towards the Tomcat pool size
curl http://localhost:8081/actuator/metrics/jvm.threads.live
curl http://localhost:8080/actuator/metrics/jvm.threads.live
```

El endpoint `/actuator/threaddump` solo muestra hilos de plataforma. Para ver los hilos virtuales, usa `jcmd <pid> Thread.dump_to_file -format=json fichero.json` desde un JDK (la imagen `-jre` no incluye `jcmd`).

### 7.7 Problemas habituales

![Diagnóstico de problemas con Virtual Threads](docs/img/vt-troubleshooting.svg)

---

## 8. Compilación nativa: de básico a avanzado

![Etapas de Dockerfile.native](docs/img/native-build.svg)

### Cómo se activa la configuración

El perfil Maven `native` es la pieza central: define cómo se compila el binario que después empaqueta `Dockerfile.native` y arranca Docker Compose con el perfil `native-vt`.

![Cómo se activa la compilación nativa](docs/img/native-config.svg)

### 8.1 Nivel básico: el perfil `native`

```xml
<profile>
    <id>native</id>
    <properties>
        <java.version>25</java.version>
        <quickBuild>true</quickBuild>
    </properties>
    <build>
        <plugins>
            <plugin>
                <groupId>org.graalvm.buildtools</groupId>
                <artifactId>native-maven-plugin</artifactId>
                <version>1.1.18</version>
                <extensions>true</extensions>
                <configuration>
                    <quickBuild>${quickBuild}</quickBuild>
                </configuration>
            </plugin>
        </plugins>
    </build>
</profile>
```

- `spring-boot-starter-parent` ya define un perfil `native` que ejecuta el procesamiento **AOT de Spring** (`process-aot`). Al activar `-Pnative`, se combinan ambos perfiles, así que la metainformación de reflexión, proxies y recursos de Spring se genera automáticamente.
- `java.version=25` alinea el bytecode con la versión de GraalVM disponible.
- `quickBuild=true` reduce mucho el tiempo de compilación a costa de un binario menos optimizado. Para un build de producción, usa `-DquickBuild=false`.

### 8.2 Nivel básico: `Dockerfile.native`

```dockerfile
FROM maven:3.10.0-eclipse-temurin-25 AS maven-dist

FROM ghcr.io/graalvm/native-image-community:25 AS deps
WORKDIR /workspace
COPY --from=maven-dist /usr/share/maven /usr/share/maven
COPY --from=maven-dist /usr/bin/mvn /usr/bin/mvn
# ... MAVEN_HOME / PATH ...
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.cache \
    mvn -q -T 1C -Pnative -DquickBuild=true -Dmaven.test.skip=true dependency:go-offline

FROM deps AS build
COPY src/main ./src/main
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.cache \
    mvn -q -T 1C -Pnative -DquickBuild=true -Dmaven.test.skip=true native:compile

FROM debian:bookworm-slim
WORKDIR /app
COPY --from=build /workspace/target/tutorial-gatling /app/tutorial-gatling
EXPOSE 8080
ENTRYPOINT ["/app/tutorial-gatling", "--spring.profiles.active=native-vt"]
```

Diferencias respecto a `Dockerfile.jvm`:

- Compila con `native:compile` en lugar de `package`.
- La imagen final no tiene JVM: solo el binario ELF, sobre `debian:bookworm-slim` (necesita glibc).
- El `ENTRYPOINT` ejecuta el binario directamente, sin `java -jar`.
- Los `--mount=type=cache` reutilizan el repositorio Maven y la caché de GraalVM entre builds.

### 8.3 Nivel intermedio: quick build frente a build optimizado

| Aspecto | JVM (JAR) | Nativo `quickBuild=true` | Nativo `quickBuild=false` |
|---|---|---|---|
| Tiempo de build (orientativo) | Segundos | Minutos | Varias veces más que quick build |
| Rendimiento del binario | JIT tras el calentamiento | Bueno | Mejor |
| Uso recomendado | Desarrollo y producción JVM | Iterar y estudiar | Producción |

### 8.4 Nivel avanzado

**Memoria del compilador.** Si `native-image` falla con `OutOfMemoryError`, pásale más heap mediante `buildArgs` (ejemplo ilustrativo, el proyecto no lo necesita):

```xml
<configuration>
    <buildArgs>
        <buildArg>-J-Xmx6g</buildArg>
    </buildArgs>
</configuration>
```

**Reflexión y recursos que Spring AOT no detecta.** Para librerías de terceros que usan reflexión dinámica:

- Ejecuta la aplicación en la JVM de GraalVM con el agente de trazas y una carga representativa (por ejemplo, `jbang simulate --profile smoke`):

  ```bash
  java -agentlib:native-image-agent=config-output-dir=src/main/resources/META-INF/native-image \
       -jar target/tutorial-gatling-0.0.1-SNAPSHOT.jar
  ```

- También puedes registrar *hints* de forma programática con `RuntimeHintsRegistrar` y `@ImportRuntimeHints`, que es la opción recomendada en Spring.

**Heap en tiempo de ejecución.** El binario nativo también tiene un heap gestionado (Serial GC en GraalVM Community). Se ajusta pasando los flags al propio ejecutable; en Docker Compose, con `command`, que se añade a los argumentos del `ENTRYPOINT` (ejemplo ilustrativo, el proyecto usa los valores por defecto):

```yaml
app-native-vt:
  command: ["-Xmx256m"]
```

**Depuración.** Añade `<buildArg>-H:+ReportExceptionStackTraces</buildArg>` para obtener trazas completas de errores de build, y `<buildArg>-g</buildArg>` para incluir información de depuración.

### 8.5 JVM frente a nativo (valores orientativos)

| Aspecto | JVM | Nativo |
|---|---|---|
| Arranque | Segundos | Decenas de milisegundos |
| Huella de memoria (RSS) | Cientos de MB | Decenas a pocos cientos de MB |
| Calentamiento | Necesario (JIT) | No (AOT) |
| Throughput pico | Igual o mayor tras el calentamiento | Similar o algo menor (salvo con PGO) |

### 8.6 Verificación

```powershell
docker compose up -d --build app-native-vt
docker compose logs app-native-vt | Select-String "Started"   # startup time in milliseconds
docker compose exec app-native-vt ls -la /app                  # only the binary, no JVM
docker compose down
```

### 8.7 Problemas habituales

![Diagnóstico de problemas con la compilación nativa](docs/img/native-troubleshooting.svg)

### 8.8 Integración continua (ejemplo con GitHub Actions)

Un workflow ilustrativo, que el repositorio no incluye:

```yaml
name: Native build
on: [push, pull_request]
jobs:
  native:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: graalvm/setup-graalvm@v1
        with:
          java-version: '25'
          distribution: 'graalvm-community'
          github-token: ${{ secrets.GITHUB_TOKEN }}
      - run: mvn -B -Pnative -DskipTests native:compile
```

---

## 9. La simulación Gatling: `CrudSimulation`

`src/test/java/com/example/tutorialgatling/load/CrudSimulation.java` define un flujo CRUD **determinista**: los tres runtimes reciben exactamente la misma secuencia de peticiones y los mismos datos, lo que garantiza una comparación justa.

![Escenario CRUD de cada usuario virtual](docs/img/crud-scenario.svg)

### Bloques de configuración

- **Parámetros de carga.** Se leen de propiedades del sistema (`-Dgatling.atOnceUsers=…`), así que no hace falta recompilar para cambiar la intensidad:
  - `atOnceUsers`: usuarios inyectados de golpe al inicio.
  - `rampUsers` y `rampSeconds`: usuarios que entran de forma gradual y durante cuánto tiempo.
  - `iterationsPerUser`: veces que cada usuario repite el flujo completo.
  - `pauseMinMillis` y `pauseMaxMillis`: *think time* aleatorio entre peticiones.
- **Feeder.** Genera en memoria 500 artículos (adjetivo + sustantivo + categoría) y los recorre en modo `circular()`, de modo que cada ejecución usa los mismos datos.
- **Protocolo HTTP.** Fija `baseUrl` (por defecto `http://localhost:8080`, configurable con `-DbaseUrl`), las cabeceras JSON, `keep-alive` y `shareConnections()` para reutilizar sockets como lo haría un cliente real.

### Secuencia de cada iteración

1. **Crear** (`POST /items/{itemId}`) con los datos del feeder → espera `201`.
2. **Leer** el artículo creado → espera `200` y que exista `$.name`.
3. **Listar** por categoría (`GET /items?page=0&size=20&category=…`) → `200`.
4. **Actualizar** nombre y descripción (`PUT`) → `200`.
5. **Releer** el artículo actualizado → `200`.
6. **Ajustar stock** (`PATCH …/stock?delta=10`) → `200`.
7. **Borrar** (`DELETE`) para no acumular datos durante la prueba → `204`.

El `itemId` se construye como `u<userId>-i<iteración>`, lo que hace la secuencia reproducible. Cada petición tiene un timeout de 8 s; si se supera, cuenta como KO.

---

## 10. Primeras pruebas con JBang

Antes de lanzar la suite completa, que tarda varios minutos, conviene familiarizarse con la simulación usando cargas pequeñas y resultados inmediatos. JBang ejecuta la simulación directamente desde su código fuente, sin pasar por Maven ni por Docker.

El fichero `jbang-catalog.json` define alias que JBang detecta automáticamente desde la raíz del proyecto:

| Alias | Script | Qué hace |
|---|---|---|
| `jbang simulate` | `jbang/Simulate.java` | Ejecuta `CrudSimulation` contra una aplicación ya arrancada, sin Maven ni Docker |
| `jbang compare` | `jbang/Compare.java` | Regenera `benchmarks/comparison-baseline-stress.md` a partir de los informes existentes |

`Simulate.java` reutiliza el mismo código fuente que los tests (`//SOURCES ../src/test/.../CrudSimulation.java`), así que lo que pruebes con JBang es exactamente lo que ejecuta Maven.

### Prueba de humo en local (sin Docker)

```powershell
mvn -DskipTests package
java -jar target/tutorial-gatling-0.0.1-SNAPSHOT.jar          # en una terminal
jbang simulate --profile smoke                                 # en otra terminal
```

En menos de un minuto tendrás un informe HTML en `target/gatling-jbang/`. Ábrelo y localiza las métricas que viste en los conceptos básicos: KO, p95/p99 y req/s.

### Perfiles y parámetros

```powershell
# Perfiles: smoke (5+20 usuarios, 1 iteración), baseline y stress
jbang simulate --profile smoke
jbang simulate --url http://localhost:8081 --profile baseline

# Sobrescribir parámetros del perfil
jbang simulate --profile stress --ramp-users 2000 --ramp-seconds 60

# Ayuda
jbang simulate --help
```

### Contra un runtime en Docker

Con los mismos límites de CPU y memoria que usan los benchmarks, puedes levantar un único runtime con Docker Compose y lanzarle simulaciones:

```powershell
docker compose up -d --build app-vt
jbang simulate --url http://localhost:8081 --profile baseline
docker compose down
```

---

## 11. Suite completa de benchmarks

Cada escenario es un test de integración (`*BaselinePerformanceIT` / `*StressPerformanceIT`) ejecutado por `maven-failsafe-plugin`. Todos heredan de `AbstractPerformanceIT`, que automatiza el ciclo completo:

![Pipeline de un benchmark](docs/img/benchmark-pipeline.svg)

Gatling se lanza en un proceso Java aparte, con el classpath de test y los flags `--add-opens=java.base/java.lang=ALL-UNNAMED`, `--enable-native-access=ALL-UNNAMED` y `--sun-misc-unsafe-memory-access=allow`. Gatling 3.16 y Netty los necesitan para funcionar con Java 27.

### Ejecutar la suite

```powershell
mvn clean verify
```

Este comando ejecuta los tests unitarios, levanta cada runtime en Docker, lanza Gatling con los perfiles `baseline` y `stress`, guarda los informes en `benchmarks/` y genera la comparativa `benchmarks/comparison-baseline-stress.md`. La primera ejecución tarda bastante más porque construye las imágenes, y la nativa en especial requiere varios minutos de compilación.

### Ejecutar solo una parte

```powershell
# Solo baseline
mvn -Dit.test=ClassicBaselinePerformanceIT,VirtualThreadsBaselinePerformanceIT,NativeVirtualThreadsBaselinePerformanceIT verify

# Solo stress
mvn -Dit.test=ClassicStressPerformanceIT,VirtualThreadsStressPerformanceIT,NativeVirtualThreadsStressPerformanceIT verify

# Un único runtime
mvn -Dit.test=VirtualThreadsBaselinePerformanceIT verify

# Cambiar la carga de cualquier escenario
mvn -Dit.test=ClassicStressPerformanceIT -Dgatling.rampUsers=2000 verify
```

> Usar `verify` en lugar de `failsafe:integration-test` garantiza que se compilan las clases y que, al final, se regenera la comparativa.

### Dónde quedan los resultados

- Informes HTML: `benchmarks/<Escenario>/index.html` (por ejemplo, `benchmarks/VirtualThreadsStressPerformance/index.html`).
- Comparativa consolidada: `benchmarks/comparison-baseline-stress.md`.

Los informes se versionan en `benchmarks/` (y no en `target/`) para que cualquiera que clone el repositorio pueda estudiarlos sin ejecutar la suite.

### Errores habituales al ejecutar la suite

#### `Connection refused` durante stress

- **Síntoma:** el KO sube con errores de conexión.
- **Causa típica:** saturación del runtime o del conector HTTP.
- **Qué revisar:** que Docker esté estable, los límites de `docker-compose.yml` y que no queden puertos ocupados por ejecuciones anteriores (`docker compose down --remove-orphans`).
- **Acción:** repite solo el escenario fallido y baja temporalmente `gatling.rampUsers` para confirmar que es saturación.

#### `Request timeout` (KO con tiempos altos)

- **Síntoma:** el p99 se dispara y aparecen timeouts.
- **Causa típica:** colas internas largas o CPU saturada.
- **Acción:** usa baseline como referencia de salud y sube la carga de stress de forma progresiva hasta encontrar el punto de ruptura.

#### Resultados muy distintos entre ejecuciones

Normalmente se debe al ruido del entorno local (procesos en segundo plano, E/S, imágenes sin calentar). Repite el mismo escenario 2 o 3 veces y compara tendencias.

#### El baseline ya tiene KO

Antes de comparar runtimes hay que estabilizar el entorno: reduce la carga del baseline hasta recuperar un KO cercano a 0 % en los tres runtimes.

#### Gatling falla con `IllegalAccessException … does not open java.lang`

Gatling 3.16 necesita `--add-opens=java.base/java.lang=ALL-UNNAMED` con Java 27. `AbstractPerformanceIT` y `jbang simulate` ya lo incluyen. Si lanzas Gatling de otra forma, añádelo tú.

#### No aparece el informe HTML

Comprueba la salida de failsafe en `target/failsafe-reports/` y que el test no haya fallado antes de terminar Gatling. Empieza por un único baseline (`mvn -Dit.test=ClassicBaselinePerformanceIT verify`).

---

## 12. Cómo leer el informe HTML de Gatling

Cada ejecución genera un informe HTML autocontenido: basta con abrir `benchmarks/<Escenario>/index.html` en el navegador. Las capturas de esta sección son del escenario `VirtualThreadsStressPerformance`, salvo que se indique otro.

El informe tiene dos pestañas: **Global**, con el agregado de todas las peticiones, y **Details**, con las mismas gráficas para cada petición (`create-item`, `list-items`, etc.). El menú lateral lleva directamente a cada gráfica.

### Vista general

![Vista general del informe Gatling](docs/img/gatling/report-overview.png)

- **Response Time Ranges:** reparte las peticiones en tramos de tiempo (por defecto < 800 ms, 800–1 200 ms y ≥ 1 200 ms) más las fallidas. Los umbrales se configuran en la configuración de Gatling (propiedad `charting.indicators`, que este proyecto no cambia).
- **Number of requests:** cada sector es una petición del escenario, en verde las OK y en rojo las KO.
- **Run Information:** la duración y la descripción de la ejecución. La descripción es el valor que `AbstractPerformanceIT` pasa con `-rd`, por ejemplo `jvm-virtual-threads-stress`.

**Qué revisar:** que la barra *failed* esté vacía y que la mayoría de las peticiones caiga en el primer tramo. En esta ejecución no ocurre ninguna de las dos cosas: la JVM con Virtual Threads se saturó en stress (8,47 % de KO, ver la sección 13).

### Tabla de estadísticas

![Tabla de estadísticas del informe Gatling](docs/img/gatling/report-stats.png)

Es la parte más importante del informe. La fila **All Requests** agrega todas las peticiones, y es la que resume `benchmarks/comparison-baseline-stress.md`. Debajo aparece una fila por petición, con estas columnas:

- **Total / OK / KO / % KO:** volumen de peticiones y errores.
- **Cnt/s:** throughput medio de la prueba.
- **50th, 75th, 95th y 99th pct:** percentiles de latencia.
- **Min, Max, Mean y Std Dev:** valores extremos, media y dispersión.

**Qué revisar:**

- Busca la petición más lenta. Aquí `adjust-stock` tiene la mediana más alta (993 ms) porque hace dos operaciones contra la «base de datos»: lee el ítem y después lo actualiza.
- Mira el % KO por petición. Las de lectura, actualización y borrado tienen algo más de KO que `create-item` porque, cuando el alta de un artículo no llega a tiempo, las peticiones siguientes sobre ese artículo reciben un 404.
- Una desviación típica del orden de la media indica tiempos muy irregulares: hay peticiones que esperan en cola y otras que no.

### Usuarios concurrentes

![Usuarios concurrentes durante la prueba](docs/img/gatling/report-concurrent-users.png)

Muestra cuántos usuarios virtuales están activos en cada instante y refleja el perfil de inyección: el bloque inicial de `atOnceUsers` y la rampa de `rampUsers`.

**Qué revisar:** con un modelo de inyección abierto, los usuarios llegan a un ritmo fijo. Si el servidor se ralentiza, los usuarios tardan más en terminar su flujo y se acumulan. Si esta curva crece más de lo que explica la rampa, el sistema se está saturando.

### Distribución de tiempos de respuesta

![Distribución de tiempos de respuesta](docs/img/gatling/report-distribution.png)

Es un histograma que indica qué porcentaje de peticiones tardó cada tiempo.

**Qué revisar:** la forma de la distribución. En la captura hay un pequeño grupo por debajo de 100 ms, las peticiones atendidas sin esperar; el grueso entre 400 y 1 200 ms, las que han esperado su turno; una cola hasta unos 2 s, y una barra roja aislada en 8 s, que son los *timeouts*. Una distribución con varias «jorobas» o con una cola larga a la derecha indica colas internas.

### Percentiles a lo largo del tiempo

Esta gráfica es la mejor para entender **cuándo** se degrada el sistema. Compara el stress de la JVM clásica:

![Percentiles en el tiempo: JVM clásica en stress](docs/img/gatling/report-percentiles-classic-stress.png)

con el del binario nativo en el mismo escenario:

![Percentiles en el tiempo: binario nativo en stress](docs/img/gatling/report-percentiles-native-stress.png)

En la JVM clásica, el p99 (en morado) llega a unos 5 s y el máximo a unos 7 s en el pico de carga, y vuelven a bajar cuando la carga disminuye. En el binario nativo, tras un pequeño pico en los primeros segundos, todas las curvas se mantienen planas por debajo de 100 ms. Fíjate en la escala del eje vertical de cada gráfica.

**Qué revisar:** si los picos coinciden con el pico de usuarios concurrentes, si el sistema se recupera solo y si las bandas de percentiles altos se separan mucho de la mediana.

### Peticiones y respuestas por segundo

![Peticiones por segundo](docs/img/gatling/report-requests.png)

*Requests / sec* muestra el ritmo de peticiones enviadas, y *Responses / sec* el de respuestas recibidas, separando OK y KO.

**Qué revisar:** las dos gráficas deberían tener la misma forma. Si las respuestas se quedan por debajo de las peticiones, el servidor está acumulando trabajo pendiente. Si aparece una banda roja en *Responses / sec*, ese es el momento exacto en que empiezan los errores.

### Lista de comprobación

1. ¿Está vacía la barra *failed* y es 0 el % KO?
2. ¿Qué p95 y p99 tiene la fila **All Requests**?
3. ¿Qué petición es la más lenta y por qué?
4. ¿Coinciden los picos de percentiles con el pico de usuarios? ¿Se recupera el sistema?
5. ¿Crecen los usuarios concurrentes más de lo que explica la rampa?
6. ¿Siguen las respuestas por segundo a las peticiones por segundo?

---

## 13. Resultados e interpretación

Resultados de referencia incluidos en el repositorio. La versión generada automáticamente está en `benchmarks/comparison-baseline-stress.md`, y cada escenario tiene su informe HTML completo en `benchmarks/<Escenario>/index.html`.

Resultados obtenidos con Java 27 (JVM), GraalVM 25 (nativo) y Spring Boot 4.1.2, con 1 CPU y 500 MB por contenedor. Las dos variantes JVM envían sus trazas al OpenTelemetry Collector durante la prueba (el binario nativo no lleva agente), así que su resultado incluye el coste del tracing.

**Baseline** (9 240 peticiones por runtime)

| Runtime | KO | Media (ms) | p95 (ms) | p99 (ms) | req/s |
|---|---:|---:|---:|---:|---:|
| JVM clásica | 0 % | 93 | 265 | 403 | 288,75 |
| JVM + Virtual Threads | 0 % | 61 | 224 | 287 | 288,75 |
| Nativo + Virtual Threads | 0 % | 29 | 50 | 56 | 288,75 |

**Stress** (36 960 peticiones por runtime)

| Runtime | KO | Media (ms) | p95 (ms) | p99 (ms) | req/s |
|---|---:|---:|---:|---:|---:|
| JVM clásica | 0 % | 1 129 | 1 821 | 2 482 | 586,67 |
| JVM + Virtual Threads | 8,47 % | 1 052 | 2 347 | 8 001 | 568,62 |
| Nativo + Virtual Threads | 0 % | 31 | 55 | 84 | 859,53 |

Los 3 131 KO de la JVM con Virtual Threads son 1 243 *timeouts* de 8 s y 1 888 respuestas 404: cuando el alta de un artículo no llega a tiempo, la lectura, el ajuste y el borrado posteriores de ese mismo artículo ya no lo encuentran. Es decir, los 404 son consecuencia de los *timeouts*, no un error de la aplicación.

> **Por qué las req/s del baseline son idénticas.** La simulación usa un modelo de inyección **abierto**: Gatling decide cuántos usuarios llegan por segundo, con independencia de lo rápido que responda el servidor. Si ningún runtime se satura, todos procesan la misma tasa. Las req/s solo se separan cuando el sistema no da abasto y la prueba se alarga, que es lo que ocurre en stress.

La forma más rápida de ver cómo se degrada cada runtime es comparar su p99 en ambos perfiles:

![Degradación del p99 de baseline a stress](docs/img/results-p99.svg)

> Los números absolutos dependen de tu máquina (CPU, disco, Docker, carga del sistema). Quédate con la **tendencia comparativa** entre runtimes.

### Plantilla de análisis

Para cada runtime, anota:

- Baseline: `KO=?, mean=?, p95=?, p99=?, req/s=?`
- Stress: `KO=?, mean=?, p95=?, p99=?, req/s=?`
- Conclusión: ¿mantiene la estabilidad?, ¿dónde se degrada?, ¿es «rápido pero inestable», «estable pero más lento» o el «mejor equilibrio»?

### Guía de decisión por escenario

Parte de la prioridad de tu servicio, comprueba la señal de «aceptable» en los informes y elige el runtime que mejor la cumpla:

![Guía de decisión por escenario](docs/img/decision-guide.svg)

---

## 14. Tipos de prueba y qué mirar en cada una

Como la simulación es parametrizable, la misma clase sirve para distintos tipos de prueba. Los valores son puntos de partida, con Maven (`-Dgatling.*`) o con JBang (`--ramp-users`, etc.).

### Prueba de carga (load testing)

Evalúa el sistema con el tráfico normal y el pico esperado en producción, para comprobar que se cumplen los SLA.

- Configuración: `atOnceUsers=50`, `rampUsers=500`, `rampSeconds=60`, `iterationsPerUser=5`.
- Qué revisar:
  - **p95 y p99**, que deben quedar por debajo de tu objetivo (por ejemplo, < 200 ms).
  - **OK/KO**: cualquier 5xx con carga normal indica un defecto de configuración.
  - **Throughput**: debe alcanzar de forma estable las req/s esperadas.

### Prueba de estrés (stress testing)

Busca el punto de ruptura para dimensionar infraestructura, autoescalado y límites (rate limiting, circuit breakers).

- Configuración: `atOnceUsers=100`, `rampUsers=5000`, `rampSeconds=120`, `iterationsPerUser=10`.
- Qué revisar:
  - **Punto de inflexión de KO** en *Responses per second*: el momento en que los OK dejan de subir y los KO se disparan.
  - **Techo de throughput**: los usuarios activos siguen creciendo, pero las req/s no. A partir de ahí solo se alarga la cola.
  - **Max response time**: cómo se disparan los tiempos antes de los timeouts.

### Prueba de picos (spike testing)

Comprueba si el sistema sobrevive a una avalancha repentina (campañas, Black Friday).

- Configuración: `atOnceUsers=2000`, `rampUsers=0`, `rampSeconds=1`, `iterationsPerUser=1`.
- Qué revisar:
  - **Recuperación** en *Response Time Percentiles over Time*: tras el impacto, ¿vuelve el sistema solo a tiempos estables?
  - **Tipo de error** en el panel de errores (conexiones rechazadas, pool agotado, timeouts), que indica qué ajustar (Tomcat, pool, proxy).

### Prueba de resistencia (soak / endurance testing)

Detecta problemas que solo aparecen tras horas de funcionamiento: fugas de memoria, agotamiento de recursos o presión del GC.

- Configuración: `atOnceUsers=10`, `rampUsers=200`, `rampSeconds=3600`, `iterationsPerUser=1000`, `pauseMinMillis=1000`, `pauseMaxMillis=5000`.
- Qué revisar:
  - **Latencia que sube lentamente en diagonal**, síntoma típico de una fuga de memoria.
  - **Patrón en dientes de sierra** (caídas periódicas de throughput con picos de latencia), que suele indicar pausas largas del GC.

---

## 15. Conclusiones

Con los resultados obtenidos en mano, estas son las lecciones principales del tutorial:

1. **Con carga normal, los tres runtimes cumplen.** En baseline ninguno tiene errores y todos sirven la misma tasa de peticiones. La diferencia está en la cola de latencia: el binario nativo mantiene el p99 en 56 ms, frente a 287 ms (JVM con Virtual Threads) y 403 ms (JVM clásica).

2. **Los Virtual Threads no aceleran una petición individual, y en stress tampoco garantizan más estabilidad.** En baseline las dos JVM se comportan de forma parecida. En stress, con 1 320 usuarios llegando en unos 40 segundos sobre 1 CPU, la JVM clásica encola peticiones en su pool de 200 hilos (p99 de 2,5 s) pero las acaba sirviendo todas. La JVM con Virtual Threads admite más peticiones a la vez (hasta `max-connections: 600`), y con la CPU saturada muchas no terminan en 8 s: 8,47 % de KO y p99 de 8 s. Quitar el límite de hilos no crea CPU; solo mueve el cuello de botella.

3. **El binario nativo es el que mejor se comporta en este escenario.** Apenas se degrada de baseline a stress (p99 de 56 → 84 ms) y no tiene errores. Dos causas probables: con 1 CPU y pruebas de pocos minutos la JVM dedica parte de esa única CPU a compilar con el JIT mientras atiende tráfico, y en esta configuración las dos JVM además llevan el agente de OpenTelemetry y exportan trazas, mientras que el nativo no. En pruebas largas (soak), y sin agente, la distancia debería reducirse; conviene medirlo antes de generalizar.

4. **La configuración y el entorno importan tanto como el runtime.** Los límites de admisión (`max-connections`, `accept-count`), el fail-fast del pool y la observabilidad forman parte del resultado. Con Java 26 y Spring Boot 4.1.1, sin exportar trazas, la JVM con Virtual Threads no tenía errores en stress (p99 de 622 ms); con Java 27, Spring Boot 4.1.2 y el tracing activo llega al 8,47 % de KO. Sin el envío de trazas, en la misma máquina, se queda en un 2,73 %. Cada cambio de versión, de JDK, de framework o de instrumentación merece su propio baseline.

5. **El método es más valioso que el «ganador».** Una comparación solo es justa si la simulación es determinista, los recursos son idénticos y las métricas se leen en orden: KO → p95/p99 → req/s. Estos números corresponden a una sola ejecución en un equipo concreto. Repite las pruebas, observa la tendencia y valida en un entorno parecido al de producción antes de decidir.

Como siguiente paso, prueba a cambiar una sola variable cada vez y medir su efecto: `pool-size`, `parallelism`, la carga de stress o `-DquickBuild=false` en el build nativo. Así es como se construye intuición sobre rendimiento.
