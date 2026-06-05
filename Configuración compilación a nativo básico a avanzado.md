# Configuración Compilación a Nativo: Básico a Avanzado

Este documento detalla todos los cambios necesarios para compilar una aplicación Spring Boot a binario nativo con GraalVM, desde la configuración básica hasta optimizaciones avanzadas.

---

## Resumen de Cambios

| Archivo | Cambio | Descripción |
|---------|--------|-------------|
| `pom.xml` | Profile `native` con `native-maven-plugin` | Plugin de compilación nativa |
| `Dockerfile.native` | Nueva imagen base GraalVM | Entorno de compilación nativa |
| `docker-compose.yml` (servicio `app-native-vt`) | `dockerfile: Dockerfile.native` | Usa Dockerfile nativo |
| `docker-compose.yml` (servicio `app-native-vt`) | `SPRING_PROFILES_ACTIVE: native-vt` | Perfil específico nativo |
| `src/main/resources/application-native-vt.yml` | `spring.threads.virtual.enabled: true` | VT habilitados en nativo |
| `Dockerfile.native` | `ENTRYPOINT` con binario nativo | Ejecutable nativo sin JVM |

---

## 1. Configuración Básica

### 1.1. Agregar Profile Native en Maven

**Archivo:** `pom.xml`

```xml
<profiles>
    <profile>
        <id>native</id>
        <build>
            <plugins>
                <plugin>
                    <groupId>org.graalvm.buildtools</groupId>
                    <artifactId>native-maven-plugin</artifactId>
                    <version>0.10.2</version>
                    <extensions>true</extensions>
                    <configuration>
                        <quickBuild>true</quickBuild>
                    </configuration>
                </plugin>
            </plugins>
        </build>
    </profile>
</profiles>
```

**Qué cambia:**
- Agrega el plugin `native-maven-plugin` de GraalVM
- `extensions=true` habilita el ciclo de vida nativo
- `quickBuild=true` reduce tiempo de compilación (modo desarrollo)

**Parámetros importantes:**
- `quickBuild`: Compilación más rápida pero binario más lento (para desarrollo)
- Sin `quickBuild`: Compilación más lenta pero binario más optimizado (para producción)

---

### 1.2. Crear Dockerfile para Compilación Nativa

**Archivo:** `Dockerfile.native`

```dockerfile
# syntax=docker/dockerfile:1.7

FROM maven:3.9.11-eclipse-temurin-25 AS maven-dist

FROM ghcr.io/graalvm/native-image-community:25 AS deps
WORKDIR /workspace
COPY --from=maven-dist /usr/share/maven /usr/share/maven
COPY --from=maven-dist /usr/bin/mvn /usr/bin/mvn
ENV MAVEN_HOME=/usr/share/maven
ENV MAVEN_CONFIG=/root/.m2
ENV PATH="${MAVEN_HOME}/bin:${PATH}"
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.cache mvn -q -T 1C -Pnative -DquickBuild=true -Dmaven.test.skip=true dependency:go-offline

FROM deps AS build
COPY src/main ./src/main
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.cache mvn -q -T 1C -Pnative -DquickBuild=true -Dmaven.test.skip=true native:compile

FROM debian:bookworm-slim
WORKDIR /app
COPY --from=build /workspace/target/tutorial-gatling /app/tutorial-gatling
EXPOSE 8080
ENTRYPOINT ["/app/tutorial-gatling", "--spring.profiles.active=native-vt"]
```

**Qué cambia respecto a `Dockerfile.jvm`:**
- Usa imagen base `ghcr.io/graalvm/native-image-community:25` en lugar de `eclipse-temurin`
- Ejecuta `mvn -Pnative native:compile` en lugar de `mvn package`
- Copia el binario nativo (`tutorial-gatling`) en lugar del JAR
- Usa imagen final `debian:bookworm-slim` (sin JVM) en lugar de `eclipse-temurin:25-jre`
- `ENTRYPOINT` ejecuta el binario directamente (sin `java -jar`)

**Etapas del Dockerfile:**
1. **maven-dist**: Extrae Maven de imagen oficial
2. **deps**: Descarga dependencias con GraalVM y profile `native`
3. **build**: Compila a nativo con `native:compile`
4. **final**: Imagen slim con solo el binario nativo

---

### 1.3. Configurar Servicio en Docker Compose

**Archivo:** `docker-compose.yml` (servicio `app-native-vt`)

```yaml
app-native-vt:
  build:
    context: .
    dockerfile: Dockerfile.native
  ports:
    - "8082:8080"
  mem_limit: 500m
  cpus: 1.0
```

**Qué cambia respecto a `app-classic` y `app-vt`:**
- Usa `Dockerfile.native` en lugar de `Dockerfile.jvm`
- No necesita `JAVA_TOOL_OPTIONS` (no hay JVM)
- No necesita variables de entorno de OpenTelemetry (opcional, se pueden agregar)
- Puerto diferente (8082) para evitar conflictos

---

### 1.4. Crear Perfil de Configuración Nativo

**Archivo:** `src/main/resources/application-native-vt.yml`

```yaml
spring:
  threads:
    virtual:
      enabled: true
```

**Qué cambia:**
- Habilita Virtual Threads en el binario nativo
- GraalVM soporta Virtual Threads desde Java 21+
- Comparte configuración con `application-vt.yml` si se necesita más ajustes

**Nota:** En este proyecto, el perfil nativo usa VT por defecto. Si quieres nativo sin VT:

```yaml
spring:
  threads:
    virtual:
      enabled: false
```

---

## 2. Configuración Intermedia

### 2.1. Optimizar Tiempo de Compilación

**Opción 1: Quick Build (Desarrollo)**

```xml
<configuration>
    <quickBuild>true</quickBuild>
</configuration>
```

**Ventajas:**
- Compilación 2-3x más rápida
- Ideal para iteraciones rápidas

**Desventajas:**
- Binario menos optimizado
- Mayor tiempo de arranque
- Mayor footprint de memoria

---

**Opción 2: Build Completo (Producción)**

```xml
<configuration>
    <quickBuild>false</quickBuild>
</configuration>
```

**Ventajas:**
- Binario altamente optimizado
- Mejor rendimiento en runtime
- Menor footprint

**Desventajas:**
- Compilación 5-10x más lenta
- No ideal para desarrollo

---

### 2.2. Configuración de Cachés en Dockerfile

**Archivo:** `Dockerfile.native`

```dockerfile
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.cache mvn -q -T 1C -Pnative -DquickBuild=true -Dmaven.test.skip=true dependency:go-offline
```

**Qué hace:**
- `--mount=type=cache,target=/root/.m2`: Caché de dependencias Maven
- `--mount=type=cache,target=/root/.cache`: Caché de GraalVM
- `-T 1C`: Compilación paralela (1 thread por CPU)

**Beneficios:**
- Recompilaciones más rápidas si no cambian dependencias
- Menor uso de red en builds sucesivos

---

### 2.3. Ajustes de Memoria en Compilación

**Archivo:** `Dockerfile.native`

```dockerfile
FROM ghcr.io/graalvm/native-image-community:25 AS deps
ENV GRAALVM_OPTS="-Xmx4g -Xms2g"
```

**Cuándo ajustar:**
- Si la compilación falla por `OutOfMemoryError`
- Para proyectos grandes con muchas dependencias
- Para acelerar compilación (más memoria = más rápido)

---

## 3. Configuración Avanzada

### 3.1. Configuración de Reflection y Resources

GraalVM necesita saber qué clases usar reflection y qué recursos incluir en tiempo de compilación.

**Opción 1: Usar Spring Boot AOT (Automático)**

Spring Boot 3.x incluye soporte AOT que genera configuración automáticamente:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-aop</artifactId>
</dependency>
```

**Qué hace:**
- Detecta automáticamente uso de reflection
- Genera archivos de configuración GraalVM
- Incluye recursos necesarios

---

**Opción 2: Configuración Manual (reflection-config.json)**

**Archivo:** `src/main/resources/META-INF/native-image/reflect-config.json`

```json
[
  {
    "name": "com.example.tutorialgatling.model.Item",
    "allDeclaredConstructors": true,
    "allPublicConstructors": true,
    "allDeclaredMethods": true,
    "allPublicMethods": true,
    "allDeclaredFields": true,
    "allPublicFields": true
  }
]
```

**Cuándo usar:**
- Cuando Spring AOT no detecta algo
- Para librerías de terceros sin soporte nativo
- Para optimizar tamaño del binario

---

**Opción 3: Configuración de Resources (resource-config.json)**

**Archivo:** `src/main/resources/META-INF/native-image/resource-config.json`

```json
{
  "resources": {
    "includes": [
      {
        "pattern": "application.*\\.yml"
      },
      {
        "pattern": "logback.*\\.xml"
      }
    ]
  }
}
```

---

### 3.2. Configuración de JNI y Native Libraries

Si tu aplicación usa librerías nativas (JNI):

**Archivo:** `src/main/resources/META-INF/native-image/jni-config.json`

```json
[
  {
    "name": "com.example.NativeLibrary",
    "allDeclaredMethods": true
  }
]
```

**Archivo:** `Dockerfile.native`

```dockerfile
FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y libnative-lib
COPY --from=build /workspace/target/tutorial-gatling /app/tutorial-gatling
COPY libnative-lib.so /app/lib/
ENV LD_LIBRARY_PATH=/app/lib
```

---

### 3.3. Optimización de Tamaño de Binario

**Opción 1: Excluir dependencias innecesarias**

```xml
<configuration>
    <excludeConfig>
        <exclude>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-tomcat</artifactId>
        </exclude>
    </excludeConfig>
</configuration>
```

---

**Opción 2: Usar GraalVM Tracing Agent**

Ejecuta la aplicación con el agent para detectar uso dinámico:

```bash
java -agentlib:native-image-agent=config-output-dir=src/main/resources/META-INF/native-image \
     -jar target/tutorial-gatling-0.0.1-SNAPSHOT.jar
```

Luego usa los archivos generados en la compilación nativa.

---

### 3.4. Configuración de Heap en Runtime

**Archivo:** `docker-compose.yml` (servicio `app-native-vt`)

```yaml
app-native-vt:
  environment:
    # GraalVM native image usa heap por defecto
    # Puedes ajustar si es necesario
    JAVA_OPTS: "-Xmx256m -Xms128m"
```

**Nota:** Aunque es nativo, GraalVM aún usa un heap gestionado. Los valores son típicamente mucho menores que JVM clásica.

---

## 4. Comparativa: JVM vs Nativo

### 4.1. Tiempo de Compilación

| Aspecto | JVM (JAR) | Nativo (Quick Build) | Nativo (Full Build) |
|---------|-----------|---------------------|---------------------|
| Tiempo | ~30s | ~2-3 min | ~10-15 min |
| Dockerfile | `Dockerfile.jvm` | `Dockerfile.native` | `Dockerfile.native` |

### 4.2. Tiempo de Arranque

| Aspecto | JVM | Nativo |
|---------|-----|--------|
| Arranque frío | ~2-5s | ~0.05-0.1s |
| Arranque en Docker | ~3-8s | ~0.1-0.2s |

### 4.3. Footprint de Memoria

| Aspecto | JVM | Nativo |
|---------|-----|--------|
| Heap base | ~200-500MB | ~50-100MB |
| RSS total | ~300-700MB | ~80-150MB |
| Overhead JVM | ~100-200MB | ~0MB |

### 4.4. Rendimiento

| Aspecto | JVM | Nativo |
|---------|-----|--------|
| Warm-up | Necesario (JIT) | Inmediato (AOT) |
| Throughput estable | Después de warm-up | Desde el inicio |
| Peak throughput | Similar o mayor | Similar o ligeramente menor |

---

## 5. Guía de Compilación por Escenario

### 5.1. Desarrollo Rápido

```xml
<!-- pom.xml -->
<configuration>
    <quickBuild>true</quickBuild>
</configuration>
```

```dockerfile
# Dockerfile.native
RUN mvn -Pnative -DquickBuild=true native:compile
```

**Usar cuando:**
- Iteraciones frecuentes de código
- No te importa el rendimiento óptimo
- Quieres feedback rápido

---

### 5.2. Producción

```xml
<!-- pom.xml -->
<configuration>
    <quickBuild>false</quickBuild>
    <buildArgs>
        <buildArg>-H:+ReportExceptionStackTraces</buildArg>
        <buildArg>-H:+PrintImageCodeInfo</buildArg>
    </buildArgs>
</configuration>
```

```dockerfile
# Dockerfile.native
RUN mvn -Pnative -DquickBuild=false native:compile
```

**Usar cuando:**
- Despliegue a producción
- Necesitas máximo rendimiento
- El binario no cambia frecuentemente

---

### 5.3. Debugging

```xml
<!-- pom.xml -->
<configuration>
    <buildArgs>
        <buildArg>-H:+ReportExceptionStackTraces</buildArg>
        <buildArg>-g</buildArg>
    </buildArgs>
</configuration>
```

**Usar cuando:**
- Investigando errores en nativo
- Necesitas stack traces detallados

---

## 6. Verificación de Compilación

### 6.1. Verificar que el binario es nativo

```bash
# En el contenedor
docker exec -it app-native-vt file /app/tutorial-gatling
```

Output esperado:
```
/app/tutorial-gatling: ELF 64-bit LSB executable, x86-64, ...
```

### 6.2. Verificar que no hay JVM

```bash
docker exec -it app-native-vt which java
```

Output esperado: (vacío o error, no hay java)

### 6.3. Verificar tiempo de arranque

```bash
time docker-compose up app-native-vt
```

Compara con `app-classic` y `app-vt`.

---

## 7. Troubleshooting

### 7.1. Problema: ClassNotFoundException en runtime

**Causa:** GraalVM eliminó una clase que se carga dinámicamente

**Solución:**
- Usa el tracing agent para detectar uso dinámico
- Agrega la clase a `reflect-config.json`
- Verifica que Spring AOT esté habilitado

---

### 7.2. Problema: Resource not found

**Causa:** GraalVM no incluyó un recurso

**Solución:**
- Agrega el patrón a `resource-config.json`
- Verifica que el recurso esté en `src/main/resources`

---

### 7.3. Problema: Compilación falla por memoria

**Causa:** GraalVM necesita más memoria para análisis

**Solución:**
```dockerfile
ENV GRAALVM_OPTS="-Xmx8g -Xms4g"
```

---

### 7.4. Problema: Binario nativo más lento que JVM

**Causa:** `quickBuild=true` o falta de optimización

**Solución:**
- Usa `quickBuild=false` para producción
- Verifica que no hay reflection excesivo
- Revisa configuración de GraalVM

---

### 7.5. Problema: Virtual Threads no funcionan en nativo

**Causa:** Versión de GraalVM o Java incompatible

**Solución:**
- Usa GraalVM 21+ o 25+
- Verifica que `spring.threads.virtual.enabled: true`
- Revisa logs de arranque

---

## 8. Integración con CI/CD

### 8.1. Pipeline de GitHub Actions

```yaml
name: Build Native

on: [push, pull_request]

jobs:
  build-native:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v3
      - name: Set up GraalVM
        uses: graalvm/setup-graalvm@v1
        with:
          java-version: '25'
          distribution: 'graalvm-community'
          github-token: ${{ secrets.GITHUB_TOKEN }}
      - name: Build Native
        run: mvn -Pnative -DskipTests native:compile
      - name: Test Native
        run: ./target/tutorial-gatling --spring.profiles.active=native-vt
```

---

### 8.2. Pipeline de GitLab CI

```yaml
build-native:
  image: ghcr.io/graalvm/native-image-community:25
  script:
    - mvn -Pnative -DskipTests native:compile
    - ./target/tutorial-gatling --spring.profiles.active=native-vt
  artifacts:
    paths:
      - target/tutorial-gatling
```

---

## 9. Referencias

- [GraalVM Native Image Documentation](https://www.graalvm.org/latest/reference-manual/native-image/)
- [Spring Boot Native Image Guide](https://docs.spring.io/spring-boot/docs/current/reference/html/native-image.html)
- [GraalVM Tracing Agent](https://www.graalvm.org/latest/reference-manual/native-image/overview/BuildTracingAgent/)
- [Spring AOT Processing](https://docs.spring.io/spring-framework/reference/core/aot.html)
