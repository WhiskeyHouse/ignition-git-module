package com.axone_io.ignition.git.managers;

import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParseException;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import com.inductiveautomation.ignition.common.util.LoggerEx;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.Status;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.treewalk.TreeWalk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Undoes Ignition's re-saves of resource.json and project.json before a pull.
 *
 * When a project is imported, Ignition writes these files back in its own format: no
 * trailing newline, its own key order, a reordered "files" list, and "parent": "" in
 * project.json. The content is unchanged, but git sees the files as modified. A pull whose
 * incoming commit changes one of them then fails with a checkout conflict, and the gateway
 * stays on the old commit.
 *
 * A file whose JSON still equals HEAD's (ignoring those format differences) is restored from
 * HEAD. Any real edit stays in the working tree, so a pull still refuses to overwrite it.
 */
public final class ResavedResources {
    private static final LoggerEx logger = LoggerEx.newBuilder().build(ResavedResources.class);

    static final String RESOURCE_JSON = "resource.json";
    static final String PROJECT_JSON = "project.json";

    private ResavedResources() {
    }

    /**
     * Restores from HEAD every modified resource.json and project.json whose content equals
     * HEAD's. Files with staged changes are left alone. Never throws: a failure is logged and
     * the pull goes ahead as it would have without this step.
     *
     * @return the repository-relative paths that were restored
     */
    public static List<String> restore(Git git) {
        try {
            return restoreOrThrow(git);
        } catch (GitAPIException | IOException | RuntimeException e) {
            logger.warn("Could not restore re-saved resource files before the pull: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    private static List<String> restoreOrThrow(Git git) throws GitAPIException, IOException {
        Repository repo = git.getRepository();
        Status status = git.status().call();
        List<String> restorable = new ArrayList<>();
        for (String path : status.getModified()) {
            if (status.getChanged().contains(path) || !isResourceFile(path)) {
                continue;
            }
            String head = readHead(repo, path);
            if (head == null) {
                continue;
            }
            Path file = repo.getWorkTree().toPath().resolve(path);
            String working = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            if (sameContent(path, head, working)) {
                restorable.add(path);
            }
        }
        if (restorable.isEmpty()) {
            return restorable;
        }
        git.checkout().setStartPoint("HEAD").addPaths(restorable).call();
        logger.info("Restored " + restorable.size() + " file(s) that Ignition re-saved without changing"
                + " their content, so the pull can update them. First: " + restorable.get(0));
        return restorable;
    }

    static boolean isResourceFile(String path) {
        String name = fileName(path);
        return RESOURCE_JSON.equals(name) || PROJECT_JSON.equals(name);
    }

    /**
     * True when both texts parse as JSON and are equal once the differences Ignition
     * introduces on a re-save are removed. Object key order never matters.
     */
    static boolean sameContent(String path, String a, String b) {
        try {
            JsonElement left = normalize(fileName(path), JsonParser.parseString(a));
            JsonElement right = normalize(fileName(path), JsonParser.parseString(b));
            return left != null && left.equals(right);
        } catch (JsonParseException e) {
            return false;
        }
    }

    private static JsonElement normalize(String name, JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return element;
        }
        JsonObject object = element.getAsJsonObject().deepCopy();
        if (RESOURCE_JSON.equals(name) && object.has("files") && object.get("files").isJsonArray()) {
            List<JsonElement> files = new ArrayList<>();
            object.getAsJsonArray("files").forEach(files::add);
            files.sort(Comparator.comparing(JsonElement::toString));
            JsonArray sorted = new JsonArray();
            files.forEach(sorted::add);
            object.add("files", sorted);
        }
        if (PROJECT_JSON.equals(name) && object.has("parent")) {
            JsonElement parent = object.get("parent");
            if (parent.isJsonPrimitive() && parent.getAsString().isEmpty()) {
                object.remove("parent");
            }
        }
        return object;
    }

    private static String readHead(Repository repo, String path) throws IOException {
        ObjectId head = repo.resolve("HEAD^{tree}");
        if (head == null) {
            return null;
        }
        try (ObjectReader reader = repo.newObjectReader();
             TreeWalk walk = TreeWalk.forPath(reader, path, head)) {
            if (walk == null) {
                return null;
            }
            return new String(reader.open(walk.getObjectId(0)).getBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}
