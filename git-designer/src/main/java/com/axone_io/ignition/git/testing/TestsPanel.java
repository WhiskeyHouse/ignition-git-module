package com.axone_io.ignition.git.testing;

import com.axone_io.ignition.git.GitScriptInterface;
import com.axone_io.ignition.git.dto.TestDiscovery;
import com.axone_io.ignition.git.dto.TestRunStatus;
import com.axone_io.ignition.git.dto.TestingInfo;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The Designer's Tests panel: the open project's test modules, run controls, and results.
 * Tests run on the gateway against the saved project.
 */
public class TestsPanel extends JPanel {
    private static final Logger logger = LoggerFactory.getLogger(TestsPanel.class);
    public static final String FRAME_KEY = "git-tests";
    static final String DOCS_URL = "https://whiskeyhouse.github.io/ignition-git-module/docs/testing/";

    private final TestsPanelHost host;
    private final Supplier<GitScriptInterface> rpc;
    private final String projectName;

    private final JTree tree = new JTree(new DefaultTreeModel(TestTreeBuilder.build(List.of())));
    private final ResultsTableModel tableModel = new ResultsTableModel();
    private final JTable table = new JTable(tableModel);
    private final JTextArea traceback = new JTextArea();
    private final JLabel message = new JLabel(" ");
    private final JLabel summary = new JLabel(" ");
    private final JProgressBar progress = new JProgressBar();
    private final JCheckBox includeInherited = new JCheckBox("Include inherited tests");
    private final JButton runSelected = new JButton("Run selected");
    private final JButton runAll = new JButton("Run all");
    private final JButton runUnit = new JButton("Run unit only");
    private final JButton cancel = new JButton("Cancel");
    private final JButton refresh = new JButton("Refresh");
    private final JButton newFile = new JButton("New test file");
    private final JButton export = new JButton("Export");
    private final JButton help = new JButton("Help");
    private final JPanel emptyState = new JPanel(new FlowLayout(FlowLayout.LEFT));
    private final JPanel treeHolder = new JPanel(new CardLayout());

    private final Map<String, String> moduleStatus = new HashMap<>();
    private final Timer poll;
    private boolean runsAllowed;
    private String refusalReason;
    private final RunPoll run = new RunPoll();
    /** True while a start request has been sent and has no run id yet. */
    private boolean starting;
    /** Only the newest refresh may update the panel. */
    private int refreshGeneration;
    private boolean lostContact;
    /** The modules of the last discovery, and of the run in progress in execution order. */
    private List<String> discovered = List.of();
    private List<String> planned = List.of();
    private long runStartedAt;
    private TestRunStatus last;

    public TestsPanel(TestsPanelHost host, Supplier<GitScriptInterface> rpc, String projectName) {
        this(host, rpc, projectName, 1000);
    }

    TestsPanel(TestsPanelHost host, Supplier<GitScriptInterface> rpc, String projectName, int pollMillis) {
        super(new BorderLayout());
        this.host = host;
        this.rpc = rpc;
        this.projectName = projectName;
        this.poll = new Timer(pollMillis, e -> pollStatus());
        message.setName("message");
        summary.setName("summary");
        traceback.setName("traceback");
        progress.setName("progress");
        emptyState.setName("empty");
        layoutPanel();
        wireActions();
        updateButtons();
        refresh();
    }

    private void layoutPanel() {
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        for (JComponent c : new JComponent[]{runSelected, runAll, runUnit, cancel, refresh, newFile, export}) {
            bar.add(c);
        }
        bar.addSeparator();
        bar.add(includeInherited);
        bar.add(Box.createHorizontalGlue());
        bar.add(help);

        JPanel north = new JPanel(new BorderLayout());
        north.add(bar, BorderLayout.NORTH);
        message.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        north.add(message, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setCellRenderer(new StatusRenderer());
        JButton emptyNew = new JButton("New test file");
        emptyNew.addActionListener(e -> newTestFile());
        emptyState.add(new JLabel("No tests in this project yet."));
        emptyState.add(emptyNew);
        JButton emptyHelp = new JButton("How to write tests");
        emptyHelp.addActionListener(e -> openDocs());
        emptyState.add(emptyHelp);
        treeHolder.add(new JScrollPane(tree), "tree");
        treeHolder.add(emptyState, "empty");

        traceback.setEditable(false);
        traceback.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JSplitPane results = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table),
                new JScrollPane(traceback));
        results.setResizeWeight(0.7);
        JPanel right = new JPanel(new BorderLayout());
        right.add(results, BorderLayout.CENTER);
        summary.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        progress.setStringPainted(true);
        progress.setVisible(false);
        progress.setPreferredSize(new Dimension(180, progress.getPreferredSize().height));
        JPanel status = new JPanel(new BorderLayout());
        status.add(progress, BorderLayout.WEST);
        status.add(summary, BorderLayout.CENTER);
        right.add(status, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, treeHolder, right);
        split.setResizeWeight(0.3);
        add(split, BorderLayout.CENTER);
    }

    private void wireActions() {
        runSelected.addActionListener(e -> runSelection());
        runAll.addActionListener(e -> start(null, null, "all"));
        runUnit.addActionListener(e -> start(null, null, "unit"));
        cancel.addActionListener(e -> cancelRun());
        refresh.addActionListener(e -> refresh());
        includeInherited.addActionListener(e -> refresh());
        newFile.addActionListener(e -> newTestFile());
        export.addActionListener(e -> exportResults());
        help.addActionListener(e -> openDocs());
        table.getSelectionModel().addListSelectionListener(e -> {
            int row = table.getSelectedRow();
            traceback.setText(row < 0 ? "" : nullToEmpty(tableModel.rows.get(row).traceback()));
            traceback.setCaretPosition(0);
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = table.getSelectedRow();
                if (e.getClickCount() == 2 && row >= 0) {
                    openModule(tableModel.rows.get(row).module());
                }
            }
        });
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                TreePath p = tree.getPathForLocation(e.getX(), e.getY());
                if (e.getClickCount() == 2 && p != null) {
                    String module = TestTreeBuilder.modulePath((DefaultMutableTreeNode) p.getLastPathComponent());
                    if (module != null) {
                        openModule(module);
                    }
                }
            }
        });
    }

    /** Reloads the gate state and the module list. */
    public void refresh() {
        boolean inherited = includeInherited.isSelected();
        int generation = ++refreshGeneration;
        background(() -> {
            TestingInfo info = rpc.get().getTestingInfo(projectName);
            TestDiscovery discovery = rpc.get().discoverTests(projectName, inherited);
            return new Object[]{info, discovery};
        }, r -> {
            if (generation != refreshGeneration) {
                return;
            }
            TestingInfo info = (TestingInfo) r[0];
            TestDiscovery discovery = (TestDiscovery) r[1];
            runsAllowed = info.isRunsAllowed();
            refusalReason = info.getRefusalReason();
            discovered = List.copyOf(discovery.getModules());
            DefaultMutableTreeNode root = TestTreeBuilder.build(discovered);
            tree.setModel(new DefaultTreeModel(root));
            for (int i = 0; i < tree.getRowCount(); i++) {
                tree.expandRow(i);
            }
            ((CardLayout) treeHolder.getLayout()).show(treeHolder,
                    discovery.getModules().isEmpty() ? "empty" : "tree");
            updateButtons();
            showMessage(frameworkNotice(info, discovery));
        });
    }

    private String frameworkNotice(TestingInfo info, TestDiscovery discovery) {
        if (!runsAllowed) {
            return refusalReason;
        }
        if ("project".equals(discovery.getFrameworkSource())
                && !info.getFrameworkVersion().equals(discovery.getProjectFrameworkVersion())) {
            String v = discovery.getProjectFrameworkVersion();
            return "Using the project's testing package (version " + (v == null ? "unknown" : v)
                    + "); the module's framework is " + info.getFrameworkVersion() + ".";
        }
        return " ";
    }

    private void runSelection() {
        TreePath p = tree.getSelectionPath();
        String module = p == null ? null : TestTreeBuilder.modulePath((DefaultMutableTreeNode) p.getLastPathComponent());
        if (module != null) {
            start(null, module, "all");
        } else if (p != null && p.getPathCount() > 1) {
            start(packageOf(p), null, "all");
        } else {
            showMessage("Select a test module or package first.");
        }
    }

    private static String packageOf(TreePath p) {
        StringBuilder sb = new StringBuilder();
        Object[] parts = p.getPath();
        for (int i = 1; i < parts.length; i++) {
            if (sb.length() > 0) {
                sb.append('.');
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private void start(String packagePrefix, String module, String mode) {
        if (starting || run.current() != null) {
            return;
        }
        String warning = host.hasUnsavedChanges() ? "Tests run the saved project. You have unsaved changes."
                : null;
        boolean inherited = includeInherited.isSelected();
        moduleStatus.clear();
        planned = RunPlan.modules(discovered, packagePrefix, module, mode);
        for (String m : planned) {
            moduleStatus.put(m, "queued");
        }
        refreshMarks();
        last = null;
        tableModel.setRows(List.of());
        traceback.setText("");
        summary.setText("Running...");
        starting = true;
        runStartedAt = System.currentTimeMillis();
        showProgress(Set.of());
        updateButtons();
        background(() -> rpc.get().startTestRun(projectName, inherited, packagePrefix, module, null, mode), id -> {
            starting = false;
            run.begin(id);
            updateButtons();
            showMessage(warning == null ? " " : warning);
            poll.start();
        }, this::runEnded);
    }

    /** Background calls whose completion has been handled on the EDT (tests wait on it). */
    int completedCalls;

    boolean isPolling() {
        return poll.isRunning();
    }

    /** Stops polling for good; the Designer calls this when the panel's project closes. */
    public void dispose() {
        disposed = true;
        poll.stop();
        run.end();
    }

    /** Set once by dispose(): later completions of calls already in flight are ignored. */
    private boolean disposed;

    private void pollStatus() {
        if (run.current() == null) {
            poll.stop();
            return;
        }
        // One request at a time, and a reply counts only for the run it was sent for.
        String id = run.nextPoll();
        if (id == null) {
            return;
        }
        background(() -> rpc.get().getTestRunStatus(id), status -> {
            if (!run.accept(id)) {
                return;
            }
            last = status;
            if (lostContact) {
                lostContact = false;
                showMessage(" ");
            }
            Set<String> done = new HashSet<>();
            for (JsonElement m : JsonParser.parseString(status.getPartialResultsJson()).getAsJsonArray()) {
                String json = m.toString();
                String name = m.getAsJsonObject().get("module").getAsString();
                done.add(name);
                moduleStatus.put(name, TestResultsModel.moduleStatus(json));
            }
            if ("RUNNING".equals(status.getState())) {
                String current = RunPlan.current(planned, done);
                if (current != null) {
                    moduleStatus.put(current, "running");
                }
                refreshMarks();
                showProgress(done);
                TestResultsModel partial = TestResultsModel.parseModules(status.getPartialResultsJson());
                tableModel.setRows(partial.rows());
                summary.setText("Running " + (current == null ? "" : current + " ")
                        + "(" + RunPlan.elapsed(System.currentTimeMillis() - runStartedAt) + "). " + partial.counts());
                return;
            }
            // Modules that never ran (cancelled, failed, timed out) lose their queued mark.
            moduleStatus.values().removeIf(v -> v.equals("queued") || v.equals("running"));
            refreshMarks();
            poll.stop();
            run.end();
            updateButtons();
            if (status.getResultJson() != null) {
                TestResultsModel result = TestResultsModel.parse(status.getResultJson());
                tableModel.setRows(result.rows());
                summary.setText(stateLabel(status.getState()) + result.summary());
            } else {
                summary.setText(stateLabel(status.getState()));
            }
            if (status.getError() != null) {
                showMessage(status.getError());
                traceback.setText(nullToEmpty(status.getTraceback()));
            }
        }, e -> {
            if (!run.accept(id)) {
                return;
            }
            String reason = rootMessage(e);
            if (reason.contains("unknown run id")) {
                // The gateway no longer has the run (restarted, or the run expired).
                poll.stop();
                runEnded(e);
                return;
            }
            // The run continues on the gateway: keep its id, keep Cancel, and keep polling.
            lostContact = true;
            showMessage("Lost contact with the gateway (" + reason + "). Retrying...");
        });
    }

    /** Re-renders every tree row so rows resize to fit their new status marks. */
    private void refreshMarks() {
        DefaultTreeModel model = (DefaultTreeModel) tree.getModel();
        java.util.Enumeration<?> nodes = ((DefaultMutableTreeNode) model.getRoot()).depthFirstEnumeration();
        while (nodes.hasMoreElements()) {
            model.nodeChanged((DefaultMutableTreeNode) nodes.nextElement());
        }
    }

    /** "k of n modules"; indeterminate when the run's modules are unknown. */
    private void showProgress(Set<String> done) {
        progress.setIndeterminate(planned.isEmpty());
        progress.setMaximum(Math.max(planned.size(), 1));
        progress.setValue(Math.min(done.size(), planned.size()));
        progress.setString(planned.isEmpty() ? "Running" : done.size() + " of " + planned.size() + " modules");
    }

    private static String stateLabel(String state) {
        switch (state) {
            case "COMPLETED":
                return "";
            case "CANCELLED":
                return "Cancelled. ";
            case "TIMED_OUT":
                return "Timed out. ";
            case "INVALID":
                return "Invalid selection. ";
            default:
                return "Run failed. ";
        }
    }

    private void runEnded(Exception e) {
        moduleStatus.values().removeIf(v -> v.equals("queued") || v.equals("running"));
        refreshMarks();
        run.end();
        starting = false;
        lostContact = false;
        updateButtons();
        summary.setText(" ");
        showMessage(rootMessage(e));
    }

    private void cancelRun() {
        String id = run.current();
        if (id != null) {
            background(() -> rpc.get().cancelTestRun(id), ok -> showMessage("Cancelling after the current module..."));
        }
    }

    /** Run is busy from the start request until the run ends; Cancel needs the run's id. */
    private void updateButtons() {
        boolean busy = starting || run.current() != null;
        boolean canRun = !busy && runsAllowed;
        progress.setVisible(busy);
        runSelected.setEnabled(canRun);
        runAll.setEnabled(canRun);
        runUnit.setEnabled(canRun);
        cancel.setEnabled(run.current() != null);
        refresh.setEnabled(!busy);
        includeInherited.setEnabled(!busy);
    }

    private void newTestFile() {
        String pkg = host.askPackage(this);
        if (pkg == null) {
            return;
        }
        pkg = pkg.trim();
        if (!NewTestFile.validPackage(pkg)) {
            showMessage("'" + pkg + "' is not a valid package name.");
            return;
        }
        try {
            host.createTestFile(pkg);
            showMessage("Created " + pkg + ".__tests__. Save the project, then Refresh to run it.");
        } catch (Exception e) {
            logger.warn("Could not create the test file for {}", pkg, e);
            showMessage("Could not create the test file: " + rootMessage(e));
        }
    }

    private void exportResults() {
        if (last == null || last.getResultJson() == null) {
            showMessage("Run tests first; there are no results to export.");
            return;
        }
        String[] options = {"JSON", "JUnit XML"};
        int choice = JOptionPane.showOptionDialog(this, "Export format", "Export results",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (choice < 0) {
            return;
        }
        boolean junit = choice == 1;
        if (junit && last.getJunitXml() == null) {
            showMessage("This run has no JUnit report.");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File(projectName + "-tests" + (junit ? ".xml" : ".json")));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            Files.writeString(chooser.getSelectedFile().toPath(), junit ? last.getJunitXml() : last.getResultJson());
            showMessage("Exported to " + chooser.getSelectedFile());
        } catch (Exception e) {
            showMessage("Export failed: " + rootMessage(e));
        }
    }

    private void openDocs() {
        if (!host.openUrl(DOCS_URL)) {
            host.copyToClipboard(DOCS_URL);
            showMessage("Could not open a browser. The docs link is on the clipboard: " + DOCS_URL);
        }
    }

    private void openModule(String module) {
        if (!host.openModule(module)) {
            host.copyToClipboard(module);
            showMessage("Could not open " + module + " in the editor; its path is on the clipboard.");
        }
    }

    private void showMessage(String text) {
        message.setText(text == null || text.isEmpty() ? " " : text);
    }

    private <T> void background(Callable<T> work, Consumer<T> done) {
        background(work, done, e -> showMessage(rootMessage(e)));
    }

    /** Runs an RPC call off the EDT and hands the result (or failure) back on it. */
    private <T> void background(Callable<T> work, Consumer<T> done, Consumer<Exception> failed) {
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return work.call();
            }

            @Override
            protected void done() {
                try {
                    if (disposed) {
                        return;
                    }
                    done.accept(get());
                } catch (Exception e) {
                    logger.debug("Tests panel call failed", e);
                    failed.accept(e);
                } finally {
                    completedCalls++;
                }
            }
        }.execute();
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** Prefixes module nodes with their last status. */
    private final class StatusRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree t, Object value, boolean sel, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(t, value, sel, expanded, leaf, row, hasFocus);
            String module = TestTreeBuilder.modulePath((DefaultMutableTreeNode) value);
            if (module != null) {
                String status = moduleStatus.get(module);
                String mark = status == null ? "○ " : switch (status) {
                    case "queued" -> "◌ ";
                    case "running" -> "▶ ";
                    case "passed" -> "✔ ";
                    case "failed" -> "✖ ";
                    case "error" -> "⚠ ";
                    default -> "– ";
                };
                setText(mark + value);
                if (!sel && status != null) {
                    setForeground(switch (status) {
                        case "running" -> new Color(21, 101, 192);
                        case "passed" -> new Color(46, 125, 50);
                        case "failed", "error" -> new Color(198, 40, 40);
                        default -> Color.GRAY;
                    });
                }
            }
            return this;
        }
    }

    private static final class ResultsTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"Module", "Test", "Status", "Duration (ms)", "Message"};
        List<TestResultsModel.Row> rows = new ArrayList<>();

        void setRows(List<TestResultsModel.Row> newRows) {
            rows = new ArrayList<>(newRows);
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            TestResultsModel.Row r = rows.get(row);
            switch (column) {
                case 0:
                    return r.module();
                case 1:
                    return r.test();
                case 2:
                    return r.status();
                case 3:
                    return r.durationMs();
                default:
                    return r.message();
            }
        }
    }
}
