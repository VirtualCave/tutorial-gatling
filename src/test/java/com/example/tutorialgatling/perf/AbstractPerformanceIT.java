package com.example.tutorialgatling.perf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assertions;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

abstract class AbstractPerformanceIT {

    private static final Duration HEALTH_TIMEOUT = Duration.ofMinutes(4);
    private static final String DEFAULT_JAEGER_URL = "http://localhost:16686";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    protected void composeUp(String... services) throws Exception {
        List<String> command = new ArrayList<>(List.of("docker", "compose", "up", "-d", "--build"));
        command.addAll(List.of(services));
        runProcess(command, true);
    }

    protected void composeDownAll() {
        try {
            runProcess(List.of("docker", "compose", "down", "--remove-orphans"), false);
        } catch (Exception ignored) {
            // Limpieza best-effort.
        }
    }

    protected void waitForHealth(String url) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        Instant deadline = Instant.now().plus(HEALTH_TIMEOUT);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();

        while (Instant.now().isBefore(deadline)) {
            try {
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200 && response.body().contains("UP")) {
                    return;
                }
            } catch (Exception ignored) {
                // El servicio aún no está listo.
            }
            Thread.sleep(2000);
        }

        Assertions.fail("Timeout esperando health endpoint: " + url);
    }

    protected void runGatling(
            String simulationClass,
            String runDescription,
            String reportDirectoryName,
            String baseUrl,
            Map<String, String> gatlingProperties,
            String jaegerServiceName
    ) throws Exception {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = System.getProperty("java.class.path");
        Path reportsRoot = Path.of("target", "gatling").toAbsolutePath();
        Set<Path> directoriesBefore = listDirectories(reportsRoot);

        List<String> command = new ArrayList<>();
        command.add(javaExecutable);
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

        GatlingSummary summary = parseGatlingSummary(targetDirectory);
        System.out.println("[" + reportDirectoryName + "] Gatling total=" + summary.totalRequests
                + ", ok=" + summary.okRequests + ", ko=" + summary.koRequests);

        Integer traceCount = null;
        if (jaegerServiceName != null && !jaegerServiceName.isBlank()) {
            traceCount = fetchJaegerTraceCount(jaegerServiceName);
            System.out.println("[" + reportDirectoryName + "] Jaeger traces(" + jaegerServiceName + ")=" + traceCount);
        }

        writeDetailedSummary(targetDirectory, summary, traceCount);
        System.out.println("[" + reportDirectoryName + "] KPI summary=" + targetDirectory.resolve("kpi-summary.md"));
    }

    protected Map<String, String> baselineLoadProperties() {
        // Baseline estable: comparativa reproducible sin saturar entorno.
        int atOnceUsers       = intProperty("gatling.atOnceUsers", 40);
        int rampUsers         = intProperty("gatling.rampUsers", 400);
        int rampSeconds       = intProperty("gatling.rampSeconds", 30);
        int iterationsPerUser = intProperty("gatling.iterationsPerUser", 3);
        int pauseMinMillis    = intProperty("gatling.pauseMinMillis", 20);
        int pauseMaxMillis    = intProperty("gatling.pauseMaxMillis", 80);

        return buildLoadProperties(atOnceUsers, rampUsers, rampSeconds, iterationsPerUser, pauseMinMillis, pauseMaxMillis);
    }

    protected Map<String, String> stressLoadProperties() {
        // Stress: empuja límites para detectar punto de quiebre y KO por saturación.
        int atOnceUsers       = intProperty("gatling.atOnceUsers", 120);
        int rampUsers         = intProperty("gatling.rampUsers", 1200);
        int rampSeconds       = intProperty("gatling.rampSeconds", 40);
        int iterationsPerUser = intProperty("gatling.iterationsPerUser", 4);
        int pauseMinMillis    = intProperty("gatling.pauseMinMillis", 20);
        int pauseMaxMillis    = intProperty("gatling.pauseMaxMillis", 80);

        return buildLoadProperties(atOnceUsers, rampUsers, rampSeconds, iterationsPerUser, pauseMinMillis, pauseMaxMillis);
    }

    protected Map<String, String> heavyLoadProperties() {
        // Alias por compatibilidad con código previo.
        return baselineLoadProperties();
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

    private GatlingSummary parseGatlingSummary(Path reportDirectory) throws Exception {
        Path statsFile = reportDirectory.resolve("js").resolve("global_stats.json");
        if (!Files.exists(statsFile)) {
            throw new IOException("No existe global_stats.json en " + reportDirectory);
        }

        JsonNode root = OBJECT_MAPPER.readTree(statsFile.toFile());
        JsonNode requestBlock = root.path("numberOfRequests");
        int total = requestBlock.path("total").asInt();
        int ok = requestBlock.path("ok").asInt();
        int ko = requestBlock.path("ko").asInt();

        return new GatlingSummary(total, ok, ko);
    }

    private void writeDetailedSummary(Path reportDirectory, GatlingSummary overallSummary, Integer traceCount) throws Exception {
        Path statsFile = reportDirectory.resolve("js").resolve("stats.json");
        if (!Files.exists(statsFile)) {
            return;
        }

        JsonNode root = OBJECT_MAPPER.readTree(statsFile.toFile());
        JsonNode overallStats = root.path("stats");
        List<RequestKpi> requests = collectRequestKpis(root.path("contents"));
        Map<String, Long> errorCounts = collectErrorCounts(reportDirectory.resolve("simulation.log"));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("generatedAt", Instant.now().toString());
        summary.put("reportDirectory", reportDirectory.getFileName().toString());
        summary.put("overall", buildOverallSummary(overallStats, overallSummary, traceCount));
        summary.put("requests", requests.stream().map(this::toSummaryMap).toList());
        summary.put("topErrors", errorCounts.entrySet().stream().map(entry -> Map.of(
                "message", entry.getKey(),
                "count", entry.getValue()
        )).toList());

        OBJECT_MAPPER.writerWithDefaultPrettyPrinter().writeValue(reportDirectory.resolve("kpi-summary.json").toFile(), summary);
        Files.writeString(reportDirectory.resolve("kpi-summary.md"), buildMarkdownSummary(reportDirectory, overallStats, overallSummary, traceCount, requests, errorCounts), StandardCharsets.UTF_8);
    }

    private int fetchJaegerTraceCount(String serviceName) throws Exception {
        String encodedService = URLEncoder.encode(serviceName, StandardCharsets.UTF_8);
        String url = DEFAULT_JAEGER_URL + "/api/traces?service=" + encodedService + "&limit=200";

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Jaeger respondió " + response.statusCode() + " para " + url);
        }

        Matcher matcher = Pattern.compile("\\\"traceID\\\"").matcher(response.body());
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private List<RequestKpi> collectRequestKpis(JsonNode contentsNode) {
        List<RequestKpi> requests = new ArrayList<>();
        contentsNode.fields().forEachRemaining(entry -> {
            JsonNode stats = entry.getValue().path("stats");
            requests.add(new RequestKpi(
                    stats.path("name").asText(entry.getKey()),
                    metricInt(stats, "numberOfRequests", "total"),
                    metricInt(stats, "numberOfRequests", "ok"),
                    metricInt(stats, "numberOfRequests", "ko"),
                    metricInt(stats, "meanResponseTime", "total"),
                    metricInt(stats, "percentiles1", "total"),
                    metricInt(stats, "percentiles2", "total"),
                    metricInt(stats, "percentiles3", "total"),
                    metricInt(stats, "percentiles4", "total"),
                    metricInt(stats, "maxResponseTime", "total"),
                    metricDouble(stats, "meanNumberOfRequestsPerSecond", "total")
            ));
        });
        requests.sort(Comparator.comparing(RequestKpi::name));
        return requests;
    }

    private Map<String, Long> collectErrorCounts(Path simulationLog) throws IOException {
        if (!Files.exists(simulationLog)) {
            return Map.of();
        }

        Map<String, Long> counts = new TreeMap<>();
        try (Stream<String> lines = Files.lines(simulationLog, StandardCharsets.UTF_8)) {
            lines.filter(line -> line.startsWith("REQUEST") && line.contains("\tKO\t"))
                    .forEach(line -> {
                        String[] parts = line.split("\t");
                        String error = parts.length > 0 ? parts[parts.length - 1] : "unknown";
                        counts.merge(error, 1L, Long::sum);
                    });
        }

        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (left, right) -> left,
                        LinkedHashMap::new
                ));
    }

    private Map<String, Object> buildOverallSummary(JsonNode overallStats, GatlingSummary overallSummary, Integer traceCount) {
        Map<String, Object> overall = new LinkedHashMap<>();
        overall.put("totalRequests", overallSummary.totalRequests);
        overall.put("okRequests", overallSummary.okRequests);
        overall.put("koRequests", overallSummary.koRequests);
        overall.put("failedPercent", percentage(overallSummary.koRequests, overallSummary.totalRequests));
        overall.put("meanResponseTimeMs", metricInt(overallStats, "meanResponseTime", "total"));
        overall.put("p50Ms", metricInt(overallStats, "percentiles1", "total"));
        overall.put("p75Ms", metricInt(overallStats, "percentiles2", "total"));
        overall.put("p95Ms", metricInt(overallStats, "percentiles3", "total"));
        overall.put("p99Ms", metricInt(overallStats, "percentiles4", "total"));
        overall.put("maxResponseTimeMs", metricInt(overallStats, "maxResponseTime", "total"));
        overall.put("requestsPerSecond", metricDouble(overallStats, "meanNumberOfRequestsPerSecond", "total"));
        overall.put("jaegerTraceCount", traceCount);
        return overall;
    }

    private Map<String, Object> toSummaryMap(RequestKpi request) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", request.name());
        map.put("totalRequests", request.totalRequests());
        map.put("okRequests", request.okRequests());
        map.put("koRequests", request.koRequests());
        map.put("meanResponseTimeMs", request.meanResponseTimeMs());
        map.put("p50Ms", request.p50Ms());
        map.put("p75Ms", request.p75Ms());
        map.put("p95Ms", request.p95Ms());
        map.put("p99Ms", request.p99Ms());
        map.put("maxResponseTimeMs", request.maxResponseTimeMs());
        map.put("requestsPerSecond", request.requestsPerSecond());
        return map;
    }

    private String buildMarkdownSummary(
            Path reportDirectory,
            JsonNode overallStats,
            GatlingSummary overallSummary,
            Integer traceCount,
            List<RequestKpi> requests,
            Map<String, Long> errorCounts
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Gatling KPI summary\n\n");
        sb.append("Report: `").append(reportDirectory.getFileName()).append("`  \n");
        sb.append("Generado: `").append(Instant.now()).append("`\n\n");

        sb.append("## Global\n\n");
        sb.append("- Total requests: **").append(overallSummary.totalRequests).append("**\n");
        sb.append("- OK requests: **").append(overallSummary.okRequests).append("**\n");
        sb.append("- KO requests: **").append(overallSummary.koRequests).append("**\n");
        sb.append("- Failed %: **").append(String.format(java.util.Locale.US, "%.2f", percentage(overallSummary.koRequests, overallSummary.totalRequests))).append("%**\n");
        sb.append("- Mean response time: **").append(metricInt(overallStats, "meanResponseTime", "total")).append(" ms**\n");
        sb.append("- p50 / p75 / p95 / p99: **")
                .append(metricInt(overallStats, "percentiles1", "total")).append(" / ")
                .append(metricInt(overallStats, "percentiles2", "total")).append(" / ")
                .append(metricInt(overallStats, "percentiles3", "total")).append(" / ")
                .append(metricInt(overallStats, "percentiles4", "total")).append(" ms**\n");
        sb.append("- Max response time: **").append(metricInt(overallStats, "maxResponseTime", "total")).append(" ms**\n");
        sb.append("- Requests/s: **").append(String.format(java.util.Locale.US, "%.2f", metricDouble(overallStats, "meanNumberOfRequestsPerSecond", "total"))).append("**\n");
        if (traceCount != null) {
            sb.append("- Jaeger traces: **").append(traceCount).append("**\n");
        }

        sb.append("\n## Requests\n\n");
        sb.append("| Request | Total | OK | KO | Mean ms | p50 | p75 | p95 | p99 | Max | Req/s |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        for (RequestKpi request : requests) {
            sb.append("|").append(request.name()).append("|")
                    .append(request.totalRequests()).append("|")
                    .append(request.okRequests()).append("|")
                    .append(request.koRequests()).append("|")
                    .append(request.meanResponseTimeMs()).append("|")
                    .append(request.p50Ms()).append("|")
                    .append(request.p75Ms()).append("|")
                    .append(request.p95Ms()).append("|")
                    .append(request.p99Ms()).append("|")
                    .append(request.maxResponseTimeMs()).append("|")
                    .append(String.format(java.util.Locale.US, "%.2f", request.requestsPerSecond())).append("|\n");
        }

        sb.append("\n## Top errores\n\n");
        if (errorCounts.isEmpty()) {
            sb.append("Sin errores registrados en `simulation.log`.\n");
        } else {
            sb.append("| Count | Error |\n");
            sb.append("|---:|---|\n");
            errorCounts.forEach((message, count) -> sb.append("|").append(count).append("|").append(message).append("|\n"));
        }

        return sb.toString();
    }

    private int metricInt(JsonNode stats, String metric, String kind) {
        return stats.path(metric).path(kind).asInt();
    }

    private double metricDouble(JsonNode stats, String metric, String kind) {
        return stats.path(metric).path(kind).asDouble();
    }

    private double percentage(long count, long total) {
        if (total == 0L) {
            return 0D;
        }
        return (count * 100D) / total;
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
                .orElseThrow(() -> new IOException("No se encontró ningún directorio nuevo de Gatling en " + root));
    }

    private java.nio.file.attribute.FileTime lastModifiedTime(Path path) {
        try {
            return Files.getLastModifiedTime(path);
        } catch (IOException e) {
            throw new RuntimeException("No se pudo leer la fecha de modificación de " + path, e);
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
            Assertions.fail("Comando falló (" + String.join(" ", command) + "):\n" + output);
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


    private static final class GatlingSummary {
        final int totalRequests;
        final int okRequests;
        final int koRequests;

        GatlingSummary(int totalRequests, int okRequests, int koRequests) {
            this.totalRequests = totalRequests;
            this.okRequests = okRequests;
            this.koRequests = koRequests;
        }
    }

    private record RequestKpi(
            String name,
            int totalRequests,
            int okRequests,
            int koRequests,
            int meanResponseTimeMs,
            int p50Ms,
            int p75Ms,
            int p95Ms,
            int p99Ms,
            int maxResponseTimeMs,
            double requestsPerSecond
    ) {
    }
}
