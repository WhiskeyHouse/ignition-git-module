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

## Testing Tags

Tests run in the gateway's script context, so `system.tag.*` works directly. Tag writes are real:
they change tags on the gateway the tests run on. Create memory tags in a throwaway folder in
`@setup` and delete them in `@teardown`. Never write to live tags.

```python
from testing.decorators import test, setup, teardown
from testing.assertions import assert_equal

BASE = "[default]_tests_/lots"


@setup
def make_tags():
	system.tag.configure("[default]_tests_", [{"name": "lots", "tagType": "Folder", "tags": [
		{"name": "Count", "tagType": "AtomicTag", "valueSource": "memory", "dataType": "Int4", "value": 0}]}], "o")


@teardown
def remove_tags():
	system.tag.deleteTags([BASE])


@test
def test_integration_counter_increments():
	core.mes.lots.bump(BASE + "/Count")
	assert_equal(1, system.tag.readBlocking([BASE + "/Count"])[0].value)
```

- Put tag tests in an `_e2e` package, for example `core/lots_e2e/__tests__`. **Run unit only**
  then skips the whole module, including `@setup` and `@teardown`. Naming a function
  `test_integration_*` skips only that function: the module's setup and teardown still run.
- `testing.helpers.write_dataset_tag` and `clear_dataset_tag` write real DataSets to a tag.
- Tags are gateway-wide. Only one run per project at a time is allowed, but two projects can still
  collide on the same tag paths. Give each project its own test folder.
- Check tag configuration, such as UDT definitions or alarm settings, with
  `system.tag.getConfiguration`.

## Designer Tests Panel

The screenshots below come from the automated panel test (`TestsPanelE2ETest`), so they use the
default Java look rather than the Designer's theme. Each CI run uploads fresh copies as the
`tests-panel-screenshots` artifact. Copy them to `docs/img/testing/` when the panel changes.

### Open the Panel

Click **Tests** on the Git toolbar. The panel docks at the bottom of the Designer. Clicking **Tests**
again brings it back and refreshes it. Drag, float or close it like any other Designer panel.

**Help**, at the right of the panel's toolbar, opens this page in your browser. Without a browser,
the link is copied to the clipboard.

### The Test List

![The Tests panel after discovery](./img/testing/01-discovered.png)

The left side lists the project's test modules, grouped by package. Each module shows the result of
its last run:

| Mark | Meaning |
|---|---|
| ○ | Not run yet |
| ◌ | Queued in the run in progress |
| ▶ (blue) | Running now |
| ✔ (green) | Every test passed |
| ✖ (red) | A test failed |
| ⚠ (red) | A test raised an error |
| – (grey) | Every test was skipped |

Tick **Include inherited tests** to add the test modules of parent projects. Click **Refresh** after
you save a new test module.

### Run Tests

- **Run all** runs every module in the list.
- **Run selected** runs the selected module. Select a package folder to run every module under it.
- **Run unit only** skips modules whose package ends in `_e2e` or has an `e2e` segment, and
  reports `test_integration_*` functions as skipped. A skipped function's module still runs its
  `@setup` and `@teardown`. To keep a unit run from touching tags or other gateway state, put such
  tests in an `_e2e` package: unit mode then skips the whole module, hooks included.

Tests run the **saved** project. With unsaved changes the panel shows "Tests run the saved project.
You have unsaved changes." and runs the saved version. Save first.

![A run in progress](./img/testing/02-running.png)

While a run is in progress:

- The run buttons are disabled and **Cancel** is enabled.
- The panel checks the gateway every second. The progress bar shows "N of M modules", the
  module running now is marked ▶, the ones still waiting ◌, and rows appear as each module
  finishes. The bottom line shows the running module, the elapsed time and the totals so far.
- **Cancel** stops the run after the current module finishes. The bottom line then starts with
  "Cancelled." and shows the results so far. Modules that never ran go back to ○.

One run per project at a time. If another Designer or `ign` is already running this project's
tests, the panel shows "a test run is already in progress for project '...'". A run that takes
longer than 30 minutes ends as "Timed out.", and no further modules start. A module that is still
running is not interrupted: the project stays locked until that module returns, and a module that
never returns keeps it locked until the gateway restarts.

### Read the Results

![A finished run with a failing test](./img/testing/03-finished-with-failure.png)

- The table lists every test: module, test, status, duration and message.
- Select a row to see its traceback below the table.
- Double-click a row, or a module in the list, to open that module in the script editor. If the
  project browser has no node for it, the module path is copied to the clipboard instead.
- The bottom line has the totals, for example "2 passed, 1 failed, 0 skipped, 0 errors in 9 ms".

If the runner itself fails, for example when a test module cannot be imported, the message line
under the toolbar shows the error, the traceback area shows the stack, and the bottom line reads
"Run failed."

### When Runs Are Refused

![Runs refused on a production gateway](./img/testing/04-runs-refused.png)

On a production gateway or project the run buttons are disabled and the message line gives the
reason. The test list still loads. See [Safety Gate](#safety-gate) to allow runs.

### Create a Test File

![A project with no tests yet](./img/testing/05-empty-project.png)

A project with no tests shows "No tests in this project yet." with a **How to write tests** link to
this page. Click **New test file** (here or on the toolbar) and enter a package, for example `core.mes`. The panel creates `core/mes/__tests__`
with one starter test. Save the project, click **Refresh**, then run it. Package names must be
dotted Python identifiers.

### Export Results

After a run finishes, click **Export**, choose **JSON** or **JUnit XML**, and pick a file. JUnit XML
works with CI test reporters.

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
minutes ends as timed out, and no further modules start. The module running at that moment is not
interrupted, so the project stays locked (409 on a new run) until it returns, or until the gateway
restarts if it never does.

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
