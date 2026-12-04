package com.axone_io.ignition.git.testing;

import org.junit.Test;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class RpcAccessTest {

    private static void assertRefused(boolean designer, String sessionProject, String requested, String expect) {
        try {
            RpcAccess.requireDesignerOf(designer, sessionProject, requested);
            fail("expected refusal");
        } catch (SecurityException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(expect));
        }
    }

    @Test
    public void designerOnItsOwnProjectIsAllowed() {
        RpcAccess.requireDesignerOf(true, "Child", "Child");
    }

    @Test
    public void visionClientIsRefused() {
        assertRefused(false, "Child", "Child", "Designer");
    }

    @Test
    public void designerOnAnotherProjectIsRefused() {
        assertRefused(true, "Child", "Other", "open project");
    }

    @Test
    public void missingSessionProjectIsRefused() {
        assertRefused(true, null, "Child", "open project");
    }
}
