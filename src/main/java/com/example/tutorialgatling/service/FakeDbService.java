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
 * Emulates the behaviour of a relational database without using a real one.
 * <p>
 * Realistic characteristics:
 * <ul>
 *   <li><b>Connection pool</b>: a semaphore caps the maximum concurrency, like
 *       HikariCP's {@code maximumPoolSize}. When the pool is exhausted the request
 *       fails with 503, just as a real application would under saturation.</li>
 *   <li><b>Latency with jitter</b>: READ emulates an indexed primary-key lookup,
 *       WRITE emulates an INSERT/UPDATE with index maintenance, and LIST emulates a
 *       paginated SELECT whose cost grows with the number of rows.</li>
 *   <li><b>In-memory storage</b>: a ConcurrentHashMap acts as an in-RAM "table";
 *       data lives until it is explicitly deleted (no TTL), as in a real database.</li>
 * </ul>
 */
@Service
public class FakeDbService {

    // ── Connection pool ───────────────────────────────────────────────────────
    /** Maximum concurrent queries (equivalent to HikariCP maximumPoolSize). */
    @Value("${app.db.pool-size:50}")
    private int poolSize;

    /** Maximum milliseconds to wait for a free connection before returning 503. */
    @Value("${app.db.pool-timeout-ms:500}")
    private long poolTimeoutMs;

    // ── Configurable base latencies ──────────────────────────────────────────
    /** Base latency (ms) of a primary-key read. */
    @Value("${app.db.read-base-ms:2}")
    private int readBaseMs;

    /** Maximum extra jitter (ms) added to the read latency. */
    @Value("${app.db.read-jitter-ms:6}")
    private int readJitterMs;

    /** Base latency (ms) of a write (INSERT / UPDATE / DELETE). */
    @Value("${app.db.write-base-ms:5}")
    private int writeBaseMs;

    /** Maximum extra jitter (ms) added to the write latency. */
    @Value("${app.db.write-jitter-ms:10}")
    private int writeJitterMs;

    /** Base latency (ms) of a paginated SELECT (minimum query cost). */
    @Value("${app.db.list-base-ms:8}")
    private int listBaseMs;

    /**
     * Extra microseconds per row found by a LIST.
     * Models the cost of result serialisation (fetch + marshal).
     */
    @Value("${app.db.list-per-row-micros:80}")
    private int listPerRowMicros;

    // ── Internal state ────────────────────────────────────────────────────────
    /**
     * In-memory table (the "database").
     * <p>
     * Pre-sized with a large initial capacity to avoid <em>rehash/resize</em>
     * events under load. A resize enters internal {@code synchronized} blocks of
     * {@link java.util.concurrent.ConcurrentHashMap}, so other threads touching
     * the same bins have to wait while the table is being transferred. With 8,192
     * initial buckets (load factor 0.75, so up to ~6,000 entries without resizing)
     * this source of contention disappears under stress.
     */
    private final Map<String, Item> store = new ConcurrentHashMap<>(8192);

    /** Emulates the database connection pool. Initialised in {@link #init()}. */
    private Semaphore connectionPool;

    @PostConstruct
    void init() {
        // fair=true prevents starvation, similar to HikariCP FIFO queueing
        connectionPool = new Semaphore(poolSize, true);
    }

    // ── CRUD ──────────────────────────────────────────────────────────────────

    /**
     * Creates a new item (INSERT).
     * Cost: write latency + connection acquisition.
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
     * Creates or replaces an item using a client-provided ID.
     * Used by the benchmarks to keep a deterministic request sequence.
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
     * Finds an item by primary key (SELECT WHERE id = ?).
     * Cost: read latency + connection acquisition.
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
     * Returns a page of items, optionally filtered by category
     * (SELECT … WHERE category = ? ORDER BY created_at DESC LIMIT ? OFFSET ?).
     * Cost: list latency proportional to the number of rows found.
     */
    public PageResult<Item> findAll(int page, int size, String category) {
        acquireConnection();
        try {
            List<Item> filtered = store.values().stream()
                    .filter(item -> category == null || category.isBlank()
                            || item.category().equalsIgnoreCase(category))
                    .sorted(Comparator.comparing(Item::createdAt).reversed())
                    .toList();
            // LIST latency grows with the number of rows (fetch + marshal)
            simulateListLatency(filtered.size());
            return PageResult.of(filtered, page, size);
        } finally {
            connectionPool.release();
        }
    }

    /**
     * Updates an existing item (UPDATE … WHERE id = ?).
     * Cost: write latency + connection acquisition.
     * Returns empty when the item does not exist (equivalent to 0 rows affected).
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
     * Deletes an item (DELETE WHERE id = ?).
     * Returns {@code true} if it existed, {@code false} otherwise (0 rows affected).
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

    /** Total number of stored items (equivalent to COUNT(*)). */
    public int count() {
        return store.size();
    }

    /** Connection pool statistics for the metrics endpoint. */
    public Map<String, Object> poolStats() {
        return Map.of(
                "poolSize", poolSize,
                "availablePermits", connectionPool.availablePermits(),
                "queueLength", connectionPool.getQueueLength(),
                "storedItems", store.size()
        );
    }

    /** Empties the whole table (truncate). Used by tests and benchmark setup. */
    public void clearAll() {
        store.clear();
    }

    // ── Latency helpers ───────────────────────────────────────────────────────

    /**
     * Acquires a "connection" from the pool or throws 503 when the wait times out.
     * This is where the threading models differ: with virtual threads the OS thread
     * is released while waiting on the semaphore; with platform threads it stays blocked.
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
     * Emulates the latency of a primary-key SELECT with random jitter.
     * The jitter models load variations in the database engine, server GC, etc.
     */
    private void simulateReadLatency() {
        sleepMillis(readBaseMs + ThreadLocalRandom.current().nextInt(readJitterMs + 1));
    }

    /**
     * Emulates INSERT/UPDATE/DELETE latency with random jitter.
     * Writes are slower than reads because of the WAL and index maintenance.
     */
    private void simulateWriteLatency() {
        sleepMillis(writeBaseMs + ThreadLocalRandom.current().nextInt(writeJitterMs + 1));
    }

    /**
     * Emulates the latency of a paginated SELECT.
     * The base cost covers parsing/planning; the per-row cost models result-set
     * serialisation (fetch + marshal into Java objects).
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

