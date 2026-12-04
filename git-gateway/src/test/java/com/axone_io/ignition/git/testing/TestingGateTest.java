package com.axone_io.ignition.git.testing;

import org.junit.Test;

import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TestingGateTest {

    @Test
    public void allowedWithNoProductionAndNoDeploymentMode() {
        TestingGate.GateDecision d = TestingGate.decide(false, Optional.empty(), false);
        assertTrue(d.allowed());
        assertNull(d.reason());
    }

    @Test
    public void refusedInProductionMode() {
        TestingGate.GateDecision d = TestingGate.decide(true, Optional.empty(), false);
        assertFalse(d.allowed());
        assertTrue(d.reason(), d.reason().contains("production mode"));
        assertTrue(d.reason(), d.reason().contains("testing_allowInProduction"));
    }

    @Test
    public void refusedInNonDevelopmentDeploymentMode() {
        TestingGate.GateDecision d = TestingGate.decide(false, Optional.of("prod"), false);
        assertFalse(d.allowed());
        assertTrue(d.reason(), d.reason().contains("deployment mode 'prod'"));
    }

    @Test
    public void developmentModeIsCaseInsensitive() {
        assertTrue(TestingGate.decide(false, Optional.of("Development"), false).allowed());
    }

    @Test
    public void devModeAllowed() {
        assertTrue(TestingGate.decide(false, Optional.of("dev"), false).allowed());
    }

    @Test
    public void blankDeploymentModeCountsAsUnset() {
        assertTrue(TestingGate.decide(false, Optional.of("  "), false).allowed());
    }

    @Test
    public void allowInProductionOverridesBoth() {
        assertTrue(TestingGate.decide(true, Optional.of("prod"), true).allowed());
    }

    @Test
    public void anUnreadableRecordRefusesWithoutInternalDetails() {
        TestingGate.GateDecision d = TestingGate.unreadableRecord();
        assertFalse(d.allowed());
        assertEquals("Running tests is disabled: the project's production-mode setting could not be read."
                + " See the gateway log.", d.reason());
    }

    @Test
    public void projectNamesAreLoggedWithoutLineBreaks() {
        assertEquals("Demo_1-x", TestingGate.forLog("Demo_1-x"));
        assertEquals("a??b", TestingGate.forLog("a\r\nb"));
        assertEquals("null", TestingGate.forLog(null));
    }
}
