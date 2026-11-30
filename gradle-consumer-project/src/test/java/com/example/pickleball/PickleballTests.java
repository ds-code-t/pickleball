package com.example.pickleball;

import tools.dscode.testengine.PKB_props;
import tools.dscode.testengine.PickleballRunner;

/**
 * Pickleball runner for a Gradle project. Gradle's JUnit Platform test task
 * finds it the same way Maven Surefire does in ../maven-consumer-project.
 */
public final class PickleballTests extends PickleballRunner {
    @Override
    public void globalTestDefaults() {
        PKB_props.glue("com.example.pickleball");
        PKB_props.features("classpath:features");
        PKB_props.plugins("pretty");
    }
}
