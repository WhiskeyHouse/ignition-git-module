package com.axone_io.ignition.git.testing;

import javax.swing.tree.DefaultMutableTreeNode;
import java.util.Enumeration;
import java.util.List;

/**
 * Builds the Tests panel tree: one node per package segment; a node whose package owns a
 * {@code __tests__} module carries that module's dotted path.
 */
public final class TestTreeBuilder {

    private TestTreeBuilder() {
    }

    /** A package segment, and the test module it owns (null when it owns none). */
    public static final class Node {
        final String label;
        String modulePath;

        Node(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public static DefaultMutableTreeNode build(List<String> modules) {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode(new Node("tests"));
        for (String module : modules) {
            String[] parts = module.split("\\.");
            if (parts.length == 1) {
                // A __tests__ module at the script root; the root node is hidden, so give it its own.
                DefaultMutableTreeNode top = childNamed(root, module);
                ((Node) top.getUserObject()).modulePath = module;
                continue;
            }
            DefaultMutableTreeNode parent = root;
            // The last segment is the __tests__ sentinel; the package is everything before it.
            for (int i = 0; i < parts.length - 1; i++) {
                parent = childNamed(parent, parts[i]);
            }
            ((Node) parent.getUserObject()).modulePath = module;
        }
        return root;
    }

    /** The test module a tree node runs, or null for a package without one. */
    public static String modulePath(DefaultMutableTreeNode node) {
        Object o = node.getUserObject();
        return o instanceof Node ? ((Node) o).modulePath : null;
    }

    private static DefaultMutableTreeNode childNamed(DefaultMutableTreeNode parent, String label) {
        Enumeration<?> children = parent.children();
        while (children.hasMoreElements()) {
            DefaultMutableTreeNode c = (DefaultMutableTreeNode) children.nextElement();
            if (label.equals(c.getUserObject().toString())) {
                return c;
            }
        }
        DefaultMutableTreeNode c = new DefaultMutableTreeNode(new Node(label));
        parent.add(c);
        return c;
    }
}
