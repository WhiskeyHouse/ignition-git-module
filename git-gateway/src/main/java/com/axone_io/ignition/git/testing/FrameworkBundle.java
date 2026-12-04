package com.axone_io.ignition.git.testing;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * The vendored copy of ignition-cli's {@code testing} Jython framework, loaded from this
 * module's resources. The files are byte-identical to an ignition-cli release
 * ({@code scripts/vendor-testing-framework.sh}); {@code framework.json} carries that release's
 * version and content hash.
 */
public final class FrameworkBundle {
    private static final String ROOT = "/com/axone_io/ignition/git/testing/framework/";

    private static volatile FrameworkBundle cached;

    private final String version;
    private final String hash;
    private final Map<String, String> files;

    private FrameworkBundle(String version, String hash, Map<String, String> files) {
        this.version = version;
        this.hash = hash;
        this.files = Collections.unmodifiableMap(files);
    }

    /** The bundle on this module's classpath. Loaded once. */
    public static FrameworkBundle load() {
        FrameworkBundle b = cached;
        if (b == null) {
            synchronized (FrameworkBundle.class) {
                if (cached == null) {
                    cached = loadFromClasspath();
                }
                b = cached;
            }
        }
        return b;
    }

    private static FrameworkBundle loadFromClasspath() {
        JsonObject info = JsonParser.parseString(readResource("framework.json")).getAsJsonObject();
        Map<String, String> files = new TreeMap<>();
        for (JsonElement f : info.getAsJsonArray("files")) {
            String relpath = f.getAsString();
            files.put(relpath, readResource(relpath));
        }
        return new FrameworkBundle(
                info.get("framework_version").getAsString(),
                info.get("framework_hash").getAsString(),
                files);
    }

    private static String readResource(String relpath) {
        try (InputStream in = FrameworkBundle.class.getResourceAsStream(ROOT + relpath)) {
            if (in == null) {
                throw new IllegalStateException("vendored testing framework file missing: " + relpath);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String version() {
        return version;
    }

    /** The published framework hash, from framework.json. */
    public String hash() {
        return hash;
    }

    /** Relpath (starting {@code testing/}) to UTF-8 source, sorted by relpath. */
    public Map<String, String> files() {
        return files;
    }

    /**
     * ignition-cli's framework hash: sha256 hex of the concatenation, sorted by relpath, of
     * {@code "<relpath>\n<sha256hex(bytes)>\n"}.
     */
    public static String computeHash(Map<String, byte[]> files) {
        StringBuilder manifest = new StringBuilder();
        for (Map.Entry<String, byte[]> e : new TreeMap<>(files).entrySet()) {
            manifest.append(e.getKey()).append('\n').append(sha256Hex(e.getValue())).append('\n');
        }
        return sha256Hex(manifest.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
