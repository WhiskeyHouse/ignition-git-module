package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.GitScriptInterface;
import com.axone_io.ignition.git.dto.TestDiscovery;
import com.axone_io.ignition.git.dto.TestRunStatus;
import com.axone_io.ignition.git.dto.TestingInfo;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Drives the Tests panel end to end against a fake gateway and a fake Designer host: real Swing
 * components, real background calls and polling. Runs headless; each scenario writes a screenshot
 * to {@code git-designer/target/tests-panel-screenshots/}.
 */
public class TestsPanelE2ETest {
    private static final File SHOTS = new File("target/tests-panel-screenshots");

    static final String A = "core.mes.__tests__";
    static final String B = "core.util.__tests__";

    private FakeGateway gateway;
    private FakeHost host;
    private TestsPanel panel;

    @Before
    public void setUp() {
        gateway = new FakeGateway();
        host = new FakeHost();
    }

    @After
    public void tearDown() throws Exception {
        // Let any run still polling finish, so its timer stops; ids with no status end too.
        gateway.closed = true;
        gateway.status.replaceAll((id, s) -> finished("COMPLETED", true));
    }

    @Test
    public void discoveredModulesAppearAndRunsAreEnabled() throws Exception {
        open();
        assertEquals(List.of("core", "○ mes", "○ util"), onEdt(this::treeLabels));
        assertTrue(onEdt(() -> button("Run all").isEnabled()));
        assertFalse(onEdt(() -> button("Cancel").isEnabled()));
        assertTrue(onEdt(() -> treeLabels().contains("○ mes")));
        screenshot("01-discovered");
    }

    @Test
    public void runAllShowsProgressThenResults() throws Exception {
        open();
        gateway.status.put("run-1", status("RUNNING", 1, "[" + moduleJson(A, true) + "]", null));
        click("Run all");
        // Module A is done; the runner works through modules in sorted order, so B is running.
        awaitText("summary", s -> s.startsWith("Running " + B + " ("));
        assertTrue(onEdt(() -> button("Cancel").isEnabled()));
        assertFalse(onEdt(() -> button("Run all").isEnabled()));
        assertTrue(onEdt(() -> treeLabels().contains("✔ mes")));
        assertTrue(onEdt(() -> treeLabels().contains("▶ util")));
        assertTrue("tree rows must widen to fit their new mark", onEdt(this::everyTreeRowFits));
        assertTrue(onEdt(() -> textOf("summary").matches("Running " + java.util.regex.Pattern.quote(B)
                + " \\(0:0\\d\\)\\. 2 passed, 0 failed, 0 skipped, 0 errors")));
        assertTrue(onEdt(() -> progress().isVisible()));
        assertEquals("1 of 2 modules", onEdt(() -> progress().getString()));
        assertEquals(1, (int) onEdt(() -> progress().getValue()));
        assertEquals(2, (int) onEdt(() -> progress().getMaximum()));
        screenshot("02-running");

        gateway.status.put("run-1", finished("COMPLETED", false));
        awaitText("summary", s -> s.equals("2 passed, 1 failed, 0 skipped, 0 errors in 9 ms"));
        assertFalse("the progress bar is for runs in progress", onEdt(() -> progress().isVisible()));
        assertEquals(3, (int) onEdt(() -> table().getRowCount()));
        assertTrue(onEdt(() -> treeLabels().contains("✖ util")));
        assertTrue(onEdt(() -> button("Run all").isEnabled()));
        assertEquals(List.of("all|null|null"), gateway.starts);

        onEdt(() -> {
            table().setRowSelectionInterval(2, 2);
            return null;
        });
        assertEquals("Traceback: 1 != 2", onEdt(() -> textOf("traceback")));
        screenshot("03-finished-with-failure");
    }

    @Test
    public void queuedModulesAreMarkedUntilTheyRun() throws Exception {
        open();
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        awaitText("summary", s -> s.startsWith("Running " + A + " ("));
        assertTrue(onEdt(() -> treeLabels().contains("▶ mes")));
        assertTrue(onEdt(() -> treeLabels().contains("◌ util")));
        assertEquals("0 of 2 modules", onEdt(() -> progress().getString()));
    }

    @Test
    public void aCancelledRunClearsTheMarksOfModulesThatNeverRan() throws Exception {
        open();
        gateway.status.put("run-1", status("RUNNING", 1, "[" + moduleJson(A, true) + "]", null));
        click("Run all");
        awaitText("summary", s -> s.startsWith("Running " + B));
        gateway.status.put("run-1", status("CANCELLED", 1, "[" + moduleJson(A, true) + "]", null));
        awaitText("summary", s -> s.startsWith("Cancelled."));
        assertEquals(List.of("core", "✔ mes", "○ util"), onEdt(this::treeLabels));
        assertFalse(onEdt(() -> progress().isVisible()));
    }

    @Test
    public void runSelectedRunsTheSelectedModuleOrPackage() throws Exception {
        open();
        gateway.status.put("run-1", finished("COMPLETED", true));
        onEdt(() -> {
            selectTreeLabel("○ mes");
            return null;
        });
        click("Run selected");
        awaitText("summary", s -> s.startsWith("3 passed"));

        gateway.status.put("run-2", finished("COMPLETED", true));
        onEdt(() -> {
            selectTreeLabel("core");
            return null;
        });
        click("Run selected");
        await(() -> gateway.starts.size() == 2);
        assertEquals(List.of("all|null|" + A, "all|core|null"), gateway.starts);
    }

    @Test
    public void refusedRunsDisableTheRunButtons() throws Exception {
        gateway.info.setRunsAllowed(false);
        gateway.info.setRefusalReason("Test runs are disabled: deployment mode is 'prod'.");
        open();
        assertEquals("Test runs are disabled: deployment mode is 'prod'.", onEdt(() -> textOf("message")));
        assertFalse(onEdt(() -> button("Run all").isEnabled()));
        assertFalse(onEdt(() -> button("Run selected").isEnabled()));
        assertFalse(onEdt(() -> button("Run unit only").isEnabled()));
        screenshot("04-runs-refused");
    }

    @Test
    public void cancelAsksTheGatewayAndShowsCancelled() throws Exception {
        open();
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        awaitText("summary", s -> s.startsWith("Running "));
        click("Cancel");
        awaitText("message", s -> s.startsWith("Cancelling after the current module"));
        assertEquals(List.of("run-1"), gateway.cancelled);

        gateway.status.put("run-1", finished("CANCELLED", true));
        awaitText("summary", s -> s.startsWith("Cancelled. 3 passed"));
        assertTrue(onEdt(() -> button("Run all").isEnabled()));
        assertFalse(onEdt(() -> button("Cancel").isEnabled()));
    }

    @Test
    public void backToBackRunsShowOnlyTheSecondRunsResults() throws Exception {
        open();
        gateway.status.put("run-1", finished("COMPLETED", false));
        click("Run all");
        awaitText("summary", s -> s.startsWith("2 passed, 1 failed"));

        gateway.status.put("run-2", finished("COMPLETED", true));
        click("Run unit only");
        awaitText("summary", s -> s.startsWith("3 passed, 0 failed"));
        assertEquals(List.of("all|null|null", "unit|null|null"), gateway.starts);
        assertTrue(onEdt(() -> treeLabels().contains("✔ util")));
    }

    @Test
    public void runFailureShowsTheErrorAndTraceback() throws Exception {
        open();
        TestRunStatus failed = status("FAILED", 0, "[]", null);
        failed.setError("ImportError: No module named child");
        failed.setTraceback("Traceback (most recent call last): ...");
        gateway.status.put("run-1", failed);
        click("Run all");
        awaitText("summary", s -> s.equals("Run failed. "));
        assertEquals("ImportError: No module named child", onEdt(() -> textOf("message")));
        assertEquals("Traceback (most recent call last): ...", onEdt(() -> textOf("traceback")));
        assertTrue(onEdt(() -> button("Run all").isEnabled()));
    }

    @Test
    public void unsavedChangesWarnWhenARunStarts() throws Exception {
        host.unsaved = true;
        open();
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        awaitText("message", s -> s.equals("Tests run the saved project. You have unsaved changes."));
    }

    @Test
    public void emptyProjectOffersANewTestFile() throws Exception {
        gateway.discovery.setModules(List.of());
        open();
        assertTrue(onEdt(() -> named("empty").isVisible()));
        screenshot("05-empty-project");

        host.packageAnswer = "core.mes";
        onEdt(() -> {
            ((JButton) find(panel, c -> c instanceof JButton && "New test file".equals(((JButton) c).getText())
                    && SwingUtilities.isDescendingFrom(c, named("empty")))).doClick();
            return null;
        });
        assertEquals(List.of("core.mes"), host.created);
        assertEquals("Created core.mes.__tests__. Save the project, then Refresh to run it.",
                onEdt(() -> textOf("message")));
    }

    @Test
    public void anInvalidPackageIsRefused() throws Exception {
        open();
        host.packageAnswer = "1bad";
        click("New test file");
        assertTrue(host.created.isEmpty());
        assertEquals("'1bad' is not a valid package name.", onEdt(() -> textOf("message")));
    }

    @Test
    public void doubleClickOpensTheModuleOrCopiesItsPath() throws Exception {
        open();
        gateway.status.put("run-1", finished("COMPLETED", false));
        click("Run all");
        awaitText("summary", s -> s.startsWith("2 passed"));

        host.openResult = true;
        doubleClickRow(2);
        assertEquals(List.of(B), host.opened);
        assertTrue(host.copied.isEmpty());

        host.openResult = false;
        doubleClickRow(0);
        assertEquals(List.of(A), host.copied);
        assertEquals("Could not open " + A + " in the editor; its path is on the clipboard.",
                onEdt(() -> textOf("message")));
    }

    @Test
    public void helpOpensTheTestingDocs() throws Exception {
        open();
        host.openResult = true;
        click("Help");
        assertEquals(List.of("https://whiskeyhouse.github.io/ignition-git-module/docs/testing/"), host.urls);
        assertTrue(host.copied.isEmpty());
    }

    @Test
    public void helpWithoutABrowserCopiesTheDocsLink() throws Exception {
        open();
        click("Help");
        String url = "https://whiskeyhouse.github.io/ignition-git-module/docs/testing/";
        assertEquals(List.of(url), host.copied);
        assertEquals("Could not open a browser. The docs link is on the clipboard: " + url,
                onEdt(() -> textOf("message")));
    }

    @Test
    public void emptyProjectLinksToTheDocs() throws Exception {
        gateway.discovery.setModules(List.of());
        open();
        host.openResult = true;
        onEdt(() -> {
            ((JButton) find(panel, c -> c instanceof JButton && "How to write tests".equals(((JButton) c).getText())
                    && SwingUtilities.isDescendingFrom(c, named("empty")))).doClick();
            return null;
        });
        assertEquals(List.of("https://whiskeyhouse.github.io/ignition-git-module/docs/testing/"), host.urls);
    }

    @Test
    public void disposeStopsPolling() throws Exception {
        // The Designer disposes the panel when another project opens; a running poll must not outlive it.
        open();
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        await(() -> gateway.statusCalls.get() >= 2);
        int done = onEdt(() -> panel.completedCalls);
        onEdt(() -> {
            panel.dispose();
            return null;
        });
        assertFalse(onEdt(() -> panel.isPolling()));
        // A poll already in flight completes without restarting the timer.
        await(() -> panel.completedCalls > done || gateway.statusCalls.get() == 0);
        assertFalse(onEdt(() -> panel.isPolling()));
    }

    @Test
    public void aStartThatCompletesAfterDisposeDoesNotPoll() throws Exception {
        open();
        gateway.startGate = new CountDownLatch(1);
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        int done = onEdt(() -> panel.completedCalls);
        onEdt(() -> {
            panel.dispose();
            return null;
        });
        gateway.startGate.countDown();
        await(() -> panel.completedCalls > done);
        assertFalse(onEdt(() -> panel.isPolling()));
        assertEquals(0, gateway.statusCalls.get());
    }

    @Test
    public void aSlowDiscoveryReplyDoesNotReplaceANewerTree() throws Exception {
        gateway.inheritedModules.add("parent.__tests__");
        open();
        CountDownLatch release = new CountDownLatch(1);
        gateway.nextDiscoverGate.set(release);
        JCheckBox inherited = onEdt(() -> (JCheckBox) find(panel, c -> c instanceof JCheckBox));
        onEdt(() -> {
            inherited.doClick(); // inherited on: this discovery is slow
            return null;
        });
        // Wait until the inherited-on request holds the gate, so the newer request cannot take it.
        gateway.discoverGateTaken.await();
        onEdt(() -> {
            inherited.doClick(); // inherited off again: answered at once
            return null;
        });
        await(() -> gateway.discoverReplies.contains(false) && gateway.discoverReplies.size() == 2);
        // Both earlier discoveries (open, inherited off) have completed on the EDT.
        await(() -> panel.completedCalls >= 2);
        int done = onEdt(() -> panel.completedCalls);
        release.countDown();
        await(() -> panel.completedCalls > done); // the stale reply has been handled (and ignored)
        assertFalse(onEdt(() -> inherited.isSelected()));
        assertFalse("the stale inherited tree must not replace the current one",
                onEdt(() -> treeLabels().contains("○ parent")));
    }

    @Test
    public void runAndCancelStayDisabledWhileAStartIsPending() throws Exception {
        open();
        gateway.startGate = new CountDownLatch(1);
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        assertFalse(onEdt(() -> button("Run all").isEnabled()));
        assertFalse("Cancel cannot act before the run has an id", onEdt(() -> button("Cancel").isEnabled()));

        // Reopening the panel refreshes it while the start is still pending.
        int done = onEdt(() -> panel.completedCalls);
        onEdt(() -> {
            panel.refresh();
            return null;
        });
        await(() -> panel.completedCalls > done);
        assertFalse(onEdt(() -> button("Run all").isEnabled()));

        gateway.startGate.countDown();
        awaitText("summary", s -> s.startsWith("Running "));
        assertTrue(onEdt(() -> button("Cancel").isEnabled()));
        assertFalse(onEdt(() -> button("Run all").isEnabled()));
    }

    @Test
    public void exportHasNothingOnceANewRunStarts() throws Exception {
        open();
        gateway.status.put("run-1", finished("COMPLETED", false));
        click("Run all");
        awaitText("summary", s -> s.startsWith("2 passed"));

        gateway.startGate = new CountDownLatch(1);
        gateway.status.put("run-2", finished("COMPLETED", true));
        click("Run all");
        click("Export");
        assertEquals("Run tests first; there are no results to export.", onEdt(() -> textOf("message")));
        gateway.startGate.countDown();
    }

    @Test
    public void aFailedStatusPollKeepsTrackingTheRun() throws Exception {
        open();
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        awaitText("summary", s -> s.startsWith("Running "));

        gateway.statusFailure = new Exception("RPC failed", new java.io.IOException("connection reset"));
        awaitText("message", s -> s.equals("Lost contact with the gateway (connection reset). Retrying..."));
        assertTrue("Cancel must stay available", onEdt(() -> button("Cancel").isEnabled()));
        assertFalse(onEdt(() -> button("Run all").isEnabled()));

        gateway.statusFailure = null;
        gateway.status.put("run-1", finished("COMPLETED", true));
        awaitText("summary", s -> s.startsWith("3 passed"));
        assertTrue(onEdt(() -> button("Run all").isEnabled()));
    }

    @Test
    public void aRunTheGatewayNoLongerKnowsEndsInThePanel() throws Exception {
        open();
        gateway.status.put("run-1", status("RUNNING", 0, "[]", null));
        click("Run all");
        awaitText("summary", s -> s.startsWith("Running "));

        gateway.statusFailure = new Exception("RPC failed", new IllegalArgumentException("unknown run id: run-1"));
        awaitText("message", s -> s.equals("unknown run id: run-1"));
        assertTrue(onEdt(() -> button("Run all").isEnabled()));
        assertFalse(onEdt(() -> button("Cancel").isEnabled()));
    }

    @Test
    public void gatewayErrorsShowTheRootCause() throws Exception {
        gateway.discoverFailure = new Exception("RPC failed", new IllegalStateException("gateway down"));
        open();
        assertEquals("gateway down", onEdt(() -> textOf("message")));
    }

    @Test
    public void includeInheritedRediscovers() throws Exception {
        open();
        onEdt(() -> {
            ((JCheckBox) find(panel, c -> c instanceof JCheckBox)).doClick();
            return null;
        });
        await(() -> gateway.discoverCalls.contains(true));
    }

    // ---- driving the panel ----

    private void open() throws Exception {
        panel = onEdt(() -> new TestsPanel(host, gateway.rpc(), "Demo", 20));
        // The first refresh has landed once the tree, the empty state or a message shows.
        await(() -> tree().getRowCount() > 0 || named("empty").isVisible() || !" ".equals(textOf("message")));
    }

    private void click(String text) throws Exception {
        onEdt(() -> {
            button(text).doClick();
            return null;
        });
    }

    private void doubleClickRow(int row) throws Exception {
        onEdt(() -> {
            JTable t = table();
            t.setRowSelectionInterval(row, row);
            Rectangle r = t.getCellRect(row, 0, true);
            t.dispatchEvent(new MouseEvent(t, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                    r.x + 2, r.y + 2, 2, false, MouseEvent.BUTTON1));
            return null;
        });
    }

    private void selectTreeLabel(String label) {
        JTree tree = tree();
        for (int i = 0; i < tree.getRowCount(); i++) {
            if (rendered(tree, i).equals(label)) {
                tree.setSelectionRow(i);
                return;
            }
        }
        fail("No tree row " + label + " in " + treeLabels());
    }

    private List<String> treeLabels() {
        JTree tree = tree();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < tree.getRowCount(); i++) {
            labels.add(rendered(tree, i));
        }
        return labels;
    }

    /** Each row's laid-out width is at least what its renderer needs now. */
    private boolean everyTreeRowFits() {
        JTree tree = tree();
        for (int i = 0; i < tree.getRowCount(); i++) {
            Object node = tree.getPathForRow(i).getLastPathComponent();
            Component c = tree.getCellRenderer().getTreeCellRendererComponent(tree, node, false, true,
                    ((DefaultMutableTreeNode) node).isLeaf(), i, false);
            if (tree.getRowBounds(i).width < c.getPreferredSize().width) {
                return false;
            }
        }
        return true;
    }

    private static String rendered(JTree tree, int row) {
        Object node = tree.getPathForRow(row).getLastPathComponent();
        Component c = tree.getCellRenderer().getTreeCellRendererComponent(tree, node, false, true,
                ((DefaultMutableTreeNode) node).isLeaf(), row, false);
        return ((JLabel) c).getText();
    }

    private JButton button(String text) {
        return (JButton) find(panel, c -> c instanceof JButton && text.equals(((JButton) c).getText()));
    }

    private JProgressBar progress() {
        return (JProgressBar) named("progress");
    }

    private JTree tree() {
        return (JTree) find(panel, c -> c instanceof JTree);
    }

    private JTable table() {
        return (JTable) find(panel, c -> c instanceof JTable);
    }

    private Component named(String name) {
        return find(panel, c -> name.equals(c.getName()));
    }

    private String textOf(String name) {
        Component c = named(name);
        return c instanceof JLabel ? ((JLabel) c).getText() : ((JTextArea) c).getText();
    }

    private static Component find(Container root, java.util.function.Predicate<Component> match) {
        for (Component c : root.getComponents()) {
            if (match.test(c)) {
                return c;
            }
            if (c instanceof Container) {
                Component found = find((Container) c, match);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void awaitText(String name, java.util.function.Predicate<String> match) throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        try {
            await(() -> {
                seen.set(textOf(name));
                return seen.get() != null && match.test(seen.get());
            });
        } catch (AssertionError e) {
            throw new AssertionError(name + " never matched; last value: '" + seen.get() + "'", e);
        }
    }

    /** Lets callbacks already queued on the EDT run. */
    /** Polls {@code condition} on the EDT. */
    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            AtomicReference<Boolean> ok = new AtomicReference<>(false);
            SwingUtilities.invokeAndWait(() -> ok.set(condition.getAsBoolean()));
            if (ok.get()) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("condition not met within 5s");
    }

    private static <T> T onEdt(java.util.concurrent.Callable<T> work) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(work.call());
            } catch (Exception e) {
                failure.set(e);
            }
        });
        if (failure.get() != null) {
            throw failure.get();
        }
        return result.get();
    }

    /** Renders the panel offscreen at a Designer-dock size and writes it as a PNG. */
    private void screenshot(String name) throws Exception {
        BufferedImage image = onEdt(() -> {
            // A JTable attaches its header to the scroll pane only when shown in a window.
            JTable t = table();
            JScrollPane sp = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, t);
            sp.setColumnHeaderView(t.getTableHeader());
            panel.setSize(1100, 420);
            layoutAll(panel);
            BufferedImage img = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            panel.printAll(g);
            g.dispose();
            return img;
        });
        SHOTS.mkdirs();
        ImageIO.write(image, "png", new File(SHOTS, name + ".png"));
    }

    private static void layoutAll(Component c) {
        if (c instanceof Container) {
            Container container = (Container) c;
            container.doLayout();
            for (Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }

    // ---- fixtures ----

    static String moduleJson(String module, boolean allPass) {
        String results = "{\"name\":\"test_one\",\"status\":\"passed\",\"duration_ms\":2},"
                + "{\"name\":\"test_two\",\"status\":\"" + (allPass ? "passed" : "failed") + "\",\"duration_ms\":3"
                + (allPass ? "" : ",\"message\":\"1 != 2\",\"traceback\":\"Traceback: 1 != 2\"") + "}";
        return "{\"module\":\"" + module + "\",\"passed\":" + (allPass ? 2 : 1) + ",\"failed\":" + (allPass ? 0 : 1)
                + ",\"skipped\":0,\"errors\":0,\"duration_ms\":5,\"results\":[" + results + "]}";
    }

    /** Module A has one passing test; module B has two, the second failing unless {@code allPass}. */
    static String modulesJson(boolean allPass) {
        String a = "{\"module\":\"" + A + "\",\"passed\":1,\"failed\":0,\"skipped\":0,\"errors\":0,\"duration_ms\":4,"
                + "\"results\":[{\"name\":\"test_lot\",\"status\":\"passed\",\"duration_ms\":4}]}";
        return "[" + a + "," + moduleJson(B, allPass) + "]";
    }

    static String resultJson(boolean allPass) {
        return "{\"passed\":" + (allPass ? 3 : 2) + ",\"failed\":" + (allPass ? 0 : 1)
                + ",\"skipped\":0,\"errors\":0,\"total\":3,\"duration_ms\":9,\"modules\":" + modulesJson(allPass) + "}";
    }

    /** A finished run as the gateway reports it: every module in the partial list, and the result. */
    static TestRunStatus finished(String state, boolean allPass) {
        return status(state, 2, modulesJson(allPass), resultJson(allPass));
    }

    static TestRunStatus status(String state, int modulesDone, String partial, String result) {
        TestRunStatus s = new TestRunStatus();
        s.setState(state);
        s.setModulesDone(modulesDone);
        s.setPartialResultsJson(partial);
        s.setResultJson(result);
        return s;
    }

    /** The gateway side of the panel's RPC calls. Unused interface methods throw. */
    static final class FakeGateway {
        final TestingInfo info = new TestingInfo();
        final TestDiscovery discovery = new TestDiscovery();
        final Map<String, TestRunStatus> status = new ConcurrentHashMap<>();
        final List<String> starts = Collections.synchronizedList(new ArrayList<>());
        final List<String> cancelled = Collections.synchronizedList(new ArrayList<>());
        final List<Boolean> discoverCalls = Collections.synchronizedList(new ArrayList<>());
        volatile Exception discoverFailure;
        /** Modules added when inherited tests are included. */
        final List<String> inheritedModules = new ArrayList<>();
        /** When set, the next discovery blocks until released. */
        final AtomicReference<CountDownLatch> nextDiscoverGate = new AtomicReference<>();
        /** Released once a discovery has taken nextDiscoverGate. */
        final CountDownLatch discoverGateTaken = new CountDownLatch(1);
        final List<Boolean> discoverReplies = Collections.synchronizedList(new ArrayList<>());
        /** When set, startTestRun blocks until released. */
        volatile CountDownLatch startGate;
        /** When set, status queries fail with it. */
        volatile Exception statusFailure;
        /** Set after a test: every run reports finished, so no panel keeps polling. */
        volatile boolean closed;
        final java.util.concurrent.atomic.AtomicInteger statusCalls = new java.util.concurrent.atomic.AtomicInteger();

        FakeGateway() {
            info.setRunsAllowed(true);
            info.setFrameworkVersion("2.0.0");
            discovery.setModules(List.of(A, B));
            discovery.setFrameworkSource("module");
        }

        Supplier<GitScriptInterface> rpc() {
            GitScriptInterface proxy = (GitScriptInterface) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{GitScriptInterface.class}, (p, method, args) -> {
                        switch (method.getName()) {
                            case "getTestingInfo":
                                return info;
                            case "discoverTests":
                                boolean inherited = (Boolean) args[1];
                                discoverCalls.add(inherited);
                                CountDownLatch gate = nextDiscoverGate.getAndSet(null);
                                if (gate != null) {
                                    discoverGateTaken.countDown();
                                    gate.await();
                                }
                                if (discoverFailure != null) {
                                    throw discoverFailure;
                                }
                                TestDiscovery d = new TestDiscovery();
                                List<String> modules = new ArrayList<>(discovery.getModules());
                                if (inherited) {
                                    modules.addAll(inheritedModules);
                                }
                                d.setModules(modules);
                                d.setFrameworkSource(discovery.getFrameworkSource());
                                discoverReplies.add(inherited);
                                return d;
                            case "startTestRun":
                                if (startGate != null) {
                                    startGate.await();
                                }
                                starts.add(args[5] + "|" + args[2] + "|" + args[3]);
                                return "run-" + starts.size();
                            case "getTestRunStatus":
                                statusCalls.incrementAndGet();
                                if (closed) {
                                    return finished("COMPLETED", true);
                                }
                                if (statusFailure != null) {
                                    throw statusFailure;
                                }
                                TestRunStatus s = status.get((String) args[0]);
                                if (s == null) {
                                    throw new IllegalStateException("no status for " + args[0]);
                                }
                                return s;
                            case "cancelTestRun":
                                cancelled.add((String) args[0]);
                                return true;
                            default:
                                throw new UnsupportedOperationException(method.getName());
                        }
                    });
            return () -> proxy;
        }
    }

    /** The Designer side: unsaved state, the new-file prompt, the project, the editor, the clipboard. */
    static final class FakeHost implements TestsPanelHost {
        volatile boolean unsaved;
        volatile String packageAnswer;
        volatile boolean openResult;
        final List<String> created = new ArrayList<>();
        final List<String> opened = new ArrayList<>();
        final List<String> copied = new ArrayList<>();
        final List<String> urls = new ArrayList<>();

        @Override
        public boolean hasUnsavedChanges() {
            return unsaved;
        }

        @Override
        public String askPackage(Component parent) {
            return packageAnswer;
        }

        @Override
        public void createTestFile(String pkg) {
            created.add(pkg);
        }

        @Override
        public boolean openModule(String module) {
            if (openResult) {
                opened.add(module);
            }
            return openResult;
        }

        @Override
        public boolean openUrl(String url) {
            if (openResult) {
                urls.add(url);
            }
            return openResult;
        }

        @Override
        public void copyToClipboard(String text) {
            copied.add(text);
        }
    }
}
