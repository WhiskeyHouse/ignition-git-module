package com.axone_io.ignition.git.testing;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class RunPlanTest {
    static final List<String> DISCOVERED = List.of(
            "core.util.__tests__", "core.mes.__tests__", "core.mes_e2e.__tests__", "web.e2e.login.__tests__", "a.__tests__",
            "coreutil.__tests__", "e2e.__tests__", "app_e2e.flows.__tests__");

    @Test
    public void allRunsEveryModuleInTheRunnersSortedOrder() {
        assertEquals(List.of("a.__tests__", "app_e2e.flows.__tests__", "core.mes.__tests__", "core.mes_e2e.__tests__",
                "core.util.__tests__", "coreutil.__tests__", "e2e.__tests__", "web.e2e.login.__tests__"),
                RunPlan.modules(DISCOVERED, null, null, "all"));
    }

    @Test
    public void aPackageRunsTheModulesUnderIt() {
        assertEquals(List.of("core.mes.__tests__", "core.mes_e2e.__tests__", "core.util.__tests__"),
                RunPlan.modules(DISCOVERED, "core", null, "all"));
    }

    @Test
    public void aModuleRunsAlone() {
        assertEquals(List.of("core.util.__tests__"), RunPlan.modules(DISCOVERED, null, "core.util.__tests__", "all"));
    }

    @Test
    public void unitModeLeavesOutE2eModules() {
        // Any component named e2e or ending in _e2e, including the first one.
        assertEquals(List.of("a.__tests__", "core.mes.__tests__", "core.util.__tests__", "coreutil.__tests__"),
                RunPlan.modules(DISCOVERED, null, null, "unit"));
    }

    @Test
    public void theCurrentModuleIsTheFirstPlannedOneNotYetDone() {
        List<String> plan = List.of("a.__tests__", "b.__tests__", "c.__tests__");
        assertEquals("a.__tests__", RunPlan.current(plan, Set.of()));
        assertEquals("c.__tests__", RunPlan.current(plan, Set.of("a.__tests__", "b.__tests__")));
        assertNull(RunPlan.current(plan, Set.of("a.__tests__", "b.__tests__", "c.__tests__")));
    }

    @Test
    public void elapsedTimeReadsAsMinutesAndSeconds() {
        assertEquals("0:00", RunPlan.elapsed(400));
        assertEquals("0:42", RunPlan.elapsed(42_000));
        assertEquals("12:05", RunPlan.elapsed(725_000));
        assertEquals("1:02:03", RunPlan.elapsed(3_723_000));
    }
}
