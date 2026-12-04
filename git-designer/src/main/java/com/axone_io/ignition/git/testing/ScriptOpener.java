package com.axone_io.ignition.git.testing;

import com.inductiveautomation.ignition.common.StringPath;
import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractNavTreeNode;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractResourceNavTreeNode;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Opens a project library script in the Designer's script editor by finding its node in the
 * project browser and double-clicking it.
 */
final class ScriptOpener {
    private static final int MAX_NODES = 20_000;

    private ScriptOpener() {
    }

    static ResourcePath scriptPath(String module) {
        return new ResourcePath(NewTestFile.SCRIPT_PYTHON, StringPath.parse(module.replace('.', '/')));
    }

    /** True when the node was found and opened. */
    static boolean open(DesignerContext context, String module) {
        ResourcePath target = scriptPath(module);
        Deque<AbstractNavTreeNode> queue = new ArrayDeque<>();
        queue.add(context.getProjectBrowserRoot());
        int seen = 0;
        while (!queue.isEmpty() && seen++ < MAX_NODES) {
            AbstractNavTreeNode node = queue.poll();
            if (node instanceof AbstractResourceNavTreeNode
                    && target.equals(((AbstractResourceNavTreeNode) node).getResourcePath())) {
                node.expandAndSelect();
                node.onDoubleClick();
                return true;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                queue.add(node.getChildAt(i));
            }
        }
        return false;
    }
}
