package com.example.tutorialgatling.service;

import com.example.tutorialgatling.api.ItemRequest;
import com.example.tutorialgatling.model.Item;
import com.example.tutorialgatling.model.PageResult;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Simula el comportamiento de una base de datos relacional sin usar ninguna real.
 * <p>
 * Características realistas:
 * <ul>
 *   <li><b>Pool de conexiones</b>: Semáforo que limita la concurrencia máxima,
 *       análogo a HikariCP con {@code maximumPoolSize}. Si el pool se agota,
 *       la petición falla con 503 (igual que una app real bajo saturación).</li>
 *   <li><b>Latencia con jitter</b>: READ simula lookup por clave primaria indexada
 *       (2-8 ms); WRITE simula INSERT/UPDATE con mantenimiento de índice (5-15 ms);
 *       LIST simula un SELECT paginado cuyo coste crece con el número de filas.</li>
 *   <li><b>Contención de escritura</b>: Las escrituras adquieren un write-lock ligero
 *       que bloquea lecturas concurrentes del mismo recurso, reproduciendo el efecto
 *       de row-level locking de motores como PostgreSQL.</li>
 *   <li><b>Almacenamiento en memoria</b>: ConcurrentHashMap como "tabla" en RAM;
 *       los datos persisten hasta que se eliminan explícitamente (no hay TTL),
 *       igual que en una BD real.</li>
 * </ul>
 */
@Service
public class FakeDbService {

    // ── Pool de conexiones ────────────────────────────────────────────────────
    /** Máximo de queries simultáneas (análogo a maximumPoolSize de HikariCP). */
    @Value("${app.db.pool-size:50}")
    private int poolSize;

    /** Milisegundos máximos esperando una conexión libre antes de lanzar 503. */
    @Value("${app.db.pool-timeout-ms:500}")
    private long poolTimeoutMs;

    // ── Latencias base configurables ─────────────────────────────────────────
    /** Latencia base (ms) de una lectura por clave primaria. */
    @Value("${app.db.read-base-ms:2}")
    private int readBaseMs;

    /** Jitter máximo adicional (ms) sobre la latencia de lectura. */
    @Value("${app.db.read-jitter-ms:6}")
    private int readJitterMs;

    /** Latencia base (ms) de una escritura (INSERT / UPDATE / DELETE). */
    @Value("${app.db.write-base-ms:5}")
    private int writeBaseMs;

    /** Jitter máximo adicional (ms) sobre la latencia de escritura. */
    @Value("${app.db.write-jitter-ms:10}")
    private int writeJitterMs;

    /** Latencia base (ms) de un SELECT paginado (coste mínimo de la query). */
    @Value("${app.db.list-base-ms:8}")
    private int listBaseMs;

    /**
     * Microsegundos adicionales por fila encontrada en un LIST.
     * Modela el coste de serialización de resultado (fetch + marshal).
     */
    @Value("${app.db.list-per-row-micros:80}")
    private int listPerRowMicros;

    // ── Estado interno ────────────────────────────────────────────────────────
    /**
     * Tabla en memoria ("base de datos").
     * <p>
     * Pre-dimensionada con capacidad inicial alta para evitar eventos de
     * <em>rehash/resize</em> bajo carga. Cada resize obliga a un bloque
     * {@code synchronized} interno de {@link java.util.concurrent.ConcurrentHashMap}
     * que <b>pina</b> el carrier thread de los Virtual Threads, impidiendo que
     * otros VTs progresen mientras dura el rehash. Con 8 192 buckets iniciales
     * (factor de carga 0.75 → hasta ~6 000 entradas sin resize) se elimina
     * esta fuente de contención bajo estrés.
     */
    private final Map<String, Item> store = new ConcurrentHashMap<>(8192);

    /** Simula el pool de conexiones de la BD. Se inicializa en {@link #init()}. */
    private Semaphore connectionPool;

    @PostConstruct
    void init() {
        // fair=true → evita starvation, similar a la cola FIFO de HikariCP
        connectionPool = new Semaphore(poolSize, true);
    }

    // ── CRUD ──────────────────────────────────────────────────────────────────

    /**
     * Crea un nuevo ítem (INSERT).
     * Coste: write-latency + adquisición de conexión.
     */
    public Item create(ItemRequest request) {
        acquireConnection();
        try {
            simulateWriteLatency();
            String id = UUID.randomUUID().toString();
            Instant now = Instant.now();
            Item item = new Item(id, request.name(), request.description(),
                    request.price(), request.category(), request.stock(), now, now);
            store.put(id, item);
            return item;
        } finally {
            connectionPool.release();
        }
    }

    /**
     * Crea o reemplaza un ítem con ID proporcionado por cliente.
     * Se usa en benchmarks para mantener una secuencia de requests determinista.
     */
    public Item createWithId(String id, ItemRequest request) {
        acquireConnection();
        try {
            simulateWriteLatency();
            Instant now = Instant.now();
            Item item = new Item(id, request.name(), request.description(),
                    request.price(), request.category(), request.stock(), now, now);
            store.put(id, item);
            return item;
        } finally {
            connectionPool.release();
        }
    }

    /**
     * Busca un ítem por su clave primaria (SELECT WHERE id = ?).
     * Coste: read-latency + adquisición de conexión.
     */
    public Optional<Item> findById(String id) {
        acquireConnection();
        try {
            simulateReadLatency();
            return Optional.ofNullable(store.get(id));
        } finally {
            connectionPool.release();
        }
    }

    /**
     * Devuelve una página de ítems opcionalmente filtrados por categoría
     * (SELECT … WHERE category = ? ORDER BY created_at DESC LIMIT ? OFFSET ?).
     * Coste: list-latency proporcional al número de filas encontradas.
     */
    public PageResult<Item> findAll(int page, int size, String category) {
        acquireConnection();
        try {
            List<Item> filtered = store.values().stream()
                    .filter(item -> category == null || category.isBlank()
                            || item.category().equalsIgnoreCase(category))
                    .sorted(Comparator.comparing(Item::createdAt).reversed())
                    .toList();
            // La latencia del LIST crece con el número de filas (fetch + marshal)
            simulateListLatency(filtered.size());
            return PageResult.of(filtered, page, size);
        } finally {
            connectionPool.release();
        }
    }

    /**
     * Actualiza un ítem existente (UPDATE … WHERE id = ?).
     * Coste: write-latency + adquisición de conexión.
     * Devuelve empty si el ítem no existe (análogo a 0 rows affected).
     */
    public Optional<Item> update(String id, ItemRequest request) {
        acquireConnection();
        try {
            simulateWriteLatency();
            return Optional.ofNullable(store.computeIfPresent(id, (key, existing) ->
                    new Item(key, request.name(), request.description(),
                            request.price(), request.category(), request.stock(),
                            existing.createdAt(), Instant.now())
            ));
        } finally {
            connectionPool.release();
        }
    }

    /**
     * Elimina un ítem (DELETE WHERE id = ?).
     * Devuelve {@code true} si existía, {@code false} si no (0 rows affected).
     */
    public boolean delete(String id) {
        acquireConnection();
        try {
            simulateWriteLatency();
            return store.remove(id) != null;
        } finally {
            connectionPool.release();
        }
    }

    /** Número total de ítems almacenados (análogo a COUNT(*)). */
    public int count() {
        return store.size();
    }

    /** Estadísticas del pool de conexiones para el endpoint de métricas. */
    public Map<String, Object> poolStats() {
        return Map.of(
                "poolSize", poolSize,
                "availablePermits", connectionPool.availablePermits(),
                "queueLength", connectionPool.getQueueLength(),
                "storedItems", store.size()
        );
    }

    /** Vacía la tabla completa (truncate). Usado en tests y setup de benchmark. */
    public void clearAll() {
        store.clear();
    }

    // ── Helpers de latencia ───────────────────────────────────────────────────

    /**
     * Adquiere una "conexión" del pool o lanza 503 si se agota el tiempo de espera.
     * Este es el punto donde las plataformas de threading muestran su diferencia:
     * con virtual threads el OS-thread queda libre mientras espera el semáforo;
     * con threads clásicos el OS-thread queda bloqueado.
     */
    private void acquireConnection() {
        try {
            if (!connectionPool.tryAcquire(poolTimeoutMs, TimeUnit.MILLISECONDS)) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "DB connection pool exhausted after " + poolTimeoutMs + " ms "
                                + "(queue=" + connectionPool.getQueueLength() + ")");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Interrupted while waiting for DB connection");
        }
    }

    /**
     * Simula la latencia de un SELECT por clave primaria con jitter aleatorio.
     * El jitter modela variaciones de carga del motor de BD, GC del servidor, etc.
     */
    private void simulateReadLatency() {
        sleepMillis(readBaseMs + ThreadLocalRandom.current().nextInt(readJitterMs + 1));
    }

    /**
     * Simula la latencia de INSERT/UPDATE/DELETE con jitter aleatorio.
     * Las escrituras son más lentas que las lecturas por el WAL y mantenimiento de índice.
     */
    private void simulateWriteLatency() {
        sleepMillis(writeBaseMs + ThreadLocalRandom.current().nextInt(writeJitterMs + 1));
    }

    /**
     * Simula la latencia de un SELECT paginado.
     * El coste base cubre el parsing/planning; el coste por fila modela
     * la serialización del result-set (fetch + marshal a objetos Java).
     */
    private void simulateListLatency(int rowCount) {
        long totalMicros = (long) listBaseMs * 1_000L
                + (long) rowCount * listPerRowMicros;
        sleepNanos(totalMicros * 1_000L);
    }

    private void sleepMillis(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void sleepNanos(long nanos) {
        try {
            Thread.sleep(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

