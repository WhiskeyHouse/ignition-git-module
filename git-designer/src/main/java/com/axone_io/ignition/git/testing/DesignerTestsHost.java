package com.axone_io.ignition.git.testing;

import com.inductiveautomation.ignition.designer.model.DesignerContext;

import javax.swing.JOptionPane;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** The Tests panel's host inside a running Designer. */
public final class DesignerTestsHost implements TestsPanelHost {
    private final DesignerContext context;

    public DesignerTestsHost(DesignerContext context) {
        this.context = context;
    }

    @Override
    public boolean hasUnsavedChanges() {
        return !context.getProject().getChanges().isEmpty();
    }

    @Override
    public String askPackage(Component parent) {
        return JOptionPane.showInputDialog(parent, "Package for the new tests (for example core.mes):",
                "New test file", JOptionPane.PLAIN_MESSAGE);
    }

    @Override
    public void createTestFile(String pkg) throws Exception {
        context.getProject().createResourceSafe(NewTestFile.path(pkg),
                b -> b.putData("code.py", NewTestFile.template(pkg).getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public boolean openModule(String module) {
        return ScriptOpener.open(context, module);
    }

    @Override
    public boolean openUrl(String url) {
        try {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                return false;
            }
            Desktop.getDesktop().browse(new URI(url));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void copyToClipboard(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }
}
