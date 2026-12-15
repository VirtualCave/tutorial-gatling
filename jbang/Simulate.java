///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 27+
//DEPS io.gatling:gatling-core-java:3.16.1
//DEPS io.gatling:gatling-http-java:3.16.1
//DEPS io.gatling:gatling-app:3.16.1
//DEPS io.gatling.highcharts:gatling-charts-highcharts:3.16.1
//DEPS info.picocli:picocli:4.7.7
//JAVA_OPTIONS --add-opens=java.base/java.lang=ALL-UNNAMED --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow
//FILES logback.xml=logback-simulate.xml
//SOURCES ../src/test/java/com/example/tutorialgatling/load/CrudSimulation.java

import io.gatling.app.Gatling$;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * Runs {@code CrudSimulation} against an already running application, without Maven
 * or the Docker orchestration of the *PerformanceIT tests.
 * <p>
 * Examples:
 * <pre>
 *   jbang simulate --profile smoke
 *   jbang simulate --url http://localhost:8081 --profile stress
 *   jbang simulate --profile baseline --ramp-users 800
 *   jbang simulate --url http://localhost:8082 --profile chimes --peak-users 1500
 * </pre>
 */
@Command(name = "simulate", mixinStandardHelpOptions = true,
        description = "Runs the CRUD Gatling simulation against a running application.")
public class Simulate implements Callable<Integer> {

    /**
     * Load profiles; baseline and stress match the defaults used by AbstractPerformanceIT.
     * chimes is a spike test shaped like the New Year's Eve chimes: twelve bursts of
     * chimeUsers, three seconds apart, then a midnight peak of peakUsers in ten seconds.
     */
    enum Profile {
        smoke(5, 20, 5, 1, 0, 0, 0),
        baseline(40, 400, 30, 3, 0, 0, 0),
        stress(120, 1200, 40, 4, 0, 0, 0),
        chimes(0, 0, 0, 2, 12, 20, 1000);

        final int atOnceUsers;
        final int rampUsers;
        final int rampSeconds;
        final int iterationsPerUser;
        final int chimeCount;
        final int chimeUsers;
        final int peakUsers;

        Profile(int atOnceUsers, int rampUsers, int rampSeconds, int iterationsPerUser,
                int chimeCount, int chimeUsers, int peakUsers) {
            this.atOnceUsers = atOnceUsers;
            this.rampUsers = rampUsers;
            this.rampSeconds = rampSeconds;
            this.iterationsPerUser = iterationsPerUser;
            this.chimeCount = chimeCount;
            this.chimeUsers = chimeUsers;
            this.peakUsers = peakUsers;
        }
    }

    @Option(names = "--url", defaultValue = "http://localhost:8080",
            description = "Base URL of the application (default: ${DEFAULT-VALUE}).")
    String url;

    @Option(names = "--profile", defaultValue = "smoke",
            description = "Load profile: ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    Profile profile;

    @Option(names = "--at-once-users", description = "Overrides the users injected at once.")
    Integer atOnceUsers;

    @Option(names = "--ramp-users", description = "Overrides the users injected during the ramp.")
    Integer rampUsers;

    @Option(names = "--ramp-seconds", description = "Overrides the ramp duration in seconds.")
    Integer rampSeconds;

    @Option(names = "--iterations", description = "Overrides the CRUD iterations per user.")
    Integer iterationsPerUser;

    @Option(names = "--chime-users", description = "Overrides the users injected on each chime (chimes profile).")
    Integer chimeUsers;

    @Option(names = "--peak-users", description = "Overrides the users of the midnight peak (chimes profile).")
    Integer peakUsers;

    @Option(names = "--results", defaultValue = "target/gatling-jbang",
            description = "Folder where the HTML report is written (default: ${DEFAULT-VALUE}).")
    Path resultsFolder;

    @Override
    public Integer call() {
        // CrudSimulation reads its parameters from system properties when it is instantiated.
        System.setProperty("baseUrl", url);
        System.setProperty("gatling.atOnceUsers", String.valueOf(valueOr(atOnceUsers, profile.atOnceUsers)));
        System.setProperty("gatling.rampUsers", String.valueOf(valueOr(rampUsers, profile.rampUsers)));
        System.setProperty("gatling.rampSeconds", String.valueOf(valueOr(rampSeconds, profile.rampSeconds)));
        System.setProperty("gatling.iterationsPerUser", String.valueOf(valueOr(iterationsPerUser, profile.iterationsPerUser)));
        System.setProperty("gatling.chimes", String.valueOf(profile.chimeCount));
        System.setProperty("gatling.chimeUsers", String.valueOf(valueOr(chimeUsers, profile.chimeUsers)));
        System.setProperty("gatling.peakUsers", String.valueOf(valueOr(peakUsers, profile.peakUsers)));

        return Gatling$.MODULE$.fromArgs(new String[]{
                "-s", "com.example.tutorialgatling.load.CrudSimulation",
                "-rd", "jbang-" + profile,
                "-rf", resultsFolder.toAbsolutePath().toString()
        });
    }

    private static int valueOr(Integer override, int defaultValue) {
        return override != null ? override : defaultValue;
    }

    public static void main(String[] args) {
        System.exit(new CommandLine(new Simulate()).setCaseInsensitiveEnumValuesAllowed(true).execute(args));
    }
}
