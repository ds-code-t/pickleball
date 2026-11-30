# Getting Started

> **Working feature example:** [`dynamic-steps.feature`](../maven-consumer-project/src/test/resources/features/dynamic-steps.feature) is a small browser feature you can run after setup.

A consumer normally needs the Pickleball test dependency and one runner extending `PickleballRunner`. Most test behavior can then live in `.feature` files.

## Requirements

- Java 21
- the project's wrapper: `mvnw` or `mvnw.cmd`, `gradlew` or `gradlew.bat`, or `java -jar` on the wrapper jar. Pick the script from the OS. Do not require a machine-wide Maven or Gradle install
- a Selenium-supported browser for browser scenarios
- for Linux desktop control: an X11 or Xvfb session with `DISPLAY` set, AT-SPI, and `xdotool`. Wayland-only sessions are unsupported for desktop control
- optional: a WebDriver desktop driver (FlaUI.WebDriver, NovaWindows, WinAppDriver, or Appium Mac2). Nothing installs implicitly; see [Desktop drivers](desktop-drivers.md)
- nothing extra to install for element operations. Unset, `auto`, and `off` use `SeleniumAdapter` and do not start the in-repo Java DOM engine, which ships in the Pickleball jar. Only `pkb_composite=on` starts that engine. An explicit `pkb_composite_bin` points at a domengine launcher. `pkb_composite_engine` is not a selector: unset does nothing, `java` warns once, and any other value fails at engine start. See [Configuration](configuration.md).

## Maven dependency

```xml
<properties>
    <maven.compiler.release>21</maven.compiler.release>
    <pickleball.version>3.0.0</pickleball.version>
</properties>

<dependency>
    <groupId>tools.dscode</groupId>
    <artifactId>pickleball</artifactId>
    <version>${pickleball.version}</version>
    <scope>test</scope>
</dependency>
```

Use the version selected by your project. See the complete [consumer `pom.xml`](../maven-consumer-project/pom.xml).

## Gradle dependency

```groovy
plugins { id 'java' }

java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }

repositories { mavenCentral() }

def seleniumVersion = '4.54.0'

dependencies {
    testImplementation 'tools.dscode:pickleball:3.0.0'
    // One Selenium version for every org.seleniumhq.selenium module.
    testImplementation enforcedPlatform("org.seleniumhq.selenium:selenium-bom:${seleniumVersion}")
}

tasks.named('test', Test) {
    useJUnitPlatform()
    systemProperties System.getProperties().findAll { key, value ->
        key.toString().startsWith('pkb_') || key.toString().startsWith('cucumber.')
    }
}
```

The runner is the same `PickleballRunner` subclass. Gradle's JUnit Platform test task finds it as Maven Surefire does, and the last block passes `-Dpkb_tags=...` and other `-Dpkb_*` values from the Gradle command line to the test JVM. The Pickleball repository's `gradle-consumer-project` folder is a small Gradle example; [`maven-consumer-project`](../maven-consumer-project/pom.xml) stays the complete executable example.

## Which build is this jar?

The Maven version stays the release version (`3.0.0`), so two local builds of the same version are told apart by their build id. The jar manifest records `Pickleball-Build-Commit` (the git commit the jar was built from), `Pickleball-Build-Time` (UTC), and `Pickleball-Build-Dirty`. `META-INF/pickleball-build.properties` records the same commit. `export-guidance` prints `Pickleball <version> built from commit <sha>` as its first line. The build reads the commit with `git rev-parse HEAD`, and from the `.git` files when the git process fails, so a git checkout never records `unknown`. `verifyBuildCommit` fails the build when the jar's commit does not match `HEAD`.

## Selenium version

The published POM lists every `org.seleniumhq.selenium` module at one pinned version (4.54.0 for Pickleball 3.0.0). `selenium-java` is not a range, so Maven and Gradle resolve the same Selenium for every module. To use a different Selenium 4 (4.44.0 or later), pin all Selenium modules together with the Selenium BOM rather than overriding one module:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.seleniumhq.selenium</groupId>
            <artifactId>selenium-bom</artifactId>
            <version>4.54.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

For Gradle, use `enforcedPlatform("org.seleniumhq.selenium:selenium-bom:<version>")` as in [Gradle dependency](#gradle-dependency).

## Test runner

```java
package com.example.tests;

import tools.dscode.testengine.PKB_props;
import tools.dscode.testengine.PickleballRunner;

public final class PickleballTests extends PickleballRunner {
    @Override
    public void globalTestDefaults() {
        PKB_props.glue("com.example.tests");
        PKB_props.features("classpath:features");
        PKB_props.configPath("configs");
        PKB_props.plugins("pretty");
        PKB_props.browser("chrome");
    }
}
```

Use a class name ending in `Tests` so normal Maven Surefire discovery can find it.

The working [PickleballTests.java](../maven-consumer-project/src/test/java/com/example/pickleball/PickleballTests.java) additionally selects `@all`, registers project element categories, and starts/stops the local example test server through lifecycle hooks.

## Suggested layout

```text
your-project/
├── pom.xml
└── src/test/
    ├── java/com/example/tests/
    │   ├── PickleballTests.java
    │   └── ProjectSteps.java        # optional custom Cucumber glue
    └── resources/
        ├── features/
        ├── calls/                   # optional reusable service calls
        ├── component/               # optional component scenarios
        ├── data/                    # optional structured/scenario data
        ├── configs/                 # optional shared config mapping
        ├── profiles.yaml            # optional shared named profiles
        ├── profiles_local.yaml      # optional local profile overrides
        ├── pickleball.properties    # optional shared configuration
        └── pickleball_local.properties # optional local overrides
```

For normal project configuration, stronger sources override weaker sources in this order: JVM `-D`, `globalTestProperties()`, `pickleball_local.properties`, `pickleball.properties`, then `globalTestDefaults()`. This makes runner defaults true fallbacks while keeping shared and local property files as ordinary override layers.

Named profile definitions use the same shared/local idea: define shared profiles in `profiles.yaml`, then override individual fields for the local project in `profiles_local.yaml` when needed.

## Run

```bash
./mvnw test
```

```powershell
.\mvnw.cmd test
```

## Launch the matching Workbench

The Pickleball dependency carries its version-matched, controller-only Workbench as an opaque nested thin JAR. Launch it from the consumer test classpath, or `java -jar` the published Pickleball artifact; do not add or version a second Workbench dependency:

```bash
./mvnw -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java \
  -Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher \
  -Dexec.classpathScope=test \
  "-Dexec.args=ui ."
```

```powershell
.\mvnw.cmd -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=ui ."
```

```bash
java -jar ~/.m2/repository/tools/dscode/pickleball/<version>/pickleball-<version>.jar ui .
```

After `export-guidance`, `.pickleball/open/pickleball-workbench.sh` (`.cmd` / `.ps1` on Windows) is a relocatable opener: copy it anywhere, it walks up for the project and resolves a pickleball jar. The launcher extracts verified bytes beneath `.pickleball/v/<version>/workbench/controller/<sha256>/` when `current.json` is complete (legacy `.pickleball/workbench/` otherwise), resolves controller libraries into the matching `lib/<version>/`, and starts a separate controller JVM with `java -cp`. Workbench then synchronizes the project and starts a second, consumer-owned worker JVM from the resolved test runtime. Core, the native engine (or the Cucumber adapter), the DOM engine, Selenium browser lifecycle, service behavior, mappings, and steps execute only in that worker. See [Pickleball Workbench](pickleball-workbench.md).

Filter normally with RunVars such as:

```bash
./mvnw test "-Dpkb_tags=@forms and not @dialogs"
```

## Named profiles

```yaml
qa:
  pkb_tags: "<default_profile.pkb_tags> and @qa"
  pkb_environment: QA
  pkb_browser: CHROME_HEADLESS
```

`pkb_browser` selects a yaml config. Local Chrome and Edge still start through Selenium. When that config has no `driver.service.driverExecutable`, Selenium Manager runs first. If it cannot download a driver, Pickleball tries a best-effort Chrome for Testing or Edge driver and caches it. A blocked download is a log line, not a test failure. Set `pkb_driver_download_proxy=false` to skip that fallback, or `pkb_driver_download_native=false` to keep Selenium Manager off the network for the launch. Do not put the download proxy in the browser yaml. See [Execution Configuration](configuration.md).

```bash
./mvnw test -Dpkb_profile=qa
```

Multiple profile names compose left-to-right:

```bash
./mvnw test -Dpkb_profile=qa,browser_firefox
```

A named profile automatically receives missing project execution-context RunVars (`pkb_glue`, `pkb_features`, `pkb_datapath`, `pkb_callpath`, `pkb_componentpath`, and `pkb_configpath`) when those values exist in normal project configuration. Optional RunVars do not implicitly inherit.

## Deterministic controlled runs

For automation or an AI agent, use `pkb_runvars` as the direct input:

```bash
./mvnw test "-Dpkb_runvars=pkb_tags=@smoke, pkb_browser=CHROME_HEADLESS"
```

Project wiring omitted from a controlled input inherits only the six execution-context RunVars listed above. This lets a controlled rerun specify what changes without copying repetitive glue/resource wiring.

Expanded input avoids nested compact assignment parsing:

```text
pkb_runvars.pkb_tags=@smoke
pkb_runvars.pkb_browser=CHROME_HEADLESS
```

Do not mix compact and expanded `pkb_runvars` forms.

A blank execution-context member intentionally suppresses inheritance:

```text
pkb_runvars.pkb_features=
```

The blank suppresses the inherited value and remains blank in the final canonical `pkb_run_profile`; replaying that blank tells Pickleball to use the same historical subsystem fallback behavior.

Runner code can use:

```java
PKB_props.runVars(Map.of(
        "pkb_tags", "@smoke",
        "pkb_browser", "CHROME_HEADLESS"
));
```

`PKB_props.runProfile()` is the read-only getter for the final canonical serialized RunVars. There are no direct `runProfile(String/Map)` input setters; external `pkb_run_profile` input is rejected. Use `pkb_runvars`.

To freeze a complete already-resolved map for one run, use optional sealed `pkb_overriderunvars`. When it is absent or blank, resolution is unchanged. When it is present, that run ignores files, defaults, JVM `-D pkb_*` RunVars, profiles, `pkb_runvars`, inheritance, and templates for the Pickleball RunVar set (Maven/JVM/env still exist as the process). The six context keys must be present (blank tombstones allowed). Do not mix sealed input with `pkb_runvars` or a composing `pkb_profile`. Preview with `PKB_props.resolveRunVars` / `DiagnosticCli resolve-runvars` without starting tests, then launch `-Dpkb_overriderunvars=<compact complete map>` and compare `runProfileFingerprint`.

See [Execution Configuration](configuration.md) and [AI Run Configuration](ai-run-configuration.md).

## Configuration mapping path

Prefer `<config:...>` for configuration mappings, while legacy `<configs...>` remains valid. Use `pkb_configpath` only to select where that mapping is loaded from:

```text
pkb_configpath=configs
pkb_configpath=file:configs
pkb_configpath=classpath:environment/qa/configs
pkb_configpath=qa/configs
pkb_configpath=wd-file:src/test/resources/qa/configs
pkb_configpath=wd-file:/opt/pickleball/configs
```

Changed in 2.1.15. A path with no prefix is a classpath resource, including a path that contains a slash. `qa/configs` is the resources folder. `wd-file:src/test/resources/qa/configs` is that folder under the working directory. `wd-file:/opt/...` is an absolute directory. `file:/opt/...` is the classpath resource `opt/...`. There is no project-root prefix. A `file:/...` or unprefixed `/...` path that is not on the classpath fails with a hint: use `wd-file:/...` for a filesystem path. A relative miss and a missing `wd-file:` path stay empty.

| Prefix | Meaning |
|---|---|
| (none) | resources folder (classpath) |
| `file:` | resources folder (classpath), same as no prefix |
| `classpath:` | resources folder (classpath) |
| `wd-file:X` | `<working directory>/X` |
| `wd-file:/X` | absolute path `/X` |

If missing or blank, the classpath resource root `configs` remains the fallback. The same table applies to `pkb_features`, `pkb_datapath`, and `<file:...>`. The default `pkb_datapath` is `data`. `pkb_callpath` and `pkb_componentpath` keep their previous path rules.

## First feature

```gherkin
Feature: Customer form

  Scenario: Submit a customer
    * navigate to: URL.forms
    * , enter "Ava" in the "First Name" Textbox
    * , select "Premium" in the "Account Type" Dropdown
    * , click the "Submit Form" Button
    * , ensure "Submitted: Ava" Text is displayed
```

Continue with [Dynamic Steps](dynamic-steps.md), and use [Documentation home](README.md) for the complete Pickleball syntax map.
