package com.axone_io.ignition.git.managers;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.CheckoutConflictException;
import org.eclipse.jgit.lib.StoredConfig;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ResavedResourcesTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final String SCRIPT = "ignition/script-python/whk/platform/log/resource.json";

    /** As committed by hand: hintScope first, trailing newline. */
    private static final String COMMITTED = "{\n  \"scope\": \"A\",\n  \"version\": 1,\n  \"restricted\": false,\n"
            + "  \"overridable\": true,\n  \"files\": [\n    \"code.py\"\n  ],\n  \"attributes\": {\n"
            + "    \"hintScope\": 2,\n    \"lastModification\": {\n      \"actor\": \"external\",\n"
            + "      \"timestamp\": \"2026-12-01T20:09:32Z\"\n    }\n  }\n}\n";

    /** The same content as an Ignition gateway writes it back after an import. */
    private static final String RESAVED = "{\n  \"scope\": \"A\",\n  \"version\": 1,\n  \"restricted\": false,\n"
            + "  \"overridable\": true,\n  \"files\": [\n    \"code.py\"\n  ],\n  \"attributes\": {\n"
            + "    \"lastModification\": {\n      \"actor\": \"external\",\n"
            + "      \"timestamp\": \"2026-12-01T20:09:32Z\"\n    },\n    \"hintScope\": 2\n  }\n}";

    /** The next commit upstream bumps the timestamp, as every edit to the module does. */
    private static final String UPSTREAM = COMMITTED.replace("2026-12-01T20:09:32Z", "2026-12-02T01:28:43Z");

    // --- sameContent -------------------------------------------------------------------

    @Test
    public void keyOrderAndTrailingNewlineDoNotCount() {
        assertTrue(ResavedResources.sameContent(SCRIPT, COMMITTED, RESAVED));
    }

    @Test
    public void filesListOrderDoesNotCountInResourceJson() {
        String a = "{\"files\":[\"thumbnail.png\",\"view.json\"],\"attributes\":{}}";
        String b = "{\"files\":[\"view.json\",\"thumbnail.png\"],\"attributes\":{}}";
        assertTrue(ResavedResources.sameContent("views/Main/resource.json", a, b));
    }

    @Test
    public void emptyParentDoesNotCountInProjectJson() {
        String committed = "{\"title\":\"Global\",\"enabled\":true,\"inheritable\":true}";
        assertTrue(ResavedResources.sameContent("project.json", committed,
                "{\"title\":\"Global\",\"enabled\":true,\"inheritable\":true,\"parent\":\"\"}"));
        assertFalse(ResavedResources.sameContent("project.json", committed,
                "{\"title\":\"Global\",\"enabled\":true,\"inheritable\":true,\"parent\":\"Base\"}"));
    }

    @Test
    public void aChangedValueCounts() {
        assertFalse(ResavedResources.sameContent(SCRIPT, COMMITTED, UPSTREAM));
    }

    @Test
    public void unparseableTextIsNeverTheSame() {
        assertFalse(ResavedResources.sameContent(SCRIPT, COMMITTED, "{not json"));
    }

    @Test
    public void onlyResourceAndProjectJsonAreConsidered() {
        assertTrue(ResavedResources.isResourceFile(SCRIPT));
        assertTrue(ResavedResources.isResourceFile("project.json"));
        assertFalse(ResavedResources.isResourceFile("ignition/script-python/whk/platform/log/code.py"));
        assertFalse(ResavedResources.isResourceFile("com.inductiveautomation.perspective/views/Main/view.json"));
    }

    // --- restore, against real repositories -------------------------------------------

    @Test
    public void aResavedFileBlocksThePullUntilItIsRestored() throws Exception {
        Repos repos = new Repos();
        write(repos.gateway, SCRIPT, RESAVED);

        try (Git gateway = Git.open(repos.gateway)) {
            try {
                gateway.pull().call();
                fail("expected the re-saved file to block the pull, as it does on a gateway today");
            } catch (CheckoutConflictException expected) {
                assertEquals(Collections.singletonList(SCRIPT), expected.getConflictingPaths());
            }

            assertEquals(Collections.singletonList(SCRIPT), ResavedResources.restore(gateway));
            assertTrue(gateway.pull().call().isSuccessful());
        }
        assertEquals(UPSTREAM, read(repos.gateway, SCRIPT));
    }

    @Test
    public void aRealEditIsKept() throws Exception {
        Repos repos = new Repos();
        String edited = RESAVED.replace("\"actor\": \"external\"", "\"actor\": \"designer\"");
        write(repos.gateway, SCRIPT, edited);

        try (Git gateway = Git.open(repos.gateway)) {
            assertTrue(ResavedResources.restore(gateway).isEmpty());
        }
        assertEquals(edited, read(repos.gateway, SCRIPT));
    }

    @Test
    public void aStagedFileIsLeftAlone() throws Exception {
        Repos repos = new Repos();
        write(repos.gateway, SCRIPT, RESAVED);

        try (Git gateway = Git.open(repos.gateway)) {
            gateway.add().addFilepattern(SCRIPT).call();
            write(repos.gateway, SCRIPT, RESAVED + "\n");
            assertTrue(ResavedResources.restore(gateway).isEmpty());
        }
        assertEquals(RESAVED + "\n", read(repos.gateway, SCRIPT));
    }

    @Test
    public void otherModifiedFilesAreLeftAlone() throws Exception {
        Repos repos = new Repos();
        String code = "ignition/script-python/whk/platform/log/code.py";
        write(repos.gateway, code, "print 'local'\n");

        try (Git gateway = Git.open(repos.gateway)) {
            List<String> restored = ResavedResources.restore(gateway);
            assertTrue(restored.isEmpty());
        }
        assertEquals("print 'local'\n", read(repos.gateway, code));
    }

    /** An upstream repo one commit ahead of a gateway clone of it. */
    private final class Repos {
        final File upstream;
        final File gateway;

        Repos() throws Exception {
            upstream = tmp.newFolder("upstream");
            try (Git git = Git.init().setDirectory(upstream).setInitialBranch("main").call()) {
                write(upstream, SCRIPT, COMMITTED);
                write(upstream, "ignition/script-python/whk/platform/log/code.py", "pass\n");
                git.add().addFilepattern(".").call();
                git.commit().setMessage("initial").setSign(false).call();
            }
            gateway = tmp.newFolder("gateway");
            try (Git git = Git.cloneRepository().setURI(upstream.toURI().toString())
                    .setDirectory(gateway).call()) {
                StoredConfig config = git.getRepository().getConfig();
                config.setBoolean("pull", null, "rebase", false);
                config.save();
            }
            try (Git git = Git.open(upstream)) {
                write(upstream, SCRIPT, UPSTREAM);
                git.add().addFilepattern(SCRIPT).call();
                git.commit().setMessage("bump the timestamp").setSign(false).call();
            }
        }
    }

    private static void write(File root, String path, String text) throws Exception {
        Path file = root.toPath().resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File root, String path) throws Exception {
        return new String(Files.readAllBytes(root.toPath().resolve(path)), StandardCharsets.UTF_8);
    }
}
