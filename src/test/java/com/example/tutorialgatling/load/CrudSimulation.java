package com.example.tutorialgatling.load;

import io.gatling.javaapi.core.FeederBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.gatling.javaapi.core.CoreDsl.*;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/**
 * Simulación de carga CRUD realista contra {@code /api/crud}.
 * <p>
 * Modela un flujo CRUD fijo y repetible para que los tres entornos
 * (classic JVM, JVM virtual threads y native) reciban exactamente el mismo
 * número de peticiones y el mismo orden de operaciones.
 *
 * Todos los parámetros son sobreescribibles con propiedades de sistema (-D) para
 * experimentar con diferentes cargas sin recompilar.
 */
public class CrudSimulation extends Simulation {

    // ── Parámetros de carga configurables ────────────────────────────────────
    private final int atOnceUsers       = intProp("gatling.atOnceUsers", 40);
    private final int rampUsers         = intProp("gatling.rampUsers", 400);
    private final int rampSeconds       = intProp("gatling.rampSeconds", 30);
    private final int iterationsPerUser = intProp("gatling.iterationsPerUser", 3);
    private final int pauseMinMillis    = intProp("gatling.pauseMinMillis", 20);
    private final int pauseMaxMillis    = intProp("gatling.pauseMaxMillis", 80);

    // ── Categorías disponibles (simulan un catálogo multi-categoría) ─────────
    private static final String[] CATEGORIES = {
            "electronics", "clothing", "food", "sports", "books", "home", "toys"
    };

    // ── Feeder con datos deterministas ────────────────────────────────────────
    // Usa un conjunto fijo de ítems y los recicla en orden circular para que
    // cada ejecución reciba exactamente la misma secuencia de payloads.
    private final FeederBuilder<Object> itemFeeder =
            listFeeder(generateItems()).circular();

    // ── Protocolo HTTP ────────────────────────────────────────────────────────
    private final HttpProtocolBuilder httpProtocol = http
            .baseUrl(System.getProperty("baseUrl", "http://localhost:8080"))
            .contentTypeHeader("application/json")
            .acceptHeader("application/json")
            // Keep-alive para reutilizar conexiones como haría un cliente real
            .connectionHeader("keep-alive")
            .shareConnections();

    // ── Escenario único y determinista ───────────────────────────────────────
    // Cada usuario ejecuta exactamente la misma secuencia:
    // create -> get -> list -> update -> get -> patch stock -> delete.
    // Así los 3 entornos reciben el mismo número de peticiones y el mismo mix.
    private final ScenarioBuilder benchmark = scenario("crud-benchmark")
            .repeat(iterationsPerUser).on(
                    feed(itemFeeder)
                            .exec(session -> {
                                int seq = session.contains("itemSeq") ? session.getInt("itemSeq") + 1 : 1;
                                String itemId = "u" + session.userId() + "-i" + seq;
                                return session
                                        .set("itemSeq", seq)
                                        .set("itemId", itemId);
                            })
                            .exec(
                                    http("create-item")
                                            .post("/api/crud/items/#{itemId}")
                                            .body(StringBody(
                                                    "{\"name\":\"#{name}\",\"description\":\"#{description}\",\"price\":#{priceText},\"category\":\"#{category}\",\"stock\":#{stock}}"))
                                            .requestTimeout(Duration.ofMillis(8000))
                                            .check(status().is(201))
                            )
                            .pause(Duration.ofMillis(pauseMinMillis), Duration.ofMillis(pauseMaxMillis))
                            .exec(
                                    http("get-created-item")
                                            .get("/api/crud/items/#{itemId}")
                                            .requestTimeout(Duration.ofMillis(8000))
                                            .check(status().is(200))
                                            .check(jsonPath("$.name").exists())
                            )
                            .pause(Duration.ofMillis(pauseMinMillis), Duration.ofMillis(pauseMaxMillis))
                            .exec(
                                    http("list-items")
                                            .get("/api/crud/items?page=0&size=20&category=#{category}")
                                            .requestTimeout(Duration.ofMillis(8000))
                                            .check(status().is(200))
                            )
                            .pause(Duration.ofMillis(pauseMinMillis), Duration.ofMillis(pauseMaxMillis))
                            .exec(
                                    http("update-item")
                                            .put("/api/crud/items/#{itemId}")
                                            .body(StringBody(
                                                    "{\"name\":\"#{name} (updated)\",\"description\":\"Updated: #{description}\",\"price\":#{priceText},\"category\":\"#{category}\",\"stock\":#{stock}}"))
                                            .requestTimeout(Duration.ofMillis(8000))
                                            .check(status().is(200))
                            )
                            .pause(Duration.ofMillis(pauseMinMillis), Duration.ofMillis(pauseMaxMillis))
                            .exec(
                                    http("get-updated-item")
                                            .get("/api/crud/items/#{itemId}")
                                            .requestTimeout(Duration.ofMillis(8000))
                                            .check(status().is(200))
                            )
                            .pause(Duration.ofMillis(pauseMinMillis), Duration.ofMillis(pauseMaxMillis))
                            .exec(
                                    http("adjust-stock")
                                            .patch("/api/crud/items/#{itemId}/stock?delta=10")
                                            .requestTimeout(Duration.ofMillis(8000))
                                            .check(status().is(200))
                            )
                            .pause(Duration.ofMillis(pauseMinMillis), Duration.ofMillis(pauseMaxMillis))
                            .exec(
                                    http("delete-item")
                                            .delete("/api/crud/items/#{itemId}")
                                            .requestTimeout(Duration.ofMillis(8000))
                                            .check(status().is(204))
                            )
            );

    // ── Setup de inyección ────────────────────────────────────────────────────
    {
        setUp(
                benchmark.injectOpen(
                        atOnceUsers(atOnceUsers),
                        rampUsers(rampUsers).during(Duration.ofSeconds(rampSeconds))
                )
        ).protocols(httpProtocol);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Genera una lista de mapas con datos de ítems variados para el feeder. */
    private static List<Map<String, Object>> generateItems() {
        int count = 500;
        String[] adjectives = {"Premium", "Basic", "Professional", "Compact", "Deluxe",
                "Ultra", "Smart", "Classic", "Modern", "Eco"};
        String[] nouns = {"Widget", "Gadget", "Device", "Tool", "Kit",
                "System", "Module", "Component", "Unit", "Pack"};
        List<Map<String, Object>> items = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String adj  = adjectives[i % adjectives.length];
            String noun = nouns[(i / adjectives.length) % nouns.length];
            String cat  = CATEGORIES[i % CATEGORIES.length];
            Map<String, Object> item = new HashMap<>();
            item.put("name",        adj + " " + noun + " " + (i + 1));
            item.put("description", "High-quality " + adj.toLowerCase() + " " + noun.toLowerCase()
                    + " for professional use. SKU-" + String.format("%05d", i + 1));
            // Valores deterministas: el mismo feed produce el mismo tráfico en todas las ejecuciones.
            double price = Math.round((19.90 + (i % 250) * 0.87) * 100.0) / 100.0;
            item.put("price",       price);
            item.put("priceText",   String.format(java.util.Locale.US, "%.2f", price));
            item.put("category",    cat);
            item.put("stock",       10 + ((i * 17) % 990));
            items.add(item);
        }
        return items;
    }

    private static int intProp(String key, int defaultValue) {
        return Integer.parseInt(System.getProperty(key, String.valueOf(defaultValue)));
    }
}

