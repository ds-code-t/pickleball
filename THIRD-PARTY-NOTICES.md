# Third-Party Notices for Pickleball

Pickleball is distributed under the Apache License 2.0 and includes
third-party software under additional licenses.

This distribution repackages third-party dependencies into a shaded ("fat") JAR.
Some components are modified at build time via AspectJ weaving (see "Notes on
Modifications" below).

This file lists major direct dependencies. Transitive dependencies (pulled in by
these libraries) may also apply.

---

## Apache License, Version 2.0

The following components are licensed under the Apache License 2.0:

- com.google.guava:guava:33.5.0-jre

- com.fasterxml.jackson.core:jackson-databind:2.20.0
- com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.20.0
- com.fasterxml.jackson.dataformat:jackson-dataformat-xml:2.20.0
- com.fasterxml.jackson.datatype:jackson-datatype-guava:2.20.0

- com.aventstack:extentreports:5.1.2
- com.epam.reportportal:client-java:5.4.8

- org.seleniumhq.selenium:selenium-java:[4.44,5.0)
- com.microsoft.playwright:playwright:1.65.1, com.microsoft.playwright:driver:1.65.1, com.microsoft.playwright:driver-bundle:1.65.1
  (normal POM dependencies, not shaded into the pickleball jar; driver-bundle carries a Node.js binary under the
  Node.js license, https://github.com/nodejs/node/blob/main/LICENSE, with Node's own bundled third-party notices)
- @playwright/test 1.65.1, playwright 1.65.1, and playwright-core 1.65.1 (npm, Apache-2.0,
  https://github.com/microsoft/playwright/blob/main/LICENSE), packaged at
  `META-INF/pickleball/playwright-test/node_modules/` inside the pickleball jar and run with the driver-bundle Node
  above (no second copy of Node and no browser is packaged). Each package keeps its own `LICENSE`, `NOTICE`
  ("This software contains code derived from the Puppeteer project, available under the Apache 2.0 license"), and
  `ThirdPartyNotices.txt`. The npm packages that Playwright inlines into its bundles are listed, with their full
  license texts, in the sidecar files shipped beside them: `playwright-core/lib/utilsBundle.js.LICENSE`,
  `playwright-core/lib/serverRegistry.js.LICENSE`, `playwright-core/lib/webp_codec.LICENSE`,
  `playwright/lib/matchers/expect.js.LICENSE`, `playwright/lib/transform/babelBundle.js.LICENSE`, and
  `playwright/lib/transform/esmLoader.js.LICENSE`.
- typescript 5.6.3, packaged at `META-INF/pickleball/workbench-ui/node_modules/typescript/` inside the pickleball jar
  (Apache-2.0, https://github.com/microsoft/TypeScript/blob/main/LICENSE.txt). The Node binary stays in driver-bundle
  and is not copied into the jar.
- org.apache.poi:poi-ooxml:5.5.1

- com.googlecode.aviator:aviator:5.4.3
- com.ibm.jsonata4java:JSONata4Java:2.6.0

Pickleball Studio additionally bundles Spring Boot and Spring AI components in
its isolated nested executable JAR:

- org.springframework.boot:spring-boot:4.1.0
- org.springframework.boot:spring-boot-loader:4.1.0
- org.springframework.ai:spring-ai-starter-mcp-server-webmvc:2.0.0
- org.gradle:gradle-tooling-api:9.6.1

Pickleball Studio also bundles the Apache Maven 3.9.16 distribution runtime
as opaque build-tool resources used by its isolated Maven child process. Major
direct Apache-licensed components include:

- commons-cli:commons-cli:1.11.0
- org.apache.maven:maven-compat:3.9.16
- org.apache.maven:maven-core:3.9.16
- org.apache.maven:maven-embedder:3.9.16
- org.apache.maven:maven-slf4j-provider:3.9.16
- org.apache.maven.resolver:maven-resolver-connector-basic:1.9.27
- org.apache.maven.resolver:maven-resolver-transport-file:1.9.27
- org.apache.maven.resolver:maven-resolver-transport-http:1.9.27
- org.apache.maven.resolver:maven-resolver-transport-wagon:1.9.27
- org.apache.maven.wagon:wagon-file:3.5.3
- org.apache.maven.wagon:wagon-http:3.5.3
- org.fusesource.jansi:jansi:2.4.3
- org.slf4j:jcl-over-slf4j:1.7.36

License text:
http://www.apache.org/licenses/LICENSE-2.0

---

## Eclipse Public License, Version 2.0 (EPL-2.0)

The following components are licensed under EPL-2.0:

- org.junit.platform:junit-platform-suite-api:1.10.2
- org.junit.platform:junit-platform-suite-engine:1.10.2
- org.junit.jupiter:junit-jupiter-api:5.10.2

- org.aspectj:aspectjrt:1.9.24
- org.aspectj:aspectjtools:1.9.24
- org.eclipse.sisu:org.eclipse.sisu.plexus:1.0.0

License text:
https://www.eclipse.org/legal/epl-2.0/

---

## MIT License

The following components are licensed under the MIT License:

- io.cucumber:cucumber-core:7.27.2
- io.cucumber:cucumber-java:7.27.2
- io.cucumber:cucumber-plugin:7.27.2
- io.cucumber:messages:29.0.1
- io.cucumber:gherkin:35.1.0
- io.cucumber:cucumber-junit-platform-engine:7.27.2

Pickleball Workbench additionally shades the official Java MCP SDK components:

- io.modelcontextprotocol.sdk:mcp-core:2.0.0
- io.modelcontextprotocol.sdk:mcp-json-jackson2:2.0.0

Pickleball Studio source navigation also embeds `io.cucumber:gherkin:35.1.0` and
`io.cucumber:messages:29.0.1` inside its isolated nested executable JAR.

- io.github.classgraph:classgraph:4.8.184
- monaco-editor 0.52.2, packaged at `META-INF/pickleball/workbench-ui/node_modules/monaco-editor/` inside the pickleball jar
  (MIT, https://github.com/microsoft/monaco-editor/blob/main/LICENSE)

- xpathy:xpathy:3.0.0 (bundled manually as libs/xpathy-3.0.0.jar)

License text:
https://opensource.org/licenses/MIT

---

## JDBC drivers published as dependencies

These drivers are compile dependencies of the published Pickleball POM. They are not shaded into the Pickleball runtime JAR and are not copied into the nested Workbench JAR.

- org.postgresql:postgresql:42.7.7 — PostgreSQL JDBC driver, PostgreSQL License (BSD-style). https://jdbc.postgresql.org/about/license/
- com.microsoft.sqlserver:mssql-jdbc:12.10.1.jre11 — Microsoft JDBC Driver for SQL Server, MIT License. https://github.com/microsoft/mssql-jdbc/blob/main/LICENSE
- com.oracle.database.jdbc:ojdbc11:23.7.0.25.01 — Oracle Free Use Terms and Conditions. https://www.oracle.com/downloads/licenses/oracle-free-license.html
- com.h2database:h2:2.3.232 — H2, MPL-2.0 or EPL-1.0. https://h2database.com/html/license.html

The GPL MySQL Connector/J driver is not included.

---

## Notes on Modifications

This distribution contains bytecode-modified versions of the following
components, modified via AspectJ compile-time and binary weaving:

- io.cucumber:cucumber-core:7.27.2
- io.cucumber:cucumber-java:7.27.2
- io.cucumber:cucumber-plugin:7.27.2
- io.cucumber:messages:29.0.1
- io.cucumber:gherkin:35.1.0

Modifications are applied at build time using AspectJ weaving (see
src/main/aspectj). These modifications do not imply upstream approval
or endorsement.

---

## Optional, user-installed, not distributed with pickleball

These are downloaded only by the explicit `optional-install <name> --confirm` command into the user's cache
directory. They are not part of the pickleball jar or its dependencies. See docs/optional-installs.md.

- axe-core 4.14.1 — Mozilla Public License 2.0 (weak copyleft). Used unmodified as a separate file; never shaded. Source: https://github.com/dequelabs/axe-core
- Lighthouse 13.6.0 — Apache License 2.0. Source: https://github.com/GoogleChrome/lighthouse
- chrome-devtools-mcp 1.13.0 — Apache License 2.0. Source: https://github.com/ChromeDevTools/chrome-devtools-mcp
