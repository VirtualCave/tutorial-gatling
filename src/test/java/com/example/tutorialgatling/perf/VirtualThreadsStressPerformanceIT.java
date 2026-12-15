package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class VirtualThreadsStressPerformanceIT extends AbstractPerformanceIT {

    @Test
    void virtualThreadsStressPerformance() throws Exception {
        try {
            composeUp("otel-collector", "jaeger", "app-vt");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "jvm-virtual-threads-stress",
                    "VirtualThreadsStressPerformance",
                    "http://127.0.0.1:8081",
                    stressLoadProperties()
            );
        } finally {
            composeDownAll();
        }
    }
}

