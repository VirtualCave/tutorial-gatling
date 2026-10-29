///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21+

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Renders the D2 diagrams in {@code docs/diagrams} to SVG files in {@code docs/img} and checks them.
 * Requires the {@code d2} CLI on the PATH (https://d2lang.com).
 * <p>
 * Files named {@code palette.d2} or starting with {@code _} are shared includes, not diagrams.
 * Only diagrams whose source (or a shared include) is newer than their SVG are rendered, in parallel,
 * each with a PNG preview in {@code target/diagram-previews}, printed as {@code Preview: <path>}: open those.
 * The labels of the diagrams rendered now are also checked for lines longer than 30 characters, which make wide
 * boxes; that is a warning, not a problem, because some labels cannot be broken.
 * Every diagram is then checked, rendered now or not:
 * <ul>
 *   <li>its SVG uses only the palette colours,</li>
 *   <li>its preview is not too wide to read once the README scales it down,</li>
 *   <li>its diamonds have an explicit fill (D2 otherwise fills them with navy and hides the label).</li>
 * </ul>
 * Exits with 1 if a diagram fails to render or a check fails, and when there is no {@code docs/diagrams} folder
 * or no {@code d2}.
 * <p>
 * Usage: {@code jbang diagrams [--all] [--no-preview]}
 */
public class Diagrams {

    private static final Path SOURCE_DIR = Path.of("docs", "diagrams");
    private static final Path OUTPUT_DIR = Path.of("docs", "img");
    private static final Path PREVIEW_DIR = Path.of("target", "diagram-previews");

    /** Shared style file imported by the other diagrams; it is not a diagram itself. */
    private static final String PALETTE_FILE = "palette.d2";

    /** The palette and files whose name starts with "_" are shared includes, not diagrams. */
    private static boolean isInclude(Path source) {
        String name = source.getFileName().toString();
        return name.equals(PALETTE_FILE) || name.startsWith("_");
    }

    private static final Set<String> PALETTE = Set.of("#0A1633", "#C2185B", "#FFFFFF");
    private static final Pattern HEX_COLOUR = Pattern.compile("#[0-9A-Fa-f]{6}\\b");
    private static final Pattern VIEW_BOX = Pattern.compile("viewBox=\"[-\\d.]+ [-\\d.]+ ([\\d.]+) [\\d.]+\"");

    /** Width in pixels above which a diagram becomes hard to read once the README scales it down. */
    private static final int MAX_PREVIEW_WIDTH = 2500;

    /** D2 renders PNG previews at twice the size of the SVG viewBox. */
    private static final int PNG_SCALE = 2;

    /** Characters per label line above which the node or edge label becomes a wide box. */
    private static final int MAX_LABEL_LINE = 30;

    /** Keys whose values are not labels; a statement with one of them in its path is not a label. */
    private static final Set<String> NOT_LABELS = Set.of("shape", "class", "classes", "style", "vars", "direction",
            "near", "icon", "link", "tooltip", "width", "height", "top", "left", "constraint", "grid-rows",
            "grid-columns", "grid-gap", "vertical-gap", "horizontal-gap", "source-arrowhead", "target-arrowhead");

    public static void main(String[] args) throws Exception {
        // preview paths can have accents: print them as UTF-8 whatever the console default is
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        boolean all = List.of(args).contains("--all");
        boolean preview = !List.of(args).contains("--no-preview");
        if (!Files.isDirectory(SOURCE_DIR)) {
            System.out.println("No " + SOURCE_DIR + " folder in " + Path.of("").toAbsolutePath()
                    + ": run jbang diagrams from the root of a repository with diagrams.");
            System.exit(1);
        }
        Files.createDirectories(OUTPUT_DIR);
        if (preview) {
            Files.createDirectories(PREVIEW_DIR);
        }

        List<Path> sources;
        List<Path> includes;
        try (Stream<Path> files = Files.list(SOURCE_DIR)) {
            List<Path> all2 = files.filter(path -> path.toString().endsWith(".d2")).sorted().toList();
            includes = all2.stream().filter(Diagrams::isInclude).toList();
            sources = all2.stream().filter(path -> !isInclude(path)).toList();
        }
        // A change to the palette or to any shared include re-renders every diagram.
        FileTime paletteTime = FileTime.fromMillis(0);
        for (Path include : includes) {
            FileTime time = Files.getLastModifiedTime(include);
            if (time.compareTo(paletteTime) > 0) {
                paletteTime = time;
            }
        }
        List<Path> stale = new ArrayList<>();
        for (Path source : sources) {
            Path svg = OUTPUT_DIR.resolve(svgName(source));
            if (all || !Files.exists(svg) || isNewer(source, svg) || paletteTime.compareTo(Files.getLastModifiedTime(svg)) > 0) {
                stale.add(source);
            }
        }

        if (!stale.isEmpty() && !d2Installed()) {
            System.out.println("d2 is not on the PATH: install it (https://d2lang.com), open a new terminal and run this again.");
            System.exit(1);
        }

        List<String> problems = Collections.synchronizedList(new ArrayList<>());
        List<Path> previews = Collections.synchronizedList(new ArrayList<>());
        try (ExecutorService executor = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors())) {
            List<Future<?>> tasks = new ArrayList<>();
            for (Path source : stale) {
                tasks.add(executor.submit((Callable<Void>) () -> {
                    render(source, preview, problems, previews);
                    return null;
                }));
            }
            for (Future<?> task : tasks) {
                task.get();
            }
        }
        for (Path source : sources) {
            checkDiamonds(source, problems);
            checkColours(source, problems);
            checkWidth(source, problems);
        }
        List<String> warnings = new ArrayList<>();
        for (Path source : stale) {
            checkLabels(source, warnings);
        }

        problems.stream().sorted().forEach(System.out::println);
        warnings.forEach(System.out::println);
        previews.stream().sorted().forEach(png -> System.out.println("Preview: " + png));
        System.out.printf(Locale.ROOT, "Rendered %d of %d diagram(s) (%d up to date), %d problem(s).%n",
                stale.size(), sources.size(), sources.size() - stale.size(), problems.size());
        System.exit(problems.isEmpty() ? 0 : 1);
    }

    private static void render(Path source, boolean preview, List<String> problems, List<Path> previews) throws Exception {
        String name = source.getFileName().toString();
        Path svg = OUTPUT_DIR.resolve(svgName(source)).toAbsolutePath();
        if (!d2(name, svg, problems)) {
            return;
        }
        if (preview) {
            Path png = PREVIEW_DIR.resolve(name.replaceFirst("\\.d2$", ".png")).toAbsolutePath();
            if (d2(name, png, problems)) {
                previews.add(png);
            }
        }
    }

    /** A warning per label with a line longer than MAX_LABEL_LINE; D2 writes line breaks as \n inside the label. */
    private static void checkLabels(Path source, List<String> warnings) throws IOException {
        for (Assignment assignment : assignments(Files.readString(source))) {
            if (!isLabel(assignment)) {
                continue;
            }
            int longest = 0;
            for (String line : assignment.value().split("\\\\n")) {
                String shown = line.replace("\\\"", "\"").strip();
                longest = Math.max(longest, shown.codePointCount(0, shown.length()));
            }
            if (longest > MAX_LABEL_LINE) {
                warnings.add(source.getFileName() + ":" + assignment.line() + ": label line of " + longest
                        + " chars; break it with \\n");
            }
        }
    }

    /**
     * Node, container and edge labels ({@code x: "..."}, {@code x.label: "..."}, {@code a -> b: "..."});
     * not styles, classes, variables, keywords, globs, imports or block strings ({@code |md ...|}).
     */
    private static boolean isLabel(Assignment assignment) {
        String value = assignment.value();
        if (value.isEmpty() || value.startsWith("|") || value.startsWith("@") || value.equals("null")
                || assignment.path().contains("*")) {
            return false;
        }
        return Stream.of(assignment.path().split("\\.")).map(String::strip).noneMatch(NOT_LABELS::contains);
    }

    private static boolean d2Installed() throws InterruptedException {
        try {
            Process process = new ProcessBuilder("d2", "--version").redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** Reads the width from the SVG, which exists whether or not the diagram was rendered on this run. */
    private static void checkWidth(Path source, List<String> problems) throws IOException {
        Path svg = OUTPUT_DIR.resolve(svgName(source));
        if (!Files.exists(svg)) {
            return;
        }
        Matcher m = VIEW_BOX.matcher(Files.readString(svg));
        if (!m.find()) {
            problems.add(source.getFileName() + ": SVG without viewBox; cannot check its width");
            return;
        }
        long width = Math.round(Double.parseDouble(m.group(1)) * PNG_SCALE);
        if (width > MAX_PREVIEW_WIDTH) {
            problems.add(source.getFileName() + ": preview is " + width + " px wide; use direction: down or split it");
        }
    }

    private static void checkColours(Path source, List<String> problems) throws IOException {
        Path svg = OUTPUT_DIR.resolve(svgName(source));
        if (!Files.exists(svg)) {
            return;
        }
        Set<String> foreign = new TreeSet<>();
        Matcher m = HEX_COLOUR.matcher(Files.readString(svg));
        while (m.find()) {
            String colour = m.group().toUpperCase(Locale.ROOT);
            if (!PALETTE.contains(colour)) {
                foreign.add(colour);
            }
        }
        if (!foreign.isEmpty()) {
            problems.add(source.getFileName() + ": colours outside the palette " + foreign);
        }
    }

    /** Runs d2 from the source directory, because d2 resolves imports (palette.d2) relative to it. */
    private static boolean d2(String source, Path target, List<String> problems) throws Exception {
        Process process = new ProcessBuilder("d2", "--layout", "elk", source, target.toString())
                .directory(SOURCE_DIR.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            problems.add(source + ": d2 failed: " + output.strip());
            return false;
        }
        return true;
    }

    /**
     * Every diamond needs class: accent or its own style.fill, or D2 fills it with navy.
     * Globs such as {@code **.style.fill} do not count: they do not fix diamonds.
     */
    private static void checkDiamonds(Path source, List<String> problems) throws IOException {
        List<Assignment> assignments = assignments(Files.readString(source));
        for (Assignment shape : assignments) {
            if (!shape.path().endsWith(".shape") || !shape.value().equals("diamond")) {
                continue;
            }
            String node = shape.path().substring(0, shape.path().length() - ".shape".length());
            boolean filled = assignments.stream().anyMatch(a ->
                    a.path().equals(node + ".style.fill")
                            || a.path().equals(node + ".class") && List.of(a.value().split("[\\[\\],\\s]+")).contains("accent"));
            if (!filled) {
                problems.add(source.getFileName() + ":" + shape.line() + ": diamond without fill; add style.fill: \"#FFFFFF\"");
            }
        }
    }

    /** A {@code key: value} statement with its full path, e.g. {@code q.style.fill} for a fill inside q's block. */
    record Assignment(String path, String value, int line) {
    }

    /**
     * Flattens a D2 source into its key-value statements, resolving nested blocks into dotted paths.
     * Strings and comments are skipped; a statement ends at a line break, a semicolon or a closing brace.
     */
    static List<Assignment> assignments(String text) {
        List<Assignment> result = new ArrayList<>();
        List<String> scope = new ArrayList<>();
        StringBuilder statement = new StringBuilder();
        int line = 1;
        int statementLine = 1;
        boolean inString = false;
        boolean inComment = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inComment && c != '\n') {
                continue;
            }
            inComment = false;
            if (inString) {
                statement.append(c);
                if (c == '\\' && i + 1 < text.length()) {
                    statement.append(text.charAt(++i));
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (statement.isEmpty() && !Character.isWhitespace(c)) {
                statementLine = line;
            }
            switch (c) {
                case '"' -> {
                    inString = true;
                    statement.append(c);
                }
                case '#' -> inComment = true;
                case '{' -> {
                    String key = splitKeyValue(statement.toString())[0];
                    // "x: label {...}" also sets x's label: keep it before the block opens
                    addAssignment(result, scope, statement, statementLine);
                    scope.add(key);
                }
                case '}' -> {
                    addAssignment(result, scope, statement, statementLine);
                    if (!scope.isEmpty()) {
                        scope.removeLast();
                    }
                }
                case '\n', ';' -> addAssignment(result, scope, statement, statementLine);
                default -> {
                    // indentation is not part of the statement, so an indented statement gets its own line number
                    if (!statement.isEmpty() || !Character.isWhitespace(c)) {
                        statement.append(c);
                    }
                }
            }
            if (c == '\n') {
                line++;
            }
        }
        addAssignment(result, scope, statement, statementLine);
        return result;
    }

    private static void addAssignment(List<Assignment> result, List<String> scope, StringBuilder statement, int line) {
        String text = statement.toString().strip();
        statement.setLength(0);
        String[] keyValue = splitKeyValue(text);
        if (text.isEmpty() || text.startsWith("...") || keyValue.length < 2 || keyValue[1].isEmpty()) {
            return;
        }
        List<String> path = new ArrayList<>(scope);
        path.add(keyValue[0]);
        result.add(new Assignment(String.join(".", path), unquote(keyValue[1]), line));
    }

    /** Splits at the first colon outside quotes: {@code [key]} or {@code [key, value]}. */
    private static String[] splitKeyValue(String statement) {
        boolean quoted = false;
        for (int i = 0; i < statement.length(); i++) {
            char c = statement.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == ':' && !quoted) {
                return new String[] {unquote(statement.substring(0, i)), statement.substring(i + 1).strip()};
            }
        }
        return new String[] {unquote(statement)};
    }

    private static String unquote(String value) {
        String stripped = value.strip();
        return stripped.length() >= 2 && stripped.startsWith("\"") && stripped.endsWith("\"")
                ? stripped.substring(1, stripped.length() - 1)
                : stripped;
    }

    private static boolean isNewer(Path a, Path b) throws IOException {
        return Files.getLastModifiedTime(a).compareTo(Files.getLastModifiedTime(b)) > 0;
    }

    private static String svgName(Path source) {
        return source.getFileName().toString().replaceFirst("\\.d2$", ".svg");
    }
}
