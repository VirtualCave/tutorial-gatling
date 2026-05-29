package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class ClassicStressPerformanceIT extends AbstractPerformanceIT {

    @Test
    void classicJvmStressPerformance() throws Exception {
        try {
            composeUp("otel-collector", "jaeger", "app-classic");
            waitForHealth("http://localhost:8080/actuator/health");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "classic-jvm-stress",
                    "ClassicStressPerformance",
                    "http://127.0.0.1:8080",
                    stressLoadProperties(),
                    "tutorial-gatling-classic"
            );
        } finally {
            composeDownAll();
        }
    }
}

