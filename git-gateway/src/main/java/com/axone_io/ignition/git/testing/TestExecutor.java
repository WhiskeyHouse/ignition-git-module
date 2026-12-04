package com.axone_io.ignition.git.testing;

import java.util.Map;

/**
 * Executes the Jython bootstrap for one request and returns its {@code ign_response} JSON.
 */
@FunctionalInterface
public interface TestExecutor {
    /**
     * @param request  bootstrap request keys: action, project, include_inherited, package,
     *                 module, test, mode, exclude
     * @param listener progress and cancellation; null for discovery
     */
    String execute(String projectName, Map<String, Object> request, TestRunListener listener) throws Exception;
}
