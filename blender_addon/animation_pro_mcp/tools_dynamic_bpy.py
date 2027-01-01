"""Dynamic introspection and execution of EVERY bpy.ops operator in Blender 5.3.1."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from .config import McpConfig
from .protocol import (
    JsonRpcError,
    decode_cursor,
    encode_cursor,
    tool_result_text,
)

DYNAMIC_TOOL_PREFIX = "bpy_op__"
DEFAULT_LIMIT = 50
MAX_LIMIT = 200


def _require_bpy() -> Any:
    try:
        import bpy  # type: ignore[import-not-found]
    except ImportError as exc:
        raise ImportError(
            "Blender (bpy) is not available: this MCP server is running standalone "
            "without Blender, so this Blender scene tool cannot run here."
        ) from exc

    return bpy


def _split_operator_id(operator_id: str) -> tuple[str, str]:
    cleaned = operator_id.strip()
    if cleaned.startswith("bpy.ops."):
        cleaned = cleaned[len("bpy.ops.") :]
    parts = cleaned.split(".")
    if len(parts) != 2 or not parts[0] or not parts[1]:
        raise ValueError(
            f"Invalid operator_id {operator_id!r}; expected format '<category>.<name>'"
        )
    return parts[0], parts[1]


def _resolve_operator(bpy: Any, operator_id: str) -> tuple[str, str, Any]:
    cat_name, op_name = _split_operator_id(operator_id)
    cat = getattr(bpy.ops, cat_name, None)
    if cat is None:
        raise ValueError(f"Operator category not found: {cat_name!r}")
    op = getattr(cat, op_name, None)
    if op is None:
        raise ValueError(f"Operator not found: {cat_name}.{op_name}")
    return cat_name, op_name, op


def _rna_prop_to_json_schema(prop: Any) -> dict[str, Any]:
    ptype = str(getattr(prop, "type", "STRING")).upper()
    desc = getattr(prop, "description", "") or ""
    schema: dict[str, Any] = {}
    if desc:
        schema["description"] = desc

    array_len = int(getattr(prop, "array_length", 0) or 0)
    if ptype == "BOOLEAN":
        base: dict[str, Any] = {"type": "boolean"}
    elif ptype == "INT":
        base = {"type": "integer"}
        for src, dst in (("hard_min", "minimum"), ("hard_max", "maximum")):
            val = getattr(prop, src, None)
            if val is not None:
                base[dst] = int(val)
    elif ptype == "FLOAT":
        base = {"type": "number"}
        for src, dst in (("hard_min", "minimum"), ("hard_max", "maximum")):
            val = getattr(prop, src, None)
            if val is not None:
                base[dst] = float(val)
    elif ptype == "ENUM":
        items = getattr(prop, "enum_items", None) or []
        ids = [getattr(it, "identifier", str(it)) for it in items]
        base = {"type": "string"}
        if ids:
            base["enum"] = ids
    elif ptype == "COLLECTION":
        base = {"type": "array", "items": {"type": "object"}}
    else:
        base = {"type": "string"}

    if array_len > 0 and ptype in {"BOOLEAN", "INT", "FLOAT"}:
        schema["type"] = "array"
        schema["items"] = base
        schema["minItems"] = array_len
        schema["maxItems"] = array_len
    else:
        schema.update(base)

    default = getattr(prop, "default", None)
    if default is not None and not isinstance(default, (bytes, object)):
        schema["default"] = default
    elif isinstance(default, (bool, int, float, str)):
        schema["default"] = default

    return schema


def _operator_schema(op: Any) -> dict[str, Any]:
    properties: dict[str, Any] = {}
    rna = op.get_rna_type() if hasattr(op, "get_rna_type") else None
    if rna is not None:
        for prop in getattr(rna, "properties", []):
            pid = getattr(prop, "identifier", "")
            if not pid or pid == "rna_type":
                continue
            properties[pid] = _rna_prop_to_json_schema(prop)
    return {
        "type": "object",
        "properties": properties,
        "required": [],
        "additionalProperties": True,
    }


def _iter_all_operators(bpy: Any) -> list[dict[str, Any]]:
    results: list[dict[str, Any]] = []
    ops_root = bpy.ops
    cat_names = sorted(
        name for name in dir(ops_root) if not name.startswith("_")
    )
    for cat_name in cat_names:
        cat = getattr(ops_root, cat_name, None)
        if cat is None:
            continue
        try:
            op_names = sorted(name for name in dir(cat) if not name.startswith("_"))
        except Exception:
            continue
        for op_name in op_names:
            op = getattr(cat, op_name, None)
            if op is None or not callable(op):
                continue
            label = op_name.replace("_", " ").title()
            desc = ""
            if hasattr(op, "get_rna_type"):
                try:
                    rna = op.get_rna_type()
                    label = getattr(rna, "name", None) or label
                    desc = getattr(rna, "description", "") or ""
                except Exception:
                    pass
            results.append(
                {
                    "id": f"{cat_name}.{op_name}",
                    "category": cat_name,
                    "label": label,
                    "description": desc,
                }
            )
    return results


def get_operator_count(dispatcher: Any) -> int:
    """Return total number of registered bpy.ops operators (0 if bpy unavailable)."""

    def _count() -> int:
        bpy = _require_bpy()
        return len(_iter_all_operators(bpy))

    try:
        return int(dispatcher.submit(_count, label="bpy_count_operators", push_undo=False))
    except Exception:
        return 0


def build_catalog_summary(dispatcher: Any) -> dict[str, Any]:
    """Return a searchable summary of all bpy.ops categories and counts."""

    def _summarize() -> dict[str, Any]:
        bpy = _require_bpy()
        ops = _iter_all_operators(bpy)
        categories: dict[str, int] = {}
        for item in ops:
            categories[item["category"]] = categories.get(item["category"], 0) + 1
        return {
            "total_operators": len(ops),
            "category_count": len(categories),
            "categories": dict(sorted(categories.items())),
        }

    return dispatcher.submit(_summarize, label="bpy_catalog_summary", push_undo=False)


def build_bpy_tool_definitions(
    dispatcher: Any,
    *,
    category: str | None = None,
    query: str | None = None,
    offset: int = 0,
    limit: int = DEFAULT_LIMIT,
) -> tuple[list[dict[str, Any]], int, str | None]:
    """Expose paginated bpy.ops entries directly as MCP tool definitions."""
    limit = max(1, min(int(limit), MAX_LIMIT))

    def _build() -> tuple[list[dict[str, Any]], int]:
        bpy = _require_bpy()
        ops = _iter_all_operators(bpy)
        if category:
            cat_lower = category.lower()
            ops = [o for o in ops if o["category"].lower() == cat_lower]
        if query:
            q = query.lower()
            ops = [
                o
                for o in ops
                if q in o["id"].lower() or q in o["description"].lower() or q in o["label"].lower()
            ]
        total = len(ops)
        page = ops[offset : offset + limit]
        defs: list[dict[str, Any]] = []
        for item in page:
            cat_name, op_name = item["id"].split(".", 1)
            op = getattr(getattr(bpy.ops, cat_name), op_name)
            defs.append(
                {
                    "name": f"{DYNAMIC_TOOL_PREFIX}{cat_name}__{op_name}",
                    "category": f"bpy.{cat_name}",
                    "description": item["description"] or f"Execute bpy.ops.{item['id']}",
                    "inputSchema": _operator_schema(op),
                }
            )
        return defs, total

    defs, total = dispatcher.submit(_build, label="bpy_tool_definitions", push_undo=False)
    next_cursor = encode_cursor(offset + limit) if (offset + limit) < total else None
    return defs, total, next_cursor


# ---------------------------------------------------------------------------
# Meta-Tool Handlers
# ---------------------------------------------------------------------------

def _bpy_list_operators(args: dict[str, Any]) -> dict[str, Any]:
    bpy = _require_bpy()
    ops = _iter_all_operators(bpy)
    category = args.get("category")
    query = args.get("query")
    if category:
        cat_l = str(category).lower()
        ops = [o for o in ops if o["category"].lower() == cat_l]
    if query:
        q = str(query).lower()
        ops = [
            o
            for o in ops
            if q in o["id"].lower() or q in o["description"].lower() or q in o["label"].lower()
        ]
    offset = decode_cursor(args.get("cursor"))
    limit = max(1, min(int(args.get("limit", DEFAULT_LIMIT)), MAX_LIMIT))
    total = len(ops)
    page = ops[offset : offset + limit]
    next_cursor = encode_cursor(offset + limit) if (offset + limit) < total else None
    resp: dict[str, Any] = {"total": total, "operators": page}
    if next_cursor is not None:
        resp["nextCursor"] = next_cursor
    return resp


def _bpy_describe_operator(args: dict[str, Any]) -> dict[str, Any]:
    bpy = _require_bpy()
    op_id = str(args["operator_id"])
    cat_name, op_name, op = _resolve_operator(bpy, op_id)
    rna = op.get_rna_type() if hasattr(op, "get_rna_type") else None
    label = getattr(rna, "name", None) or op_name.replace("_", " ").title()
    description = getattr(rna, "description", "") if rna is not None else ""
    try:
        poll_ok = bool(op.poll()) if hasattr(op, "poll") else True
    except Exception:
        poll_ok = False
    return {
        "id": f"{cat_name}.{op_name}",
        "label": label,
        "description": description,
        "poll_ok": poll_ok,
        "properties": _operator_schema(op),
    }


def _bpy_execute_operator(args: dict[str, Any]) -> dict[str, Any]:
    bpy = _require_bpy()
    op_id = str(args["operator_id"])
    params = args.get("params") or {}
    if not isinstance(params, dict):
        raise ValueError("params must be an object")
    cat_name, op_name, op = _resolve_operator(bpy, op_id)
    if hasattr(op, "poll"):
        poll_ok = bool(op.poll())
        if not poll_ok:
            raise RuntimeError(
                f"Operator bpy.ops.{cat_name}.{op_name} poll() returned False "
                f"in the current Blender context/mode/selection."
            )
    result = op(**params)
    status = list(result) if isinstance(result, (set, frozenset, list, tuple)) else [str(result)]
    return {"operator_id": f"{cat_name}.{op_name}", "status": status, "reports": []}


def _bpy_export_catalog(args: dict[str, Any], cfg: McpConfig) -> dict[str, Any]:
    bpy = _require_bpy()
    include_descriptions = bool(args.get("include_descriptions", True))
    raw_path = args.get("output_path")
    out_path = Path(str(raw_path)) if raw_path else cfg.ensure_output_dir() / "bpy_ops_catalog.json"
    out_path.parent.mkdir(parents=True, exist_ok=True)

    ops = _iter_all_operators(bpy)
    categories: dict[str, int] = {}
    entries: list[dict[str, Any]] = []
    for item in ops:
        categories[item["category"]] = categories.get(item["category"], 0) + 1
        cat_name, op_name = item["id"].split(".", 1)
        op = getattr(getattr(bpy.ops, cat_name), op_name)
        entry: dict[str, Any] = {
            "id": item["id"],
            "category": item["category"],
            "label": item["label"],
            "schema": _operator_schema(op),
        }
        if include_descriptions:
            entry["description"] = item["description"]
        entries.append(entry)

    payload = {
        "blender_version": getattr(bpy.app, "version_string", "5.3.1"),
        "total_operators": len(entries),
        "categories": dict(sorted(categories.items())),
        "operators": entries,
    }
    out_path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
    return {
        "uri": "blender://catalog/operators",
        "path": str(out_path),
        "total_operators": len(entries),
        "categories": len(categories),
    }


DYNAMIC_TOOL_DEFINITIONS: list[dict[str, Any]] = [
    {
        "name": "bpy_list_operators",
        "category": "bpy",
        "description": "Search and paginate ALL registered Blender 5.3.1 bpy.ops operators.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "category": {"type": "string"},
                "query": {"type": "string"},
                "cursor": {"type": "string"},
                "limit": {"type": "integer", "minimum": 1, "maximum": MAX_LIMIT},
            },
            "required": [],
            "additionalProperties": False,
        },
    },
    {
        "name": "bpy_describe_operator",
        "category": "bpy",
        "description": "Introspect exact RNA JSON schema and poll() status for any bpy.ops operator.",
        "inputSchema": {
            "type": "object",
            "properties": {"operator_id": {"type": "string"}},
            "required": ["operator_id"],
            "additionalProperties": False,
        },
    },
    {
        "name": "bpy_execute_operator",
        "category": "bpy",
        "description": "Execute ANY Blender 5.3.1 bpy.ops operator by ID with keyword args.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "operator_id": {"type": "string"},
                "params": {"type": "object"},
                "area_type": {"type": "string"},
                "push_undo": {"type": "boolean"},
            },
            "required": ["operator_id"],
            "additionalProperties": False,
        },
    },
    {
        "name": "bpy_export_catalog",
        "category": "bpy",
        "description": "Export complete JSON catalog of all bpy.ops operator schemas to disk.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "output_path": {"type": "string"},
                "include_descriptions": {"type": "boolean"},
            },
            "required": [],
            "additionalProperties": False,
        },
    },
]


def get_dynamic_meta_tool_definitions() -> list[dict[str, Any]]:
    return list(DYNAMIC_TOOL_DEFINITIONS)


def call_dynamic_bpy_tool(
    name: str,
    arguments: dict[str, Any],
    cfg: McpConfig,
    dispatcher: Any,
) -> dict[str, Any] | None:
    """Handle bpy_* meta-tools and direct bpy_op__<cat>__<op> invocations."""
    if name == "bpy_list_operators":
        try:
            res = dispatcher.submit(_bpy_list_operators, arguments, label=name, push_undo=False)
            return tool_result_text(res)
        except JsonRpcError:
            raise
        except Exception as exc:
            return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

    if name == "bpy_describe_operator":
        try:
            res = dispatcher.submit(_bpy_describe_operator, arguments, label=name, push_undo=False)
            return tool_result_text(res)
        except JsonRpcError:
            raise
        except Exception as exc:
            return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

    if name == "bpy_execute_operator":
        push_undo = bool(arguments.get("push_undo", True))
        area_type = arguments.get("area_type")
        try:
            res = dispatcher.submit(
                _bpy_execute_operator,
                arguments,
                label=f"bpy_execute:{arguments.get('operator_id', '')}",
                push_undo=push_undo,
                area_type=str(area_type) if area_type else None,
            )
            return tool_result_text(res)
        except JsonRpcError:
            raise
        except Exception as exc:
            return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

    if name == "bpy_export_catalog":
        try:
            res = dispatcher.submit(
                _bpy_export_catalog, arguments, cfg, label=name, push_undo=False
            )
            return tool_result_text(res)
        except JsonRpcError:
            raise
        except Exception as exc:
            return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

    if name.startswith(DYNAMIC_TOOL_PREFIX):
        rest = name[len(DYNAMIC_TOOL_PREFIX) :]
        if "__" not in rest:
            return tool_result_text(
                {"error": f"Invalid dynamic operator tool name: {name!r}"},
                is_error=True,
            )
        cat_name, op_name = rest.split("__", 1)
        try:
            res = dispatcher.submit(
                _bpy_execute_operator,
                {"operator_id": f"{cat_name}.{op_name}", "params": arguments},
                label=name,
                push_undo=True,
            )
            return tool_result_text(res)
        except JsonRpcError:
            raise
        except Exception as exc:
            return tool_result_text({"error": str(exc), "tool": name}, is_error=True)

    return None
