package com.example.tutorialgatling.perf;

import org.junit.jupiter.api.Assertions;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

abstract class AbstractPerformanceIT {

    private static final Duration HEALTH_TIMEOUT = Duration.ofMinutes(4);

    protected void composeUp(String... services) throws Exception {
        List<String> command = new ArrayList<>(List.of("docker", "compose", "up", "-d", "--build"));
        command.addAll(List.of(services));
        runProcess(command, true);
    }

    protected void composeDownAll() {
        try {
            runProcess(List.of("docker", "compose", "down", "--remove-orphans"), false);
        } catch (Exception ignored) {
            // Best-effort cleanup.
        }
    }

    protected void waitForHealth(String url) throws Exception {
        Instant deadline = Instant.now().plus(HEALTH_TIMEOUT);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();

        while (Instant.now().isBefore(deadline)) {
            try (HttpClient client = HttpClient.newHttpClient()) {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200 && response.body().contains("UP")) {
                    return;
                }
            } catch (Exception ignored) {
                // The service is not ready yet.
            }
            Thread.sleep(2000);
        }

        Assertions.fail("Timed out waiting for health endpoint: " + url);
    }

    protected void runGatling(
            String simulationClass,
            String runDescription,
            String reportDirectoryName,
            String baseUrl,
            Map<String, String> gatlingProperties
    ) throws Exception {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = System.getProperty("java.class.path");
        Path reportsRoot = Path.of(System.getProperty("gatling.reportsDir", "benchmarks")).toAbsolutePath();
        Set<Path> directoriesBefore = listDirectories(reportsRoot);

        List<String> command = new ArrayList<>();
        command.add(javaExecutable);
        // Gatling writes its binary simulation log through reflective access to java.lang.
        command.add("--add-opens=java.base/java.lang=ALL-UNNAMED");
        // Netty (used by Gatling) relies on native access and sun.misc.Unsafe for its buffers.
        command.add("--enable-native-access=ALL-UNNAMED");
        command.add("--sun-misc-unsafe-memory-access=allow");
        command.add("-DbaseUrl=" + baseUrl);
        command.add("-Dgatling.http.ahc.requestTimeout=8000");
        for (Map.Entry<String, String> entry : gatlingProperties.entrySet()) {
            command.add("-D" + entry.getKey() + "=" + entry.getValue());
        }
        command.addAll(List.of(
                "-cp",
                classPath,
                "io.gatling.app.Gatling",
                "-s",
                simulationClass,
                "-rd",
                runDescription,
                "-rf",
                reportsRoot.toString()
        ));

        runProcess(command, true);

        Path generatedDirectory = findNewestDirectory(reportsRoot, directoriesBefore);
        Path targetDirectory = reportsRoot.resolve(reportDirectoryName);

        if (Files.exists(targetDirectory)) {
            deleteDirectoryRecursively(targetDirectory);
        }

        Files.move(generatedDirectory, targetDirectory, StandardCopyOption.REPLACE_EXISTING);
        System.out.println("[" + reportDirectoryName + "] Gatling report=" + targetDirectory.resolve("index.html"));
    }
    protected Map<String, String> baselineLoadProperties() {
        int atOnceUsers = intProperty("gatling.atOnceUsers", 40);
        int rampUsers = intProperty("gatling.rampUsers", 400);
        int rampSeconds = intProperty("gatling.rampSeconds", 30);
        int iterationsPerUser = intProperty("gatling.iterationsPerUser", 3);
        int pauseMinMillis = intProperty("gatling.pauseMinMillis", 20);
        int pauseMaxMillis = intProperty("gatling.pauseMaxMillis", 80);

        return buildLoadProperties(atOnceUsers, rampUsers, rampSeconds, iterationsPerUser, pauseMinMillis, pauseMaxMillis);
    }

    protected Map<String, String> stressLoadProperties() {
        int atOnceUsers = intProperty("gatling.atOnceUsers", 120);
        int rampUsers = intProperty("gatling.rampUsers", 1200);
        int rampSeconds = intProperty("gatling.rampSeconds", 40);
        int iterationsPerUser = intProperty("gatling.iterationsPerUser", 4);
        int pauseMinMillis = intProperty("gatling.pauseMinMillis", 20);
        int pauseMaxMillis = intProperty("gatling.pauseMaxMillis", 80);

        return buildLoadProperties(atOnceUsers, rampUsers, rampSeconds, iterationsPerUser, pauseMinMillis, pauseMaxMillis);
    }


    private Map<String, String> buildLoadProperties(
            int atOnceUsers,
            int rampUsers,
            int rampSeconds,
            int iterationsPerUser,
            int pauseMinMillis,
            int pauseMaxMillis
    ) {
        return Map.ofEntries(
                Map.entry("gatling.atOnceUsers", String.valueOf(atOnceUsers)),
                Map.entry("gatling.rampUsers", String.valueOf(rampUsers)),
                Map.entry("gatling.rampSeconds", String.valueOf(rampSeconds)),
                Map.entry("gatling.iterationsPerUser", String.valueOf(iterationsPerUser)),
                Map.entry("gatling.pauseMinMillis", String.valueOf(pauseMinMillis)),
                Map.entry("gatling.pauseMaxMillis", String.valueOf(pauseMaxMillis))
        );
    }

    private int intProperty(String key, int defaultValue) {
        return Integer.parseInt(System.getProperty(key, String.valueOf(defaultValue)));
    }

    private Set<Path> listDirectories(Path root) throws IOException {
        if (!Files.exists(root)) {
            return Set.of();
        }

        try (Stream<Path> stream = Files.list(root)) {
            return stream
                    .filter(Files::isDirectory)
                    .collect(Collectors.toCollection(HashSet::new));
        }
    }

    private Path findNewestDirectory(Path root, Set<Path> directoriesBefore) throws IOException {
        Set<Path> directoriesAfter = listDirectories(root);
        return directoriesAfter.stream()
                .filter(path -> !directoriesBefore.contains(path))
                .max(Comparator.comparing(this::lastModifiedTime))
                .orElseThrow(() -> new IOException("No new Gatling report directory found in " + root));
    }

    private java.nio.file.attribute.FileTime lastModifiedTime(Path path) {
        try {
            return Files.getLastModifiedTime(path);
        } catch (IOException e) {
            throw new RuntimeException("Could not read the last modified time of " + path, e);
        }
    }

    private void deleteDirectoryRecursively(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }

        try (Stream<Path> stream = Files.walk(directory)) {
            List<Path> paths = stream.sorted(Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }

    private void runProcess(List<String> command, boolean failOnError) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(Path.of("").toAbsolutePath().toFile())
                .redirectErrorStream(true);

        Process process = builder.start();
        String output = readAll(process);
        int exitCode = process.waitFor();

        if (exitCode != 0 && failOnError) {
            Assertions.fail("Command failed (" + String.join(" ", command) + "):\n" + output);
        }
    }

    private String readAll(Process process) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append(System.lineSeparator());
            }
        }
        return sb.toString();
    }
}
