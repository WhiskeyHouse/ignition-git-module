package com.axone_io.ignition.git.testing;

/**
 * Which run the panel is polling, and whether a status request is already in flight. Used on the
 * EDT only. A reply is applied only when it belongs to the current run, so a late reply for an
 * earlier run cannot end polling for a newer one.
 */
final class RunPoll {
    private String runId;
    private boolean inFlight;

    void begin(String id) {
        runId = id;
        inFlight = false;
    }

    void end() {
        runId = null;
        inFlight = false;
    }

    String current() {
        return runId;
    }

    /** The run id to request status for now, or null when there is no run or a request is in flight. */
    String nextPoll() {
        if (runId == null || inFlight) {
            return null;
        }
        inFlight = true;
        return runId;
    }

    /** True when a reply for {@code id} belongs to the current run and should be applied. */
    boolean accept(String id) {
        if (runId == null || !runId.equals(id)) {
            return false;
        }
        inFlight = false;
        return true;
    }
}
