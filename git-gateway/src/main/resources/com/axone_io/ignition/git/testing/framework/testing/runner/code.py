"""
Test runner: discovers and executes @test-decorated functions.

Location: testing.runner

Usage (Script Console, WebDev route, Git module):
	print testing.runner.discover("MyProject")
	print testing.runner.run("MyProject")
	print testing.runner.run("MyProject", module="core.mes.changeover.__tests__")
	print testing.runner.run("MyProject", mode="unit", include_inherited=True)
"""

import time
import traceback

from java.io import File

try:
	from java.lang import Throwable as _JavaThrowable
	# Under Jython a Java exception (java.lang.IllegalArgumentException,
	# ...) is NOT an Exception: `except Exception` lets it escape, ending
	# the whole run without a result and skipping teardown. Catch both.
	_ANY_ERROR = (Exception, _JavaThrowable)
except ImportError:
	_ANY_ERROR = (Exception,)


# ---------------------------------------------------------------------------
# Configuration - PROJECT_NAME is only the FALLBACK for the runtime
# data-directory probe; ign's deploy substitutes the deploy project.
# ---------------------------------------------------------------------------

PROJECT_NAME = "__IGN_CLI_PROJECT__"

# The framework's version. Bump on any behaviour change; ign and the
# Git module report it so mismatched copies are visible.
FRAMEWORK_VERSION = "2.0.1"


# ---------------------------------------------------------------------------
# Public API
# ---------------------------------------------------------------------------

MODES = ("all", "unit")
UNIT_SKIP_MESSAGE = "integration test skipped in unit mode"


def run(project, include_inherited=False, package=None, module=None,
        test=None, mode="all", exclude=None, on_module_done=None):
	"""Discover and run tests for a project. The single entry point.

	Args:
		project: Project folder name (required).
		include_inherited: Also run the project's ancestors' tests.
		package: Dotted prefix; run only modules under it.
		module: Run exactly this dotted module (exclusive with package).
		test: Run one test function in `module` (requires module).
		mode: "all", or "unit" (skips *_e2e / .e2e. modules and reports
		      test_integration_* functions as skipped).
		exclude: Dotted prefixes of modules to leave out.
		on_module_done: Called with each module's result dict.

	Returns:
		dict: {passed, failed, skipped, errors, total, duration_ms,
		       framework_version, modules: [...]}

	Raises:
		ValueError: on an invalid combination of arguments.
	"""
	for name, value in (("package", package), ("module", module), ("test", test)):
		if value is not None and not isinstance(value, basestring):
			raise ValueError("%s must be a string" % name)
	if isinstance(exclude, basestring):
		exclude = [exclude]
	if exclude is not None and not (
			isinstance(exclude, (list, tuple))
			and all(isinstance(p, basestring) for p in exclude)):
		raise ValueError("exclude must be a string or a list of strings")
	if module and package:
		raise ValueError("module and package are mutually exclusive")
	if test and not module:
		raise ValueError("test requires module")
	if mode not in MODES:
		raise ValueError("mode must be one of %s" % ", ".join(MODES))

	chain = _project_chain(project, include_inherited)

	modules = discover(project, include_inherited)
	if module:
		# Only a discovered test module may run: anything else would
		# import (execute) an arbitrary project module.
		if module not in modules:
			raise ValueError("not a test module in scope: %s" % module)
		modules = [module]
	else:
		if package:
			modules = [m for m in modules if _under(m, package)]
	if mode == "unit":
		modules = [m for m in modules if not _is_e2e_module(m)]
	for prefix in (exclude or []):
		modules = [m for m in modules if not _under(m, prefix)]
	if (module or package) and not modules:
		# An explicit selection that ends up empty is a mistake, never
		# a green run of zero tests.
		raise ValueError(
			"no test modules left for %s after mode/exclude filtering"
			% (module or "package " + package))

	all_results = []
	t0 = time.time()
	for module_path in sorted(modules):
		module_result = _run_module(module_path, chain, test, mode)
		all_results.append(module_result)
		if on_module_done is not None:
			on_module_done(module_result)

	passed = sum(m["passed"] for m in all_results)
	failed = sum(m["failed"] for m in all_results)
	skipped = sum(m["skipped"] for m in all_results)
	errors = sum(m["errors"] for m in all_results)

	return {
		"passed": passed,
		"failed": failed,
		"skipped": skipped,
		"errors": errors,
		"total": passed + failed + skipped + errors,
		"duration_ms": int((time.time() - t0) * 1000),
		"framework_version": FRAMEWORK_VERSION,
		"modules": all_results,
	}


def _under(module_path, prefix):
	"""Whether a dotted module is `prefix` or inside it, matching whole
	components: "core.math" covers core.math.x, never core.maths.x."""
	return module_path == prefix or module_path.startswith(prefix + ".")


def _is_e2e_module(module_path):
	"""An e2e module has, above its __tests__ component, a component
	named `e2e` or ending in `_e2e` (e2e.__tests__, core.e2e.x.__tests__,
	child.flow_e2e.__tests__)."""
	parts = module_path.split(".")
	if parts and parts[-1] in ("__tests__", "__TESTS__"):
		parts = parts[:-1]
	return any(p == "e2e" or p.endswith("_e2e") for p in parts)


def _run_module(module_path, chain, test=None, mode="all"):
	"""Import a test module and run its @test functions (or just `test`).

	The module is evicted from sys.modules afterwards, so the next run
	executes freshly saved code.

	Args:
		module_path: Dotted module path (e.g. "core.mes.changeover.__tests__")
		chain: Project chain the module resolves against.
		test: Optional single test function name.
		mode: "all" or "unit".

	Returns:
		dict: {module, passed, failed, skipped, errors, duration_ms, results: [...]}
	"""
	result = {
		"module": module_path,
		"passed": 0,
		"failed": 0,
		"skipped": 0,
		"errors": 0,
		"duration_ms": 0,
		"results": [],
	}

	t0 = time.time()

	# Import the module
	try:
		mod = _import_module(module_path, chain)
	except _ANY_ERROR as e:
		result["errors"] = 1
		result["results"].append({
			"name": "(module import)",
			"status": "error",
			"message": "Failed to import %s: %s" % (module_path, _describe(e)),
			"traceback": _format_traceback(e),
			"duration_ms": 0,
		})
		result["duration_ms"] = int((time.time() - t0) * 1000)
		return result

	# Find setup/teardown and test functions
	setup_fn = None
	teardown_fn = None
	test_fns = []

	for name in dir(mod):
		obj = getattr(mod, name)
		if not callable(obj):
			continue
		if getattr(obj, "_is_setup", False):
			setup_fn = obj
		elif getattr(obj, "_is_teardown", False):
			teardown_fn = obj
		elif getattr(obj, "_is_test", False):
			test_fns.append((name, obj))

	# Sort tests by name for deterministic ordering
	test_fns.sort(key=lambda pair: pair[0])

	if test:
		test_fns = [pair for pair in test_fns if pair[0] == test]
		if not test_fns:
			# A selector naming no test is a request mistake (HTTP 400),
			# never a red result.
			_evict(module_path, mod)
			raise ValueError("No @test named %s in %s" % (test, module_path))

	# Run setup
	if setup_fn is not None:
		try:
			setup_fn()
		except _ANY_ERROR as e:
			result["errors"] = 1
			result["results"].append({
				"name": "(setup)",
				"status": "error",
				"message": "Setup failed: %s" % _describe(e),
				"traceback": _format_traceback(e),
				"duration_ms": 0,
			})
			result["duration_ms"] = int((time.time() - t0) * 1000)
			_evict(module_path, mod)
			return result

	# Run tests
	for name, func in test_fns:
		if mode == "unit" and name.startswith("test_integration_"):
			test_result = {
				"name": name,
				"status": "skipped",
				"message": UNIT_SKIP_MESSAGE,
				"traceback": None,
				"duration_ms": 0,
			}
		else:
			test_result = _run_single_test(name, func)
		result["results"].append(test_result)
		status = test_result["status"]
		if status == "passed":
			result["passed"] += 1
		elif status == "failed":
			result["failed"] += 1
		elif status == "skipped":
			result["skipped"] += 1
		elif status == "error":
			result["errors"] += 1

	# Run teardown
	if teardown_fn is not None:
		try:
			teardown_fn()
		except _ANY_ERROR as e:
			result["results"].append({
				"name": "(teardown)",
				"status": "error",
				"message": "Teardown failed: %s" % _describe(e),
				"traceback": _format_traceback(e),
				"duration_ms": 0,
			})
			result["errors"] += 1

	result["duration_ms"] = int((time.time() - t0) * 1000)
	_evict(module_path, mod)
	return result


def _type_name(e):
	try:
		return type(e).__name__
	except _ANY_ERROR:
		return "exception"


def _describe(e):
	"""An exception's message. A user exception whose __str__ raises
	must never abort the run: fall back to its type name."""
	try:
		return str(e)
	except _ANY_ERROR:
		pass
	try:
		return unicode(e)
	except _ANY_ERROR:
		return "<%s: message unavailable>" % _type_name(e)


def _format_traceback(e):
	"""The current traceback, or a one-line stand-in when formatting
	it fails (traceback formatting calls the exception's __str__)."""
	try:
		return traceback.format_exc()
	except _ANY_ERROR:
		return "%s (traceback unavailable)" % _type_name(e)


def _evict(module_path, mod):
	"""Drop a test module from sys.modules so the next run re-executes it.
	Only THIS run's module: an overlapping run may have registered its
	own module under the same dotted path since."""
	import sys
	if sys.modules.get(module_path) is mod:
		del sys.modules[module_path]


# ---------------------------------------------------------------------------
# Discovery
# ---------------------------------------------------------------------------

def _data_dirs():
	"""Candidate gateway DATA directories, best first (shared ladder
	with the testing/run route's loader - duplicated per the
	self-contained convention).

	8.1 exposed the data dir as the [System]Gateway/SystemProperties/
	DataDirectory tag - on live 8.3.6 that path is Bad_NotFound (the
	System tag tree was reorganized), so the ladder continues: the
	process CWD (the install root on stock installs and the docker
	image - data/ sits under it), the CWD itself when it IS the data
	dir (projects/ directly beneath), then stock defaults.
	"""
	dirs = []

	# Explicit override (the off-gateway harness; also usable on an
	# unusual install layout).
	from java.lang import System as JavaSystem
	override = JavaSystem.getenv("IGN_TESTING_DATA_DIR")
	if override:
		dirs.append(str(override))

	try:
		import system
		qv = system.tag.readBlocking(
			["[System]Gateway/SystemProperties/DataDirectory"])[0]
		if qv.quality.isGood() and qv.value:
			dirs.append(str(qv.value))
	except _ANY_ERROR:
		pass

	cwd_data = File(".", "data")
	if cwd_data.isDirectory():
		dirs.append(cwd_data.getAbsolutePath())

	if File(".", "projects").isDirectory():
		dirs.append(File(".").getAbsolutePath())

	dirs.append("/usr/local/bin/ignition/data")
	dirs.append("C:/Program Files/Inductive Automation/Ignition/data")

	return dirs


def _projects_roots():
	"""Every existing `<data>/projects` directory, best data dir first."""
	roots = []
	for data_dir in _data_dirs():
		root = File(data_dir, "projects")
		if root.isDirectory():
			roots.append(root)
	return roots


def _check_project_name(project):
	"""A project is named by its folder: letters, digits, `_` and `-`
	only. Anything else (`..`, separators) could leave the projects
	root, so it is refused rather than resolved."""
	import re
	if (not isinstance(project, basestring) or not project
			or not re.match(r"^[A-Za-z0-9_-]+$", project)):
		raise ValueError("invalid project name: %r" % (project,))


def _project_dir(project):
	"""The on-disk folder of a project (by folder name), or None."""
	_check_project_name(project)
	for root in _projects_roots():
		candidate = File(root, project)
		if candidate.isDirectory():
			return candidate
	return None


def _project_parent(project_dir):
	"""The `parent` named in a project's project.json, or None."""
	import json
	descriptor = File(project_dir, "project.json")
	if not descriptor.isFile():
		return None
	try:
		handle = open(descriptor.getAbsolutePath())
		try:
			parent = json.load(handle).get("parent")
		finally:
			handle.close()
	except Exception:
		return None
	return parent or None


def _project_chain(project, include_inherited=False):
	"""The projects whose tests are in scope, nearest first.

	The project itself, then (with include_inherited) its ancestors via
	project.json `parent`. Stops at a parent that is not on disk and at
	a cycle, so a hand-edited project.json can never hang discovery.

	Returns:
		list[str]: Project folder names.
	"""
	if not project:
		raise ValueError("project is required")
	_check_project_name(project)
	chain = [project]
	if not include_inherited:
		return chain
	current = project
	while True:
		project_dir = _project_dir(current)
		if project_dir is None:
			break
		parent = _project_parent(project_dir)
		try:
			_check_project_name(parent)
		except ValueError:
			break  # a malformed parent ends the chain
		if not parent or parent in chain or _project_dir(parent) is None:
			break
		chain.append(parent)
		current = parent
	return chain


def _script_bases(chain):
	"""Script-python base directories for the given projects, in chain
	order (8.3 resources container when present, 8.1 bare collection
	otherwise). Dotted module paths are relative to THESE.

	Returns:
		list[str]: Absolute script-python base paths.
	"""
	bases = []
	for project in chain:
		project_dir = _project_dir(project)
		if project_dir is None:
			continue
		script_path = File(project_dir, "ignition/script-python")
		if not script_path.exists():
			continue
		# 8.1 layout: modules sit DIRECTLY under script-python.
		# 8.3 layout: modules sit under the script-python/resources
		# container (live-verified 8.3.6).
		resources_path = File(script_path, "resources")
		base = resources_path if resources_path.exists() else script_path
		bases.append(base.getAbsolutePath())
	return bases


def discover(project, include_inherited=False):
	"""List the test modules in scope for a project. Never runs a test.

	Args:
		project: Project folder name (required).
		include_inherited: Also include the project's ancestors' tests.
		                   A child module shadows a same-path ancestor one.

	Returns:
		list[str]: Sorted dotted module paths.
	"""
	modules = []
	seen = set()
	for base_dir in _script_bases(_project_chain(project, include_inherited)):
		_walk_for_tests(File(base_dir), base_dir, modules, seen)
	return sorted(modules)


def _walk_for_tests(directory, base_dir, modules, seen):
	"""Recursively walk directory to find __tests__/code.py files.

	Args:
		directory: java.io.File directory to search
		base_dir: Root script-python path for computing module names
		modules: List to append discovered module paths to
		seen: Set of already-seen module paths (avoids duplicates)
	"""
	children = directory.listFiles()
	if children is None:
		return

	for child in children:
		if not child.isDirectory():
			continue

		name = child.getName()

		# Check if this is a test directory
		if name in ("__tests__", "__TESTS__"):
			code_file = File(child, "code.py")
			if code_file.exists():
				# Convert filesystem path to dotted module path
				rel_path = child.getAbsolutePath()[len(base_dir) + 1:]
				module_path = rel_path.replace("/", ".").replace("\\", ".")
				if module_path not in seen:
					seen.add(module_path)
					modules.append(module_path)
		else:
			# Recurse into subdirectories
			_walk_for_tests(child, base_dir, modules, seen)


# ---------------------------------------------------------------------------
# Import & Execution
# ---------------------------------------------------------------------------

# Attribute naming the script bases (the project chain) a filesystem-
# loaded test module came from.
_CHAIN_TAG = "__ign_testing_bases__"


def _import_module(module_path, chain):
	"""Import a dotted module path and return the module object.

	Project-script contexts (Designer, Script Console) import natively.
	8.3 WebDev route contexts carry NO project-script classloader
	(live-pinned: `__import__` raises ImportError for every project
	package) - there the FILESYSTEM fallback resolves the module's
	code.py under the discovered bases, execs it into a fresh module,
	and registers it in sys.modules (the same seeding the routes do
	for the framework itself).

	Args:
		module_path: Dotted module path

	Returns:
		module object
	"""
	import sys
	import types
	parts = module_path.split(".")
	# A dotted path names different code in different project chains
	# (a child shadows its parent's same-path module), so a module this
	# fallback loaded is reused only when THIS chain's bases loaded it -
	# otherwise an overlapping run could execute another project's module.
	bases = tuple(_script_bases(chain))
	try:
		mod = __import__(module_path)
		# __import__ returns the top-level module; traverse to the leaf
		for part in parts[1:]:
			mod = getattr(mod, part)
		# A native import can hand back a fallback-loaded module from
		# sys.modules (its parent package is present); apply the same check.
		tag = getattr(mod, _CHAIN_TAG, None)
		if tag is None or tag == bases:
			return mod
		failure = ImportError("%s was loaded for another project chain" % module_path)
	except ImportError as e:
		if _raised_inside_module_code(sys.exc_info()[2]):
			# The module WAS located and its body raised ImportError
			# (e.g. it imports something missing). Executing its
			# code.py again from disk would repeat its side effects.
			raise
		failure = e
	cached = sys.modules.get(module_path)
	if cached is not None and getattr(cached, _CHAIN_TAG, None) == bases:
		return cached
	rel_path = "/".join(parts)
	for base_dir in bases:
		code_file = File(File(base_dir, rel_path), "code.py")
		if code_file.exists():
			source = open(code_file.getAbsolutePath()).read()
			module = types.ModuleType(module_path)
			setattr(module, _CHAIN_TAG, bases)
			try:
				exec(source, module.__dict__)
			except _ANY_ERROR:
				# Never cache a partial module (review round): a
				# half-executed module in sys.modules would satisfy
				# later runs WITHOUT executing its source.
				if sys.modules.get(module_path) is module:
					del sys.modules[module_path]
				raise
			sys.modules[module_path] = module
			# Attach to the parent package so `from pkg import mod`
			# resolves for later imports too.
			if len(parts) > 1:
				parent = sys.modules.get(".".join(parts[:-1]))
				if parent is not None:
					setattr(parent, parts[-1], module)
			return module
	raise failure


def _raised_inside_module_code(tb):
	"""Whether an ImportError from `__import__` came from inside a
	located module's code rather than from failing to locate it.

	A module that cannot be located raises from the import machinery,
	which is Java (Jython / Ignition's project importer): the traceback
	ends at the `__import__` call's own frame. A located module's body
	runs as Python, so its frames follow that one."""
	return tb is not None and tb.tb_next is not None


def _run_single_test(name, func):
	"""Execute a single test function and return its result.

	Handles @skip, @expected_error decorators, and captures exceptions.

	Args:
		name: Test function name
		func: The test function

	Returns:
		dict: {name, status, message, traceback, duration_ms}
	"""
	# Check for skip
	if getattr(func, "_skip", False):
		reason = getattr(func, "_skip_reason", "")
		return {
			"name": name,
			"status": "skipped",
			"message": reason,
			"traceback": None,
			"duration_ms": 0,
		}

	expected_error = getattr(func, "_expected_error", None)

	t0 = time.time()
	try:
		func()
		elapsed = int((time.time() - t0) * 1000)

		if expected_error is not None:
			# Expected an exception but none was raised
			return {
				"name": name,
				"status": "failed",
				"message": "Expected %s to be raised" % expected_error.__name__,
				"traceback": None,
				"duration_ms": elapsed,
			}

		return {
			"name": name,
			"status": "passed",
			"message": None,
			"traceback": None,
			"duration_ms": elapsed,
		}

	except _ANY_ERROR as e:
		elapsed = int((time.time() - t0) * 1000)

		if expected_error is not None and isinstance(e, expected_error):
			return {
				"name": name,
				"status": "passed",
				"message": "Raised expected %s" % expected_error.__name__,
				"traceback": None,
				"duration_ms": elapsed,
			}

		# Determine if this is an assertion failure or an unexpected error
		from testing.assertions import TestAssertionError
		if isinstance(e, (TestAssertionError, AssertionError)):
			status = "failed"
		else:
			status = "error"

		return {
			"name": name,
			"status": status,
			"message": _describe(e),
			"traceback": _format_traceback(e),
			"duration_ms": elapsed,
		}
