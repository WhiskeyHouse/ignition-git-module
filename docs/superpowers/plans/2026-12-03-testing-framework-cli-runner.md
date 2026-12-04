# Testing Framework: Single Runner in ignition-cli — Implementation Plan (Plan 1 of 4)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make ignition-cli's `testing` Jython package the single, versioned source of the test framework, with one
`run()`/`discover()` API that the WebDev route, the CLI and (in Plan 2) the Git module all call.

**Architecture:** All runner behaviour lives in `testing/runner/code.py`. The WebDev `testing/run` route becomes a
thin body-to-`run()` adapter. A Jython harness runs the framework off-gateway against a fixture data dir so the
runner is test-driven. The CLI gains pass-through flags and a `framework-info` command that reports version + hash,
which the release workflow publishes with a framework-only zip.

**Tech Stack:** Jython 2.7 (Ignition 8.3 gateway), Rust (ignition-core / ignition-cli, wiremock contract tests),
GitHub Actions.

**Repo:** `/Users/pmannion/whiskeyhouse/ignition-cli` (branch off `main`; it is 3 commits behind origin, pull first).

**Spec:** `ignition-git-module/docs/superpowers/specs/2026-12-03-designer-test-runner-design.md` (D1, D5 flags, D6
scope rule).

**Plan series:** 1 ignition-cli runner (this) → 2 ignition-git-module gateway runner + Tests panel → 3 ignition-cli
engine detection (`--engine auto|module|webdev`) → 4 WHK-Global migration. Plans 2–4 are written after this one
lands, against the interfaces below.

## Global Constraints

- Framework path (unchanged): `crates/ignition-core/webdev/testing/ignition/script-python/resources/testing/`.
- Test authoring API unchanged: `@test`, `@skip`, `@setup`, `@teardown`, `@expected_error`, `assert_*`.
- Result JSON: keep every existing key (`passed, failed, skipped, errors, total, duration_ms, modules[]` →
  `module, passed, failed, skipped, errors, duration_ms, results[]` → `name, status, message, traceback,
  duration_ms`). Only add keys.
- New top-level key: `framework_version` (in run and discover answers).
- Unit mode: skip modules where any dotted path component (before the trailing `__tests__`) equals `e2e` or ends with `_e2e`; report functions named
  `test_integration_*` as `skipped` with message `"integration test skipped in unit mode"`.
- Scope: by project folder name. Own tests only unless `include_inherited` is true (then walk `project.json`
  `"parent"` chain; child module shadows a same-path parent module).
- Jython 2.7 syntax only in framework files (no f-strings, `print` statements OK). Tabs for indentation, as existing.
- The `__IGN_CLI_PROJECT__` marker count stays pinned by the existing marker-count test (update the expected count
  only if a task changes it, and say so in the commit).

## Review Focus

1. A project whose `project.json` has no `parent`, or names a parent that is not on disk: `include_inherited=True`
   must still run the project's own tests, not error. (Test in Task 2.)
2. A parent chain with a cycle (`A → B → A`, hand-edited `project.json`): discovery must terminate. (Task 2.)
3. `test` given without `module`: refuse with a clear error, never run the whole suite. Route answers 400. (Tasks 3, 4.)
4. A test module that fails to import, then is fixed and saved: the next run in the same JVM must re-execute it, not
   serve a stale or partial `sys.modules` entry. (Task 3.)
5. `discover: true` in the POST body must never execute a test, including when `module`/`package` are also present.
   (Task 4.)

---

### Task 1: Jython harness for the framework

**Files:**
- Create: `crates/ignition-core/webdev/testing/harness/run.py` (entry: seeds `testing` from the framework dir into
  `sys.modules` the same way the route does, runs every `test_*.py` in the harness dir, exits 1 on any failure)
- Create: `crates/ignition-core/webdev/testing/harness/test_smoke.py`
- Create: `crates/ignition-core/webdev/testing/harness/fixtures/data/projects/` (filled in Task 2)
- Create: `scripts/test-framework.sh` (downloads `org.python:jython-standalone:2.7.3` from Maven Central to
  `target/jython/jython-standalone-2.7.3.jar` if missing, then `java -jar … harness/run.py`, exporting
  `IGN_TESTING_DATA_DIR=<harness>/fixtures/data`)
- Modify: `runner/code.py` `_data_dirs()` — first rung: `java.lang.System.getenv("IGN_TESTING_DATA_DIR")` when set.
- Modify: `.github/workflows/ci.yml` job `check` — add `- run: ./scripts/test-framework.sh` after `cargo test`.

**Interfaces:**
- Produces: `scripts/test-framework.sh` (exit 0 = all harness tests green). Harness test files are plain functions
  named `test_*` using bare `assert`; `run.py` collects and runs them.

- [ ] **Step 1:** Write `test_smoke.py::test_framework_imports` asserting `testing.runner`, `testing.assertions`,
  `testing.decorators` import and `testing.assertions.assert_equal(1, 1)` returns without raising.
- [ ] **Step 2:** Run `./scripts/test-framework.sh`. Expected: fails (script/harness missing).
- [ ] **Step 3:** Implement `run.py`, the script, and the `_data_dirs` env rung.
- [ ] **Step 4:** Run `./scripts/test-framework.sh`. Expected: `1 passed`, exit 0. Run `cargo test --workspace`
  (marker-count and bundle tests still green; the harness dir is NOT in `TESTING_FILES`).
- [ ] **Step 5:** Commit `test(testing): jython harness for the framework`.

### Task 2: `discover(project, include_inherited)` with scoping and inheritance

**Files:**
- Modify: `runner/code.py` (replace `_script_bases()` / `_discover_test_modules()`)
- Create fixtures under `harness/fixtures/data/projects/`:
  - `Parent/project.json` (no parent), `Parent/ignition/script-python/resources/pkg/__tests__/code.py`,
    `Parent/ignition/script-python/resources/shared/__tests__/code.py`
  - `Child/project.json` (`"parent": "Parent"`), `Child/ignition/script-python/resources/child/__tests__/code.py`,
    `Child/.../shared/__tests__/code.py` (shadows Parent's)
  - `Orphan/project.json` (`"parent": "Missing"`) with one test module
  - `CycA/project.json` (`"parent": "CycB"`), `CycB/project.json` (`"parent": "CycA"`), one module each
  - `Other/` project with a module that must never appear in `Child` results
  - `Legacy/ignition/script-python/pkg/__TESTS__/code.py` (8.1 layout, no `resources`)
- Test: `harness/test_discover.py`

**Interfaces:**
- Produces: `FRAMEWORK_VERSION = "2.0.0"` (module constant in `testing/runner/code.py`).
- Produces: `discover(project, include_inherited=False) -> list[str]` (sorted dotted paths).
- Produces: `_project_chain(project, include_inherited) -> list[str]` (project first, then ancestors; cycle-safe;
  stops at a missing parent) and `_script_bases(chain) -> list[str]` (bases in chain order).
- `project` is required (falsy → `ValueError("project is required")`). The all-projects scan is deleted.

- [ ] **Step 1:** Write tests:
  - `test_own_only`: `discover("Child") == ["child.__tests__", "shared.__tests__"]`
  - `test_inherited`: `discover("Child", True) == ["child.__tests__", "pkg.__tests__", "shared.__tests__"]`
  - `test_never_other_projects`: no `Other` module in either call above
  - `test_missing_parent`: `discover("Orphan", True)` returns Orphan's module only, no exception
  - `test_cycle_terminates`: `discover("CycA", True)` returns both modules
  - `test_legacy_layout`: `discover("Legacy") == ["pkg.__TESTS__"]`
  - `test_project_required`: `discover("")` raises `ValueError`
- [ ] **Step 2:** Run `./scripts/test-framework.sh`. Expected: the new tests fail.
- [ ] **Step 3:** Implement. Read `project.json` with `json.load`; shadowing = first chain entry to yield a dotted
  path wins (later bases skip `seen` paths). Keep `_walk_for_tests` as is.
- [ ] **Step 4:** Run harness. Expected: all pass.
- [ ] **Step 5:** Commit `feat(testing): project-scoped discovery with opt-in inheritance`.

### Task 3: Single `run()` entry point

**Files:**
- Modify: `runner/code.py` — add `run`, make `run_module` private (`_run_module`), delete `run_all`; update the module
  docstring usage lines. Scope `_import_module`'s filesystem fallback to the run's chain.
- Modify: `testing/__tests__/code.py` and `testing/reporter/code.py` only if they call `run_all`/`run_module`.
- Test: `harness/test_run.py` (+ fixture modules under `Child`: one with a passing, a failing, an erroring, a
  `test_integration_db` and a `@skip` test; one `child.flow_e2e.__tests__`; one with failing `@setup`; one that
  raises at import)

**Interfaces:**
- Consumes: `discover`, `_project_chain` (Task 2).
- Produces:
  `run(project, include_inherited=False, package=None, module=None, test=None, mode="all", exclude=None,
  on_module_done=None) -> dict`
  - `module` and `package` are mutually exclusive (`ValueError`). `test` requires `module` (`ValueError("test
    requires module")`). `mode` in `("all", "unit")` else `ValueError`.
  - `exclude`: list of dotted prefixes; a module is excluded if its path starts with any.
  - `on_module_done(module_result_dict)` is called after each module.
  - Returns the existing tree plus `"framework_version": FRAMEWORK_VERSION`.
  - After each module runs, its dotted path is removed from `sys.modules` (fresh code next run).

- [ ] **Step 1:** Write tests:
  - `test_counts`: `run("Child", module="child.mixed.__tests__")` → `passed==1, failed==1, errors==1, skipped==1`
    (the `@skip` one) and `framework_version == "2.0.0"`.
  - `test_unit_mode_skips_integration_fn`: same module with `mode="unit"` → `test_integration_db` has
    `status=="skipped"` and `message=="integration test skipped in unit mode"`.
  - `test_unit_mode_skips_e2e_module`: `run("Child", mode="unit")` has no `child.flow_e2e.__tests__` entry; with
    `mode="all"` it does.
  - `test_single_test`: `run("Child", module="child.mixed.__tests__", test="test_pass")` → one result, setup and
    teardown still ran (fixture records calls in a module-level list).
  - `test_test_requires_module`: `run("Child", test="test_pass")` raises `ValueError`.
  - `test_exclude`: `run("Child", exclude=["child.mixed"])` omits that module.
  - `test_progress_callback`: callback called once per executed module, in sorted order.
  - `test_import_error_then_fixed`: run a module whose `code.py` raises → `(module import)` error; rewrite the file
    to a passing test (harness writes to a temp copy of the fixture tree); run again → `passed==1`.
- [ ] **Step 2:** Run harness. Expected: new tests fail.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run harness. Expected: all pass.
- [ ] **Step 5:** Commit `feat(testing)!: single run() entry point (run_all/run_module removed)`.

### Task 4: Route becomes a thin adapter

**Files:**
- Modify: `crates/ignition-core/webdev/testing/com.inductiveautomation.webdev/resources/testing/run/doPost.py`
- Modify: `crates/ignition-core/tests/testing_contract.rs` only if the discover answer shape assertions need the new key.

**Interfaces:**
- Consumes: `run`, `discover`, `FRAMEWORK_VERSION`.
- Produces (route contract, also what Plan 2's module route must match):
  - Body keys: `discover` (bool), `project` (default `PROJECT_NAME`), `include_inherited` (bool), `package`,
    `module`, `test`, `mode`, `exclude` (list), `format`.
  - Discover answer: `{"discovered_modules": [...], "count": n, "framework_version": "2.0.0"}`. `discover` wins over
    every other key and never executes tests.
  - `ValueError` from `run` → HTTP 400 `{"error": msg}`. Other exceptions → 500 as today. 200 green / 207 red.

- [ ] **Step 1:** Extract the body→kwargs mapping into a nested `parse_request(params, body)` and add
  `harness/test_route.py` that execs `doPost.py`, calls `doPost` with a fake `request` dict
  (`servletResponse` stub recording `setStatus`) and asserts:
  - `{"discover": true, "module": "child.mixed.__tests__", "project": "Child"}` → discover answer, and the fixture's
    call-recorder list is empty.
  - `{"project": "Child", "test": "test_pass"}` → status 400.
  - `{"project": "Child", "module": "child.mixed.__tests__"}` → status 207, body has `framework_version`.
- [ ] **Step 2:** Run harness. Expected: fail.
- [ ] **Step 3:** Implement; delete the route's own result-wrapping for `module` (now done by `run`).
- [ ] **Step 4:** Run harness and `cargo test --workspace`. Expected: all pass.
- [ ] **Step 5:** Commit `refactor(testing): run route delegates to runner.run`.

### Task 5: CLI flags pass through

**Files:**
- Modify: `crates/ignition-cli/src/cli.rs:2189-2215` (`TestingCommand::Run`)
- Modify: `crates/ignition-cli/src/main.rs:3142` (map flags)
- Modify: `crates/ignition-core/src/actions/testing.rs` (`TestingRunOptions`, `run_body`)
- Test: `crates/ignition-core/tests/testing_contract.rs`

**Interfaces:**
- Produces: `TestingRunOptions` gains `test: Option<String>`, `mode: TestingMode` (`All` default | `Unit`),
  `exclude: Vec<String>`, `include_inherited: bool`. `run_body` always sends `project`, and sends the others only when
  set (`mode` only when `Unit`, `exclude` only when non-empty, `include_inherited` only when true).
- CLI flags: `--test NAME` (requires `--module`), `--mode all|unit`, `--exclude PREFIX` (repeatable),
  `--include-inherited`.

- [ ] **Step 1:** Add contract tests (wiremock body matchers, existing style):
  - `test_flag_rides_the_body`: body contains `"module"`, `"test":"test_pass"`, `"project"`.
  - `unit_mode_and_excludes_ride_the_body`: `"mode":"unit"`, `"exclude":["a.","b."]`.
  - `include_inherited_rides_only_when_set`: absent by default, `true` when set.
  - `test_without_module_refuses_before_any_request` (action-level check, mirrors
    `exclusive_flags_refuse_before_any_request`).
- [ ] **Step 2:** `cargo test -p ignition-core --test testing_contract`. Expected: new tests fail.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** `cargo test --workspace && cargo clippy --workspace --all-targets -- -D warnings`. Expected: green.
- [ ] **Step 5:** Commit `feat(cli): ign testing run --test/--mode/--exclude/--include-inherited`.

### Task 6: Framework version, hash and release artifact

**Files:**
- Modify: `crates/ignition-core/src/webdev/testing.rs` — add `FRAMEWORK_FILES` filter (members under
  `ignition/script-python/resources/testing/`, excluding nothing) and
  `pub fn framework_hash() -> String`.
- Modify: `crates/ignition-cli/src/cli.rs` + `main.rs` — new `TestingCommand::FrameworkInfo` (`ign testing
  framework-info`, JSON envelope `{framework_version, framework_hash, files}`).
- Modify: `.github/workflows/release.yml` — build `ign-testing-framework-<version>.zip` (framework members only,
  paths relative to `resources/`, so the zip root is `testing/…`) and `ign-testing-framework-<version>.sha256`
  (the `framework_hash` value), attach both to the release.
- Test: unit tests in `testing.rs`.

**Interfaces:**
- Produces (Plan 2 re-implements this in Java; it must match byte-for-byte):
  `framework_hash` = lowercase hex SHA-256 of the concatenation, over framework members sorted by path relative to
  `resources/` (e.g. `testing/runner/code.py`), of `"<relpath>\n<lowercase hex sha256 of file bytes>\n"`.
- Produces: `framework_version` parsed from the `FRAMEWORK_VERSION = "x.y.z"` line of `testing/runner/code.py`.

- [ ] **Step 1:** Tests: `framework_version_matches_runner_constant` (== `"2.0.0"`),
  `framework_hash_is_stable_hex64`, `framework_hash_known_vector` (hash of two in-memory members
  `("testing/a/code.py","x")`, `("testing/b/code.py","y")` equals a value computed by hand in the test with
  `sha2`), `framework_files_excludes_webdev_routes`.
- [ ] **Step 2:** `cargo test -p ignition-core webdev::testing`. Expected: fail.
- [ ] **Step 3:** Implement (make the hash fn take `&[(&str, &str)]` so the known-vector test can call it).
- [ ] **Step 4:** `cargo test --workspace`; run `cargo run -p ignition-cli -- testing framework-info`. Expected:
  version `2.0.0`, 64-char hash.
- [ ] **Step 5:** Commit `feat(testing): framework version/hash and release artifact`.

### Task 7: Live rig verification

**Files:** none (verification only; fix forward in the owning task's files if anything fails).

- [ ] **Step 1:** Bring up an 8.3 rig (`ign-rigs` skill). Create projects `Parent` and `Child` (child inherits) with
  one test module each. `ign webdev deploy --with-testing --project Child`.
- [ ] **Step 2:** `ign testing run --project Child --discover`. Expected: Child's module only.
- [ ] **Step 3:** `ign testing run --project Child --include-inherited --format junit`. Expected: both modules, exit 0.
- [ ] **Step 4:** Add a failing test, `ign testing run --project Child --module <mod> --test <fn>`. Expected: exit 6,
  only that test in `results`.
- [ ] **Step 5:** `ign testing run --project Child --mode unit` with a `test_integration_x` present. Expected: it is
  `skipped`.
- [ ] **Step 6:** Record the commands and outputs in the PR description. Open the PR.
