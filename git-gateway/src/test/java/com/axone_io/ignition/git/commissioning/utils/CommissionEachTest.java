package com.axone_io.ignition.git.commissioning.utils;

import com.axone_io.ignition.git.commissioning.ProjectConfig;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * One project's failed import used to throw out of the git.yaml loop, so every project after it
 * was never cloned (a staging gateway lost four of five projects this way). Each project now
 * runs on its own: a failure is reported and the rest still run.
 */
public class CommissionEachTest {

    private static ProjectConfig project(String name) {
        ProjectConfig config = new ProjectConfig();
        config.setIgnition_projectName(name);
        return config;
    }

    @Test
    public void aFailedProjectDoesNotStopTheOthers() {
        List<ProjectConfig> projects = List.of(project("Global"), project("Reporting"), project("Scada"));
        List<String> ran = new ArrayList<>();

        List<String> failed = GitCommissioningUtils.commissionEach(projects, config -> {
            ran.add(config.getIgnition_projectName());
            if ("Global".equals(config.getIgnition_projectName())) {
                throw new IllegalStateException("refusing to import");
            }
        });

        assertEquals(List.of("Global", "Reporting", "Scada"), ran);
        assertEquals(List.of("Global"), failed);
    }

    @Test
    public void allProjectsSucceedingReportsNoFailures() {
        List<ProjectConfig> projects = List.of(project("Global"), project("Reporting"));
        List<String> ran = new ArrayList<>();

        List<String> failed = GitCommissioningUtils.commissionEach(projects,
                config -> ran.add(config.getIgnition_projectName()));

        assertEquals(List.of("Global", "Reporting"), ran);
        assertEquals(List.of(), failed);
    }
}
