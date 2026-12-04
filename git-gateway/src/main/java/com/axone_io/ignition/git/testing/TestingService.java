package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.dto.TestDiscovery;
import com.axone_io.ignition.git.dto.TestRunStatus;
import com.axone_io.ignition.git.dto.TestingInfo;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The one entry point for test discovery and runs, shared by the RPC methods and the HTTP routes,
 * so both get the same validation and the same safety gate.
 */
public class TestingService {
    private static final Pattern PROJECT_NAME = Pattern.compile("[A-Za-z0-9_-]+");

    private final TestRunManager runs;
    private final Function<String, TestingGate.GateDecision> gate;
    private final FrameworkBundle bundle;
    private final Supplier<String> moduleVersion;

    public TestingService(TestRunManager runs, Function<String, TestingGate.GateDecision> gate,
                          FrameworkBundle bundle, Supplier<String> moduleVersion) {
        this.runs = runs;
        this.gate = gate;
        this.bundle = bundle;
        this.moduleVersion = moduleVersion;
    }

    /** @param project may be null: then only gateway-wide conditions decide {@code runsAllowed} */
    public TestingInfo info(String project) {
        if (project != null) {
            checkProject(project);
        }
        TestingGate.GateDecision decision = gate.apply(project);
        TestingInfo info = new TestingInfo();
        info.setModuleVersion(moduleVersion.get());
        info.setFrameworkVersion(bundle.version());
        info.setFrameworkHash(bundle.hash());
        info.setRunsAllowed(decision.allowed());
        info.setRefusalReason(decision.reason());
        return info;
    }

    /** The raw discover response from the bootstrap (WebDev route shape under {@code result}). */
    public JsonObject discoverResponse(String project, boolean includeInherited) throws Exception {
        checkProject(project);
        JsonObject r = JsonParser.parseString(runs.discover(project, includeInherited)).getAsJsonObject();
        String kind = text(r, "kind");
        if ("invalid".equals(kind)) {
            throw new IllegalArgumentException(text(r, "error"));
        }
        if (!"ok".equals(kind)) {
            throw new IllegalStateException("test discovery failed: " + text(r, "error"));
        }
        return r;
    }

    public TestDiscovery discover(String project, boolean includeInherited) throws Exception {
        JsonObject r = discoverResponse(project, includeInherited);
        JsonObject result = r.getAsJsonObject("result");
        TestDiscovery d = new TestDiscovery();
        List<String> modules = new ArrayList<>();
        for (JsonElement m : result.getAsJsonArray("discovered_modules")) {
            modules.add(m.getAsString());
        }
        d.setModules(modules);
        d.setFrameworkVersion(text(result, "framework_version"));
        d.setFrameworkSource(text(r, "framework_source"));
        d.setProjectFrameworkVersion(text(r, "project_framework_version"));
        return d;
    }

    /**
     * @throws SecurityException        when the safety gate refuses runs for this project
     * @throws IllegalStateException    while the project already has a run in progress
     * @throws IllegalArgumentException for an invalid project name
     */
    public String start(String project, boolean includeInherited, String packagePrefix, String module,
                        String test, String mode, List<String> exclude) {
        checkProject(project);
        TestingGate.GateDecision decision = gate.apply(project);
        if (!decision.allowed()) {
            throw new SecurityException(decision.reason());
        }
        Map<String, Object> request = new HashMap<>();
        request.put("include_inherited", includeInherited);
        request.put("package", blankToNull(packagePrefix));
        request.put("module", blankToNull(module));
        request.put("test", blankToNull(test));
        String m = blankToNull(mode);
        request.put("mode", m == null ? "all" : m);
        request.put("exclude", cleanList(exclude));
        return runs.start(project, request);
    }

    public TestRunStatus runAndWait(String project, boolean includeInherited, String packagePrefix, String module,
                                    String test, String mode, List<String> exclude, Duration max) {
        String id = start(project, includeInherited, packagePrefix, module, test, mode, exclude);
        return runs.await(id, max);
    }

    public TestRunStatus status(String runId) {
        return runs.status(runId);
    }

    public boolean cancel(String runId) {
        return runs.cancel(runId);
    }

    private static void checkProject(String project) {
        if (project == null || !PROJECT_NAME.matcher(project).matches()) {
            throw new IllegalArgumentException("invalid project name: " + project);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static List<String> cleanList(List<String> values) {
        if (values == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String v : values) {
            String c = blankToNull(v);
            if (c != null) {
                out.add(c);
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }
}
