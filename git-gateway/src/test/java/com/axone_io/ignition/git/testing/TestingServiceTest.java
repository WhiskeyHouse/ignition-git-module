package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.dto.TestDiscovery;
import com.axone_io.ignition.git.dto.TestingInfo;
import org.junit.After;
import org.junit.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class TestingServiceTest {

    static final String DISCOVER = "{\"kind\":\"ok\",\"result\":{\"discovered_modules\":[\"a.__tests__\"],"
            + "\"count\":1,\"framework_version\":\"2.0.0\"},\"framework_source\":\"project\","
            + "\"project_framework_version\":\"1.0.0\"}";
    static final String OK = "{\"kind\":\"ok\",\"result\":{\"passed\":1,\"failed\":0,\"errors\":0}}";

    private final List<Map<String, Object>> requests = new ArrayList<>();
    private TestRunManager runs;

    private TestingService service(TestingGate.GateDecision decision) {
        TestExecutor executor = (project, request, listener) -> {
            requests.add(request);
            return "discover".equals(request.get("action")) ? DISCOVER : OK;
        };
        runs = new TestRunManager(executor, Duration.ofMinutes(30), Clock.systemUTC());
        Function<String, TestingGate.GateDecision> gate = project -> decision;
        return new TestingService(runs, gate, FrameworkBundle.load(), () -> "2.1.0");
    }

    private static TestingGate.GateDecision allowed() {
        return new TestingGate.GateDecision(true, null);
    }

    private static TestingGate.GateDecision refused() {
        return new TestingGate.GateDecision(false, "production mode is on");
    }

    @After
    public void tearDown() {
        if (runs != null) {
            runs.shutdown();
        }
    }

    @Test
    public void startRefusedByGate() {
        TestingService s = service(refused());
        try {
            s.start("P", false, null, null, null, "all", null);
            fail("expected the gate to refuse");
        } catch (SecurityException e) {
            assertEquals("production mode is on", e.getMessage());
        }
        assertTrue(requests.isEmpty());
    }

    @Test
    public void discoverAllowedWhenGateRefuses() throws Exception {
        TestDiscovery d = service(refused()).discover("P", true);
        assertEquals(List.of("a.__tests__"), d.getModules());
        assertEquals("2.0.0", d.getFrameworkVersion());
        assertEquals("project", d.getFrameworkSource());
        assertEquals("1.0.0", d.getProjectFrameworkVersion());
        assertEquals(Boolean.TRUE, requests.get(0).get("include_inherited"));
    }

    @Test
    public void invalidProjectNameRejected() {
        TestingService s = service(allowed());
        for (String bad : new String[]{"../x", "", "a/b", "a\n", null}) {
            try {
                s.start(bad, false, null, null, null, "all", null);
                fail("expected rejection of " + bad);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("invalid project name"));
            }
        }
        try {
            s.discover("../x", false);
            fail("expected rejection");
        } catch (IllegalArgumentException expected) {
            // rejected
        } catch (Exception other) {
            fail(other.toString());
        }
    }

    @Test
    public void blankSelectorsBecomeNull() {
        TestingService s = service(allowed());
        String id = s.start("P", false, "", " ", null, "all", null);
        runs.await(id, Duration.ofSeconds(5));
        Map<String, Object> req = requests.get(0);
        assertNull(req.get("package"));
        assertNull(req.get("module"));
        assertNull(req.get("test"));
        assertEquals("all", req.get("mode"));
    }

    @Test
    public void runAndWaitReturnsFinishedStatus() {
        TestingService s = service(allowed());
        assertEquals("COMPLETED",
                s.runAndWait("P", false, "pkg", null, null, null, List.of("pkg.x"), Duration.ofSeconds(5)).getState());
        assertEquals(List.of("pkg.x"), requests.get(0).get("exclude"));
    }

    @Test
    public void infoReportsBundleAndGate() {
        TestingInfo info = service(refused()).info("P");
        assertEquals("2.1.0", info.getModuleVersion());
        assertEquals("2.0.0", info.getFrameworkVersion());
        assertEquals(FrameworkBundle.load().hash(), info.getFrameworkHash());
        assertFalse(info.isRunsAllowed());
        assertEquals("production mode is on", info.getRefusalReason());
    }
}
