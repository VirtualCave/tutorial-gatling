///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21+
//DEPS com.microsoft.playwright:playwright:1.64.0
//DEPS com.google.code.gson:gson:2.15.0

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.ColorScheme;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Captures screenshots of web reports or UIs described in {@code docs/screenshots.json}.
 * <p>
 * Uses the locally installed Microsoft Edge by default (or Chrome with {@code --channel chrome}, also used when
 * Edge is not installed), so Playwright does not need to download its own browsers.
 * <p>
 * A shot fails, and the run exits with 1, when its page or selector is missing, a step fails, or the capture is
 * blank: when at least 98% of its sampled pixels have one colour, the page had not rendered yet (for a selector,
 * 99.5%, or 98% with only a background and a border).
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

    /** Share of the sampled pixels with one colour from which a capture counts as blank. */
    private static final double BLANK_SHARE = 0.98;

    /**
     * An element is often a block of one colour with a short label (a tile, a banner: 98.4% for a card), which is
     * not blank. So an element is blank from this share, or from BLANK_SHARE when nothing is drawn in it, only a
     * background and a border: antialiased text and shapes always add more than FRAME_COLOURS colours.
     */
    private static final double BLANK_ELEMENT = 0.995;
    private static final int FRAME_COLOURS = 8;

    public static void main(String[] args) throws Exception {
        // ImageIO only reads the captures back: no window or Dock icon
        System.setProperty("java.awt.headless", "true");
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
             Browser browser = launch(playwright, channel)) {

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
                List<Step> steps = shot.steps() != null ? shot.steps() : List.of();
                String stage = "opening the page";
                try {
                    page.navigate(url);
                    for (int i = 0; i < steps.size(); i++) {
                        stage = "step " + (i + 1) + " (" + describe(steps.get(i)) + ")";
                        run(page, steps.get(i));
                    }
                    stage = "capture";
                    // Charts usually animate on load; give them time to settle.
                    page.waitForTimeout(waitMillis);
                    if (shot.hide() != null) {
                        for (String selector : shot.hide()) {
                            page.locator(selector).evaluateAll("elements => elements.forEach(e => e.remove())");
                        }
                    }

                    Path target = outputDir.resolve(shot.file());
                    byte[] png;
                    if (shot.selector() == null) {
                        png = page.screenshot(new Page.ScreenshotOptions().setPath(target));
                    } else {
                        Locator element = find(page, shot.selector());
                        if (element.count() == 0) {
                            System.out.println("Skipping " + shot.file() + ": selector not found " + shot.selector());
                            failures++;
                            continue;
                        }
                        png = element.screenshot(new Locator.ScreenshotOptions().setPath(target));
                    }
                    String blank = blank(png, shot.selector() != null);
                    if (blank != null) {
                        System.out.println("BLANK " + target + ": " + blank + "; raise waitMillis or add a waitFor step");
                        failures++;
                    } else {
                        System.out.println("Captured " + target);
                    }
                } catch (PlaywrightException e) {
                    System.out.println("Failed " + shot.file() + " at " + stage + ": " + brief(e));
                    failures++;
                }
            }
        }
        System.exit(failures == 0 ? 0 : 1);
    }

    /** Launches the system browser; Edge is the default, so where it is not installed, Chrome instead. */
    static Browser launch(Playwright playwright, String channel) {
        try {
            return playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel(channel));
        } catch (PlaywrightException e) {
            if (!channel.equals("msedge") || !String.valueOf(e.getMessage()).contains("is not found")) {
                throw e;
            }
            System.out.println("Microsoft Edge is not installed: using Chrome (--channel chrome).");
            return playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome"));
        }
    }

    static void run(Page page, Step step) {
        if (step.navigate() != null) {
            page.navigate(step.navigate());
        } else if (step.fill() != null) {
            find(page, step.fill()).fill(step.value() == null ? "" : step.value());
        } else if (step.click() != null) {
            find(page, step.click()).click();
        } else if (step.type() != null) {
            page.keyboard().type(step.type());
        } else if (step.press() != null) {
            page.keyboard().press(step.press());
        } else if (step.waitFor() != null) {
            find(page, step.waitFor()).waitFor();
        } else if (step.waitMillis() != null) {
            page.waitForTimeout(step.waitMillis());
        }
    }

    /** The first match, as page.querySelector returned: configs written before the Locator API keep working. */
    private static Locator find(Page page, String selector) {
        return page.locator(selector).first();
    }

    /** A step for error messages; fill values and typed text are left out, since they can be passwords. */
    static String describe(Step step) {
        if (step.navigate() != null) {
            return "goto " + step.navigate();
        } else if (step.fill() != null) {
            return "fill " + step.fill();
        } else if (step.click() != null) {
            return "click " + step.click();
        } else if (step.type() != null) {
            return "type";
        } else if (step.press() != null) {
            return "press " + step.press();
        } else if (step.waitFor() != null) {
            return "waitFor " + step.waitFor();
        } else if (step.waitMillis() != null) {
            return "waitMillis " + step.waitMillis();
        }
        return "no action";
    }

    /** The first line of a Playwright error, without the call log that follows it. */
    static String brief(PlaywrightException e) {
        String message = String.valueOf(e.getMessage());
        int start = message.indexOf("message='");
        if (start >= 0) {
            message = message.substring(start + "message='".length());
        }
        return message.lines().map(String::strip).filter(line -> !line.isEmpty()).findFirst().orElse("unknown error");
    }

    /** Describes the most common colour of a blank capture, sampled on a grid of pixels, or returns null. */
    private static String blank(byte[] png, boolean element) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        int stepX = Math.max(1, image.getWidth() / 200);
        int stepY = Math.max(1, image.getHeight() / 200);
        Map<Integer, Integer> counts = new HashMap<>();
        int samples = 0;
        for (int y = stepY / 2; y < image.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < image.getWidth(); x += stepX) {
                counts.merge(image.getRGB(x, y) & 0xFFFFFF, 1, Integer::sum);
                samples++;
            }
        }
        Map.Entry<Integer, Integer> top = counts.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
        double share = (double) top.getValue() / samples;
        boolean blank = share >= BLANK_SHARE && (!element || share >= BLANK_ELEMENT || counts.size() <= FRAME_COLOURS);
        return !blank ? null
                : String.format(Locale.ROOT, "%.1f%% of the sampled pixels are #%06X", share * 100, top.getKey());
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
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            options.put(args[i], args[i + 1]);
        }
        return options;
    }
}
