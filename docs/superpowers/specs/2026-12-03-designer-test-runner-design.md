# Designer Test Runner + Single Test Framework

Date: 2026-12-03
Repos: `ignition-git-module` (this repo), `ignition-cli`, `whk-distillery01-ignition-global` (WHK-Global)

## Intent

Make the project's Jython tests easy to run while working in the Designer: a Tests panel that lists a project's
test modules, runs them, and shows results, in the style of the Script IDE screenshot (sidebar list with
run / new / refresh, a "Test Results" pane next to Output).

At the same time, remove the divergent copies of the test framework. Today there are three:

1. WHK-Global `ignition/script-python/testing/` + WebDev `GatewayAPI/runTests` and `testing/run`. Hardcodes the
   `WHK-Global` path. Its `testing/run` ignores `{"discover": true}`, so `ign testing run`'s discovery probe
   may run the whole suite.
2. ignition-cli `crates/ignition-core/webdev/testing/` (framework + `testing/run` and `testing/tags` routes),
   embedded by `crates/ignition-core/src/webdev/testing.rs` and deployed into a project.
3. (Would-be third) a module copy, which this design forbids.

## Goals

- G1. Designer Tests panel: discover, run (all / package / module / single test), show results.
- G2. ignition-cli owns the only source of the `testing` package and the result JSON schema.
- G3. The module and the CLI each work alone. When both are present they cooperate.
- G4. WHK-Global stops carrying a hand-maintained copy.
- G5. Fix the `discover` probe bug as a side effect of G2/G4.

## Non-goals

- A full Script IDE (Scripts, Snippets, History tabs, "Suggest for" scope). Only the Tests panel.
- Running tests in the Designer JVM. Tests run on the gateway only.
- Changing the test authoring API (`@test`, `@setup`, `assert_*`). WHK-Global test modules keep running; only the
  4 files that import WHK-specific helpers from `testing.*` get an import rewrite (D6).
- Replacing the CPython `tests/test_*.py` suite in WHK-Global.

## Anti-goals

- A second framework copy maintained by hand anywhere.
- The Designer panel requiring a WebDev deploy or an API token to work.
- The CLI breaking on gateways that do not have this module.

## Constraints (found in recon)

- Tests execute in gateway Jython. The CLI runner discovers `__tests__/code.py` on the gateway filesystem and execs
  them (it does not use the project script classloader), so it runs **saved** project state. The panel must make
  that visible (warn when the project has unsaved changes).
- The CLI runner already handles the 8.3 `script-python/resources/testing/` layout and the 8.1 layout.
- The CLI runner currently scans every project on the gateway. The panel needs results scoped to one project
  (plus its inherited parents).
- Setup/teardown can create real tags and some tests mutate the gateway. Runs must be cancellable between modules
  and show progress per module.
- RPC rules in this repo: no overloaded methods on `GitScriptInterface`; DTOs `Serializable` with no-arg ctor;
  Designer UI uses plain Swing layouts (no IntelliJ forms).
- Gateway HTTP routes in this repo are mounted in `GatewayHook.mountRouteHandlers` (see `web/api/DocsRoutes.java`).

## Approaches considered

- **O1. Module owns the runner.** Simplest Designer story, but the CLI then depends on the module being installed.
  Rejected as the source of truth because the CLI must work on gateways without the module.
- **O2. CLI owns the runner, module calls the CLI-deployed WebDev route.** No duplication, but the panel would
  depend on a prior WebDev deploy and a token. Rejected for the anti-goals.
- **O3 (chosen). CLI owns the source, both ship a pinned build of it, and they detect each other.** The user chose
  ignition-cli as the single source.

## Design

### D1. Single source in ignition-cli

- Canonical files stay at `ignition-cli/crates/ignition-core/webdev/testing/ignition/script-python/resources/testing/`.
- Add a `VERSION` (semver) constant inside the `testing` package (e.g. `testing.runner.FRAMEWORK_VERSION`) and a
  content hash computed at build time.
- Publish the framework as a release artifact (`ign-testing-framework-<version>.zip`, framework files only, no
  WebDev routes) alongside CLI releases.
- Runner changes (made once, in ignition-cli):
  - `run(project, include_inherited=False, package=None, module=None, test=None, mode="all"|"unit",
    exclude=None)` single entry point. `project` is required and scopes discovery to that project's own tests; with
    `include_inherited=True` it adds the inheritance chain. `test` runs one function (with module
    setup/teardown). `mode="unit"` skips modules where any dotted path component (before the trailing `__tests__`) equals `e2e` or ends with `_e2e` and reports `test_integration_*` functions as
    skipped (superset of today's WHK runner and CI script). `exclude` is a list of module paths or prefixes
    (CI keeps excluding `general.simulation.cook.cooklog_setup.__tests__`).
  - `discover(project, include_inherited=False)` returns the sorted module list only and never executes tests.
  - Optional per-module progress callback, so the module can stream progress.
  - Output is the existing JSON tree (`passed/failed/skipped/errors/total/duration_ms/modules[].results[]`) plus
    `framework_version`. No field is removed or renamed.
- The existing `testing/run` WebDev route becomes a thin wrapper over `run()`/`discover()` and reads `discover`
  from the POST body.

### D2. The module vendors a pinned copy

- `git-gateway` build pulls the release zip for a pinned version (Maven property `ign.testing.version`) and
  stores it as a module resource. CI fails if the vendored zip's hash does not match the published hash for
  that version.
- The module runs tests in the target project's gateway script context, so project imports resolve natively,
  as in the Designer (builder's call, recorded here). Filesystem exec is a fallback only. Modules loaded for a
  run are evicted from `sys.modules` afterwards so the next run sees freshly saved code.
- At runtime the module seeds the `testing` package into that context when the project has none, so it works
  even if the project has no `testing` package.
- If the project **does** contain a `testing` package, the project copy is used for test imports (tests import
  `testing.decorators` etc.) and the runner reports both versions. A mismatch is shown as a warning in the panel.

### D3. Gateway API (module)

- RPC methods on `GitScriptInterface` (no overloads), implemented in `GatewayScriptModule`, delegated in
  `ClientScriptModule`, wrapped in `AbstractScriptModule`:
  - `discoverTests(String projectName, boolean includeInherited)` → `TestDiscovery`.
  - `startTestRun(String projectName, boolean includeInherited, String packagePrefix, String module, String test,
    String mode)` → run id.
  - `getTestRunStatus(String runId)` → `TestRunStatus` (state, modules done/total, partial results JSON).
  - `cancelTestRun(String runId)` → stops after the current module.
- Runs are async on a gateway executor, one run per project at a time.
- Result payload crosses RPC as the JSON string from the runner, parsed in the Designer, to keep one schema.
- HTTP route for the CLI, mounted with the other module routes:
  - `GET  /data/git/testing/info` → `{ "module_version", "framework_version", "framework_hash" }`.
  - `POST /data/git/testing/run` → same body as today's WebDev route (`discover`, `project`, `package`, `module`,
    `test`, `mode`) and the same JSON response and 200/207/500 status semantics.
  - Auth: the 8.3 gateway API-key / security-zone mechanism the CLI already uses for its other gateway calls,
    with a write-level zone (`ZONE_WRITE`) for `run`. Not the WebDev `X-Ignition-API-Token`.
  - CSRF: `run` accepts only `Content-Type: application/json`, and refuses anything else with 415. A cross-site
    page cannot send that type with a browser session without a CORS preflight, which the gateway does not
    grant, so token clients need no CSRF token and a session cannot be used from another site.
- **Safety gate (one gate, applied to RPC and HTTP alike).** Running tests is refused when production mode is on,
  or when the gateway DeploymentMode is set and not `development`, unless `git.yaml` has
  `testing_allowInProduction: true`. Discovery is always allowed. This replaces WHK's `runTests` dev-only check.
  The gate lives in the module, so it covers the module's RPC and HTTP routes only. The WebDev engine
  (`--engine webdev`) runs in a WebDev project the user deploys, outside the module, and is not gated by it.
  Do not deploy the WebDev testing routes to a production gateway.

### D4. Designer Tests panel

- A dockable panel in `git-designer` (opened from the Git menu / toolbar), plain Swing.
- Left: tree of the open project's test modules grouped by package (from `discoverTests`), each with last status
  icon. Toolbar: Run selected, Run all, Run unit only, Refresh, New test file.
- Right/bottom: Test Results table (test, status, duration, message), expandable traceback, summary line
  (passed / failed / skipped / errors / duration), Export (JSON and JUnit, via the shared reporter).
- Double-click a result opens the module in the Designer script editor.
- Shows "running saved project; you have unsaved changes" when relevant.
- Empty state: "No tests in this project yet. New test file" creates `<pkg>/__tests__` with a template test.
- "Include inherited tests" toggle, off by default (runs only the open project's own tests).
- When the safety gate refuses runs, the panel is discover/view only and says why.

### D5. CLI cooperation

`ign testing run` (and `ign testing discover` if present):

1. `GET /data/git/testing/info`. If present, use the module route and do not deploy WebDev testing routes.
2. Otherwise use the existing WebDev route flow (deploy if needed, probe, run).
3. Version handling when the module is present:
   - Same version: use it silently.
   - Module older than CLI: warn, use the module route unless `--engine webdev` is passed.
   - Module newer: use it.
4. `--engine auto|module|webdev` flag, default `auto`.
5. New flags passed through to `run()`: `--include-inherited`, `--test`, `--mode unit`, `--exclude`.
6. No WHK-specific code ships in the CLI framework.
5. JUnit/text formatting stays CLI-side from the same JSON.
- Contract tests in `crates/ignition-core/tests/testing_contract.rs` cover both engines against the same fixture
  JSON.

### D6. WHK-Global migration

- Move WHK-specific code out of `testing`: subpackages `project`, `tank_ledger`, `tec4401` and the
  `helpers.run_process_queue` / `_run_process_queue_direct` functions go to `whk.testing_support`. Rewrite the
  4 test files that import them.
- Generic improvements found only in WHK's copy (if any after the move) are upstreamed to ignition-cli first.
- Then delete the hand-maintained `ignition/script-python/testing/` and both WebDev test routes.
- Either the module's seeding provides `testing` (gateways with the module) or `ign webdev deploy --with-testing`
  deploys it (gateways without). Pick per environment in the plan.
- Update `.github/ci/run-gateway-tests.sh` to call `ign testing run --project WHK-Global --mode unit --format junit`
  instead of looping over `GatewayAPI/runTests`.
- Scope by project folder name (`WHK-Global`), not title ("Global").
- Verify the 52 modules give the same pass/fail/skip result as before on a dev rig before deleting the old copy.

## Order of work

1. ignition-cli: runner API changes (D1), version/hash, release artifact, `discover` fix, contract tests.
2. ignition-git-module: vendoring + seeding (D2), RPC + route (D3), Tests panel (D4).
3. ignition-cli: engine detection (D5).
4. WHK-Global: migration (D6).

## Left to the builder

- Exact Jython interpreter / script-manager API used on the gateway to execute the runner in 8.3.
- Panel layout details, icons, and where it docks.
- How the release zip is fetched at Maven build time (GitHub release download vs. a committed vendored copy with
  a hash check). Either satisfies D2 if CI enforces the hash.
- Executor sizing and run timeout defaults.
