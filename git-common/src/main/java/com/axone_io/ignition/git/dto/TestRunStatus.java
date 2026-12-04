package com.axone_io.ignition.git.dto;

import java.io.Serializable;

/**
 * Status of one test run, polled by the Designer over RPC.
 *
 * <p>{@code state}: RUNNING, COMPLETED, CANCELLED, INVALID, FAILED or TIMED_OUT.
 * {@code partialResultsJson} is a JSON array of the module results reported so far;
 * {@code resultJson} is the runner's result tree once the run has ended.</p>
 */
public class TestRunStatus implements Serializable {
    private static final long serialVersionUID = 1L;
    private String runId;
    private String projectName;
    private String state;
    private int modulesDone;
    private String partialResultsJson;
    private String resultJson;
    private String junitXml;
    private String error;
    private String traceback;
    private String frameworkSource;
    private String projectFrameworkVersion;
    private long startedAt;
    private long finishedAt;

    public TestRunStatus() {
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public String getProjectName() {
        return projectName;
    }

    public void setProjectName(String projectName) {
        this.projectName = projectName;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public int getModulesDone() {
        return modulesDone;
    }

    public void setModulesDone(int modulesDone) {
        this.modulesDone = modulesDone;
    }

    public String getPartialResultsJson() {
        return partialResultsJson;
    }

    public void setPartialResultsJson(String partialResultsJson) {
        this.partialResultsJson = partialResultsJson;
    }

    public String getResultJson() {
        return resultJson;
    }

    public void setResultJson(String resultJson) {
        this.resultJson = resultJson;
    }

    public String getJunitXml() {
        return junitXml;
    }

    public void setJunitXml(String junitXml) {
        this.junitXml = junitXml;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public String getTraceback() {
        return traceback;
    }

    public void setTraceback(String traceback) {
        this.traceback = traceback;
    }

    public String getFrameworkSource() {
        return frameworkSource;
    }

    public void setFrameworkSource(String frameworkSource) {
        this.frameworkSource = frameworkSource;
    }

    public String getProjectFrameworkVersion() {
        return projectFrameworkVersion;
    }

    public void setProjectFrameworkVersion(String projectFrameworkVersion) {
        this.projectFrameworkVersion = projectFrameworkVersion;
    }

    public long getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(long startedAt) {
        this.startedAt = startedAt;
    }

    public long getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(long finishedAt) {
        this.finishedAt = finishedAt;
    }
}
