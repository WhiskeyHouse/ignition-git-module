package com.axone_io.ignition.git.commissioning.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A gateway restart while a project is being cloned leaves a non-empty project folder that
 * Ignition never registered. Every later start then failed in projectManager.create with
 * "exists but is not empty", so the project never came back until the filesystem was replaced.
 * Such a folder is cleared before create. A folder holding project.json is never treated as
 * leftover: it may be a developer's mounted checkout that Ignition failed to load.
 */
public class LeftoverCloneTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void aFolderWithGitButNoProjectJsonIsLeftover() throws Exception {
        File dir = tmp.newFolder("QSI");
        new File(dir, ".git").mkdir();
        Files.writeString(dir.toPath().resolve("README.md"), "partial checkout");

        assertTrue(GitCommissioningUtils.isLeftoverClone(dir.toPath()));
    }

    @Test
    public void aFolderWithProjectJsonIsNotLeftover() throws Exception {
        File dir = tmp.newFolder("WHK-Global");
        new File(dir, ".git").mkdir();
        Files.writeString(dir.toPath().resolve("project.json"), "{}");

        assertFalse(GitCommissioningUtils.isLeftoverClone(dir.toPath()));
    }

    @Test
    public void anEmptyFolderIsNotLeftover() throws Exception {
        assertFalse(GitCommissioningUtils.isLeftoverClone(tmp.newFolder("Empty").toPath()));
    }

    @Test
    public void aMissingFolderIsNotLeftover() {
        Path missing = tmp.getRoot().toPath().resolve("Missing");

        assertFalse(GitCommissioningUtils.isLeftoverClone(missing));
    }
}
