# Stand-in for a project-owned testing package (read, never executed, by discovery).
FRAMEWORK_VERSION = "1.5.0"
raise RuntimeError("project testing code must not run during discovery")
