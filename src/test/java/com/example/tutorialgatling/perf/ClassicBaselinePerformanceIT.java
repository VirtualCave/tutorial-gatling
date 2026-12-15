package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class ClassicBaselinePerformanceIT extends AbstractPerformanceIT {

    @Test
    void classicJvmBaselinePerformance() throws Exception {
        try {
            composeUp("otel-collector", "jaeger", "app-classic");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "classic-jvm-baseline",
                    "ClassicBaselinePerformance",
                    "http://127.0.0.1:8080",
                    baselineLoadProperties()
            );
        } finally {
            composeDownAll();
        }
    }
}

