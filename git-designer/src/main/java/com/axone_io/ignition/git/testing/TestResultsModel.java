package com.axone_io.ignition.git.testing;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The runner's result JSON as table rows and a summary line.
 */
public final class TestResultsModel {

    public record Row(String module, String test, String status, long durationMs, String message,
                      String traceback) {
    }

    private final List<Row> rows;
    private final int passed;
    private final int failed;
    private final int skipped;
    private final int errors;
    private final long durationMs;

    private TestResultsModel(List<Row> rows, int passed, int failed, int skipped, int errors, long durationMs) {
        this.rows = Collections.unmodifiableList(rows);
        this.passed = passed;
        this.failed = failed;
        this.skipped = skipped;
        this.errors = errors;
        this.durationMs = durationMs;
    }

    /** A full run result ({@code passed, failed, ..., modules: [...]}). */
    public static TestResultsModel parse(String resultJson) {
        JsonObject r = JsonParser.parseString(resultJson).getAsJsonObject();
        return new TestResultsModel(rowsOf(r.getAsJsonArray("modules")), integer(r, "passed"), integer(r, "failed"),
                integer(r, "skipped"), integer(r, "errors"), number(r, "duration_ms"));
    }

    /** A JSON array of module results (partial progress); totals are summed. */
    public static TestResultsModel parseModules(String modulesJson) {
        JsonArray modules = JsonParser.parseString(modulesJson).getAsJsonArray();
        int p = 0;
        int f = 0;
        int s = 0;
        int e = 0;
        long d = 0;
        for (JsonElement m : modules) {
            JsonObject o = m.getAsJsonObject();
            p += integer(o, "passed");
            f += integer(o, "failed");
            s += integer(o, "skipped");
            e += integer(o, "errors");
            d += number(o, "duration_ms");
        }
        return new TestResultsModel(rowsOf(modules), p, f, s, e, d);
    }

    /** The worst status of a module result: error, failed, passed, then skipped. */
    public static String moduleStatus(String moduleResultJson) {
        JsonObject o = JsonParser.parseString(moduleResultJson).getAsJsonObject();
        if (integer(o, "errors") > 0) {
            return "error";
        }
        if (integer(o, "failed") > 0) {
            return "failed";
        }
        if (integer(o, "passed") > 0) {
            return "passed";
        }
        return "skipped";
    }

    public List<Row> rows() {
        return rows;
    }

    public String summary() {
        return counts() + " in " + durationMs + " ms";
    }

    /** The totals without the duration, for a run still in progress. */
    public String counts() {
        return passed + " passed, " + failed + " failed, " + skipped + " skipped, " + errors + " errors";
    }

    private static List<Row> rowsOf(JsonArray modules) {
        List<Row> rows = new ArrayList<>();
        if (modules == null) {
            return rows;
        }
        for (JsonElement m : modules) {
            JsonObject module = m.getAsJsonObject();
            String name = text(module, "module");
            JsonArray results = module.getAsJsonArray("results");
            if (results == null) {
                continue;
            }
            for (JsonElement r : results) {
                JsonObject o = r.getAsJsonObject();
                rows.add(new Row(name, text(o, "name"), text(o, "status"), number(o, "duration_ms"),
                        text(o, "message"), text(o, "traceback")));
            }
        }
        return rows;
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static int integer(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? 0 : e.getAsInt();
    }

    private static long number(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? 0 : e.getAsLong();
    }
}
