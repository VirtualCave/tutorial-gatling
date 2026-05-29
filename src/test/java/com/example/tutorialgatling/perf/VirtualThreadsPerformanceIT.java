package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class VirtualThreadsPerformanceIT extends AbstractPerformanceIT {

    @Test
    void virtualThreadsPerformance() throws Exception {
        try {
            composeUp("otel-collector", "jaeger", "app-vt");
            waitForHealth("http://localhost:8081/actuator/health");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "jvm-virtual-threads",
                    "VirtualThreadsPerformance",
                    "http://127.0.0.1:8081",
                    baselineLoadProperties(),
                    "tutorial-gatling-vt"
            );
        } finally {
            composeDownAll();
        }
    }
}

