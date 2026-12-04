package com.axone_io.ignition.git.dto;

import java.io.Serializable;

/**
 * The module's testing framework and whether this project may run tests. Travels over RPC.
 */
public class TestingInfo implements Serializable {
    private static final long serialVersionUID = 1L;
    private String moduleVersion;
    private String frameworkVersion;
    private String frameworkHash;
    private boolean runsAllowed;
    private String refusalReason;

    public TestingInfo() {
    }

    public String getModuleVersion() {
        return moduleVersion;
    }

    public void setModuleVersion(String moduleVersion) {
        this.moduleVersion = moduleVersion;
    }

    public String getFrameworkVersion() {
        return frameworkVersion;
    }

    public void setFrameworkVersion(String frameworkVersion) {
        this.frameworkVersion = frameworkVersion;
    }

    public String getFrameworkHash() {
        return frameworkHash;
    }

    public void setFrameworkHash(String frameworkHash) {
        this.frameworkHash = frameworkHash;
    }

    public boolean isRunsAllowed() {
        return runsAllowed;
    }

    public void setRunsAllowed(boolean runsAllowed) {
        this.runsAllowed = runsAllowed;
    }

    public String getRefusalReason() {
        return refusalReason;
    }

    public void setRefusalReason(String refusalReason) {
        this.refusalReason = refusalReason;
    }
}
