///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21+
//DEPS com.microsoft.playwright:playwright:1.63.0
//DEPS com.google.code.gson:gson:2.14.0

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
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
 * Captures screenshots of web reports or UIs described in {@code docs/screenshots.json}.
 * <p>
 * Uses the locally installed Microsoft Edge by default (or Chrome with {@code --channel chrome}),
 * so Playwright does not need to download its own browsers.
 * <p>
 * Usage: {@code jbang screenshots [--config docs/screenshots.json] [--channel msedge|chrome]}
 */
public class Screenshots {

    record Viewport(int width, int height) {
    }

    /**
     * One capture: a page (local file or URL), optional steps to run before capturing (log in, click a tab,
     * type a query), an optional CSS selector and elements to hide.
     */
    record Shot(String page, List<Step> steps, String selector, String file, List<String> hide) {
    }

    /**
     * One interaction, run in order before the capture. Exactly one action field is set:
     * {@code goto} (URL, e.g. after logging in), {@code fill} (selector, with {@code value}), {@code click}
     * (selector), {@code type} (text typed into the focused element), {@code press} (key such as
     * "Control+A"), {@code waitFor} (selector) or {@code waitMillis}.
     */
    record Step(@SerializedName("goto") String navigate, String fill, String value, String click, String type,
                String press, String waitFor, Integer waitMillis) {
    }

    record Config(String outputDir, Viewport viewport, Integer waitMillis, List<Shot> shots) {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> options = parseOptions(args);
        Path configFile = Path.of(options.getOrDefault("--config", "docs/screenshots.json"));
        String channel = options.getOrDefault("--channel", "msedge");

        String json = Files.readString(configFile);
        // Init creates the config from a template; fail before starting a browser if it was never filled in.
        if (json.contains("{{")) {
            System.out.println(configFile + " still has template placeholders ({{...}}): replace them with the real shots.");
            System.exit(1);
        }
        Config config = new Gson().fromJson(json, Config.class);
        Path outputDir = Path.of(config.outputDir() != null ? config.outputDir() : "docs/img/screenshots");
        Viewport viewport = config.viewport() != null ? config.viewport() : new Viewport(1400, 900);
        int waitMillis = config.waitMillis() != null ? config.waitMillis() : 2000;
        Files.createDirectories(outputDir);

        Playwright.CreateOptions createOptions = new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1"));
        int failures = 0;
        try (Playwright playwright = Playwright.create(createOptions);
             Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel(channel))) {

            Page page = browser.newPage(new Browser.NewPageOptions()
                    .setViewportSize(viewport.width(), viewport.height())
                    .setColorScheme(ColorScheme.LIGHT));

            for (Shot shot : config.shots()) {
                String url = toUrl(shot.page());
                if (url == null) {
                    System.out.println("Skipping " + shot.file() + ": page not found " + shot.page());
                    failures++;
                    continue;
                }
                page.navigate(url);
                if (shot.steps() != null) {
                    for (Step step : shot.steps()) {
                        run(page, step);
                    }
                }
                // Charts usually animate on load; give them time to settle.
                page.waitForTimeout(waitMillis);
                if (shot.hide() != null) {
                    for (String selector : shot.hide()) {
                        page.evaluate("s => document.querySelectorAll(s).forEach(e => e.remove())", selector);
                    }
                }

                Path target = outputDir.resolve(shot.file());
                if (shot.selector() == null) {
                    page.screenshot(new Page.ScreenshotOptions().setPath(target));
                } else {
                    ElementHandle element = page.querySelector(shot.selector());
                    if (element == null) {
                        System.out.println("Skipping " + shot.file() + ": selector not found " + shot.selector());
                        failures++;
                        continue;
                    }
                    element.scrollIntoViewIfNeeded();
                    element.screenshot(new ElementHandle.ScreenshotOptions().setPath(target));
                }
                System.out.println("Captured " + target);
            }
        }
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void run(Page page, Step step) {
        if (step.navigate() != null) {
            page.navigate(step.navigate());
        } else if (step.fill() != null) {
            page.fill(step.fill(), step.value() == null ? "" : step.value());
        } else if (step.click() != null) {
            page.click(step.click());
        } else if (step.type() != null) {
            page.keyboard().type(step.type());
        } else if (step.press() != null) {
            page.keyboard().press(step.press());
        } else if (step.waitFor() != null) {
            page.waitForSelector(step.waitFor());
        } else if (step.waitMillis() != null) {
            page.waitForTimeout(step.waitMillis());
        }
    }

    /** Returns the URL for an http(s) address or an existing local file, or null if the file is missing. */
    private static String toUrl(String page) {
        if (page.startsWith("http://") || page.startsWith("https://")) {
            return page;
        }
        Path file = Path.of(page).toAbsolutePath();
        return Files.exists(file) ? file.toUri().toString() : null;
    }

    private static Map<String, String> parseOptions(String[] args) {
        Map<String, String> options = new java.util.HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            options.put(args[i], args[i + 1]);
        }
        return options;
    }
}
