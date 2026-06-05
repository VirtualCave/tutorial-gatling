# Configuración Virtual Threads: Básico a Avanzado

Este documento detalla todos los cambios necesarios para configurar y optimizar Virtual Threads en una aplicación Spring Boot, desde la configuración básica hasta ajustes avanzados de rendimiento.

---

## Resumen de Cambios

| Archivo | Cambio | Descripción |
|---------|--------|-------------|
| `src/main/resources/application.yml` | `spring.threads.virtual.enabled: false` | Configuración base (threads clásicos) |
| `src/main/resources/application-vt.yml` | `spring.threads.virtual.enabled: true` | Habilita Virtual Threads |
| `docker-compose.yml` (servicio `app-vt`) | `SPRING_PROFILES_ACTIVE: vt` | Activa perfil VT |
| `docker-compose.yml` (servicio `app-vt`) | `JAVA_TOOL_OPTIONS` con parámetros VT | Configuración avanzada del scheduler |
| `application-vt.yml` | `server.tomcat.max-connections` | Control de flujo para VT |
| `application-vt.yml` | `server.tomcat.accept-count` | Backlog TCP para VT |
| `application-vt.yml` | `app.db.pool-timeout-ms` | Timeout ajustado para VT |

---

## 1. Configuración Básica

### 1.1. Habilitar Virtual Threads en Spring Boot

**Archivo:** `src/main/resources/application.yml`

```yaml
spring:
  threads:
    virtual:
      enabled: false  # Configuración base (threads clásicos)
```

**Archivo:** `src/main/resources/application-vt.yml`

```yaml
spring:
  threads:
    virtual:
      enabled: true  # Habilita Virtual Threads
```

**Qué cambia:**
- Spring Boot usa automáticamente hilos virtuales en lugar de hilos de plataforma para el procesamiento de requests
- Tomcat deja de usar un pool de OS-threads fijo
- La aplicación puede manejar mucha más concurrencia con menos recursos

---

## 2. Configuración Intermedia

### 2.1. Activar el perfil en Docker

**Archivo:** `docker-compose.yml` (servicio `app-vt`)

```yaml
app-vt:
  build:
    context: .
    dockerfile: Dockerfile.jvm
  environment:
    SPRING_PROFILES_ACTIVE: vt  # Activa el perfil virtual threads
```

**Qué cambia:**
- La aplicación arranca con el perfil `vt`
- Carga `application-vt.yml` que habilita virtual threads
- Usa el mismo Dockerfile que el modo classic (solo cambia configuración)

---

## 3. Configuración Avanzada

### 3.1. Ajustes del Scheduler de Virtual Threads

**Archivo:** `docker-compose.yml` (servicio `app-vt`)

```yaml
app-vt:
  environment:
    JAVA_TOOL_OPTIONS: >-
      -Xms500m -Xmx500m
      -Djdk.virtualThreadScheduler.parallelism=1
      -Djdk.virtualThreadScheduler.maxPoolSize=256
```

**Explicación de parámetros:**

- **`-Djdk.virtualThreadScheduler.parallelism=1`**
  - Número de carrier threads del ForkJoinPool
  - `parallelism=1` alinea el pool con `cpus:1.0` en Docker
  - Evita que el ForkJoinPool cree N carriers que compiten por CPU quota
  - Previene sobrecarga del scheduler cuando hay muchos VTs

- **`-Djdk.virtualThreadScheduler.maxPoolSize=256`**
  - Tamaño máximo del pool de carrier threads
  - Permite carriers extra solo cuando un VT está "pinned" (bloqueado en `synchronized`)
  - Evita desperdiciar CPU idle cuando no hay pinnings
  - Balance entre capacidad de respuesta y uso de recursos

**Cuándo ajustar estos valores:**
- Aumenta `parallelism` si tienes más CPUs disponibles
- Aumenta `maxPoolSize` si tu código tiene muchos bloqueos `synchronized`
- Reduce `parallelism` si quieres limitar uso de CPU explícitamente

---

### 3.2. Control de Flujo en Tomcat para Virtual Threads

**Archivo:** `src/main/resources/application-vt.yml`

```yaml
server:
  tomcat:
    max-connections: 600
    accept-count: 300
    connection-timeout: 10000ms
```

**Por qué es necesario:**
- Con VT, Tomcat no usa pool de OS-threads → no hay límite natural de admisión
- Sin límites, cientos de VTs pueden competir simultáneamente por el carrier thread
- `max-connections` actúa como válvula de control de flujo en el conector NIO
- Evita saturación del scheduler cuando el CPU es el cuello de botella

**Explicación de parámetros:**

- **`max-connections: 600`**
  - ~3× la capacidad efectiva del modo classic (200 threads)
  - Permite que VT atienda más conexiones que classic
  - Evita saturación cuando todos compiten por 1 CPU carrier

- **`accept-count: 300`**
  - Backlog TCP: conexiones esperando ser aceptadas por el NIO connector
  - Evita que el OS rechace conexiones con TCP RST (fallo rápido)
  - Da tiempo al scheduler para procesar la cola

**Ajustes recomendados según CPU:**
- 1 CPU: `max-connections: 600`, `accept-count: 300`
- 2 CPUs: `max-connections: 1200`, `accept-count: 600`
- 4 CPUs: `max-connections: 2400`, `accept-count: 1200`

---

### 3.3. Timeout de Pool de Base de Datos

**Archivo:** `src/main/resources/application-vt.yml`

```yaml
app:
  db:
    pool-timeout-ms: 1500  # Más corto que en classic (3000ms)
```

**Por qué reducir el timeout:**
- `pool-size=1000` → el semáforo no es el cuello de botella (lo es el CPU)
- Timeout más corto devuelve 503 en 1.5s si el semáforo se agota
- Evita acumular VTs que después hacen timeout a los 8000ms de Gatling
- Fail-fast bajo saturación de CPU

**Comparación con modo classic:**
- Classic: `pool-timeout-ms: 3000` (más tolerante, threads bloquean OS-threads)
- VT: `pool-timeout-ms: 1500` (fail-fast, VTs no bloquean OS-threads)

---

## 4. Comparativa: Classic vs Virtual Threads

### 4.1. Configuración de Threads

| Aspecto | Classic | Virtual Threads |
|---------|---------|-----------------|
| Tipo de hilo | Platform threads (OS threads) | Virtual threads (JVM-managed) |
| Pool de Tomcat | Fijo (200 threads por defecto) | Sin pool (usa VTs) |
| Bloqueo I/O | Bloquea OS thread | No bloquea carrier thread |
| Coste por hilo | Alto (~1MB stack) | Bajo (~KB stack) |

### 4.2. Configuración de Tomcat

| Parámetro | Classic | Virtual Threads |
|-----------|---------|-----------------|
| `max-connections` | 10000 (default) | 600 (controlado) |
| `accept-count` | 100 (default) | 300 (aumentado) |
| Límite natural | Pool de threads | max-connections |

### 4.3. Configuración de Scheduler

| Parámetro | Classic | Virtual Threads |
|-----------|---------|-----------------|
| `parallelism` | N/A (no aplica) | 1 (alineado con CPU) |
| `maxPoolSize` | N/A (no aplica) | 256 (para pinnings) |

### 4.4. Configuración de DB Pool

| Parámetro | Classic | Virtual Threads |
|-----------|---------|-----------------|
| `pool-size` | 1000 | 1000 |
| `pool-timeout-ms` | 3000 | 1500 (fail-fast) |

---

## 5. Guía de Ajuste por Escenario

### 5.1. CPU Limitada (1 CPU)

```yaml
# docker-compose.yml
JAVA_TOOL_OPTIONS: >-
  -Djdk.virtualThreadScheduler.parallelism=1
  -Djdk.virtualThreadScheduler.maxPoolSize=256

# application-vt.yml
server:
  tomcat:
    max-connections: 600
    accept-count: 300
```

### 5.2. CPU Moderada (2-4 CPUs)

```yaml
# docker-compose.yml
JAVA_TOOL_OPTIONS: >-
  -Djdk.virtualThreadScheduler.parallelism=2
  -Djdk.virtualThreadScheduler.maxPoolSize=512

# application-vt.yml
server:
  tomcat:
    max-connections: 1200
    accept-count: 600
```

### 5.3. CPU Alta (8+ CPUs)

```yaml
# docker-compose.yml
JAVA_TOOL_OPTIONS: >-
  -Djdk.virtualThreadScheduler.parallelism=4
  -Djdk.virtualThreadScheduler.maxPoolSize=1024

# application-vt.yml
server:
  tomcat:
    max-connections: 2400
    accept-count: 1200
```

### 5.4. Mucho Código Synchronized

Si tu código tiene muchos bloqueos `synchronized` (pinnings):

```yaml
# docker-compose.yml
JAVA_TOOL_OPTIONS: >-
  -Djdk.virtualThreadScheduler.parallelism=4
  -Djdk.virtualThreadScheduler.maxPoolSize=2048  # Aumentar
```

---

## 6. Verificación de Configuración

### 6.1. Verificar que Virtual Threads están activos

```bash
# Endpoint de threaddump de Spring Actuator
curl http://localhost:8081/actuator/threaddump
```

Busca hilos con nombres como `virtual-thread-*` en el output.

### 6.2. Verificar configuración del scheduler

```bash
# En el contenedor Docker
docker exec -it app-vt java -XX:+PrintFlagsFinal -version | grep VirtualThread
```

### 6.3. Monitorear uso de carrier threads

Usa el endpoint `/actuator/metrics/jvm.threads.live` para monitorear threads.

---

## 7. Troubleshooting

### 7.1. Problema: Demasiados carrier threads

**Síntoma:** Uso de CPU alto incluso con poca carga

**Causa:** `parallelism` demasiado alto para el CPU disponible

**Solución:** Reducir `parallelism` en `JAVA_TOOL_OPTIONS`

### 7.2. Problema: Timeout en peticiones

**Síntoma:** Muchos 503 o timeouts en Gatling

**Causa:** `max-connections` muy bajo o `pool-timeout-ms` muy agresivo

**Solución:** Aumentar `max-connections` o `pool-timeout-ms`

### 7.3. Problema: Pinnings frecuentes

**Síntoma:** Rendimiento similar a classic threads

**Causa:** Mucho código con `synchronized` o native calls

**Solución:** Aumentar `maxPoolSize` o refactorizar código para usar `ReentrantLock`

---

## 8. Referencias

- [JEP 444: Virtual Threads](https://openjdk.org/jeps/444)
- [Spring Boot Virtual Threads Documentation](https://docs.spring.io/spring-boot/reference/features/virtual-threads.html)
- [Understanding Virtual Thread Scheduler](https://inside.java/2023/09/06/virtual-threads/)
