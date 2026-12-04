package com.axone_io.ignition.git.dto;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * A project's test modules and which framework copy serves them. Travels over RPC.
 */
public class TestDiscovery implements Serializable {
    private static final long serialVersionUID = 1L;
    private List<String> modules = new ArrayList<>();
    private String frameworkVersion;
    private String frameworkSource;
    private String projectFrameworkVersion;

    public TestDiscovery() {
    }

    public List<String> getModules() {
        return modules;
    }

    public void setModules(List<String> modules) {
        this.modules = modules;
    }

    public String getFrameworkVersion() {
        return frameworkVersion;
    }

    public void setFrameworkVersion(String frameworkVersion) {
        this.frameworkVersion = frameworkVersion;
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
}
