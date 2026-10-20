///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 26+

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Renders every D2 diagram in {@code docs/diagrams} to an SVG in {@code docs/img}.
 * Requires the {@code d2} CLI on the PATH (https://d2lang.com).
 * <p>
 * Usage: {@code jbang diagrams}
 */
public class Diagrams {

    private static final Path SOURCE_DIR = Path.of("docs", "diagrams");
    private static final Path OUTPUT_DIR = Path.of("docs", "img");

    /** Shared style file imported by the other diagrams; it is not a diagram itself. */
    private static final String PALETTE_FILE = "palette.d2";

    public static void main(String[] args) throws Exception {
        Files.createDirectories(OUTPUT_DIR);
        List<Path> sources;
        try (Stream<Path> files = Files.list(SOURCE_DIR)) {
            sources = files
                    .filter(path -> path.toString().endsWith(".d2"))
                    .filter(path -> !path.getFileName().toString().equals(PALETTE_FILE))
                    .sorted()
                    .toList();
        }

        int failures = 0;
        for (Path source : sources) {
            String name = source.getFileName().toString().replaceFirst("\\.d2$", ".svg");
            Path target = OUTPUT_DIR.resolve(name).toAbsolutePath();
            // d2 resolves imports (palette.d2) relative to the working directory.
            Process process = new ProcessBuilder("d2", "--layout", "elk",
                    source.getFileName().toString(), target.toString())
                    .directory(SOURCE_DIR.toFile())
                    .inheritIO()
                    .start();
            if (process.waitFor() != 0) {
                failures++;
            }
        }
        System.out.printf("Rendered %d diagram(s), %d failure(s).%n", sources.size() - failures, failures);
        System.exit(failures == 0 ? 0 : 1);
    }
}
