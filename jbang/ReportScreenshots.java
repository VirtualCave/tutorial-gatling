///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 26+
//DEPS com.microsoft.playwright:playwright:1.63.0

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.ElementHandle;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.ColorScheme;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Captures screenshots of the Gatling HTML reports already stored in {@code benchmarks/}
 * so the tutorial can show what each section of a report looks like. No load test is run.
 * <p>
 * Uses the locally installed Microsoft Edge (or Chrome with {@code --channel chrome}),
 * so Playwright does not need to download its own browsers.
 * <p>
 * Usage: {@code jbang screenshots [--channel msedge|chrome]}
 */
public class ReportScreenshots {

    private static final Path REPORTS_DIR = Path.of("benchmarks");
    private static final Path OUTPUT_DIR = Path.of("docs", "img", "gatling");

    /** A screenshot of one report section; a null selector captures the top of the page. */
    record Shot(String report, String selector, String fileName) {
    }

    private static final List<Shot> SHOTS = List.of(
            new Shot("VirtualThreadsStressPerformance", null, "report-overview.png"),
            new Shot("VirtualThreadsStressPerformance", "#RangesContainerId", "report-ranges.png"),
            new Shot("VirtualThreadsStressPerformance", "#StatsContainerId", "report-stats.png"),
            new Shot("VirtualThreadsStressPerformance", "#MaxConcurrentUsersContainerId", "report-concurrent-users.png"),
            new Shot("VirtualThreadsStressPerformance", "#ResponseTimeDistributionContainerId", "report-distribution.png"),
            new Shot("ClassicStressPerformance", "#ResponseTimeContainerId", "report-percentiles-classic-stress.png"),
            new Shot("NativeVirtualThreadsStressPerformance", "#ResponseTimeContainerId", "report-percentiles-native-stress.png"),
            new Shot("VirtualThreadsStressPerformance", "#RequestsContainerId", "report-requests.png")
    );

    public static void main(String[] args) throws Exception {
        String channel = args.length == 2 && args[0].equals("--channel") ? args[1] : "msedge";
        Files.createDirectories(OUTPUT_DIR);

        Playwright.CreateOptions createOptions = new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1"));
        try (Playwright playwright = Playwright.create(createOptions);
             Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel(channel))) {

            Page page = browser.newPage(new Browser.NewPageOptions()
                    .setViewportSize(1400, 900)
                    .setColorScheme(ColorScheme.LIGHT));

            for (Shot shot : SHOTS) {
                Path report = REPORTS_DIR.resolve(shot.report()).resolve("index.html").toAbsolutePath();
                if (!Files.exists(report)) {
                    System.out.println("Skipping " + shot.fileName() + ": missing " + report);
                    continue;
                }
                page.navigate(report.toUri().toString());
                // Highcharts animates the charts on load; wait until the animation is over.
                page.waitForTimeout(2000);
                // Hide the run date so the screenshots do not depend on when the benchmark ran.
                page.evaluate("""
                        () => document.querySelectorAll('.simulation-information-item').forEach(item => {
                          const label = item.querySelector('.simulation-information-label');
                          if (label && label.textContent.trim().startsWith('Date')) item.remove();
                        })""");

                Path target = OUTPUT_DIR.resolve(shot.fileName());
                if (shot.selector() == null) {
                    page.screenshot(new Page.ScreenshotOptions().setPath(target));
                } else {
                    ElementHandle element = page.querySelector(shot.selector());
                    if (element == null) {
                        System.out.println("Skipping " + shot.fileName() + ": selector not found " + shot.selector());
                        continue;
                    }
                    element.scrollIntoViewIfNeeded();
                    element.screenshot(new ElementHandle.ScreenshotOptions().setPath(target));
                }
                System.out.println("Captured " + target);
            }
        }
    }
}
