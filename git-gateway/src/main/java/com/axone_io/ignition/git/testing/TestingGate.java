package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.GatewayHook;
import com.axone_io.ignition.git.commissioning.utils.GitCommissioningUtils;
import com.axone_io.ignition.git.records.GitProjectsConfigRecord;
import simpleorm.dataset.SQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * The one safety gate for running tests, applied to RPC and HTTP alike. Discovery is never gated.
 */
public final class TestingGate {
    private static final Logger logger = LoggerFactory.getLogger(TestingGate.class);

    private static final Set<String> DEVELOPMENT_MODES = Set.of("development", "dev");
    private static final String HINT =
            " Set testing_allowInProduction: true for this project in git.yaml to allow it.";

    private TestingGate() {
    }

    /** {@code reason} is null when allowed. */
    public record GateDecision(boolean allowed, String reason) {
        static GateDecision allow() {
            return new GateDecision(true, null);
        }
    }

    public static GateDecision decide(boolean productionMode, Optional<String> activeDeploymentMode,
                                      boolean allowInProduction) {
        if (allowInProduction) {
            return GateDecision.allow();
        }
        if (productionMode) {
            return new GateDecision(false,
                    "Running tests is disabled: production mode is on for this project." + HINT);
        }
        String mode = activeDeploymentMode.map(String::trim).orElse("");
        if (!mode.isEmpty() && !DEVELOPMENT_MODES.contains(mode.toLowerCase(Locale.ROOT))) {
            return new GateDecision(false,
                    "Running tests is disabled: the gateway deployment mode '" + mode
                            + "' is not a development mode." + HINT);
        }
        return GateDecision.allow();
    }

    /** Refusal when the project's record cannot be read. The cause goes to the gateway log, not the client. */
    static GateDecision unreadableRecord() {
        return new GateDecision(false,
                "Running tests is disabled: the project's production-mode setting could not be read."
                        + " See the gateway log.");
    }

    /** The gate for a project on this gateway. */
    /** A project name safe to log: anything outside a valid project name becomes '?'. */
    static String forLog(String projectName) {
        return projectName == null ? "null" : projectName.replaceAll("[^A-Za-z0-9_-]", "?");
    }

    public static GateDecision forProject(String projectName) {
        boolean productionMode = false;
        if (projectName != null) {
            try {
                // A project the module does not track has no record, so no production mode.
                GitProjectsConfigRecord record = GatewayHook.context.getPersistenceInterface().queryOne(
                        new SQuery<>(GitProjectsConfigRecord.META)
                                .eq(GitProjectsConfigRecord.ProjectName, projectName));
                productionMode = record != null && record.getProductionMode();
            } catch (Exception e) {
                // Fail closed: an unreadable record must not look like "not production".
                logger.warn("Could not read the git config for project '{}'", forLog(projectName), e);
                return unreadableRecord();
            }
        }
        Optional<String> deploymentMode = GatewayHook.context.getConfigurationManager().getActiveMode();
        boolean allow = projectName != null && GitCommissioningUtils.allowsTestingInProduction(projectName);
        return decide(productionMode, deploymentMode, allow);
    }
}
