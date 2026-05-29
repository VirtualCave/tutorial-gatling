package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Test;

class NativeVirtualThreadsStressPerformanceIT extends AbstractPerformanceIT {

    @Test
    void nativeVirtualThreadsStressPerformance() throws Exception {
        try {
            composeUp("app-native-vt");
            waitForHealth("http://localhost:8082/actuator/health");
            runGatling(
                    "com.example.tutorialgatling.load.CrudSimulation",
                    "native-virtual-threads-stress",
                    "NativeVirtualThreadsStressPerformance",
                    "http://127.0.0.1:8082",
                    stressLoadProperties(),
                    null
            );
        } finally {
            composeDownAll();
        }
    }
}

