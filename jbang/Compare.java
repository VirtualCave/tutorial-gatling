///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 26+
//SOURCES ../src/test/java/com/example/tutorialgatling/perf/ComparisonReportGenerator.java

import com.example.tutorialgatling.perf.ComparisonReportGenerator;

/**
 * Regenerates {@code benchmarks/comparison-baseline-stress.md} from the Gatling reports
 * already stored in {@code benchmarks/}, without running Maven or any load test.
 * <p>
 * Usage: {@code jbang compare [reportsDir] [outputFile]}
 */
public class Compare {

    public static void main(String[] args) throws Exception {
        String reportsDir = args.length > 0 ? args[0] : "benchmarks";
        String output = args.length > 1 ? args[1] : reportsDir + "/comparison-baseline-stress.md";
        ComparisonReportGenerator.main(new String[]{reportsDir, output});
    }
}
