package com.axone_io.ignition.git.testing;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Before;
import org.junit.Test;
import org.python.core.PyObject;
import org.python.core.PySystemState;
import org.python.util.PythonInterpreter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs bootstrap.py in an off-gateway Jython against the fixture projects under
 * src/test/resources/testing-fixtures (surefire points IGN_TESTING_DATA_DIR there).
 */
public class BootstrapTest {

    private PythonInterpreter py;
    private FrameworkBundle bundle;

    @Before
    public void setUp() {
        py = new PythonInterpreter(null, new PySystemState());
        // The framework's helpers module does `import system`; give it a stub.
        py.exec("import sys, types\n"
                + "_system = types.ModuleType('system')\n"
                + "sys.modules['system'] = _system\n");
        bundle = FrameworkBundle.load();
    }

    /** A listener that records module results and can turn cancelled after N modules. */
    static class RecordingListener implements TestRunListener {
        final List<String> modules = new ArrayList<>();
        int cancelAfter = Integer.MAX_VALUE;

        @Override
        public void moduleDone(String moduleResultJson) {
            modules.add(moduleResultJson);
        }

        @Override
        public boolean isCancelled() {
            return modules.size() >= cancelAfter;
        }
    }

    private static Map<String, Object> request(String action, String project) {
        Map<String, Object> r = new HashMap<>();
        r.put("action", action);
        r.put("project", project);
        r.put("include_inherited", Boolean.FALSE);
        r.put("mode", "all");
        return r;
    }

    private JsonObject run(Map<String, Object> request, TestRunListener listener, String hash) {
        py.set("ign_framework", bundle.files());
        py.set("ign_framework_version", bundle.version());
        py.set("ign_framework_hash", hash);
        py.set("ign_request", request);
        py.set("ign_listener", listener);
        py.exec(bootstrapSource());
        PyObject response = py.get("ign_response");
        return JsonParser.parseString(response.toString()).getAsJsonObject();
    }

    private JsonObject run(Map<String, Object> request, TestRunListener listener) {
        return run(request, listener, bundle.hash());
    }

    private static String bootstrapSource() {
        try (InputStream in = BootstrapTest.class.getResourceAsStream(
                "/com/axone_io/ignition/git/testing/bootstrap.py")) {
            if (in == null) {
                throw new IllegalStateException("bootstrap.py missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void discoverReturnsWebdevShape() {
        JsonObject r = run(request("discover", "Plain"), null);
        assertEquals(r.toString(), "ok", r.get("kind").getAsString());
        assertEquals("module", r.get("framework_source").getAsString());
        JsonObject result = r.getAsJsonObject("result");
        JsonArray mods = result.getAsJsonArray("discovered_modules");
        assertEquals(2, mods.size());
        assertEquals("plain.math.__tests__", mods.get(0).getAsString());
        assertEquals("plain.slow.__tests__", mods.get(1).getAsString());
        assertEquals(2, result.get("count").getAsInt());
        assertEquals("2.0.1", result.get("framework_version").getAsString());
    }

    @Test
    public void runReportsTotalsAndJunit() {
        JsonObject r = run(request("run", "Plain"), new RecordingListener());
        assertEquals(r.toString(), "ok", r.get("kind").getAsString());
        JsonObject result = r.getAsJsonObject("result");
        assertEquals(3, result.get("passed").getAsInt());
        assertEquals(1, result.get("failed").getAsInt());
        assertTrue(r.get("junit").getAsString().contains("<testsuite"));
    }

    @Test
    public void listenerSeesEachModule() {
        RecordingListener listener = new RecordingListener();
        run(request("run", "Plain"), listener);
        assertEquals(2, listener.modules.size());
        for (String m : listener.modules) {
            assertTrue(m, JsonParser.parseString(m).getAsJsonObject().has("module"));
        }
    }

    @Test
    public void cancelStopsAfterCurrentModule() {
        RecordingListener listener = new RecordingListener();
        listener.cancelAfter = 1;
        JsonObject r = run(request("run", "Plain"), listener);
        assertEquals("cancelled", r.get("kind").getAsString());
        JsonObject result = r.getAsJsonObject("result");
        assertTrue(result.get("cancelled").getAsBoolean());
        assertEquals(1, result.getAsJsonArray("modules").size());
        assertEquals(1, listener.modules.size());
    }

    @Test
    public void unknownModuleIsInvalid() {
        Map<String, Object> req = request("run", "Plain");
        req.put("module", "nope.__tests__");
        JsonObject r = run(req, new RecordingListener());
        assertEquals("invalid", r.get("kind").getAsString());
        assertTrue(r.get("error").getAsString().contains("not a test module in scope"));
    }

    @Test
    public void testWithoutModuleIsInvalid() {
        Map<String, Object> req = request("run", "Plain");
        req.put("test", "test_add");
        JsonObject r = run(req, new RecordingListener());
        assertEquals("invalid", r.get("kind").getAsString());
    }

    @Test
    public void excludeListFromJavaIsHonoured() {
        Map<String, Object> req = request("run", "Plain");
        req.put("exclude", List.of("plain.slow"));
        JsonObject r = run(req, new RecordingListener());
        assertEquals(r.toString(), "ok", r.get("kind").getAsString());
        assertEquals(1, r.getAsJsonObject("result").getAsJsonArray("modules").size());
    }

    @Test
    public void projectCopyServesImportsAndUnknownVersionIsNull() {
        // In Ignition the project's own `testing` package imports natively. Off-gateway
        // (no project importer, no __init__.py in the resource layout) the equivalent is a
        // `testing` package already in sys.modules without the seeded marker.
        py.set("own_files", bundle.files());
        py.exec("import sys, types\n"
                + "pkg = types.ModuleType('testing')\n"
                + "pkg.__path__ = []\n"
                + "sys.modules['testing'] = pkg\n"
                + "for rel in sorted(own_files.keySet()):\n"
                + "    parts = rel.split('/')\n"
                + "    if parts[1] == '__tests__' or parts[2] != 'code.py':\n"
                + "        continue\n"
                + "    m = types.ModuleType('testing.' + parts[1])\n"
                + "    sys.modules['testing.' + parts[1]] = m\n"
                + "    setattr(pkg, parts[1], m)\n"
                + "    exec own_files.get(rel) in m.__dict__\n"
                + "del sys.modules['testing.runner'].FRAMEWORK_VERSION\n"
                // A hand-kept copy may predate run(); the vendored runner must drive.
                + "del sys.modules['testing.runner'].run\n");
        JsonObject r = run(request("run", "OwnFramework"), new RecordingListener());
        assertEquals(r.toString(), "ok", r.get("kind").getAsString());
        assertEquals("project", r.get("framework_source").getAsString());
        assertTrue(r.get("project_framework_version").isJsonNull());
        assertEquals(1, r.getAsJsonObject("result").get("passed").getAsInt());
    }

    @Test
    public void brokenProjectCopyIsReportedNotReplaced() {
        // OwnFramework has testing/runner on disk, but off-gateway it cannot be imported:
        // the same as a project copy whose own imports fail. The bundled copy must not stand in.
        JsonObject r = run(request("run", "OwnFramework"), new RecordingListener());
        assertEquals(r.toString(), "error", r.get("kind").getAsString());
        assertEquals("project", r.get("framework_source").getAsString());
        assertTrue(r.toString(), r.get("error").getAsString()
                .startsWith("The project's own testing framework could not be imported"));
        assertFalse(py.eval("'testing.runner' in __import__('sys').modules").__nonzero__());
    }

    @Test
    public void aFailedSeedLeavesNothingToReuse() {
        // helpers cannot import: the seed fails, and must not leave a runner marked with the hash.
        Map<String, String> broken = new java.util.TreeMap<>(bundle.files());
        broken.put("testing/helpers/code.py", "import ign_no_such_module_xyz\n");
        py.set("ign_framework", broken);
        py.set("ign_framework_version", bundle.version());
        py.set("ign_framework_hash", bundle.hash());
        py.set("ign_request", request("run", "Plain"));
        py.set("ign_listener", new RecordingListener());
        py.exec(bootstrapSource());
        JsonObject r = JsonParser.parseString(py.get("ign_response").toString()).getAsJsonObject();
        assertEquals(r.toString(), "error", r.get("kind").getAsString());
        assertFalse("a partial seed must not stay in sys.modules",
                py.eval("any(n == 'testing' or n.startswith('testing.') for n in __import__('sys').modules)").__nonzero__());
        // The complete bundle with the same hash then seeds and runs normally.
        JsonObject ok = run(request("run", "Plain"), new RecordingListener());
        assertEquals(ok.toString(), "ok", ok.get("kind").getAsString());
    }

    @Test
    public void reseedsWhenHashChanges() {
        run(request("run", "Plain"), new RecordingListener(), "hash-one");
        JsonObject r = run(request("run", "Plain"), new RecordingListener(), "hash-two");
        assertEquals(r.toString(), "ok", r.get("kind").getAsString());
        assertEquals("module", r.get("framework_source").getAsString());
        assertEquals("hash-two", py.eval("__import__('sys').modules['testing.runner'].__ign_git_hash__").toString());
    }

    @Test
    public void seededCopyIsReusedWhenHashMatches() {
        run(request("run", "Plain"), new RecordingListener());
        py.exec("import sys\n_first = sys.modules['testing.runner']\n");
        run(request("run", "Plain"), new RecordingListener());
        assertTrue(py.eval("__import__('sys').modules['testing.runner'] is _first").__nonzero__());
        assertFalse(py.eval("hasattr(__import__('sys').modules['testing.runner'], 'nope')").__nonzero__());
    }

    @Test
    public void discoverNeverImportsProjectCode() {
        // Any import of `testing` during discovery would run project code; this finder records it.
        py.exec("import sys\n"
                + "class _Spy(object):\n"
                + "    hits = []\n"
                + "    def find_module(self, name, path=None):\n"
                + "        if name == 'testing' or name.startswith('testing.'):\n"
                + "            _Spy.hits.append(name)\n"
                + "        return None\n"
                + "sys.meta_path.insert(0, _Spy())\n");
        JsonObject r = run(request("discover", "Plain"), null);
        assertEquals(r.toString(), "ok", r.get("kind").getAsString());
        assertEquals("[]", py.eval("str(_Spy.hits)").toString());
        assertFalse(py.eval("'testing' in __import__('sys').modules").__nonzero__());
    }

    @Test
    public void discoverReportsProjectCopyFromDiskWithoutRunningIt() {
        JsonObject r = run(request("discover", "OwnFramework"), null);
        assertEquals(r.toString(), "ok", r.get("kind").getAsString());
        assertEquals("project", r.get("framework_source").getAsString());
        assertEquals("1.5.0", r.get("project_framework_version").getAsString());
        assertEquals(1, r.getAsJsonObject("result").get("count").getAsInt());
    }
}
