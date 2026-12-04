"""
Helper functions callable from E2E tests via the callScript endpoint.

These bridge the gap between the testing/tags WebDev endpoint (which writes
raw JSON values) and Ignition tag types that need native objects (DataSets,
etc.).
"""
import system


def write_dataset_tag(tag_path, columns, types, rows):
	"""Write a real Ignition DataSet to a tag.

	The testing/tags endpoint writes raw JSON which doesn't produce a native
	DataSet object.  This helper uses system.dataset.toDataSet() to create
	a proper DataSet, then writes it via system.tag.writeBlocking().

	Args:
		tag_path (str): Full tag path, e.g. "[default]Path/To/Tag".
		columns (list[str]): Column header names.
		types (list[str]): Column type names matching Ignition types
			(String, Float8, Int4, Boolean, DateTime, etc.).
		rows (list[list]): Row data - each inner list matches column order.

	Returns:
		dict: {"success": True/False, "rowCount": int, "error": str or None}
	"""
	try:
		# Coerce row values to match declared types
		def parse_boolean(value):
			# Review round: bool("false") is True in Python -- DataSet
			# test rows must parse Boolean strings explicitly, and an
			# unrecognized string must FAIL, not silently become True.
			if isinstance(value, bool):
				return value
			text = str(value).strip().lower()
			if text in ("true", "1", "yes", "on"):
				return True
			if text in ("false", "0", "no", "off", ""):
				return False
			raise ValueError(
				"not a Boolean literal: %r (expected true/false/1/0/yes/no/on/off)"
				% (value,))

		type_coerce = {
			"String": str,
			"Float8": float,
			"Float4": float,
			"Int4": int,
			"Int8": int,
			"Boolean": parse_boolean,
		}
		coerced_rows = []
		for row in rows:
			new_row = []
			for j, val in enumerate(row):
				t = types[j] if j < len(types) else "String"
				fn = type_coerce.get(t)
				new_row.append(fn(val) if fn and val is not None else val)
			coerced_rows.append(new_row)

		ds = system.dataset.toDataSet(columns, coerced_rows)

		# Try writing the DataSet directly first.
		results = system.tag.writeBlocking([tag_path], [ds])
		if not results[0].isGood():
			return _failure(ds, "write failed: %s" % (results[0],))

		# Verify the read-back is actually a DataSet (not a toString'd
		# string). A bad-quality read carries no value, so it proves
		# nothing about the tag's type: fail rather than reconfigure.
		readback = system.tag.readBlocking([tag_path])[0]
		if not readback.quality.isGood():
			return _failure(ds, "read-back failed: %s" % (readback.quality,))
		if _is_dataset(readback.value):
			return {"success": True, "rowCount": ds.getRowCount(), "error": None}

		# Tag is String type - Ignition stored the DataSet's toString().
		# Re-configure the tag as DataSet type and retry. Merge ("m"),
		# never overwrite ("o"): overwrite replaces the tag's whole
		# config, dropping its alarms, history and every other
		# property not named here.
		base_path, tag_name = _split_tag_path(tag_path)
		configured = system.tag.configure(base_path, [{
			"name": tag_name,
			"dataType": "DataSet",
			"valueSource": "memory",
		}], "m")
		bad = [q for q in (configured or []) if not q.isGood()]
		if not configured or bad:
			return _failure(ds, "configure as DataSet failed: %s"
			                % (bad[0] if bad else "no result",))

		# Retry write with DataSet type
		results = system.tag.writeBlocking([tag_path], [ds])
		if not results[0].isGood():
			return _failure(ds, "write after configure failed: %s" % (results[0],))
		readback = system.tag.readBlocking([tag_path])[0]
		if not readback.quality.isGood():
			return _failure(ds, "read-back after configure failed: %s"
			                % (readback.quality,))
		if not _is_dataset(readback.value):
			return _failure(ds, "tag still holds no DataSet after configure")
		return {"success": True, "rowCount": ds.getRowCount(), "error": None}
	except Exception:
		import traceback
		return {
			"success": False,
			"rowCount": 0,
			"error": traceback.format_exc(),
		}


def _is_dataset(value):
	return value is not None and hasattr(value, "getRowCount")


def _failure(ds, error):
	return {"success": False, "rowCount": ds.getRowCount(), "error": error}


def _split_tag_path(tag_path):
	"""Split a tag path into (parent, name).

	"[default]Folder/Tag" -> ("[default]Folder", "Tag");
	"[default]Tag" (provider root) -> ("[default]", "Tag").
	"""
	slash = tag_path.rfind("/")
	if slash >= 0:
		return tag_path[:slash], tag_path[slash + 1:]
	bracket = tag_path.find("]")
	return tag_path[:bracket + 1], tag_path[bracket + 1:]


def clear_dataset_tag(tag_path, columns, types):
	"""Write an empty DataSet to a tag.

	Args:
		tag_path (str): Full tag path.
		columns (list[str]): Column header names.
		types (list[str]): Column type names.

	Returns:
		dict: {"success": True/False, "error": str or None}
	"""
	return write_dataset_tag(tag_path, columns, types, [])
