package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.dto.TestRunStatus;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs tests asynchronously, one run per project at a time, and keeps their status for polling.
 *
 * <p>Cancel and timeout stop a run between test modules; a module that never returns keeps its
 * project locked until it does. Finished runs are kept for {@link #RETENTION} and at most
 * {@link #MAX_FINISHED} of them.</p>
 */
public class TestRunManager {
    private static final Logger logger = LoggerFactory.getLogger(TestRunManager.class);

    static final Duration RETENTION = Duration.ofMinutes(10);
    static final int MAX_FINISHED = 20;

    private final TestExecutor executor;
    private final Duration timeout;
    private final Clock clock;
    private final ExecutorService pool;

    private final Map<String, Run> runs = new HashMap<>();
    private final Map<String, Run> activeByProject = new HashMap<>();

    public TestRunManager(TestExecutor executor, Duration timeout, Clock clock) {
        this.executor = executor;
        this.timeout = timeout;
        this.clock = clock;
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "git-testing-run-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** One run's mutable state; every field is guarded by the Run's own monitor. */
    private final class Run implements TestRunListener {
        final String id = UUID.randomUUID().toString();
        final String project;
        final long startedAt;
        final CountDownLatch threadDone = new CountDownLatch(1);
        final List<String> partial = new ArrayList<>();
        volatile boolean cancelled;
        String state = "RUNNING";
        long finishedAt;
        String resultJson;
        String junitXml;
        String error;
        String traceback;
        String frameworkSource;
        String projectFrameworkVersion;

        Run(String project) {
            this.project = project;
            this.startedAt = clock.millis();
        }

        @Override
        public synchronized void moduleDone(String moduleResultJson) {
            partial.add(moduleResultJson);
        }

        /** Also true once the timeout has passed, so the runner stops before its next module. */
        @Override
        public boolean isCancelled() {
            checkTimeout();
            return cancelled;
        }

        synchronized boolean isRunning() {
            return "RUNNING".equals(state);
        }

        synchronized void end(String newState) {
            if ("RUNNING".equals(state)) {
                state = newState;
                finishedAt = clock.millis();
            }
        }

        /** Marks a run that outlived the timeout; the thread may still be inside a module. */
        synchronized void checkTimeout() {
            if ("RUNNING".equals(state) && clock.millis() - startedAt > timeout.toMillis()) {
                cancelled = true;
                state = "TIMED_OUT";
                finishedAt = clock.millis();
                error = "timed out after " + timeout.toMinutes()
                        + " min; the project stays locked until the running test module returns";
            }
        }

        synchronized TestRunStatus snapshot() {
            TestRunStatus s = new TestRunStatus();
            s.setRunId(id);
            s.setProjectName(project);
            s.setState(state);
            s.setModulesDone(partial.size());
            JsonArray arr = new JsonArray();
            for (String p : partial) {
                arr.add(JsonParser.parseString(p));
            }
            s.setPartialResultsJson(arr.toString());
            s.setResultJson(resultJson);
            s.setJunitXml(junitXml);
            s.setError(error);
            s.setTraceback(traceback);
            s.setFrameworkSource(frameworkSource);
            s.setProjectFrameworkVersion(projectFrameworkVersion);
            s.setStartedAt(startedAt);
            s.setFinishedAt(finishedAt);
            return s;
        }

        synchronized void applyResponse(String responseJson) {
            // A run that outlived the timeout ends TIMED_OUT even if nobody polled it.
            checkTimeout();
            JsonObject r = JsonParser.parseString(responseJson).getAsJsonObject();
            frameworkSource = string(r, "framework_source");
            projectFrameworkVersion = string(r, "project_framework_version");
            JsonElement result = r.get("result");
            resultJson = result == null || result.isJsonNull() ? null : result.toString();
            junitXml = string(r, "junit");
            if (error == null) {
                error = string(r, "error");
            }
            traceback = string(r, "traceback");
            String kind = string(r, "kind");
            if ("ok".equals(kind)) {
                end("COMPLETED");
            } else if ("cancelled".equals(kind)) {
                end("CANCELLED");
            } else if ("invalid".equals(kind)) {
                end("INVALID");
            } else {
                end("FAILED");
            }
        }

        synchronized void fail(Exception e) {
            checkTimeout();
            if (error == null) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            end("FAILED");
        }
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    /**
     * Starts a run.
     *
     * @throws IllegalStateException while the project's previous run is still executing
     */
    public String start(String projectName, Map<String, Object> request) {
        Run run;
        synchronized (this) {
            purge();
            Run active = activeByProject.get(projectName);
            if (active != null) {
                throw new IllegalStateException(
                        "a test run is already in progress for project '" + projectName + "'");
            }
            run = new Run(projectName);
            runs.put(run.id, run);
            activeByProject.put(projectName, run);
        }
        Map<String, Object> req = new HashMap<>(request);
        req.put("action", "run");
        req.put("project", projectName);
        try {
            pool.submit(() -> execute(run, req));
        } catch (RuntimeException e) {
            // No worker owns the run, so nothing else would release the project.
            synchronized (this) {
                activeByProject.remove(projectName, run);
                runs.remove(run.id);
            }
            run.threadDone.countDown();
            throw e;
        }
        return run.id;
    }

    private void execute(Run run, Map<String, Object> request) {
        try {
            run.applyResponse(executor.execute(run.project, request, run));
        } catch (Exception e) {
            logger.warn("Test run {} for project '{}' failed", run.id, run.project, e);
            run.fail(e);
        } finally {
            synchronized (this) {
                activeByProject.remove(run.project, run);
            }
            run.threadDone.countDown();
        }
    }

    /** @throws IllegalArgumentException for an id that never existed or was dropped */
    public TestRunStatus status(String runId) {
        Run run = find(runId);
        run.checkTimeout();
        return run.snapshot();
    }

    /** Asks a run to stop after its current module. False when it has already ended. */
    public boolean cancel(String runId) {
        Run run = find(runId);
        if (!run.isRunning()) {
            return false;
        }
        run.cancelled = true;
        return true;
    }

    /** Waits until the run has ended or {@code max} has passed, then returns its status. */
    public TestRunStatus await(String runId, Duration max) {
        Run run = find(runId);
        long deadline = System.nanoTime() + max.toNanos();
        try {
            while (true) {
                run.checkTimeout();
                if (!run.isRunning()) {
                    // A finished thread has applied its response; a timed-out one may not have.
                    run.threadDone.await(50, TimeUnit.MILLISECONDS);
                    return run.snapshot();
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return run.snapshot();
                }
                run.threadDone.await(Math.min(left, TimeUnit.MILLISECONDS.toNanos(200)), TimeUnit.NANOSECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return run.snapshot();
        }
    }

    /** Waits until no run holds {@code projectName}'s lock, or {@code max} passes. */
    public void awaitIdle(String projectName, Duration max) throws InterruptedException {
        Run active;
        synchronized (this) {
            active = activeByProject.get(projectName);
        }
        if (active != null) {
            active.threadDone.await(max.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** Lists a project's test modules. Synchronous; never takes the project's run lock. */
    public String discover(String projectName, boolean includeInherited) throws Exception {
        Map<String, Object> req = new HashMap<>();
        req.put("action", "discover");
        req.put("project", projectName);
        req.put("include_inherited", includeInherited);
        return executor.execute(projectName, req, null);
    }

    public void shutdown() {
        pool.shutdownNow();
    }

    private synchronized Run find(String runId) {
        purge();
        Run run = runs.get(runId);
        if (run == null) {
            throw new IllegalArgumentException("unknown run id: " + runId);
        }
        return run;
    }

    /** Drops finished runs older than {@link #RETENTION}, then all but the newest {@link #MAX_FINISHED}. */
    private void purge() {
        long cutoff = clock.millis() - RETENTION.toMillis();
        List<Run> finished = new ArrayList<>();
        for (Run run : new ArrayList<>(runs.values())) {
            run.checkTimeout();
            synchronized (run) {
                if (run.isRunning()) {
                    continue;
                }
                if (run.finishedAt < cutoff) {
                    runs.remove(run.id);
                } else {
                    finished.add(run);
                }
            }
        }
        if (finished.size() > MAX_FINISHED) {
            finished.sort(Comparator.comparingLong(r -> r.finishedAt));
            for (Run run : finished.subList(0, finished.size() - MAX_FINISHED)) {
                runs.remove(run.id);
            }
        }
    }
}
