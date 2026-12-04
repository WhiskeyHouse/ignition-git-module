package com.axone_io.ignition.git.testing;

import java.awt.Component;

/**
 * What the Tests panel needs from the Designer around it. {@link DesignerTestsHost} is the real one;
 * tests drive the panel with a fake.
 */
public interface TestsPanelHost {

    /** True when the open project has unsaved changes (runs use the saved project). */
    boolean hasUnsavedChanges();

    /** Asks for the package of a new test file; null when the user cancels. */
    String askPackage(Component parent);

    /** Creates {@code <pkg>/__tests__} in the open project from the starter template. */
    void createTestFile(String pkg) throws Exception;

    /** Opens a test module in the script editor; false when it cannot be found. */
    boolean openModule(String module);

    /** Opens a web page in the user's browser; false when no browser can be opened. */
    boolean openUrl(String url);

    void copyToClipboard(String text);
}
