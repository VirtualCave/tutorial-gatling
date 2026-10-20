package com.example.tutorialgatling.perf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Generates the baseline/stress comparison Markdown from Gatling reports.
 * <p>
 * Recent Gatling versions (3.16 included) no longer export the statistics as
 * {@code js/stats.json}; they are only rendered in the statistics table of {@code index.html}. This class reads
 * the "All Requests" row of that table and locates every column by its header label,
 * so it does not depend on the column order.
 */
public final class ComparisonReportGenerator {

    private record Stats(long total, long ok, long ko, long mean, long p95, long p99, double reqPerSec) {
        double koPercent() {
            return total == 0 ? 0.0 : (ko * 100.0) / total;
        }
    }

    private static final String REPORT_FILE = "index.html";

    /** Header cells of the statistics table, e.g. {@code <th id="col-10" ...><span>95th pct</span></th>}. */
    private static final Pattern HEADER_PATTERN =
            Pattern.compile("<th id=\"col-(\\d+)\"[^>]*>(.*?)</th>", Pattern.DOTALL);

    /** The aggregated "All Requests" row, identified by {@code <tr id="ROOT">}. */
    private static final Pattern ROOT_ROW_PATTERN =
            Pattern.compile("<tr id=\"ROOT\"\\s*>(.*?)</tr>", Pattern.DOTALL);

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");

    public static void main(String[] args) throws IOException {
        Path reportsRoot = args.length > 0 ? Path.of(args[0]) : Path.of("benchmarks");
        Path output = args.length > 1 ? Path.of(args[1]) : reportsRoot.resolve("comparison-baseline-stress.md");

        if (!Files.exists(reportsRoot)) {
            System.out.println("Comparison: reports directory does not exist: " + reportsRoot.toAbsolutePath());
            return;
        }

        Map<String, Stats> baseline = new LinkedHashMap<>();
        Map<String, Stats> stress = new LinkedHashMap<>();

        try (Stream<Path> dirs = Files.list(reportsRoot)) {
            dirs.filter(Files::isDirectory).forEach(dir -> {
                String name = dir.getFileName().toString();
                Path reportFile = dir.resolve(REPORT_FILE);
                if (!Files.exists(reportFile)) {
                    return;
                }
                try {
                    Stats stats = parseStats(Files.readString(reportFile));
                    if (name.contains("Baseline")) {
                        baseline.put(name, stats);
                    } else if (name.contains("Stress")) {
                        stress.put(name, stats);
                    }
                } catch (IOException | IllegalStateException e) {
                    // Skip directories with incomplete or unexpected artefacts.
                    System.out.println("Comparison: skipping " + name + " (" + e.getMessage() + ")");
                }
            });
        }

        String markdown = buildMarkdown(reportsRoot, baseline, stress);
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        Files.writeString(output, markdown);
        System.out.println("Comparison: generated " + output.toAbsolutePath());
    }

    private static Stats parseStats(String html) {
        Map<String, Integer> columns = new HashMap<>();
        Matcher header = HEADER_PATTERN.matcher(html);
        while (header.find()) {
            columns.put(stripTags(header.group(2)), Integer.parseInt(header.group(1)));
        }

        Matcher row = ROOT_ROW_PATTERN.matcher(html);
        if (!row.find()) {
            throw new IllegalStateException("'All Requests' row not found");
        }
        String rootRow = row.group(1);

        return new Stats(
                (long) cell(rootRow, columns, "Total"),
                (long) cell(rootRow, columns, "OK"),
                (long) cell(rootRow, columns, "KO"),
                (long) cell(rootRow, columns, "Mean"),
                (long) cell(rootRow, columns, "95th pct"),
                (long) cell(rootRow, columns, "99th pct"),
                cell(rootRow, columns, "Cnt/s"));
    }

    private static double cell(String row, Map<String, Integer> columns, String label) {
        Integer column = columns.get(label);
        if (column == null) {
            throw new IllegalStateException("column '" + label + "' not found");
        }
        Matcher matcher = Pattern.compile("class=\"[^\"]*\\bcol-" + column + "\">([^<]*)<").matcher(row);
        if (!matcher.find()) {
            throw new IllegalStateException("value for '" + label + "' not found");
        }
        String value = matcher.group(1).trim();
        return value.isEmpty() || value.equals("-") ? 0.0 : Double.parseDouble(value);
    }

    private static String stripTags(String html) {
        return HTML_TAG_PATTERN.matcher(html).replaceAll("").trim();
    }

    private static String buildMarkdown(Path reportsRoot, Map<String, Stats> baseline, Map<String, Stats> stress) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Performance comparison (baseline vs stress)\n\n");
        sb.append("Source: Gatling reports in `").append(reportsRoot.getFileName()).append("/*/index.html`.\n");
        sb.append("Generated: ").append(Instant.now()).append("\n\n");

        sb.append("## Baseline summary\n\n");
        sb.append("| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        appendRows(sb, baseline);

        sb.append("\n## Stress summary\n\n");
        sb.append("| Runtime | Total req | OK | KO | KO % | Mean (ms) | p95 (ms) | p99 (ms) | req/s total |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        appendRows(sb, stress);

        sb.append("\n## How to read it\n\n");
        sb.append("1. Baseline compares the steady behaviour of each runtime under the same load.\n");
        sb.append("2. Stress shows degradation under pressure: latency, KO and throughput are the reference.\n");
        sb.append("3. Base decisions on p95/p99 + KO, not only on mean latency.\n");

        return sb.toString();
    }

    private static void appendRows(StringBuilder sb, Map<String, Stats> data) {
        data.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    String runtime = normalizeRuntimeName(entry.getKey());
                    Stats s = entry.getValue();
                    sb.append(String.format(Locale.ROOT,
                            "| %s | %,d | %,d | %,d | %.2f%% | %,d | %,d | %,d | %.2f |\n",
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
