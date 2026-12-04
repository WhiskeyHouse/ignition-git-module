package com.axone_io.ignition.git.web.api;

import com.axone_io.ignition.git.testing.FrameworkBundle;
import com.axone_io.ignition.git.testing.TestExecutor;
import com.axone_io.ignition.git.testing.TestRunManager;
import com.axone_io.ignition.git.testing.TestingGate;
import com.axone_io.ignition.git.testing.TestingService;
import com.google.gson.JsonObject;
import org.junit.After;
import org.junit.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestingRoutesTest {

    static final String DISCOVER = "{\"kind\":\"ok\",\"result\":{\"discovered_modules\":[\"a.__tests__\"],"
            + "\"count\":1,\"framework_version\":\"2.0.0\"},\"framework_source\":\"module\"}";
    static final String PASS = "{\"kind\":\"ok\",\"result\":{\"passed\":2,\"failed\":0,\"errors\":0,\"modules\":[]}}";
    static final String FAIL = "{\"kind\":\"ok\",\"result\":{\"passed\":1,\"failed\":1,\"errors\":0,\"modules\":[]}}";

    private final List<String> actions = new ArrayList<>();
    private TestRunManager runs;
    private String runResponse = PASS;
    private TestingGate.GateDecision decision = new TestingGate.GateDecision(true, null);
    private CountDownLatch block;

    private TestingService service() {
        TestExecutor executor = (project, request, listener) -> {
            actions.add((String) request.get("action"));
            if ("discover".equals(request.get("action"))) {
                return DISCOVER;
            }
            if (block != null) {
                block.await();
            }
            return runResponse;
        };
        runs = new TestRunManager(executor, Duration.ofMinutes(30), Clock.systemUTC());
        return new TestingService(runs, p -> decision, FrameworkBundle.load(), () -> "2.1.0");
    }

    @After
    public void tearDown() {
        if (block != null) {
            block.countDown();
        }
        if (runs != null) {
            runs.shutdown();
        }
    }

    private TestingRoutes.HttpReply run(String body) {
        return TestingRoutes.handleRun(service(), "application/json; charset=utf-8", body, Duration.ofSeconds(5));
    }

    @Test
    public void infoReportsVersions() {
        TestingRoutes.HttpReply r = TestingRoutes.handleInfo(service(), "Child");
        assertEquals(200, r.status());
        assertEquals("2.1.0", r.json().get("module_version").getAsString());
        assertEquals("2.0.1", r.json().get("framework_version").getAsString());
        assertEquals(FrameworkBundle.load().hash(), r.json().get("framework_hash").getAsString());
        assertTrue(r.json().get("runs_allowed").getAsBoolean());
        assertTrue(r.json().get("refusal_reason").isJsonNull());
    }

    @Test
    public void infoWithBadProjectIs400() {
        assertEquals(400, TestingRoutes.handleInfo(service(), "../x").status());
    }

    @Test
    public void discoverReturnsWebdevShapeAndNeverRuns() {
        TestingRoutes.HttpReply r = run("{\"project\":\"Child\",\"discover\":true,\"module\":\"a.__tests__\"}");
        assertEquals(200, r.status());
        assertEquals(1, r.json().get("count").getAsInt());
        assertEquals("a.__tests__", r.json().getAsJsonArray("discovered_modules").get(0).getAsString());
        assertEquals(List.of("discover"), actions);
    }

    @Test
    public void passingRunIs200WithResult() {
        TestingRoutes.HttpReply r = run("{\"project\":\"Child\",\"format\":\"json\"}");
        assertEquals(200, r.status());
        assertEquals(2, r.json().get("passed").getAsInt());
    }

    @Test
    public void failingRunIs207() {
        runResponse = FAIL;
        TestingRoutes.HttpReply r = run("{\"project\":\"Child\"}");
        assertEquals(207, r.status());
        assertEquals(1, r.json().get("failed").getAsInt());
    }

    @Test
    public void missingProjectIs400() {
        assertEquals(400, run("{}").status());
    }

    @Test
    public void malformedBodyIs400() {
        assertEquals(400, run("{not json").status());
    }

    @Test
    public void nonJsonFormatIs400() {
        TestingRoutes.HttpReply r = run("{\"project\":\"Child\",\"format\":\"junit\"}");
        assertEquals(400, r.status());
        assertTrue(r.json().get("error").getAsString().contains("json only"));
        assertFalse(actions.contains("run"));
    }

    @Test
    public void invalidSelectionIs400WithRunnerMessage() {
        runResponse = "{\"kind\":\"invalid\",\"error\":\"not a test module in scope: nope\"}";
        TestingRoutes.HttpReply r = run("{\"project\":\"Child\",\"module\":\"nope\"}");
        assertEquals(400, r.status());
        assertEquals("not a test module in scope: nope", r.json().get("error").getAsString());
    }

    @Test
    public void gateRefusalIs403() {
        decision = new TestingGate.GateDecision(false, "production mode is on");
        TestingRoutes.HttpReply r = run("{\"project\":\"Child\"}");
        assertEquals(403, r.status());
        assertEquals("production mode is on", r.json().get("error").getAsString());
    }

    @Test
    public void runInProgressIs409() {
        block = new CountDownLatch(1);
        TestingService s = service();
        s.start("Child", false, null, null, null, "all", null);
        TestingRoutes.HttpReply r = TestingRoutes.handleRun(s, "application/json", "{\"project\":\"Child\"}", Duration.ofSeconds(5));
        assertEquals(409, r.status());
        assertTrue(r.json().get("error").getAsString().contains("already in progress"));
    }

    @Test
    public void runnerErrorIs500WithTraceback() {
        runResponse = "{\"kind\":\"error\",\"error\":\"boom\",\"traceback\":\"tb\"}";
        TestingRoutes.HttpReply r = run("{\"project\":\"Child\"}");
        assertEquals(500, r.status());
        assertEquals("boom", r.json().get("error").getAsString());
        assertEquals("tb", r.json().get("traceback").getAsString());
    }

    @Test
    public void optionsReachTheRunner() {
        JsonObject body = new JsonObject();
        body.addProperty("project", "Child");
        body.addProperty("include_inherited", true);
        body.addProperty("mode", "unit");
        body.addProperty("exclude", "pkg.slow");
        assertEquals(200, run(body.toString()).status());
    }

    @Test
    public void nonJsonContentTypeIs415() {
        // A cross-site form or no-cors POST cannot send application/json without a preflight.
        for (String type : new String[]{"text/plain", "application/x-www-form-urlencoded", null}) {
            TestingRoutes.HttpReply r = TestingRoutes.handleRun(service(), type, "{\"project\":\"Child\"}",
                    Duration.ofSeconds(5));
            assertEquals(String.valueOf(type), 415, r.status());
        }
        assertFalse(actions.contains("run"));
    }
}
