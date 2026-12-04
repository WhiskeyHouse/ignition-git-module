package com.axone_io.ignition.git.testing;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TestResultsModelTest {

    static final String RESULT = "{\"passed\":2,\"failed\":1,\"skipped\":0,\"errors\":0,\"total\":3,"
            + "\"duration_ms\":12,\"framework_version\":\"2.0.0\",\"modules\":[{"
            + "\"module\":\"core.mes.__tests__\",\"passed\":2,\"failed\":1,\"skipped\":0,\"errors\":0,"
            + "\"duration_ms\":12,\"results\":["
            + "{\"name\":\"test_a\",\"status\":\"passed\",\"duration_ms\":3},"
            + "{\"name\":\"test_b\",\"status\":\"passed\",\"duration_ms\":4},"
            + "{\"name\":\"test_c\",\"status\":\"failed\",\"duration_ms\":5,\"message\":\"1 != 2\","
            + "\"traceback\":\"Traceback...\"}]}]}";

    @Test
    public void rowsCarryEveryResult() {
        List<TestResultsModel.Row> rows = TestResultsModel.parse(RESULT).rows();
        assertEquals(3, rows.size());
        TestResultsModel.Row failed = rows.get(2);
        assertEquals("core.mes.__tests__", failed.module());
        assertEquals("test_c", failed.test());
        assertEquals("failed", failed.status());
        assertEquals(5, failed.durationMs());
        assertEquals("1 != 2", failed.message());
        assertEquals("Traceback...", failed.traceback());
        assertNull(rows.get(0).message());
    }

    @Test
    public void summaryLine() {
        assertEquals("2 passed, 1 failed, 0 skipped, 0 errors in 12 ms", TestResultsModel.parse(RESULT).summary());
    }

    @Test
    public void moduleStatusIsTheWorstResult() {
        assertEquals("error", TestResultsModel.moduleStatus(
                "{\"module\":\"m\",\"passed\":1,\"failed\":1,\"skipped\":0,\"errors\":1}"));
        assertEquals("failed", TestResultsModel.moduleStatus(
                "{\"module\":\"m\",\"passed\":1,\"failed\":1,\"skipped\":0,\"errors\":0}"));
        assertEquals("passed", TestResultsModel.moduleStatus(
                "{\"module\":\"m\",\"passed\":1,\"failed\":0,\"skipped\":1,\"errors\":0}"));
        assertEquals("skipped", TestResultsModel.moduleStatus(
                "{\"module\":\"m\",\"passed\":0,\"failed\":0,\"skipped\":2,\"errors\":0}"));
    }

    @Test
    public void partialResultsArrayParses() {
        TestResultsModel m = TestResultsModel.parseModules(
                "[{\"module\":\"a.__tests__\",\"passed\":1,\"failed\":0,\"skipped\":0,\"errors\":0,"
                        + "\"duration_ms\":1,\"results\":[{\"name\":\"t\",\"status\":\"passed\",\"duration_ms\":1}]}]");
        assertEquals(1, m.rows().size());
        assertEquals("1 passed, 0 failed, 0 skipped, 0 errors in 1 ms", m.summary());
    }
}
