# Git module test bootstrap. Runs in a project's gateway script context.
#
# Inputs (locals): ign_framework (java Map relpath -> source), ign_framework_version,
# ign_framework_hash, ign_request (java Map), ign_listener (TestRunListener or None).
# The vendored runner always drives the run. When the project has its own `testing`
# package, that copy serves the tests' `testing.*` imports and its version is reported.
# Output (locals): ign_response, a JSON string:
#   {"kind": "ok"|"invalid"|"error"|"cancelled", "result", "error", "traceback",
#    "framework_source": "module"|"project", "project_framework_version", "junit"}
#
# Everything lives inside _ign_main: the gateway runs this with separate globals and
# locals, so top-level helpers would not be visible to each other.


def _ign_main(framework, framework_version, framework_hash, request, listener):
	import json
	import sys
	import traceback
	import types

	class _Cancelled(Exception):
		pass

	class _BrokenProjectCopy(Exception):
		pass

	def seeded_names():
		return [name for name, mod in sys.modules.items()
				if (name == "testing" or name.startswith("testing."))
				and getattr(mod, "__ign_git_seeded__", False)]

	def native_runner():
		# The project's own `testing` package, if it has one. Seeded modules are set
		# aside first so they cannot mask a project copy.
		parked = dict((name, sys.modules.pop(name)) for name in seeded_names())
		try:
			import testing.runner
			return sys.modules["testing.runner"], parked
		except ImportError:
			failure = traceback.format_exc()
			for name in [n for n in sys.modules if n == "testing" or n.startswith("testing.")]:
				sys.modules.pop(name, None)
			# Only an absent project copy may be replaced by the bundled one. A copy that is
			# on disk but fails to import must be reported, or tests run against other code.
			# Imports always resolve through parent projects, so the check does too.
			if project_copy_on_disk(private_module("runner"), project, True) is not None:
				raise _BrokenProjectCopy(failure)
			return None, parked

	def seed(parked):
		cached = parked.get("testing.runner")
		if cached is not None and getattr(cached, "__ign_git_hash__", None) == framework_hash:
			sys.modules.update(parked)
			return cached
		package = types.ModuleType("testing")
		package.__path__ = []
		package.__ign_git_seeded__ = True
		sys.modules["testing"] = package
		pending = {}
		for relpath in framework.keySet():
			parts = str(relpath).split("/")
			if len(parts) == 3 and parts[2] == "code.py" and parts[1] != "__tests__":
				pending[parts[1]] = unicode(framework.get(relpath))
		# The framework's modules import each other; retry until a pass makes no progress.
		while pending:
			progressed = False
			failure = None
			for name in sorted(pending.keys()):
				full = "testing." + name
				module = types.ModuleType(full)
				module.__ign_git_seeded__ = True
				sys.modules[full] = module
				try:
					exec pending[name] in module.__dict__
				except ImportError:
					sys.modules.pop(full, None)
					failure = traceback.format_exc()
					continue
				setattr(package, name, module)
				del pending[name]
				progressed = True
			if not progressed:
				# Leave nothing behind: a later request must seed again, not reuse a partial copy.
				for name in seeded_names():
					sys.modules.pop(name, None)
				raise RuntimeError("could not load the testing framework:\n" + failure)
		# Only a complete bundle carries the hash that marks it reusable.
		for name in seeded_names():
			sys.modules[name].__ign_git_hash__ = framework_hash
		return sys.modules["testing.runner"]

	def text(value):
		if value is None:
			return None
		value = unicode(value).strip()
		return value or None

	def response(kind, **fields):
		out = {"kind": kind, "result": None, "error": None, "traceback": None,
			   "framework_source": None, "project_framework_version": None, "junit": None}
		out.update(fields)
		return json.dumps(out)

	def private_module(name):
		# A vendored framework module that is NOT registered in sys.modules: its own
		# `testing.*` imports resolve to the project's copy.
		module = types.ModuleType("testing." + name)
		exec unicode(framework.get("testing/%s/code.py" % name)) in module.__dict__
		return module

	def project_copy_on_disk(runner, project, include_inherited):
		# "" when the project chain has a testing/runner without a readable version, the
		# version string when it has one, None when it has no copy. Never executes it.
		import re
		from java.io import File
		chain = runner._project_chain(project, include_inherited)
		for base_dir in runner._script_bases(chain):
			code = File(File(base_dir, "testing/runner"), "code.py")
			if code.isFile():
				source = open(code.getAbsolutePath()).read()
				match = re.search(r'^FRAMEWORK_VERSION\s*=\s*["\']([^"\']+)["\']', source, re.M)
				return match.group(1) if match else ""
		return None

	project = text(request.get("project"))
	include_inherited = bool(request.get("include_inherited"))

	if text(request.get("action")) == "discover":
		# Discovery imports nothing from the project (it may be a production gateway where
		# runs are refused): a private vendored runner lists modules from disk, and a
		# project-owned `testing` copy is found and versioned by reading its file.
		try:
			runner = private_module("runner")
			modules = runner.discover(project, include_inherited)
			own = project_copy_on_disk(runner, project, include_inherited)
		except ValueError as e:
			return response("invalid", error=str(e))
		except Exception as e:
			return response("error", error=str(e), traceback=traceback.format_exc())
		base = {"framework_source": "project" if own is not None else "module",
				"project_framework_version": own or None}
		result = {"discovered_modules": modules, "count": len(modules),
				  "framework_version": runner.FRAMEWORK_VERSION}
		return response("ok", result=result, **base)

	try:
		project_runner, parked = native_runner()
		if project_runner is not None:
			# The project's own `testing` package serves the tests' imports; the vendored
			# runner and reporter still drive the run (a hand-kept copy may predate run()).
			source = "project"
			project_version = getattr(project_runner, "FRAMEWORK_VERSION", None)
			runner = private_module("runner")
			reporter = private_module("reporter")
		else:
			runner = seed(parked)
			reporter = sys.modules.get("testing.reporter")
			source = "module"
			project_version = None
	except _BrokenProjectCopy as e:
		return response("error", error="The project's own testing framework could not be imported: "
						+ str(e).strip().splitlines()[-1], traceback=str(e), framework_source="project")
	except Exception as e:
		return response("error", error=str(e), traceback=traceback.format_exc())

	base = {"framework_source": source, "project_framework_version": project_version}

	done = []

	def on_module_done(module_result):
		done.append(module_result)
		if listener is not None:
			listener.moduleDone(json.dumps(module_result))
			if listener.isCancelled():
				raise _Cancelled()

	exclude = request.get("exclude")
	if exclude is not None:
		exclude = [unicode(p) for p in exclude]

	try:
		result = runner.run(
			project,
			include_inherited=include_inherited,
			package=text(request.get("package")),
			module=text(request.get("module")),
			test=text(request.get("test")),
			mode=text(request.get("mode")) or "all",
			exclude=exclude,
			on_module_done=on_module_done)
	except _Cancelled:
		totals = dict((k, sum(m[k] for m in done)) for k in ("passed", "failed", "skipped", "errors"))
		result = dict(totals)
		result.update({
			"total": sum(totals.values()),
			"duration_ms": sum(m["duration_ms"] for m in done),
			"framework_version": getattr(runner, "FRAMEWORK_VERSION", None),
			"modules": done,
			"cancelled": True,
		})
		return response("cancelled", result=result, **base)
	except ValueError as e:
		return response("invalid", error=str(e), **base)
	except Exception as e:
		return response("error", error=str(e), traceback=traceback.format_exc(), **base)

	junit = reporter.to_junit_xml(result) if reporter is not None else None
	return response("ok", result=result, junit=junit, **base)


ign_response = _ign_main(ign_framework, ign_framework_version, ign_framework_hash,
						 ign_request, ign_listener)
