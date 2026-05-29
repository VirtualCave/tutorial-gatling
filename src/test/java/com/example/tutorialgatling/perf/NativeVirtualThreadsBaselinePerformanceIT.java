package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class NativeVirtualThreadsBaselinePerformanceIT extends AbstractPerformanceIT {

    @Test
    void nativeVirtualThreadsBaselinePerformance() throws Exception {
        try {
            composeUp("app-native-vt");
            waitForHealth("http://localhost:8082/actuator/health");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "native-virtual-threads-baseline",
                    "NativeVirtualThreadsBaselinePerformance",
                    "http://127.0.0.1:8082",
                    baselineLoadProperties(),
                    null
            );
        } finally {
            composeDownAll();
        }
    }
}

