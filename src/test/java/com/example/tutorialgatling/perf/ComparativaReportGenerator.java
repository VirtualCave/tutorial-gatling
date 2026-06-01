package com.example.tutorialgatling.perf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Genera el markdown comparativo baseline/stress a partir de reportes Gatling.
 */
public final class ComparativaReportGenerator {

    private record Stats(long total, long ok, long ko, long mean, long p95, long p99, double reqPerSec) {
        double koPercent() {
            return total == 0 ? 0.0 : (ko * 100.0) / total;
        }
    }

    private static final Pattern TOTAL_PATTERN = Pattern.compile("\\\"total\\\"\\s*:\\s*(\\d+)");
    private static final Pattern OK_PATTERN = Pattern.compile("\\\"ok\\\"\\s*:\\s*(\\d+)");
    private static final Pattern KO_PATTERN = Pattern.compile("\\\"ko\\\"\\s*:\\s*(\\d+)");
    private static final Pattern MEAN_PATTERN = Pattern.compile("\\\"meanResponseTime\\\"\\s*:\\s*\\{[^}]*\\\"total\\\"\\s*:\\s*(\\d+)", Pattern.DOTALL);
    private static final Pattern P95_PATTERN = Pattern.compile("\\\"percentiles2\\\"\\s*:\\s*\\{[^}]*\\\"total\\\"\\s*:\\s*(\\d+)", Pattern.DOTALL);
    private static final Pattern P99_PATTERN = Pattern.compile("\\\"percentiles3\\\"\\s*:\\s*\\{[^}]*\\\"total\\\"\\s*:\\s*(\\d+)", Pattern.DOTALL);
    private static final Pattern REQ_PATTERN = Pattern.compile("\\\"meanNumberOfRequestsPerSecond\\\"\\s*:\\s*\\{[^}]*\\\"total\\\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)", Pattern.DOTALL);

    public static void main(String[] args) throws IOException {
        Path reportsRoot = args.length > 0 ? Path.of(args[0]) : Path.of("benchmarks");
        Path output = args.length > 1 ? Path.of(args[1]) : reportsRoot.resolve("comparativa-baseline-stress.md");

        if (!Files.exists(reportsRoot)) {
            System.out.println("Comparativa: no existe directorio de reportes " + reportsRoot.toAbsolutePath());
            return;
        }

        Map<String, Stats> baseline = new LinkedHashMap<>();
        Map<String, Stats> stress = new LinkedHashMap<>();

        try (Stream<Path> dirs = Files.list(reportsRoot)) {
            dirs.filter(Files::isDirectory).forEach(dir -> {
                String name = dir.getFileName().toString();
                Path statsFile = dir.resolve("js").resolve("stats.json");
                if (!Files.exists(statsFile)) {
                    return;
                }
                try {
                    String json = Files.readString(statsFile);
                    Stats stats = parseStats(json);
                    if (name.contains("Baseline")) {
                        baseline.put(name, stats);
                    } else if (name.contains("Stress")) {
                        stress.put(name, stats);
                    }
                } catch (IOException ignored) {
                    // Ignora directorios con artefactos incompletos.
                }
            });
        }

        String markdown = buildMarkdown(reportsRoot, baseline, stress);
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        Files.writeString(output, markdown);
        System.out.println("Comparativa: generado " + output.toAbsolutePath());
    }

    private static Stats parseStats(String json) {
        long total = firstLong(TOTAL_PATTERN, json);
        long ok = firstLong(OK_PATTERN, json);
        long ko = firstLong(KO_PATTERN, json);
        long mean = firstLong(MEAN_PATTERN, json);
        long p95 = firstLong(P95_PATTERN, json);
        long p99 = firstLong(P99_PATTERN, json);
        double reqPerSec = firstDouble(REQ_PATTERN, json);
        return new Stats(total, ok, ko, mean, p95, p99, reqPerSec);
    }

    private static long firstLong(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            return Long.parseLong(matcher.group(1));
        }
        return 0;
    }

    private static double firstDouble(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            return Double.parseDouble(matcher.group(1));
        }
        return 0.0;
    }

    private static String buildMarkdown(Path reportsRoot, Map<String, Stats> baseline, Map<String, Stats> stress) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Comparativa de rendimiento (Baseline vs Stress)\n\n");
        sb.append("Fuente: informes Gatling en `").append(reportsRoot.toString().replace("\\", "/")).append("/*/js/stats.json`.\n");
        sb.append("Generado: ").append(Instant.now()).append("\n\n");

        sb.append("## Resumen baseline\n\n");
        sb.append("| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        appendRows(sb, baseline);

        sb.append("\n## Resumen stress\n\n");
        sb.append("| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s total |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        appendRows(sb, stress);

        sb.append("\n## Conclusiones finales\n\n");
        sb.append("1. Baseline compara el comportamiento estable de cada runtime con misma carga.\n");
        sb.append("2. Stress muestra degradación bajo presión: latencia, KO y throughput son la referencia.\n");
        sb.append("3. Prioriza decisiones con p95/p99 + KO, no solo con la media de latencia.\n");

        return sb.toString();
    }

    private static void appendRows(StringBuilder sb, Map<String, Stats> data) {
        data.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    String runtime = normalizeRuntimeName(entry.getKey());
                    Stats s = entry.getValue();
                    sb.append(String.format(
                            "| %s | %,d | %,d | %,d | %.2f%% | %,d | %,d | %,d | %.2f |%n",
                            runtime, s.total, s.ok, s.ko, s.koPercent(), s.mean, s.p95, s.p99, s.reqPerSec
                    ));
                });
    }

    private static String normalizeRuntimeName(String testFolder) {
        if (testFolder.contains("NativeVirtualThreads")) {
            return "Native + Virtual Threads";
        }
        if (testFolder.contains("VirtualThreads")) {
            return "JVM + Virtual Threads";
        }
        if (testFolder.contains("Classic")) {
            return "Classic JVM";
        }
        return testFolder;
    }
}
