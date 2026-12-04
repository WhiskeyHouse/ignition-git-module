package com.axone_io.ignition.git.testing;

import org.junit.Test;

import javax.swing.tree.DefaultMutableTreeNode;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class TestTreeBuilderTest {

    private static DefaultMutableTreeNode child(DefaultMutableTreeNode n, int i) {
        return (DefaultMutableTreeNode) n.getChildAt(i);
    }

    @Test
    public void groupsByPackageWithModuleLeaves() {
        DefaultMutableTreeNode root = TestTreeBuilder.build(
                List.of("core.mes.a.__tests__", "core.mes.b.__tests__", "util.__tests__"));
        assertEquals(2, root.getChildCount());
        DefaultMutableTreeNode core = child(root, 0);
        assertEquals("core", core.toString());
        DefaultMutableTreeNode mes = child(core, 0);
        assertEquals("mes", mes.toString());
        assertEquals(2, mes.getChildCount());
        DefaultMutableTreeNode a = child(mes, 0);
        assertEquals("a", a.toString());
        assertEquals("core.mes.a.__tests__", TestTreeBuilder.modulePath(a));
        DefaultMutableTreeNode util = child(root, 1);
        assertEquals("util", util.toString());
        assertEquals("util.__tests__", TestTreeBuilder.modulePath(util));
        assertEquals(null, TestTreeBuilder.modulePath(core));
    }

    @Test
    public void packageThatIsAlsoAModuleOwnerKeepsBoth() {
        DefaultMutableTreeNode root = TestTreeBuilder.build(List.of("core.__tests__", "core.mes.__tests__"));
        DefaultMutableTreeNode core = child(root, 0);
        assertEquals("core.__tests__", TestTreeBuilder.modulePath(core));
        assertEquals("core.mes.__tests__", TestTreeBuilder.modulePath(child(core, 0)));
    }

    @Test
    public void legacyUpperCaseSentinel() {
        DefaultMutableTreeNode root = TestTreeBuilder.build(List.of("pkg.__TESTS__"));
        assertEquals("pkg.__TESTS__", TestTreeBuilder.modulePath(child(root, 0)));
    }

    @Test
    public void aRootLevelModuleGetsItsOwnNode() {
        DefaultMutableTreeNode root = TestTreeBuilder.build(List.of("__tests__", "core.__tests__"));
        assertEquals(2, root.getChildCount());
        DefaultMutableTreeNode top = child(root, 0);
        assertEquals("__tests__", top.toString());
        assertEquals("__tests__", TestTreeBuilder.modulePath(top));
        assertEquals(null, TestTreeBuilder.modulePath(root));
    }

    @Test
    public void emptyListHasNoChildren() {
        assertEquals(0, TestTreeBuilder.build(List.of()).getChildCount());
    }
}
