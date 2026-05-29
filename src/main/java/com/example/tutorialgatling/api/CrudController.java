package com.example.tutorialgatling.api;

import com.example.tutorialgatling.model.Item;
import com.example.tutorialgatling.model.PageResult;
import com.example.tutorialgatling.service.FakeDbService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;

/**
 * REST controller para el benchmark CRUD.
 * <p>
 * Expone los verbos típicos de una API de productos/recursos:
 * <ul>
 *   <li>POST   /api/crud/items        → create  (201 Created)</li>
 *   <li>GET    /api/crud/items        → list paginated (200 OK)</li>
 *   <li>GET    /api/crud/items/{id}   → get by id (200 / 404)</li>
 *   <li>PUT    /api/crud/items/{id}   → full update (200 / 404)</li>
 *   <li>PATCH  /api/crud/items/{id}/stock → ajuste de stock (200 / 404)</li>
 *   <li>DELETE /api/crud/items/{id}   → delete (204 / 404)</li>
 *   <li>DELETE /api/crud/items        → truncate (204, usado en setup)</li>
 *   <li>GET    /api/crud/stats        → métricas del pool de conexiones simulado</li>
 * </ul>
 * Cada petición pasa por {@link com.example.tutorialgatling.service.FakeDbService}
 * que impone latencia y límite de concurrencia para simular una BD real.
 */
@RestController
@RequestMapping("/api/crud")
public class CrudController {

    private final FakeDbService dbService;

    public CrudController(FakeDbService dbService) {
        this.dbService = dbService;
    }

    // ── Create ────────────────────────────────────────────────────────────────

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    public Item createItem(@RequestBody ItemRequest request) {
        validateRequest(request);
        return dbService.create(request);
    }

    @PostMapping("/items/{id}")
    @ResponseStatus(HttpStatus.CREATED)
    public Item createItemWithId(@PathVariable String id, @RequestBody ItemRequest request) {
        validateRequest(request);
        return dbService.createWithId(id, request);
    }

    // ── Read ──────────────────────────────────────────────────────────────────

    @GetMapping("/items/{id}")
    public Item getItem(@PathVariable String id) {
        return dbService.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Item not found: " + id));
    }

    @GetMapping("/items")
    public PageResult<Item> listItems(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String category) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        return dbService.findAll(safePage, safeSize, category);
    }

    // ── Update ────────────────────────────────────────────────────────────────

    @PutMapping("/items/{id}")
    public Item updateItem(@PathVariable String id, @RequestBody ItemRequest request) {
        validateRequest(request);
        return dbService.update(id, request)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Item not found: " + id));
    }

    /**
     * Ajuste parcial de stock (operación muy común en e-commerce).
     * Simula una query atómica del tipo: UPDATE items SET stock = stock + ? WHERE id = ?
     */
    @PatchMapping("/items/{id}/stock")
    public Item adjustStock(@PathVariable String id,
                            @RequestParam int delta) {
        Item existing = dbService.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Item not found: " + id));
        int newStock = Math.max(0, existing.stock() + delta);
        ItemRequest patch = new ItemRequest(
                existing.name(), existing.description(),
                existing.price(), existing.category(), newStock);
        return dbService.update(id, patch)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Item not found: " + id));
    }

    // ── Delete ────────────────────────────────────────────────────────────────

    @DeleteMapping("/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteItem(@PathVariable String id) {
        if (!dbService.delete(id)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Item not found: " + id);
        }
    }

    /** Truncate completo — usado en setup/teardown del benchmark. */
    @DeleteMapping("/items")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearItems() {
        dbService.clearAll();
    }

    // ── Métricas ──────────────────────────────────────────────────────────────

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        Map<String, Object> poolStats = dbService.poolStats();
        // Añadimos timestamp para facilitar correlación con logs de Gatling
        return Map.of(
                "db", poolStats,
                "timestamp", Instant.now().toString()
        );
    }

    // ── Validación ────────────────────────────────────────────────────────────

    private void validateRequest(ItemRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "name is required");
        }
        if (request.price() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "price must be >= 0");
        }
        if (request.stock() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "stock must be >= 0");
        }
    }
}

