package com.example.tutorialgatling.load;

import io.gatling.javaapi.core.FeederBuilder;
import io.gatling.javaapi.core.OpenInjectionStep;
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
 * Realistic CRUD load simulation against {@code /api/crud}.
 * <p>
 * Models a fixed, repeatable CRUD flow so that the three runtimes
 * (classic JVM, JVM with virtual threads and native) receive exactly the same
 * number of requests in the same order.
 * <p>
 * Every parameter can be overridden with system properties (-D) to experiment
 * with different loads without recompiling.
 */
public class CrudSimulation extends Simulation {

    // ── Configurable load parameters ───────────────────────────────────────
    private final int atOnceUsers       = intProp("gatling.atOnceUsers", 40);
    private final int rampUsers         = intProp("gatling.rampUsers", 400);
    private final int rampSeconds       = intProp("gatling.rampSeconds", 30);
    private final int iterationsPerUser = intProp("gatling.iterationsPerUser", 3);
    private final int pauseMinMillis    = intProp("gatling.pauseMinMillis", 20);
    private final int pauseMaxMillis    = intProp("gatling.pauseMaxMillis", 80);

    // ── New Year's Eve chimes (optional injection profile) ─────────────────
    // With chimes > 0 the at-once + ramp injection is replaced by one burst of
    // chimeUsers per chime, chimeSeconds apart, and a midnight peak of peakUsers
    // spread over peakSeconds right after the last chime.
    private final int chimes            = intProp("gatling.chimes", 0);
    private final int chimeUsers        = intProp("gatling.chimeUsers", 20);
    private final int chimeSeconds      = intProp("gatling.chimeSeconds", 3);
    private final int peakUsers         = intProp("gatling.peakUsers", 1000);
    private final int peakSeconds       = intProp("gatling.peakSeconds", 10);

    // ── Available categories (emulate a multi-category catalogue) ──────────
    private static final String[] CATEGORIES = {
            "electronics", "clothing", "food", "sports", "books", "home", "toys"
    };

    // ── Deterministic data feeder ────────────────────────────────────────────────────────────────────────────────────
    // Uses a fixed set of items and recycles them in circular order so that
    // every run receives exactly the same sequence of payloads.
    private final FeederBuilder<Object> itemFeeder =
            listFeeder(generateItems()).circular();

    // ── HTTP protocol ─────────────────────────────────────────────────────────
    private final HttpProtocolBuilder httpProtocol = http
            .baseUrl(System.getProperty("baseUrl", "http://localhost:8080"))
            .contentTypeHeader("application/json")
            .acceptHeader("application/json")
            // Keep-alive to reuse connections like a real client would
            .connectionHeader("keep-alive")
            .shareConnections();

    // ── Single deterministic scenario ───────────────────────────────────────────────────────────────────────────────
    // Every user runs exactly the same sequence:
    // create -> get -> list -> update -> get -> patch stock -> delete.
    // This way the three runtimes receive the same number of requests and mix.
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

    // ── Injection setup ───────────────────────────────────────────────────────
    {
        setUp(benchmark.injectOpen(injectionProfile())).protocols(httpProtocol);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Open injection: at-once + ramp by default, or the chimes and the midnight peak. */
    private List<OpenInjectionStep> injectionProfile() {
        List<OpenInjectionStep> steps = new ArrayList<>();
        if (chimes <= 0) {
            steps.add(atOnceUsers(atOnceUsers));
            steps.add(rampUsers(rampUsers).during(Duration.ofSeconds(rampSeconds)));
            return steps;
        }
        // A count of 0 skips its phase (Gatling rejects injection steps without users).
        for (int chime = 1; chime <= chimes; chime++) {
            if (chimeUsers > 0) {
                steps.add(atOnceUsers(chimeUsers));
            }
            if (chime < chimes) {
                steps.add(nothingFor(Duration.ofSeconds(chimeSeconds)));
            }
        }
        // Midnight: everybody sends their greetings at the same time.
        if (peakUsers > 0) {
            steps.add(stressPeakUsers(peakUsers).during(Duration.ofSeconds(peakSeconds)));
        }
        return steps;
    }

    /** Builds a list of maps with varied item data for the feeder. */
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
            // Deterministic values: the same feed produces the same traffic on every run.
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

