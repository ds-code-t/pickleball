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
 * published Selenium version, the Playwright Test description, and the plain
 * statement that spec ingest is not Playwright Test.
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
    void docsDescribePlaywrightTestAndKeepSpecIngestApart() throws Exception {
        String playwright = read("docs/playwright.md");
        assertTrue(playwright.contains("## Playwright Test"), "docs/playwright.md");
        assertTrue(playwright.contains("Pickleball runs real Playwright Test."));
        assertTrue(playwright.contains("When I run playwright tests e2e/checkout.spec.ts"));
        assertTrue(playwright.contains("pickleball never downloads a browser"));
        assertTrue(playwright.contains("is not Playwright Test"), "spec ingest is not Playwright Test");
        assertTrue(playwright.contains("`page.goto` / `page.navigate`, `locator(...).textContent()`, and `toHaveTitle`"));
        assertTrue(playwright.contains("`test.use` is ignored"));
        String consumer = read("docs/consumer-project.md");
        assertTrue(consumer.contains("When I run playwright tests e2e/checkout.spec.ts"), "docs/consumer-project.md");
        for (String page : new String[] {"docs/playwright.md", "docs/consumer-project.md",
                "src/main/resources/META-INF/pickleball/guidance/docs/playwright.md",
                "src/main/resources/META-INF/pickleball/guidance/docs/consumer-project.md"}) {
            String text = read(page).replace("**", "");
            assertTrue(!text.contains("does not run Playwright Test"), page + " still says Playwright Test is not run");
        }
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
