package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.dto.TestRunStatus;
import com.google.gson.JsonParser;
import org.junit.After;
import org.junit.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class TestRunManagerTest {

    /** A clock the test moves by hand. */
    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-03T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static final String OK = "{\"kind\":\"ok\",\"result\":{\"passed\":1,\"failed\":0,\"errors\":0,\"modules\":[]},"
            + "\"junit\":\"<testsuites/>\",\"framework_source\":\"module\",\"project_framework_version\":null}";

    private final MutableClock clock = new MutableClock();
    private TestRunManager manager;

    private TestRunManager manager(TestExecutor executor, Duration timeout) {
        manager = new TestRunManager(executor, timeout, clock);
        return manager;
    }

    @After
    public void tearDown() {
        if (manager != null) {
            manager.shutdown();
        }
    }

    private static Map<String, Object> request() {
        Map<String, Object> r = new HashMap<>();
        r.put("action", "run");
        return r;
    }

    private TestRunStatus await(String runId) {
        return manager.await(runId, Duration.ofSeconds(5));
    }

    @Test
    public void aRejectedSubmitDoesNotLeaveTheProjectBusy() {
        manager(((project, request, listener) -> OK), Duration.ofMinutes(30));
        manager.shutdown();
        for (int i = 0; i < 2; i++) {
            try {
                manager.start("P", request());
                fail("a stopped manager cannot start a run");
            } catch (java.util.concurrent.RejectedExecutionException expected) {
                // The second attempt must fail the same way, not as "already in progress".
            }
        }
    }

    @Test
    public void runCompletesWithResult() {
        manager(((project, request, listener) -> OK), Duration.ofMinutes(30));
        String id = manager.start("P", request());
        TestRunStatus s = await(id);
        assertEquals("COMPLETED", s.getState());
        assertEquals("P", s.getProjectName());
        assertEquals(1, JsonParser.parseString(s.getResultJson()).getAsJsonObject().get("passed").getAsInt());
        assertEquals("<testsuites/>", s.getJunitXml());
        assertEquals("module", s.getFrameworkSource());
        assertNull(s.getProjectFrameworkVersion());
    }

    @Test
    public void progressIsVisibleWhileRunning() throws Exception {
        CountDownLatch reported = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        manager((project, request, listener) -> {
            listener.moduleDone("{\"module\":\"a.__tests__\",\"passed\":1}");
            reported.countDown();
            release.await();
            return OK;
        }, Duration.ofMinutes(30));
        String id = manager.start("P", request());
        assertTrue(reported.await(5, TimeUnit.SECONDS));
        TestRunStatus s = manager.status(id);
        assertEquals("RUNNING", s.getState());
        assertEquals(1, s.getModulesDone());
        assertEquals(1, JsonParser.parseString(s.getPartialResultsJson()).getAsJsonArray().size());
        release.countDown();
        assertEquals("COMPLETED", await(id).getState());
    }

    @Test
    public void secondRunForSameProjectIsRefused() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        manager((project, request, listener) -> {
            release.await();
            return OK;
        }, Duration.ofMinutes(30));
        manager.start("P", request());
        try {
            manager.start("P", request());
            fail("expected a refusal");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("already in progress for project 'P'"));
        }
        assertNotNull(manager.start("Q", request()));
        release.countDown();
    }

    @Test
    public void projectIsFreeAgainAfterARunFinishes() throws Exception {
        manager(((project, request, listener) -> OK), Duration.ofMinutes(30));
        await(manager.start("P", request()));
        // A finished run's state is set before its thread releases the project lock.
        manager.awaitIdle("P", Duration.ofSeconds(5));
        assertEquals("COMPLETED", await(manager.start("P", request())).getState());
    }

    @Test
    public void cancelSetsFlagAndEndsCancelled() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        manager((project, request, listener) -> {
            started.countDown();
            while (!listener.isCancelled()) {
                Thread.sleep(5);
            }
            return "{\"kind\":\"cancelled\",\"result\":{\"cancelled\":true,\"modules\":[]}}";
        }, Duration.ofMinutes(30));
        String id = manager.start("P", request());
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertTrue(manager.cancel(id));
        TestRunStatus s = await(id);
        assertEquals("CANCELLED", s.getState());
        assertNotNull(s.getResultJson());
        assertFalse(manager.cancel(id));
    }

    @Test
    public void invalidMapsToInvalidState() {
        manager(((project, request, listener) -> "{\"kind\":\"invalid\",\"error\":\"test requires module\"}"),
                Duration.ofMinutes(30));
        TestRunStatus s = await(manager.start("P", request()));
        assertEquals("INVALID", s.getState());
        assertEquals("test requires module", s.getError());
    }

    @Test
    public void runnerErrorMapsToFailedWithTraceback() {
        manager(((project, request, listener) -> "{\"kind\":\"error\",\"error\":\"boom\",\"traceback\":\"tb\"}"),
                Duration.ofMinutes(30));
        TestRunStatus s = await(manager.start("P", request()));
        assertEquals("FAILED", s.getState());
        assertEquals("boom", s.getError());
        assertEquals("tb", s.getTraceback());
    }

    @Test
    public void executorExceptionMapsToFailed() {
        manager(((project, request, listener) -> {
            throw new IllegalArgumentException("unknown project: P");
        }), Duration.ofMinutes(30));
        TestRunStatus s = await(manager.start("P", request()));
        assertEquals("FAILED", s.getState());
        assertTrue(s.getError(), s.getError().contains("unknown project: P"));
    }

    @Test
    public void timeoutKeepsLockUntilThreadEnds() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        manager((project, request, listener) -> {
            started.countDown();
            release.await();
            return OK;
        }, Duration.ofMinutes(30));
        String id = manager.start("P", request());
        assertTrue(started.await(5, TimeUnit.SECONDS));
        clock.advance(Duration.ofMinutes(31));
        TestRunStatus s = manager.status(id);
        assertEquals("TIMED_OUT", s.getState());
        assertTrue(s.getError(), s.getError().contains("stays locked"));
        try {
            manager.start("P", request());
            fail("the project must stay locked while the timed-out run's thread is alive");
        } catch (IllegalStateException expected) {
            // locked
        }
        release.countDown();
        assertEquals("TIMED_OUT", await(id).getState());
        manager.awaitIdle("P", Duration.ofSeconds(5));
        assertNotNull(manager.start("P", request()));
    }

    @Test
    public void aRunPastItsTimeoutStopsBeforeTheNextModuleWithoutPolling() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean stopAsked = new java.util.concurrent.atomic.AtomicBoolean();
        manager((project, request, listener) -> {
            // The first module takes longer than the timeout; nobody is polling.
            clock.advance(Duration.ofMinutes(31));
            stopAsked.set(listener.isCancelled());
            return OK;
        }, Duration.ofMinutes(30));
        manager.start("P", request());
        manager.awaitIdle("P", Duration.ofSeconds(5));
        assertTrue("the runner must be told to stop once the timeout has passed", stopAsked.get());
    }

    @Test
    public void aRunThatFinishesPastItsTimeoutEndsTimedOut() throws Exception {
        manager((project, request, listener) -> {
            clock.advance(Duration.ofMinutes(31));
            return OK;
        }, Duration.ofMinutes(30));
        String id = manager.start("P", request());
        manager.awaitIdle("P", Duration.ofSeconds(5));
        assertEquals("TIMED_OUT", manager.status(id).getState());
    }

    @Test
    public void aRunThatThrowsPastItsTimeoutEndsTimedOut() throws Exception {
        manager((project, request, listener) -> {
            clock.advance(Duration.ofMinutes(31));
            throw new IllegalStateException("executor broke");
        }, Duration.ofMinutes(30));
        String id = manager.start("P", request());
        manager.awaitIdle("P", Duration.ofSeconds(5));
        assertEquals("TIMED_OUT", manager.status(id).getState());
    }

    @Test
    public void finishedRunsExpireAfterTenMinutes() {
        manager(((project, request, listener) -> OK), Duration.ofMinutes(30));
        String id = manager.start("P", request());
        await(id);
        clock.advance(Duration.ofMinutes(11));
        try {
            manager.status(id);
            fail("expected unknown run id");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("unknown run id"));
        }
    }

    @Test
    public void onlyTwentyFinishedRunsAreKept() {
        manager(((project, request, listener) -> OK), Duration.ofMinutes(30));
        String first = manager.start("P0", request());
        await(first);
        for (int i = 1; i <= 20; i++) {
            clock.advance(Duration.ofSeconds(1));
            await(manager.start("P" + i, request()));
        }
        try {
            manager.status(first);
            fail("the oldest finished run should have been dropped");
        } catch (IllegalArgumentException expected) {
            // dropped
        }
    }

    @Test
    public void discoverIsSynchronousAndUnlocked() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        manager((project, request, listener) -> {
            if ("discover".equals(request.get("action"))) {
                return "{\"kind\":\"ok\",\"result\":{\"discovered_modules\":[],\"count\":0}}";
            }
            release.await();
            return OK;
        }, Duration.ofMinutes(30));
        manager.start("P", request());
        String r = manager.discover("P", false);
        assertTrue(r, r.contains("discovered_modules"));
        release.countDown();
    }
}
