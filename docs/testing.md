# Running Tests

The module runs a project's Jython tests on the gateway, inside the project's own script context, so
test modules import the project's scripts natively. Two clients use it:

- The Designer **Tests panel**, through RPC.
- `ign` (ignition-cli), through `POST /data/git/testing/run`.

Both go through one `TestingService`, so they get the same validation and the same safety gate.

## Writing Tests

A test module is a project library script whose path ends in `__tests__`, for example
`core/mes/__tests__`. Tests use the `testing` framework:

```python
from testing.decorators import test
from testing.assertions import assert_equal
from core.mes.lots import next_lot_number


@test
def test_next_lot_number():
	assert_equal("L-0002", next_lot_number("L-0001"))
```

The project does not need its own copy of `testing`. The module ships the framework and seeds it
for the run. If the project has its own `testing` package, the tests' `testing.*` imports use that
copy and the panel shows its version. The module's framework still drives the run.

## Designer Tests Panel

Open it from the Git toolbar (**Tests**). It docks at the bottom of the Designer.

- **Tree:** the test modules discovered in the project. Tick **Include inherited tests** to add
  test modules from parent projects.
- **Run selected / Run all / Run unit only / Cancel:** a run starts on the gateway and the panel
  polls it every second. Module marks update as modules finish.
- **Results:** test, status, duration and message. Select a row to see its traceback.
  Double-click a row to open the test module in the script editor. If the project browser has no
  node for it, the module path is copied to the clipboard instead.
- **New test file:** asks for a package and creates `<package>/__tests__` from a template. Save the
  project before running it.
- **Export:** the last result as JSON, or JUnit XML.

Tests run the **saved** project. With unsaved changes the panel warns and runs the saved version.

`TestsPanelE2ETest` drives the panel headless against a fake gateway: discover, run, progress,
cancel, back-to-back runs, the safety gate, new test file, and open-or-copy. It writes a screenshot of
each state to `git-designer/target/tests-panel-screenshots/`. CI uploads them as the
`tests-panel-screenshots` artifact. Docking and the project browser need a real Designer and are not
covered.

## HTTP Routes

Mounted under `/data/git`. Both accept an API token (`X-Ignition-API-Token`) or a gateway session.

| Route | Permission | Purpose |
|---|---|---|
| `GET /testing/info?project=<name>` | gateway read | Module version, framework version and hash, and whether runs are allowed for the project |
| `POST /testing/run` | gateway write | Discover or run tests. JSON body only |

`POST /testing/run` body: `project` (required), `discover`, `include_inherited`, `package`,
`module`, `test`, `mode` (`all` or `unit`), `exclude` (string or list). `format` may only be
`json`. Format JUnit client-side, or use the panel's export.

| Status | Meaning |
|---|---|
| 200 | Discovery result, or a run where everything passed |
| 207 | The run finished with failures or errors |
| 400 | Bad body, unknown module, or invalid project name |
| 403 | No permission, or refused by the safety gate |
| 409 | A run is already in progress for this project |
| 415 | `Content-Type` is not `application/json` |
| 500 | The runner failed. The body has `error` and `traceback` |
| 504 | The run outlived the request. The body has `run_id` |

One run per project at a time. Runs in different projects can overlap. A run that exceeds 30
minutes ends as timed out.

## Safety Gate

Discovery is always allowed. Running tests is refused when either is true:

- The project's production mode is on.
- The gateway's active deployment mode is set and is not `development` (or `dev`).

The deployment mode comes from `-Dignition.config.mode=<mode>`. The gateway ignores a mode that has
no `data/config/resources/<mode>/config-mode.json`, and then no mode is active.

To allow runs anyway, add this to the project's `git.yaml` entry. It is read on every request, so no
restart is needed.

```yaml
  testing_allowInProduction: true
```

## Installing on an 8.3 Docker Gateway

The module ships a license. The 8.3 image only accepts it on a **fresh data volume**:

```yaml
environment:
  ACCEPT_MODULE_CERTS: "com.axone_io.ignition.git"
  ACCEPT_MODULE_LICENSES: "com.axone_io.ignition.git"
volumes:
  - ./Git-unsigned.modl:/usr/local/bin/ignition/user-lib/modules/Git-unsigned.modl:ro
```

Copying the `.modl` into an already-commissioned gateway does not load it. Adding it to
`data/modules.json` by hand sends the gateway back to the commissioning wizard. Use the gateway's
module install page instead.

## The Vendored Framework

The framework is vendored from ignition-cli, which is its single source. The files live in
`git-gateway/src/main/resources/com/axone_io/ignition/git/testing/framework/`, with
`framework.json` recording `framework_version` and `framework_hash`. Never edit them by hand.
`FrameworkBundleTest` fails if they do not hash to `framework.json`.

To bump the framework:

```bash
# From an ignition-cli release (tagged with the CLI version)
scripts/vendor-testing-framework.sh --release v<cli-version>

# Or from a local ignition-cli checkout, before a release exists
scripts/vendor-testing-framework.sh --checkout ../ignition-cli

mvn test -pl git-gateway -am
```

CI compares the vendored hash with the newest `ign-testing-framework-*.json` across ignition-cli
releases. Until such a release exists it warns and passes.

## Troubleshooting

**"No module named ..." when a test imports project code.** Project scripts sit directly under
`ignition/script-python/` in an 8.3 project, with no extra folder level. Check the imported module
exists in the project or one of its parents, and that the project has been saved.

**Runs refused.** `GET /testing/info?project=<name>` returns `refusal_reason`. See Safety Gate.
