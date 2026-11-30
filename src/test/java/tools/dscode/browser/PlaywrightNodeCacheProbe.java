package tools.dscode.browser;

import com.microsoft.playwright.impl.driver.Driver;

import java.nio.file.Files;
import java.nio.file.Path;

/** Child-JVM probe for {@link PlaywrightNodeCacheTest}: creates Playwright through the production connect path. */
public final class PlaywrightNodeCacheProbe {
    private PlaywrightNodeCacheProbe() {
    }

    public static void main(String[] args) throws Exception {
        try {
            PlaywrightConnection.connect("http://127.0.0.1:" + args[0]);
            System.out.println("probe connected unexpectedly");
        } catch (IllegalStateException expected) {
            System.out.println("probe connect failed as expected");
        }
        Driver driver = Driver.ensureDriverInstalled(PlaywrightConnection.DRIVER_ENV, false);
        String node = driver.createProcessBuilder().command().get(0);
        boolean extracted = Files.exists(driver.driverDir().resolve("node.exe")) || Files.exists(driver.driverDir().resolve("node"));
        System.out.println("probe node=" + node);
        System.out.println("probe extractedNode=" + extracted);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
