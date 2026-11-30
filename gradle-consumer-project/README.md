# Gradle consumer example

A minimal Gradle project that uses Pickleball. The complete executable consumer, with the local test site and every feature, is [`../maven-consumer-project`](../maven-consumer-project); this project shows only what differs for Gradle.

- `build.gradle` depends on `tools.dscode:pickleball:3.0.0`, pins every Selenium module with `enforcedPlatform("org.seleniumhq.selenium:selenium-bom:4.54.0")`, runs tests on the JUnit Platform, and forwards `-Dpkb_*` and `-Dcucumber.*` to the test JVM.
- `src/test/java/com/example/pickleball/PickleballTests.java` is the runner.
- `src/test/resources/features/smoke.feature` is one scenario that needs no browser.

## Wrapper

This folder has no wrapper of its own. Run it with the repository's wrapper:

```shell
./gradlew -p gradle-consumer-project test
```

```powershell
.\gradlew.bat -p gradle-consumer-project test
```

In your own project, create a wrapper once with `gradle wrapper` (or copy `gradlew`, `gradlew.bat`, and `gradle/wrapper/` from an existing project) and commit it, so agents and CI run `gradlew`/`gradlew.bat` and need no machine-wide Gradle install.

See [Getting Started](../docs/getting-started.md#gradle-dependency).
