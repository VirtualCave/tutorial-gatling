package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class NativeVirtualThreadsPerformanceIT extends AbstractPerformanceIT {

    @Test
    void nativeVirtualThreadsPerformance() throws Exception {
        try {
            composeUp("app-native-vt");
            waitForHealth("http://localhost:8082/actuator/health");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "native-virtual-threads",
                    "NativeVirtualThreadsPerformance",
                    "http://127.0.0.1:8082",
                    baselineLoadProperties(),
                    null
            );
        } finally {
            composeDownAll();
        }
    }
}

