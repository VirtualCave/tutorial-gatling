package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class VirtualThreadsBaselinePerformanceIT extends AbstractPerformanceIT {

    @Test
    void virtualThreadsBaselinePerformance() throws Exception {
        try {
            composeUp("otel-collector", "jaeger", "app-vt");
            waitForHealth("http://localhost:8081/actuator/health");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "jvm-virtual-threads-baseline",
                    "VirtualThreadsBaselinePerformance",
                    "http://127.0.0.1:8081",
                    baselineLoadProperties(),
                    "tutorial-gatling-vt"
            );
        } finally {
            composeDownAll();
        }
    }
}

