package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.GatewayHook;
import com.inductiveautomation.ignition.common.script.ScriptManager;
import org.python.core.Py;
import org.python.core.PyObject;
import org.python.core.PyStringMap;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Runs the Jython bootstrap in the target project's gateway script context, so test modules
 * import project scripts natively.
 */
public class ProjectScriptTestExecutor implements TestExecutor {
    private static final String BOOTSTRAP = "/com/axone_io/ignition/git/testing/bootstrap.py";

    private final FrameworkBundle bundle;
    private final String bootstrapSource;

    public ProjectScriptTestExecutor(FrameworkBundle bundle) {
        this.bundle = bundle;
        this.bootstrapSource = readBootstrap();
    }

    @Override
    public String execute(String projectName, Map<String, Object> request, TestRunListener listener) throws Exception {
        ScriptManager scripts = GatewayHook.context.getProjectManager().getProjectScriptManager(projectName);
        if (scripts == null) {
            throw new IllegalArgumentException("unknown project: " + projectName);
        }
        PyStringMap locals = scripts.createLocalsMap();
        locals.__setitem__("ign_framework", Py.java2py(bundle.files()));
        locals.__setitem__("ign_framework_version", Py.java2py(bundle.version()));
        locals.__setitem__("ign_framework_hash", Py.java2py(bundle.hash()));
        locals.__setitem__("ign_request", Py.java2py(request));
        locals.__setitem__("ign_listener", listener == null ? Py.None : Py.java2py(listener));
        // ScriptManager.runCode(code, a, b) calls Py.runCode(code, a, b), whose order is (locals, globals).
        // Passing the fresh map first keeps the bootstrap's names (ign_response) out of the
        // project's shared script globals.
        scripts.runCode(bootstrapSource, locals, scripts.getGlobals(), "<git-testing-bootstrap>");
        PyObject response = locals.__finditem__("ign_response");
        if (response == null || response == Py.None) {
            throw new IllegalStateException("the test bootstrap returned no response");
        }
        return response.toString();
    }

    private static String readBootstrap() {
        try (InputStream in = ProjectScriptTestExecutor.class.getResourceAsStream(BOOTSTRAP)) {
            if (in == null) {
                throw new IllegalStateException("bootstrap.py missing from the module");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
