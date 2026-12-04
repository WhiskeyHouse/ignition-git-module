package com.axone_io.ignition.git.commissioning.utils;

import com.axone_io.ignition.git.commissioning.ProjectConfigs;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** git.yaml's testing_allowInProduction key. In the parser's package: parseYaml is protected. */
public class TestingAllowYamlTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private ProjectConfigs parse(String... lines) throws Exception {
        Path yaml = tempFolder.newFile().toPath();
        Files.writeString(yaml, String.join("\n", lines));
        return GitCommissioningUtils.parseYaml(yaml);
    }

    private static String[] entry(String project, String allowLine) {
        return new String[]{
                "- repo_uri: https://example.invalid/" + project + ".git",
                "  repo_branch: main",
                "  ignition_projectName: " + project,
                "  ignition_userName: admin@example.com",
                "  user_name: someone",
                "  user_email: someone@example.com",
                "  user_password: placeholder",
                allowLine,
        };
    }

    @Test
    public void onlyTheFlaggedProjectIsAllowed() throws Exception {
        String[] a = entry("A", "  testing_allowInProduction: true");
        String[] b = entry("B", "  production_mode: true");
        String[] all = new String[a.length + b.length];
        System.arraycopy(a, 0, all, 0, a.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        ProjectConfigs configs = parse(all);

        assertTrue(GitCommissioningUtils.allowsTestingInProduction(configs, "A"));
        assertFalse(GitCommissioningUtils.allowsTestingInProduction(configs, "B"));
        assertFalse(GitCommissioningUtils.allowsTestingInProduction(configs, "C"));
    }

    @Test
    public void quotedTrueCounts() throws Exception {
        ProjectConfigs configs = parse(entry("A", "  testing_allowInProduction: \"true\""));
        assertTrue(GitCommissioningUtils.allowsTestingInProduction(configs, "A"));
    }

    @Test
    public void nullConfigsAllowNothing() {
        assertFalse(GitCommissioningUtils.allowsTestingInProduction((ProjectConfigs) null, "A"));
    }
}
