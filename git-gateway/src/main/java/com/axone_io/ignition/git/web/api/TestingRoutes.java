package com.axone_io.ignition.git.web.api;

import com.axone_io.ignition.git.dto.TestRunStatus;
import com.axone_io.ignition.git.dto.TestingInfo;
import com.axone_io.ignition.git.testing.TestingService;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.inductiveautomation.ignition.gateway.dataroutes.AccessControlStrategy;
import com.inductiveautomation.ignition.gateway.dataroutes.HttpMethod;
import com.inductiveautomation.ignition.gateway.dataroutes.PermissionType;
import com.inductiveautomation.ignition.gateway.dataroutes.RequestContext;
import com.inductiveautomation.ignition.gateway.dataroutes.RouteGroup;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Test discovery and runs for ign (the CLI). Mounted under /data/git.
 *
 * <ul>
 *   <li>{@code GET /testing/info?project=<name>} (gateway read permission)</li>
 *   <li>{@code POST /testing/run} (gateway write permission): the WebDev testing/run body plus {@code project};
 *       JSON only. 200 all passed, 207 failures, 400 bad request, 403 refused by the safety gate,
 *       409 run in progress, 415 not application/json, 500 runner error.</li>
 * </ul>
 *
 * <p>Access uses every strategy the gateway registers for the permission type, which includes
 * API tokens. {@code SecurityZoneAccessControlStrategy} alone refuses token requests with 401.
 */
public final class TestingRoutes {
    private static final Logger logger = LoggerFactory.getLogger(TestingRoutes.class);
    static final Duration RUN_WAIT = Duration.ofMinutes(30);

    private TestingRoutes() {
    }

    public record HttpReply(int status, JsonObject json) {
    }

    public static void mountRoutes(RouteGroup routes, Supplier<TestingService> service) {
        routes.newRoute("/testing/info")
                .type(RouteGroup.TYPE_JSON)
                .handler((req, res) -> write(res, handleInfo(service.get(), req.getRequest().getParameter("project"))))
                .accessControl(AccessControlStrategy.or(PermissionType.getStrategies(PermissionType.READ)))
                .mount();

        routes.newRoute("/testing/run")
                .type(RouteGroup.TYPE_JSON)
                .method(HttpMethod.POST)
                .handler((req, res) -> write(res, handleRun(service.get(), req.getRequest().getContentType(),
                        readBody(req), RUN_WAIT)))
                .accessControl(AccessControlStrategy.or(PermissionType.getStrategies(PermissionType.WRITE)))
                .mount();
    }

    private static JsonObject write(HttpServletResponse res, HttpReply reply) {
        res.setStatus(reply.status());
        return reply.json();
    }

    private static String readBody(RequestContext req) throws IOException {
        return req.getRequest().getReader().lines().collect(Collectors.joining("\n"));
    }

    public static HttpReply handleInfo(TestingService service, String project) {
        String p = project == null || project.isBlank() ? null : project;
        TestingInfo info;
        try {
            info = service.info(p);
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        }
        JsonObject o = new JsonObject();
        o.addProperty("module_version", info.getModuleVersion());
        o.addProperty("framework_version", info.getFrameworkVersion());
        o.addProperty("framework_hash", info.getFrameworkHash());
        o.addProperty("runs_allowed", info.isRunsAllowed());
        o.addProperty("refusal_reason", info.getRefusalReason());
        return new HttpReply(200, o);
    }

    public static HttpReply handleRun(TestingService service, String contentType, String body, Duration max) {
        // JSON only: a cross-site form or no-cors POST cannot send this type without a CORS
        // preflight, so a browser session cannot be used to start a run from another site.
        if (contentType == null || !contentType.trim().toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) {
            return error(415, "Content-Type must be application/json");
        }
        JsonObject req;
        String project;
        boolean discover;
        boolean includeInherited;
        String format;
        String packagePrefix;
        String module;
        String test;
        String mode;
        List<String> exclude;
        try {
            JsonElement parsed = body == null || body.isBlank() ? new JsonObject() : JsonParser.parseString(body);
            if (!parsed.isJsonObject()) {
                return error(400, "the request body must be a JSON object");
            }
            req = parsed.getAsJsonObject();
            project = string(req, "project");
            discover = bool(req, "discover");
            includeInherited = bool(req, "include_inherited");
            format = string(req, "format");
            packagePrefix = string(req, "package");
            module = string(req, "module");
            test = string(req, "test");
            mode = string(req, "mode");
            exclude = stringList(req, "exclude");
        } catch (JsonParseException | IllegalArgumentException e) {
            return error(400, "invalid request: " + e.getMessage());
        }
        if (project == null) {
            return error(400, "project is required");
        }
        if (format != null && !"json".equals(format)) {
            return error(400, "the module route returns json only; format results client-side");
        }

        if (discover) {
            try {
                return new HttpReply(200, service.discoverResponse(project, includeInherited).getAsJsonObject("result"));
            } catch (IllegalArgumentException e) {
                return error(400, e.getMessage());
            } catch (Exception e) {
                logger.warn("Test discovery failed for project '{}'", project, e);
                return error(500, e.getMessage());
            }
        }

        TestRunStatus status;
        try {
            status = service.runAndWait(project, includeInherited, packagePrefix, module, test, mode, exclude, max);
        } catch (IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (SecurityException e) {
            return error(403, e.getMessage());
        } catch (IllegalStateException e) {
            return error(409, e.getMessage());
        }
        return reply(status);
    }

    private static HttpReply reply(TestRunStatus status) {
        switch (status.getState()) {
            case "COMPLETED": {
                JsonObject result = JsonParser.parseString(status.getResultJson()).getAsJsonObject();
                boolean green = result.get("failed").getAsInt() == 0 && result.get("errors").getAsInt() == 0;
                return new HttpReply(green ? 200 : 207, result);
            }
            case "INVALID":
                return error(400, status.getError());
            case "FAILED": {
                HttpReply r = error(500, status.getError());
                r.json().addProperty("traceback", status.getTraceback());
                return r;
            }
            case "RUNNING": {
                HttpReply r = error(504, "the run is still in progress");
                r.json().addProperty("run_id", status.getRunId());
                return r;
            }
            default:
                // CANCELLED, TIMED_OUT
                return error(500, status.getError() != null ? status.getError()
                        : "the run ended as " + status.getState());
        }
    }

    private static HttpReply error(int status, String message) {
        JsonObject o = new JsonObject();
        o.addProperty("error", message);
        return new HttpReply(status, o);
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return e.getAsString();
    }

    private static boolean bool(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return false;
        }
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException(key + " must be true or false");
        }
        return e.getAsBoolean();
    }

    /** A string or a list of strings, like the runner's {@code exclude}. */
    private static List<String> stringList(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        if (e.isJsonArray()) {
            for (JsonElement item : e.getAsJsonArray()) {
                if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException(key + " must be a string or a list of strings");
                }
                out.add(item.getAsString());
            }
        } else if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            out.add(e.getAsString());
        } else {
            throw new IllegalArgumentException(key + " must be a string or a list of strings");
        }
        return out;
    }
}
