package com.axone_io.ignition.git.testing;

import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NewTestFileTest {

    @Test
    public void validPackages() {
        assertTrue(NewTestFile.validPackage("core.mes"));
        assertTrue(NewTestFile.validPackage("_x"));
        assertFalse(NewTestFile.validPackage("core..mes"));
        assertFalse(NewTestFile.validPackage("1abc"));
        assertFalse(NewTestFile.validPackage(""));
        assertFalse(NewTestFile.validPackage(null));
        assertFalse(NewTestFile.validPackage("core.__tests__"));
    }

    @Test
    public void onlyAWholeTestsSegmentIsRejected() {
        assertTrue(NewTestFile.validPackage("core.my__tests__"));
        assertTrue(NewTestFile.validPackage("core.my__tests__.helpers"));
        assertFalse(NewTestFile.validPackage("core.__tests__.helpers"));
        assertFalse(NewTestFile.validPackage("__tests__"));
        assertFalse(NewTestFile.validPackage("core.__TESTS__"));
    }

    @Test
    public void templateImportsTheFramework() {
        String t = NewTestFile.template("core.mes");
        assertTrue(t, t.contains("from testing.decorators import test"));
        assertTrue(t, t.contains("from testing.assertions import assert_true"));
        assertTrue(t, t.contains("@test"));
        assertTrue(t, t.contains("core.mes"));
    }

    @Test
    public void pathIsTheScriptLibraryTestsFolder() {
        ResourcePath p = NewTestFile.path("core.mes");
        assertEquals("ignition", p.getResourceType().moduleId());
        assertEquals("script-python", p.getResourceType().typeId());
        assertEquals("core/mes/__tests__", p.getPath().toString());
    }
}
