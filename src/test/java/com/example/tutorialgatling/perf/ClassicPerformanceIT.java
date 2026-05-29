package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class ClassicPerformanceIT extends AbstractPerformanceIT {

    @Test
    void classicJvmPerformance() throws Exception {
        try {
            composeUp("otel-collector", "jaeger", "app-classic");
            waitForHealth("http://localhost:8080/actuator/health");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "classic-jvm",
                    "ClassicPerformance",
                    "http://127.0.0.1:8080",
                    baselineLoadProperties(),
                    "tutorial-gatling-classic"
            );
        } finally {
            composeDownAll();
        }
    }
}

