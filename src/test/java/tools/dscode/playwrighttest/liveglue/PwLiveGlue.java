package tools.dscode.playwrighttest.liveglue;

import io.cucumber.core.runner.CurrentScenarioState;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import org.openqa.selenium.By;
import org.openqa.selenium.chrome.ChromeDriver;

/** Java steps that run before and after the Playwright Test step, on the same Chrome through Selenium. */
public class PwLiveGlue {
    public static ChromeDriver driver;

    @Given("the playwright chrome is ready")
    public void ready() {
        CurrentScenarioState.registerScenarioObject("CHROME", driver);
    }

    @When("^java opens (.*)$")
    public void open(String url) {
        driver.get(url.trim());
    }

    @Then("^the java heading is \"(.*)\"$")
    public void heading(String expected) {
        String actual = driver.findElement(By.tagName("h1")).getText();
        if (!expected.equals(actual)) throw new AssertionError("heading was '" + actual + "', expected '" + expected + "'");
    }

    @Then("the pickleball chrome is still open")
    public void stillOpen() {
        if (driver.getWindowHandles().isEmpty()) throw new AssertionError("no window left");
        driver.getTitle();
    }
}
