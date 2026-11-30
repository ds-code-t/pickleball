package tools.dscode.release;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Gradle consumer example and the consumer docs match what this build
 * publishes: the Pickleball coordinate, one Selenium pin equal to the
 * published Selenium version, and the plain statement that Pickleball does not
 * run Playwright Test.
 */
class GradleConsumerExampleTest {
    private static final Path ROOT = Path.of("").toAbsolutePath();

    @Test
    void gradleExampleDependsOnThisVersionAndPinsThePublishedSelenium() throws Exception {
        String root = read("build.gradle");
        String version = group(root, "(?m)^version = '([^']+)'");
        String selenium = group(root, "(?m)^def seleniumVersion = '([^']+)'");

        String example = read("gradle-consumer-project/build.gradle");
        assertTrue(Files.isRegularFile(ROOT.resolve("gradle-consumer-project/settings.gradle")));
        assertTrue(Files.isRegularFile(ROOT.resolve("gradle-consumer-project/src/test/java/com/example/pickleball/PickleballTests.java")));
        assertTrue(example.contains("testImplementation 'tools.dscode:pickleball:" + version + "'"), example);
        assertEquals(selenium, group(example, "(?m)^def seleniumVersion = '([^']+)'"),
                "the consumer pin is the Selenium version Pickleball publishes");
        assertTrue(example.contains("enforcedPlatform(\"org.seleniumhq.selenium:selenium-bom:${seleniumVersion}\")"), example);
        assertTrue(example.contains("useJUnitPlatform()"), example);

        String guide = read("docs/getting-started.md");
        assertTrue(guide.contains("## Gradle dependency"), "getting-started has a Gradle section");
        assertTrue(guide.contains("testImplementation 'tools.dscode:pickleball:" + version + "'"));
        assertTrue(guide.contains("def seleniumVersion = '" + selenium + "'"));
        assertTrue(guide.contains("selenium-bom"));
    }

    @Test
    void docsSayPlaywrightTestIsNotRunNatively() throws Exception {
        String playwright = read("docs/playwright.md");
        assertTrue(playwright.contains("Pickleball does **not** run Playwright Test"), "docs/playwright.md");
        assertTrue(playwright.contains("npx playwright test"));
        assertTrue(playwright.contains("`page.goto` / `page.navigate`, `locator(...).textContent()`, and `toHaveTitle`"));
        assertTrue(playwright.contains("`test.use` is ignored"));
        String consumer = read("docs/consumer-project.md");
        assertTrue(consumer.contains("Pickleball does not run Playwright Test."), "docs/consumer-project.md");
    }

    private static String read(String relative) throws Exception {
        return Files.readString(ROOT.resolve(relative), StandardCharsets.UTF_8);
    }

    private static String group(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertTrue(matcher.find(), regex);
        return matcher.group(1);
    }
}
