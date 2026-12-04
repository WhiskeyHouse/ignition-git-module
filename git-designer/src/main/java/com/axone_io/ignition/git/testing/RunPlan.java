package com.axone_io.ignition.git.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Which modules a run covers, in the order the runner executes them. Mirrors the runner's
 * selection (module, package prefix, unit mode) and its sorted, one-at-a-time execution, so the
 * panel can show the module in progress from the list of finished ones.
 */
final class RunPlan {

    private RunPlan() {
    }

    static List<String> modules(List<String> discovered, String packagePrefix, String module, String mode) {
        List<String> planned = new ArrayList<>();
        for (String m : discovered) {
            if (module != null ? m.equals(module) : packagePrefix == null || m.startsWith(packagePrefix)) {
                if (!"unit".equals(mode) || !isE2e(m)) {
                    planned.add(m);
                }
            }
        }
        planned.sort(null);
        return planned;
    }

    /** The module running now: the first planned one without a result. Null when all are done. */
    static String current(List<String> planned, Set<String> done) {
        for (String m : planned) {
            if (!done.contains(m)) {
                return m;
            }
        }
        return null;
    }

    /** {@code m:ss}, or {@code h:mm:ss} from an hour. */
    static String elapsed(long millis) {
        long s = millis / 1000;
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, sec) : String.format("%d:%02d", m, sec);
    }

    /** The runner's rule: the package ends in {@code _e2e}, or has an {@code e2e} segment. */
    private static boolean isE2e(String module) {
        int dot = module.lastIndexOf('.');
        String withoutTests = dot < 0 ? module : module.substring(0, dot);
        return withoutTests.endsWith("_e2e") || (module + ".").contains(".e2e.");
    }
}
