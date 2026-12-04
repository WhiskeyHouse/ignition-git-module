package com.axone_io.ignition.git.testing;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RunPollTest {

    @Test
    public void lateReplyFromThePreviousRunIsIgnored() {
        RunPoll poll = new RunPoll();
        poll.begin("run-1");
        assertEquals("run-1", poll.nextPoll());
        // Run 1 ends through another path, then the user starts run 2.
        poll.end();
        poll.begin("run-2");
        assertFalse(poll.accept("run-1"));
        assertEquals("run-2", poll.current());
    }

    @Test
    public void onlyOnePollIsInFlight() {
        RunPoll poll = new RunPoll();
        poll.begin("run-1");
        assertEquals("run-1", poll.nextPoll());
        assertNull(poll.nextPoll());
        assertTrue(poll.accept("run-1"));
        assertEquals("run-1", poll.nextPoll());
    }

    @Test
    public void nothingToPollWithoutARun() {
        RunPoll poll = new RunPoll();
        assertNull(poll.nextPoll());
        poll.begin("run-1");
        poll.end();
        assertNull(poll.nextPoll());
        assertNull(poll.current());
    }
}
