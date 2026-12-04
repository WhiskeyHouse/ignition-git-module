# Designer Test Runner (Git module) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Run a project's Jython tests from the Designer (Tests panel) and over HTTP, on the gateway, using a vendored, hash-pinned copy of ignition-cli's `testing` framework.

**Architecture:** `git-gateway` ships the framework files as resources (byte-identical to ignition-cli's release, checked by hash). A Jython bootstrap runs inside the target project's gateway script manager, seeds `testing` when the project has none, and calls `testing.runner.run()/discover()`. A `TestRunManager` runs one async run per project and exposes status/cancel. The RPC methods and the `/data/git/testing/*` routes both go through one `TestingService`, which applies one safety gate. The Designer gets a dockable Swing Tests panel.

**Tech Stack:** Java 17, Ignition SDK 8.3.1, Jython 2.7 (gateway), JUnit 4, Gson, Swing + JIDE docking (Designer).

**Spec:** `docs/superpowers/specs/2026-12-03-designer-test-runner-design.md` (sections D2, D3, D4). Plan 1 (ignition-cli runner) is PR TheThoughtagen/ignition-cli#68.

**Branching:** stacked PRs. PR A = `t3/script-ide-test-integration` (spec + plans) into `main`. PR B = `feat/designer-test-runner` (this plan's code) into `t3/script-ide-test-integration`.

## Global Constraints

- Ignition 8.3.1+ SDK, Java 17. Build: `mvn clean package -DskipTests`; tests: `mvn test`.
- `GitScriptInterface`: no overloaded methods. Every new method is added in `GitScriptInterface`, `AbstractScriptModule`, `GatewayScriptModule`, `ClientScriptModule`.
- DTOs: `Serializable`, public no-arg constructor, primitives / `String` / `java.util` collections only.
- Designer UI: `BorderLayout`, `BoxLayout`, `FlowLayout`, `GridBagLayout`. No IntelliJ forms.
- Routes mount in `GatewayHook.mountRouteHandlers`. `GET /data/git/testing/info` uses `ZONE_READ`; `POST /data/git/testing/run` uses `ZONE_WRITE`. No CSRF token on these two (token clients). `run` instead accepts only `Content-Type: application/json` (415 otherwise), so a browser session cannot start a run from another site without a CORS preflight.
- The vendored framework is never edited by hand. Its files must hash to the `framework_hash` in the vendored `framework.json` (algorithm: sha256 hex of the sorted concatenation of `"<relpath>\n<sha256hex(bytes)>\n"`, relpaths start with `testing/`).
- Safety gate: running tests is refused when the project's production mode is on, or the gateway's active deployment mode is set and is not `development` (also accept `dev`, case-insensitive), unless the project's git.yaml entry has `testing_allowInProduction: true`. Discovery is always allowed.
- Result JSON is the runner's tree (`passed/failed/skipped/errors/total/duration_ms/framework_version/modules[]`). No field renamed or removed. The discover response is `{"discovered_modules": [...], "count": n, "framework_version": "..."}`, the same as the WebDev route.
- Tests run saved project state. The Designer warns when the open project has unsaved changes.

## Review Focus

1. A run is started for a project that already has a run in progress (second Designer, or the CLI): the second request gets a clear "run in progress" refusal (RPC exception text, HTTP 409), never two interleaved runs. Tested in Task 4 and Task 6.
2. The project carries its own `testing` package without `FRAMEWORK_VERSION` (WHK-Global's hand copy today): the project copy is used, its version is reported as `null`, the panel shows "project framework (unknown version)", nothing crashes. Tested in Task 2.
3. A test module hangs: cancel cannot interrupt it. After the timeout the run shows `TIMED_OUT`, and the project stays locked until the thread actually ends, with a status message that says so. Tested in Task 4.
4. Nobody polls a finished run (Designer closed): the run completes, is kept for 10 minutes or the newest 20 runs, then dropped; `getTestRunStatus` for a dropped id throws "unknown run id". Tested in Task 4.
5. A bad selection (unknown module, `test` without `module`, bad `mode`) returns the runner's `ValueError` text as `INVALID` state / HTTP 400, never a generic 500. Tested in Task 2 and Task 6.

---

### Task 1: Vendor the framework with a hash check

**Files:**
- Create: `scripts/vendor-testing-framework.sh`
- Create: `git-gateway/src/main/resources/com/axone_io/ignition/git/testing/framework/` (`framework.json` + `testing/<pkg>/code.py|resource.json`, 12 files)
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/testing/FrameworkBundle.java`
- Test: `git-gateway/src/test/java/com/axone_io/ignition/git/testing/FrameworkBundleTest.java`
- Modify: `.github/workflows/ci.yml` (release hash check step)

**Interfaces:**
- Produces: `FrameworkBundle.load() -> FrameworkBundle` (from classpath); `String version()`; `String hash()` (from framework.json); `Map<String,String> files()` (relpath -> UTF-8 source, sorted by relpath); `static String computeHash(Map<String,byte[]> files)`.

- [ ] **Step 1: Write `scripts/vendor-testing-framework.sh`.** Two modes: `--release <version>` downloads `ign-testing-framework-<version>.zip` and `.json` from `TheThoughtagen/ignition-cli` releases with `gh release download`; `--checkout <ignition-cli dir>` zips `crates/ignition-core/webdev/testing/ignition/script-python/resources/testing` and writes the json from `cargo run -q -p ignition-cli -- --json testing framework-info | jq .data`. Both replace the target directory, unzip into it, copy the json to `framework.json`. Refuse to run with a dirty target dir.
- [ ] **Step 2: Vendor from the Plan 1 checkout.** Run: `scripts/vendor-testing-framework.sh --checkout <path to an ignition-cli checkout of the Plan 1 branch>`. Expected: 12 files under `framework/testing/`, `framework.json` with `framework_version: "2.0.0"`.
- [ ] **Step 3: Write the failing tests** in `FrameworkBundleTest`:
  - `loadsVersionAndTwelveFiles`: `version()` equals `"2.0.0"`, `files().size() == 12`, every key starts with `testing/`.
  - `vendoredFilesMatchPublishedHash`: `FrameworkBundle.computeHash(<bytes of each file>)` equals `hash()`.
  - `computeHashMatchesKnownVector`: `computeHash({"testing/a/code.py": "x".getBytes()})` equals the sha256 hex of `"testing/a/code.py\n" + sha256hex("x") + "\n"` (compute the expected value in the test with `MessageDigest`).
- [ ] **Step 4: Run** `mvn -q -pl git-gateway test -Dtest=FrameworkBundleTest`. Expected: FAIL (class missing).
- [ ] **Step 5: Implement `FrameworkBundle`.** Read `framework.json` with Gson; its `files` array names the resources to load. Cache the loaded bundle in a static field.
- [ ] **Step 6: Run the tests.** Expected: PASS.
- [ ] **Step 7: Add the CI check.** In `ci.yml`, after the Maven build: read `framework_version` from `framework.json`; `gh release download` the matching `.json` from ignition-cli; if found, fail when its `framework_hash` differs; if no such release exists yet, print a `::warning::` and pass. `--checkout` vendoring is for development before the framework is released, so the release-identity guarantee holds only once a release exists: re-vendor with `--release` before shipping a module build, after which the check fails on any mismatch.
- [ ] **Step 8: Commit** `feat(testing): vendor the ignition-cli testing framework with a hash check`.

### Task 2: Jython bootstrap

**Files:**
- Create: `git-gateway/src/main/resources/com/axone_io/ignition/git/testing/bootstrap.py`
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/testing/TestRunListener.java`
- Modify: `git-gateway/pom.xml` (test dep `org.python:jython-standalone:2.7.3`; surefire `classpathDependencyExcludes` `org.python:jython-ia`; surefire env `IGN_TESTING_DATA_DIR=${project.basedir}/src/test/resources/testing-fixtures/data`)
- Create: `git-gateway/src/test/resources/testing-fixtures/data/projects/{Plain,OwnFramework}/...`
- Test: `git-gateway/src/test/java/com/axone_io/ignition/git/testing/BootstrapTest.java`

**Interfaces:**
- Consumes: `FrameworkBundle.files()`, `version()`, `hash()`.
- Produces:
  - `interface TestRunListener { void moduleDone(String moduleResultJson); boolean isCancelled(); }`
  - Bootstrap contract. Inputs (Python locals): `ign_framework` (java Map relpath->source), `ign_framework_version`, `ign_framework_hash`, `ign_request` (java Map: `action` "discover"|"run", `project`, `include_inherited` Boolean, `package`, `module`, `test`, `mode` Strings or null, `exclude` java List or null), `ign_listener` (TestRunListener or None). Output local: `ign_response`, a JSON string `{"kind": "ok"|"invalid"|"error"|"cancelled", "result": {...}|null, "error": str|null, "traceback": str|null, "framework_source": "module"|"project", "project_framework_version": str|null, "junit": str|null}`.

Rules the bootstrap implements:
- If `testing.runner` imports natively and is not marked seeded, use it: `framework_source = "project"`, `project_framework_version = getattr(runner, "FRAMEWORK_VERSION", None)`.
- Otherwise seed: if `sys.modules` holds a seeded copy whose `__ign_git_hash__` equals `ign_framework_hash`, reuse it. Else build `testing` and each `testing.<pkg>` (skip `testing.__tests__`) as `types.ModuleType`, exec `code.py` into it, set `__ign_git_seeded__ = True` and `__ign_git_hash__`, register in `sys.modules`, attach to the parent. Order: retry the remaining modules while at least one more succeeds per pass; a module that never succeeds is an `"error"` response.
- `discover` returns the WebDev discover shape. `run` passes `on_module_done` that calls `ign_listener.moduleDone(json.dumps(r))` and raises a private `_Cancelled` when `ign_listener.isCancelled()`.
- `_Cancelled` -> `kind "cancelled"`, `result` = totals summed from the modules reported so far plus `"cancelled": true`. `ValueError` -> `"invalid"`. Other exception -> `"error"` with traceback. `ok` runs also set `junit` from `testing.reporter.to_junit_xml(result)`.

- [ ] **Step 1: Create fixtures.** `Plain` (8.3 layout): `plain/math/__tests__/code.py` with 2 passing `@test`s and 1 failing; `plain/slow/__tests__/code.py` with 1 passing test. `OwnFramework`: copies the vendored `testing` package into its own script-python with `FRAMEWORK_VERSION` removed from `runner`, plus one passing test module.
- [ ] **Step 2: Write the failing tests** in `BootstrapTest`. A helper creates a `PythonInterpreter`, registers a stub `system` module in `sys.modules`, sets the inputs, execs `bootstrap.py`, and parses `ign_response`.
  - `discoverReturnsWebdevShape`: Plain -> `kind ok`, `discovered_modules == ["plain.math.__tests__", "plain.slow.__tests__"]`, `count == 2`, `framework_version == "2.0.0"`, `framework_source == "module"`.
  - `runReportsTotalsAndJunit`: Plain run -> `passed 3`, `failed 1`, `junit` contains `<testsuite`.
  - `listenerSeesEachModule`: recording listener gets 2 `moduleDone` calls, each parses with a `module` key.
  - `cancelStopsAfterCurrentModule`: listener whose `isCancelled()` turns true after the first `moduleDone` -> `kind cancelled`, `result.cancelled == true`, `result.modules` has 1 entry.
  - `badSelectionIsInvalid`: `module = "nope.__tests__"` -> `kind invalid`, `error` contains `not a test module in scope`; `test` without `module` -> `kind invalid`.
  - `projectCopyWinsAndUnknownVersionIsNull`: with `OwnFramework`'s copy importable natively (add its script dir to `sys.path` in the helper), -> `framework_source "project"`, `project_framework_version` is JSON null, run still passes.
  - `reseedsWhenHashChanges`: run twice with different `ign_framework_hash`; second run's `sys.modules["testing.runner"].__ign_git_hash__` equals the new hash.
- [ ] **Step 3: Run** `mvn -q -pl git-gateway test -Dtest=BootstrapTest`. Expected: FAIL.
- [ ] **Step 4: Implement `bootstrap.py` and `TestRunListener`** per the rules above. Jython 2.7 syntax (`exec code in ns`).
- [ ] **Step 5: Run the tests.** Expected: PASS.
- [ ] **Step 6: Commit** `feat(testing): Jython bootstrap that seeds the framework and runs it`.

### Task 3: Safety gate

**Files:**
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/testing/TestingGate.java`
- Modify: `git-gateway/src/main/java/com/axone_io/ignition/git/commissioning/ProjectConfig.java` (`Boolean testing_allowInProduction`)
- Modify: `git-gateway/src/main/java/com/axone_io/ignition/git/commissioning/utils/GitCommissioningUtils.java` (`YAML_KEY_TO_FIELD` entry; `allowsTestingInProduction`)
- Modify: `docs/production-mode.md` (document the key and the gate)
- Test: `git-gateway/src/test/java/com/axone_io/ignition/git/testing/TestingGateTest.java`, `.../commissioning/utils/TestingAllowYamlTest.java`

**Interfaces:**
- Produces:
  - `record GateDecision(boolean allowed, String reason)` nested in `TestingGate` (`reason` null when allowed).
  - `static GateDecision TestingGate.decide(boolean productionMode, Optional<String> activeDeploymentMode, boolean allowInProduction)`.
  - `static boolean GitCommissioningUtils.allowsTestingInProduction(ProjectConfigs configs, String projectName)` (pure) and `static boolean allowsTestingInProduction(String projectName)` (reads `<data>/git.yaml`, false when absent or unreadable).
  - `static GateDecision TestingGate.forProject(String projectName)`: reads production mode via the project's `GitProjectsConfigRecord` (false when the project has no record), the deployment mode via `GatewayHook.context.getConfigurationManager().getActiveMode()`, and the yaml flag.

- [ ] **Step 1: Write the failing tests.**
  - `TestingGateTest`: (false, empty, false) allowed; (true, empty, false) refused, reason contains `production mode`; (false, "prod", false) refused, reason contains `deployment mode 'prod'`; (false, "Development", false) allowed; (false, "dev", false) allowed; (true, "prod", true) allowed.
  - `TestingAllowYamlTest`: parse a yaml with two projects where only `A` sets `testing_allowInProduction: true` -> `A` true, `B` false, unknown `C` false; `"true"` as a string also counts (the parser's existing String->Boolean coercion).
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.** Reasons are user-facing: `"Running tests is disabled: production mode is on for this project. Set testing_allowInProduction: true in git.yaml to allow it."` and `"Running tests is disabled: the gateway deployment mode is '<mode>'. ..."` with the same hint.
- [ ] **Step 4: Run them.** Expected: PASS. Also run `GitCommissioningUtilsTest` and `RetiredYamlKeyParseTest`: PASS.
- [ ] **Step 5: Commit** `feat(testing): one safety gate for test runs`.

### Task 4: TestRunManager and the gateway executor

**Files:**
- Create: `git-common/src/main/java/com/axone_io/ignition/git/dto/TestRunStatus.java`
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/testing/TestExecutor.java`
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/testing/ProjectScriptTestExecutor.java`
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/testing/TestRunManager.java`
- Test: `git-gateway/src/test/java/com/axone_io/ignition/git/testing/TestRunManagerTest.java`

**Interfaces:**
- Consumes: `TestRunListener`, bootstrap contract (Task 2), `FrameworkBundle` (Task 1).
- Produces:
  - `TestRunStatus` (DTO): `runId`, `projectName`, `state` (String: `RUNNING`, `COMPLETED`, `CANCELLED`, `INVALID`, `FAILED`, `TIMED_OUT`), `modulesDone` int, `partialResultsJson` (JSON array of module results so far), `resultJson` (bootstrap `result`, null until done), `junitXml`, `error`, `frameworkSource`, `projectFrameworkVersion`, `startedAt` long, `finishedAt` long. Getters/setters.
  - `interface TestExecutor { String execute(String projectName, Map<String,Object> request, TestRunListener listener) throws Exception; }` returning the bootstrap `ign_response` JSON.
  - `ProjectScriptTestExecutor implements TestExecutor`: `GatewayHook.context.getProjectManager().getProjectScriptManager(projectName)`, `createLocalsMap()` for locals, `getGlobals()` for globals, `runCode(bootstrapSource, globals, locals, "<git-testing-bootstrap>")`, read `ign_response`. Throws `IllegalArgumentException("unknown project: <name>")` when the script manager is null.
  - `TestRunManager(TestExecutor executor, Duration timeout, Clock clock)`:
    - `String start(String projectName, Map<String,Object> request)`: throws `IllegalStateException("a test run is already in progress for project '<name>'")` while that project's previous run's thread is alive.
    - `TestRunStatus status(String runId)`: throws `IllegalArgumentException("unknown run id: <id>")`.
    - `boolean cancel(String runId)`: false when finished.
    - `TestRunStatus await(String runId, Duration max)`: blocks until finished or `max`.
    - `String discover(String projectName, boolean includeInherited)`: synchronous, no lock.
    - `void shutdown()`.
    - Runs execute on a dedicated cached thread pool (daemon threads named `git-testing-run-N`). Default timeout 30 minutes, set from `GatewayHook`. On timeout: state `TIMED_OUT`, cancel flag set, `error` = `"timed out after <n> min; the project stays locked until the running test module returns"`, lock held until the thread ends. Retention: finished runs kept 10 minutes, at most 20 finished runs (oldest dropped first).

- [ ] **Step 1: Write the failing tests** with a fake `TestExecutor` (scripted responses, latches) and a mutable `Clock`:
  - `runCompletesWithResult`: fake returns `kind ok` -> `await` gives `COMPLETED`, `resultJson` and `junitXml` set.
  - `progressIsVisibleWhileRunning`: fake calls `moduleDone` once then blocks -> `status` shows `RUNNING`, `modulesDone == 1`, `partialResultsJson` array length 1.
  - `secondRunForSameProjectIsRefused`: message contains `already in progress`; a different project starts fine.
  - `cancelSetsFlagAndEndsCancelled`: fake loops until `isCancelled()`, returns `kind cancelled` -> `CANCELLED`.
  - `invalidAndErrorMapToStates`: `kind invalid` -> `INVALID` with `error`; executor throws -> `FAILED` with the exception message.
  - `timeoutKeepsLockUntilThreadEnds`: timeout 50 ms, fake blocks on a latch -> `TIMED_OUT`, `start` for the project still refused; release latch -> `start` succeeds.
  - `finishedRunsExpire`: advance clock 11 minutes -> `status` throws `unknown run id`; and the 21st finished run drops the oldest.
- [ ] **Step 2: Run** `mvn -q -pl git-common,git-gateway -am test -Dtest=TestRunManagerTest -DfailIfNoTests=false`. Expected: FAIL.
- [ ] **Step 3: Implement** `TestRunStatus`, `TestExecutor`, `TestRunManager`, `ProjectScriptTestExecutor`.
- [ ] **Step 4: Run the tests.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(testing): async test runs, one per project, with cancel and timeout`.

### Task 5: TestingService and RPC

**Files:**
- Create: `git-common/src/main/java/com/axone_io/ignition/git/dto/TestingInfo.java`, `.../dto/TestDiscovery.java`
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/testing/TestingService.java`
- Modify: `GitScriptInterface`, `AbstractScriptModule`, `GatewayScriptModule`, `ClientScriptModule`, `GatewayHook` (create the service in `setup`, `shutdown()` it)
- Test: `git-gateway/src/test/java/com/axone_io/ignition/git/testing/TestingServiceTest.java`

**Interfaces:**
- Consumes: `TestRunManager`, `TestingGate.forProject`, `FrameworkBundle`.
- Produces:
  - `TestingInfo` DTO: `moduleVersion`, `frameworkVersion`, `frameworkHash`, `runsAllowed` boolean, `refusalReason`.
  - `TestDiscovery` DTO: `modules` (`List<String>`), `frameworkVersion`, `frameworkSource`, `projectFrameworkVersion`.
  - `TestingService(TestRunManager runs, Function<String, GateDecision> gate, FrameworkBundle bundle, String moduleVersion)` with `TestingInfo info(String project)`, `TestDiscovery discover(String project, boolean includeInherited)`, `String start(String project, boolean includeInherited, String packagePrefix, String module, String test, String mode, List<String> exclude)`, `TestRunStatus status(String runId)`, `boolean cancel(String runId)`, `TestRunStatus runAndWait(..same as start.., Duration max)`.
  - `start` throws `SecurityException(reason)` when the gate refuses. Project names must match `^[A-Za-z0-9_-]+$`, else `IllegalArgumentException("invalid project name")`. Blank strings become null before reaching the runner.
  - RPC (no overloads): `TestingInfo getTestingInfo(String projectName)`, `TestDiscovery discoverTests(String projectName, boolean includeInherited)`, `String startTestRun(String projectName, boolean includeInherited, String packagePrefix, String module, String test, String mode)`, `TestRunStatus getTestRunStatus(String runId)`, `boolean cancelTestRun(String runId)`. (Spec D3 named four methods without `includeInherited`; the panel's toggle needs it, and `getTestingInfo` feeds the panel's gate and version display.)

- [ ] **Step 1: Write the failing tests** with a fake executor and a fake gate:
  - `startRefusedByGate`: gate refuses -> `SecurityException` with the gate's reason; executor never called.
  - `discoverAllowedWhenGateRefuses`.
  - `invalidProjectNameRejected`: `"../x"` -> `IllegalArgumentException`.
  - `blankSelectorsBecomeNull`: `start("P", false, "", " ", null, "all", null)` -> request map has `package` and `module` null.
  - `infoReportsBundleAndGate`: `frameworkVersion "2.0.0"`, `runsAllowed false`, `refusalReason` from the gate.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement** `TestingService`, the DTOs, and the five RPC methods in all four classes. `GatewayHook.setup` builds `TestRunManager(new ProjectScriptTestExecutor(), Duration.ofMinutes(30), Clock.systemUTC())` and the service; `shutdown` calls `runs.shutdown()`.
- [ ] **Step 4: Run** `mvn -q test`. Expected: all tests PASS.
- [ ] **Step 5: Commit** `feat(testing): TestingService and RPC methods`.

### Task 6: HTTP routes for the CLI

**Files:**
- Create: `git-gateway/src/main/java/com/axone_io/ignition/git/web/api/TestingRoutes.java`
- Modify: `GatewayHook.mountRouteHandlers`
- Test: `git-gateway/src/test/java/com/axone_io/ignition/git/web/api/TestingRoutesTest.java`

**Interfaces:**
- Consumes: `TestingService`.
- Produces:
  - `static void mountRoutes(RouteGroup routes, Supplier<TestingService> service)`.
  - `static HttpReply handleInfo(TestingService s, String project)` and `static HttpReply handleRun(TestingService s, String body)`; `record HttpReply(int status, String json)`. The route handlers only parse the request and write the reply.
  - `GET /testing/info?project=<name>` -> 200 `{"module_version", "framework_version", "framework_hash", "runs_allowed", "refusal_reason"}` (`project` optional; without it `runs_allowed` reflects only the deployment mode).
  - `POST /testing/run` body `{project, discover, include_inherited, package, module, test, mode, exclude, format}`:
    - `discover: true` -> 200 discover shape; never runs tests.
    - missing/invalid `project` -> 400; `format` other than `json` -> 400 `{"error": "the module route returns json only; format results client-side"}`.
    - gate refusal -> 403 `{"error": reason}`; run in progress -> 409; `INVALID` -> 400 `{"error"}`; `FAILED` -> 500 `{"error", "traceback"}`; `COMPLETED` -> 200 when `failed == 0 && errors == 0`, else 207, body = result JSON; `CANCELLED`/`TIMED_OUT` -> 500 with `error`.
    - Waits up to 30 minutes (`runAndWait`).

- [ ] **Step 1: Write the failing tests** for `handleInfo` / `handleRun` with a `TestingService` over a fake executor: one test per status code listed above (200, 207, 400 x3, 403, 409, 500), plus `discoverNeverRuns` (executor's run path not called).
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement** `TestingRoutes` and mount it.
- [ ] **Step 4: Run** `mvn -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(testing): /data/git/testing/info and /run routes`.

### Task 7: Designer Tests panel

**Files:**
- Create: `git-designer/src/main/java/com/axone_io/ignition/git/testing/TestsPanel.java` (the `DockableFrame` content)
- Create: `git-designer/src/main/java/com/axone_io/ignition/git/testing/TestResultsModel.java` (JSON -> table rows + summary)
- Create: `git-designer/src/main/java/com/axone_io/ignition/git/testing/TestTreeBuilder.java` (module list -> package tree)
- Create: `git-designer/src/main/java/com/axone_io/ignition/git/testing/NewTestFile.java` (template + resource creation)
- Modify: `DesignerHook` (`getFrames()` returns the Tests frame; toolbar button), `actions/GitBaseAction` (`TESTS` type), `git-designer/pom.xml` (JUnit test dep), designer bundle properties (labels)
- Test: `git-designer/src/test/java/com/axone_io/ignition/git/testing/TestResultsModelTest.java`, `TestTreeBuilderTest.java`, `NewTestFileTest.java`

**Interfaces:**
- Consumes: the five RPC methods (Task 5) through `DesignerHook.rpc`.
- Produces (pure, tested):
  - `TestResultsModel.parse(String resultJson) -> TestResultsModel` with `List<Row> rows()` (`record Row(String module, String test, String status, long durationMs, String message, String traceback)`), `String summary()` = `"<p> passed, <f> failed, <s> skipped, <e> errors in <d> ms"`, and `static String moduleStatus(String moduleResultJson)` = worst of `error > failed > passed > skipped`.
  - `TestTreeBuilder.build(List<String> modules) -> DefaultMutableTreeNode`: dotted paths grouped by package; the leaf label is the package that owns `__tests__` (e.g. `core.mes.changeover`), user object is the full module path.
  - `NewTestFile.template(String pkg) -> String` (one `@test` that asserts `True`, imports from `testing.decorators` and `testing.assertions`) and `static ResourcePath path(String pkg)` (`ignition/script-python`, `<pkg as slashes>/__tests__`); `validPackage(String)` accepts `^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)*$`.

Panel behaviour (verified live in Task 8, not unit-tested):
- Left: tree from `discoverTests`, status icon per module after a run. Toolbar: Run selected, Run all, Run unit only, Cancel, Refresh, New test file, Export, "Include inherited tests" checkbox (off by default).
- Right: results table (test, status, duration, message), traceback area for the selected row, summary line.
- Runs: `startTestRun`, then a 1 s Swing `Timer` polls `getTestRunStatus` until the state is not `RUNNING`; module icons update from `partialResultsJson`.
- Before a run, if `context.getProject().getChanges()` is non-empty, show "Tests run the saved project. You have unsaved changes." in the panel's message bar (the run still starts).
- `getTestingInfo`: when `runsAllowed` is false, disable the run buttons and show `refusalReason`. When discovery reports `frameworkSource == "project"`, show "Using the project's testing package (version <v or unknown>); module framework <frameworkVersion>" when they differ.
- Empty state: "No tests in this project yet." with a New test file button. New test file asks for a package, creates the resource via `context.getProject().createResourceSafe(path, builder -> builder.putData("code.py", bytes))` and tells the user to save before running.
- Export: save `resultJson` as `.json` or `junitXml` as `.xml` with a `JFileChooser`.
- Double-click a result row: open the module's script in the Designer editor. Spike first: look for a Designer API that opens a script-python resource (`ProjectBrowserRoot` node lookup and open). If none works within the spike, copy the module path to the clipboard and say so in the message bar. Record which one shipped.
- All RPC calls run off the EDT (`SwingWorker`).

- [ ] **Step 1: Write the failing tests:**
  - `TestResultsModelTest`: parse a fixture result with 1 module (2 passed, 1 failed with traceback) -> 3 rows, failed row carries message and traceback, `summary()` equals `"2 passed, 1 failed, 0 skipped, 0 errors in 12 ms"`; `moduleStatus` of a module with one error and one failure is `error`.
  - `TestTreeBuilderTest`: `["core.mes.a.__tests__", "core.mes.b.__tests__", "util.__tests__"]` -> root children `core.mes.a`, `core.mes.b`, `util`... grouped under `core` -> `mes`; user objects are the full paths. Empty list -> root with no children.
  - `NewTestFileTest`: `validPackage("core.mes")` true, `"core..mes"` and `"1abc"` false; `template("core.mes")` contains `@test` and `from testing.decorators import test`; `path("core.mes")` is `ignition/script-python:core/mes/__tests__`.
- [ ] **Step 2: Run** `mvn -q -pl git-designer -am test -DfailIfNoTests=false`. Expected: FAIL.
- [ ] **Step 3: Implement** the three pure classes. Run the tests. Expected: PASS.
- [ ] **Step 4: Implement `TestsPanel`, the frame registration, and the `TESTS` toolbar action** per the behaviour list. Build: `mvn clean package -DskipTests`. Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** `feat(designer): Tests panel`.

### Task 8: Live verification and docs

**Files:**
- Create: `docs/testing.md` (panel, routes, gate, git.yaml key, vendoring, how to bump the framework)
- Modify: `CLAUDE.md` (Key Classes rows for `TestingService`, `TestRunManager`, `TestsPanel`; DTO list)

- [ ] **Step 1: Bring up an 8.3.10 rig** (ign-rigs skill), install `git-build/target/Git-unsigned.modl`, create projects `Parent` and `Child` (Child inherits Parent) with the Plan 1 fixture tests, and mint an API token.
- [ ] **Step 2: Verify the RPC path through the Designer:** open `Child`, open the Tests panel. Expected: own modules only; with "Include inherited tests" on, Parent's module appears. Run all: results table filled, summary matches the CLI's numbers for the same project. Cancel during a run: state Cancelled. Unsaved change warning appears after editing a script without saving.
- [ ] **Step 3: Verify the routes with curl and the token:** `GET /data/git/testing/info?project=Child` -> 200 with `framework_version 2.0.0`; `POST /data/git/testing/run {"project":"Child","discover":true}` -> 200 discover shape; run -> 207 (one failing fixture test); `{"project":"Child","module":"nope"}` -> 400; second concurrent run -> 409; no token -> 401/403.
- [ ] **Step 4: Verify the gate:** set the active deployment mode to a non-development mode (or production mode on for `Child`) -> panel run buttons disabled with the reason, route 403; add `testing_allowInProduction: true` to git.yaml, restart -> allowed.
- [ ] **Step 5: Verify project-copy behaviour:** copy the vendored `testing` folder into `Child`'s `ignition/script-python/resources/` on disk and wait for the project rescan (not `ign webdev deploy --with-testing`, which clears `Child`'s `parent`) -> panel shows the project framework notice; runs still work.
- [ ] **Step 6: Write `docs/testing.md` and update `CLAUDE.md`.** Commit `docs(testing): Designer test runner`.
- [ ] **Step 7: Tear down the rig.**
