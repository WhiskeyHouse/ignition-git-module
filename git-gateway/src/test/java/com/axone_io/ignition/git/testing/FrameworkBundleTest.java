package com.axone_io.ignition.git.testing;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FrameworkBundleTest {

    @Test
    public void loadsVersionAndTwelveFiles() {
        FrameworkBundle bundle = FrameworkBundle.load();
        assertEquals("2.0.0", bundle.version());
        assertEquals(12, bundle.files().size());
        for (String relpath : bundle.files().keySet()) {
            assertTrue(relpath, relpath.startsWith("testing/"));
        }
    }

    @Test
    public void vendoredFilesMatchPublishedHash() {
        FrameworkBundle bundle = FrameworkBundle.load();
        Map<String, byte[]> bytes = new TreeMap<>();
        for (Map.Entry<String, String> e : bundle.files().entrySet()) {
            bytes.put(e.getKey(), e.getValue().getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(bundle.hash(), FrameworkBundle.computeHash(bytes));
    }

    @Test
    public void computeHashMatchesKnownVector() throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("testing/a/code.py", "x".getBytes(StandardCharsets.UTF_8));
        String expected = sha256Hex(("testing/a/code.py\n" + sha256Hex("x") + "\n"));
        assertEquals(expected, FrameworkBundle.computeHash(files));
    }

    @Test
    public void computeHashSortsByRelpath() {
        Map<String, byte[]> ab = new LinkedHashMap<>();
        ab.put("testing/a", new byte[]{1});
        ab.put("testing/b", new byte[]{2});
        Map<String, byte[]> ba = new LinkedHashMap<>();
        ba.put("testing/b", new byte[]{2});
        ba.put("testing/a", new byte[]{1});
        assertEquals(FrameworkBundle.computeHash(ab), FrameworkBundle.computeHash(ba));
    }

    private static String sha256Hex(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
