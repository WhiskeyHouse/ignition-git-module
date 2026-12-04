package com.axone_io.ignition.git.testing;

/**
 * Called from the Jython bootstrap while a run is in progress.
 */
public interface TestRunListener {
    /** One test module finished; the argument is the runner's module result as JSON. */
    void moduleDone(String moduleResultJson);

    /** Checked after each module; true stops the run before the next module. */
    boolean isCancelled();
}
