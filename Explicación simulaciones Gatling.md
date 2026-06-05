# Análisis de Simulación de Gatling: `CrudSimulation`

Este documento detalla la configuración y el comportamiento del script `CrudSimulation.java`. Esta prueba está diseñada para ejecutar un flujo transaccional (CRUD) realista y, lo más importante, **determinista**. Esto significa que garantiza que los sistemas bajo prueba (JVM clásica, hilos virtuales o nativo) reciban exactamente la misma carga y secuencia de datos para que las comparativas sean justas.

## 1. ¿Qué se configura en el fichero?

El fichero define varios bloques fundamentales para preparar el entorno de la prueba de carga antes de disparar las peticiones:

* **Parámetros de Carga (System Properties):** Se utilizan variables sobreescribibles en tiempo de ejecución (mediante `-Dpropiedad=valor`) para no tener que recompilar el código al cambiar la intensidad de la prueba:
    * `atOnceUsers` (por defecto 40): Número de usuarios que se inyectan de golpe al inicio.
    * `rampUsers` (por defecto 400): Número de usuarios que entran gradualmente.
    * `rampSeconds` (por defecto 30): Segundos que dura la inyección gradual.
    * `iterationsPerUser` (por defecto 3): Número de veces que cada usuario repite el flujo completo.
    * `pauseMinMillis` / `pauseMaxMillis` (20ms - 80ms): Tiempo de "reflexión" (think time) simulado entre acciones de un mismo usuario.
* **Feeder de Datos (`itemFeeder`):** Se genera en memoria una lista de 500 artículos de catálogo (combinando adjetivos, sustantivos y categorías). Se usa una estrategia `.circular()`, lo que asegura que, si se necesitan más de 500 datos, el sistema vuelva a empezar por el primero, garantizando la repetibilidad de la prueba.
* **Protocolo HTTP (`httpProtocol`):** * Define la URL base (por defecto `http://localhost:8080`).
    * Establece las cabeceras comunes (JSON).
    * Activa `keep-alive` y comparte conexiones (`shareConnections()`) para emular con precisión cómo un navegador o cliente real reutilizaría los sockets TCP.

## 2. Secuencia de Acciones (El Escenario)

El bloque `benchmark` define el flujo exacto que ejecutará cada usuario virtual. El flujo se repite según el valor de `iterationsPerUser`. 

Cada ejecución realiza las siguientes 7 acciones secuenciales:

1. **Creación (POST `/api/crud/items/{itemId}`):** Se inyectan los datos del Feeder en el cuerpo del JSON para crear un nuevo artículo. Se verifica que el código de estado devuelto sea `201 Created`.
2. **Lectura Inicial (GET `/api/crud/items/{itemId}`):** Recupera el artículo recién creado para verificar que persiste. Comprueba que devuelve `200 OK` y que el campo `name` existe en el JSON de respuesta.
3. **Listado por Categoría (GET `/api/crud/items?page=0&...`):** Simula al usuario buscando artículos de la misma categoría. Verifica el estado `200 OK`.
4. **Actualización (PUT `/api/crud/items/{itemId}`):** Modifica el nombre y descripción del artículo (añadiendo la coletilla "updated"). Verifica el estado `200 OK`.
5. **Lectura Post-Actualización (GET `/api/crud/items/{itemId}`):** Vuelve a recuperar el artículo para confirmar (implícitamente) que la actualización fue exitosa. Verifica el estado `200 OK`.
6. **Ajuste de Stock (PATCH `/api/crud/items/{itemId}/stock?delta=10`):** Realiza una actualización parcial simulando una venta o reabastecimiento. Verifica el estado `200 OK`.
7. **Borrado (DELETE `/api/crud/items/{itemId}`):** Elimina el artículo para limpiar el entorno (útil para no degradar la base de datos a lo largo de la prueba). Verifica el código `204 No Content`.

> **Nota:** Entre cada una de estas acciones, el script ejecuta una pausa aleatoria definida entre 20ms y 80ms para no saturar artificialmente el servidor con peticiones instantáneas.

---

## 3. Opciones de Configuración para Diferentes Tipos de Pruebas

Gracias a que el código usa `System.getProperty`, puedes ejecutar distintos tipos de pruebas de rendimiento simplemente pasando argumentos por línea de comandos (por ejemplo, con Maven: `mvn gatling:test -Dgatling.rampUsers=1000 ...`).

A continuación, se explican los tipos de prueba más comunes, cómo se configurarían y **qué métricas del informe HTML de Gatling debes revisar críticamente** para cada caso:

### A. Prueba de Carga (Load Testing)
**Situación:** Quieres evaluar cómo se comporta el sistema bajo el tráfico "normal" y el pico esperado en producción. Sirve para asegurar que se cumple con los SLAs (Service Level Agreements) en el día a día.
* **Configuración sugerida:**
  * `-Dgatling.atOnceUsers=50` (Usuarios concurrentes base).
  * `-Dgatling.rampUsers=500` (Simulando la hora punta).
  * `-Dgatling.rampSeconds=60` (Un minuto de rampa para una subida natural).
  * `-Dgatling.iterationsPerUser=5`
* **🔍 Qué revisar en el informe de Gatling y por qué:**
  * **Percentiles de tiempo de respuesta (p95 y p99):** En una prueba de carga, el promedio no sirve. Debes mirar el p95 y p99 para asegurar que el 95% o 99% de los usuarios experimentan tiempos de respuesta aceptables bajo uso normal (por ejemplo, < 200ms).
  * **Tasa de éxito (OK vs KO):** La tasa de errores debería ser del 0% (o muy cercana a 0). Cualquier error 5xx bajo carga normal indica un defecto de configuración.
  * **Rendimiento (Requests/sec - Throughput):** Verifica que el sistema alcanza de manera estable el número de peticiones por segundo que esperabas simular.

### B. Prueba de Estrés (Stress Testing)
**Situación:** Quieres encontrar el punto de ruptura de tu sistema (cuándo empieza a dar errores 500, timeouts, o cuándo se queda sin memoria). Ayuda a dimensionar la infraestructura, configurar el auto-escalado y establecer límites (Rate Limiting / Circuit Breakers).
* **Configuración sugerida:**
  * `-Dgatling.atOnceUsers=100`
  * `-Dgatling.rampUsers=5000` (Un volumen de tráfico masivo, progresivamente superior al normal).
  * `-Dgatling.rampSeconds=120` (Dos minutos para ver en qué segundo exacto colapsa).
  * `-Dgatling.iterationsPerUser=10` (Obliga a mantener la presión más tiempo).
* **🔍 Qué revisar en el informe de Gatling y por qué:**
  * **Punto de inflexión de Errores (KOs):** Mira el gráfico temporal ("Responses per second"). Busca el momento exacto en el que la línea verde (OK) deja de subir y la línea roja (KO) empieza a dispararse. Ese es tu límite máximo de capacidad concurrente.
  * **Caída o aplanamiento del Throughput:** Habrá un punto donde sigas inyectando usuarios (Active Users), pero las peticiones por segundo dejen de subir (se forma un "techo" o "cuello de botella"). Esto te indica en qué punto añadir más carga solo satura la cola y no aumenta el trabajo realizado.
  * **Tiempos máximos (Max Response Time):** Fíjate cómo los tiempos de respuesta se disparan antes de fallar por timeout, lo cual te da pistas sobre qué servicio se ahogó primero.

### C. Prueba de Picos (Spike Testing)
**Situación:** Quieres saber si el sistema sobrevive a una avalancha extrema y repentina de tráfico (por ejemplo, el lanzamiento de una campaña de marketing, un Black Friday o un evento en tiempo real).
* **Configuración sugerida:**
  * `-Dgatling.atOnceUsers=2000` (Carga masiva *inmediata* sin apenas rampa).
  * `-Dgatling.rampUsers=0` (Sin rampa, todo de golpe).
  * `-Dgatling.rampSeconds=1`
  * `-Dgatling.iterationsPerUser=1` (Simula usuarios que entran, hacen su flujo y salen).
* **🔍 Qué revisar en el informe de Gatling y por qué:**
  * **Tiempo de Recuperación:** Lo más crítico aquí no es evitar los errores al 100% (algo que suele ser muy costoso en infraestructura), sino observar el gráfico de "Response Time Percentiles over Time". Si tras el impacto inicial el sistema vuelve por sí solo a tiempos estables, la prueba es un éxito. Si los tiempos altos o errores se mantienen crónicamente una vez el tráfico afloja, tu sistema se ha quedado "bloqueado".
  * **Errores de Conexión (Connection Timeouts):** Revisa el panel lateral de errores. En una prueba de picos, es habitual que falten puertos efímeros, se sature el pool de conexiones a la base de datos o que la red tire conexiones. Identificar el tipo de KO te dirá qué ajustar (¿Tomcat? ¿HikariCP? ¿Nginx?).

### D. Prueba de Resistencia / Remojo (Soak / Endurance Testing)
**Situación:** Quieres detectar problemas que solo ocurren tras horas de funcionamiento continuado, como fugas de memoria (Memory Leaks), saturación del pool de conexiones o problemas derivados del recolector de basura (GC).
* **Configuración sugerida:**
  * `-Dgatling.atOnceUsers=10` (Poca carga inicial).
  * `-Dgatling.rampUsers=200` (Carga sostenida baja-media).
  * `-Dgatling.rampSeconds=3600` (Una hora o más de rampa / meseta).
  * `-Dgatling.iterationsPerUser=1000` (Los usuarios se quedan iterando continuamente).
  * `-Dgatling.pauseMinMillis=1000` / `-Dgatling.pauseMaxMillis=5000` (Pausas realistas).
* **🔍 Qué revisar en el informe de Gatling y por qué:**
  * **Degradación a lo largo del tiempo (Response Time over Time):** En una prueba corta el tiempo de respuesta es plano. En un Soak Test, si ves que la línea de tiempos medios o p95 va **subiendo muy lentamente en forma de diagonal**, tienes casi seguro una fuga de memoria (Memory Leak) en tu código.
  * **Picos cíclicos de latencia o Errores intermitentes:** Si observas gráficas que hacen el patrón de "dientes de sierra" (caídas repentinas de Throughput acompañadas de picos altos de latencia periódicos), suele indicar "Stop-the-world pauses" producidas por un Garbage Collector saturado.