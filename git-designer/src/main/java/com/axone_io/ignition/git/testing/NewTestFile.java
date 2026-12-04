package com.axone_io.ignition.git.testing;

import com.inductiveautomation.ignition.common.StringPath;
import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceType;

import java.util.regex.Pattern;

/**
 * The "New test file" action: a {@code <package>/__tests__} script with one starter test.
 */
public final class NewTestFile {
    private static final Pattern PACKAGE =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*");
    static final ResourceType SCRIPT_PYTHON = new ResourceType("ignition", "script-python");

    private NewTestFile() {
    }

    /** A dotted package name with no {@code __tests__} segment. */
    public static boolean validPackage(String pkg) {
        if (pkg == null || !PACKAGE.matcher(pkg).matches()) {
            return false;
        }
        for (String segment : pkg.split("\\.")) {
            if (segment.equals("__tests__") || segment.equals("__TESTS__")) {
                return false;
            }
        }
        return true;
    }

    public static ResourcePath path(String pkg) {
        return new ResourcePath(SCRIPT_PYTHON, StringPath.parse(pkg.replace('.', '/') + "/__tests__"));
    }

    public static String template(String pkg) {
        return "\"\"\"Tests for " + pkg + ".\"\"\"\n"
                + "from testing.decorators import test\n"
                + "from testing.assertions import assert_true\n"
                + "\n"
                + "\n"
                + "@test\n"
                + "def test_example():\n"
                + "\tassert_true(True)\n";
    }
}
