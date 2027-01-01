from __future__ import annotations

import json
from typing import Any

STANDARD_ENTRY_KEYS = {
    "uid",
    "comment",
    "content",
    "key",
    "keysecondary",
    "constant",
    "selective",
    "disable",
    "enabled",
    "position",
    "order",
}


def parse_world_info_json(raw: dict[str, Any], default_name: str = "Imported World") -> dict[str, Any]:
    """Parse SillyTavern World Info JSON into normalized worldbook + entries structure."""
    raw_entries = raw.get("entries")
    entries_list: list[dict[str, Any]] = []

    if isinstance(raw_entries, dict):
        items = list(raw_entries.items())
        # Sort by integer key when possible to maintain deterministic order
        def _sort_key(pair: tuple[str, Any]) -> tuple[int, str]:
            try:
                return (int(pair[0]), pair[0])
            except ValueError:
                return (10**9, pair[0])

        for idx, (_k, entry) in enumerate(sorted(items, key=_sort_key)):
            if isinstance(entry, dict):
                entries_list.append(_normalize_entry(entry, idx))
    elif isinstance(raw_entries, list):
        for idx, entry in enumerate(raw_entries):
            if isinstance(entry, dict):
                entries_list.append(_normalize_entry(entry, idx))

    extra_wb = {k: v for k, v in raw.items() if k not in {"entries", "name", "description", "tags"}}
    name = str(raw.get("name") or default_name)
    description = str(raw.get("description") or "")
    tags = [str(t) for t in (raw.get("tags") or [])] if isinstance(raw.get("tags"), list) else []

    return {
        "name": name,
        "description": description,
        "tags": tags,
        "extra": extra_wb,
        "entries": entries_list,
    }


def _normalize_entry(entry: dict[str, Any], fallback_uid: int) -> dict[str, Any]:
    uid_raw = entry.get("uid", fallback_uid)
    try:
        uid = int(uid_raw)
    except (TypeError, ValueError):
        uid = fallback_uid

    if "disable" in entry:
        enabled = not bool(entry["disable"])
    elif "enabled" in entry:
        enabled = bool(entry["enabled"])
    else:
        enabled = True

    keys = entry.get("key") or entry.get("keys") or []
    if isinstance(keys, str):
        keys = [k.strip() for k in keys.split(",") if k.strip()]
    sec_keys = entry.get("keysecondary") or entry.get("secondary_keys") or []
    if isinstance(sec_keys, str):
        sec_keys = [k.strip() for k in sec_keys.split(",") if k.strip()]

    extra = {k: v for k, v in entry.items() if k not in STANDARD_ENTRY_KEYS and k not in {"keys", "secondary_keys"}}

    return {
        "uid": uid,
        "comment": str(entry.get("comment") or ""),
        "content": str(entry.get("content") or ""),
        "keys": [str(k) for k in keys],
        "secondary_keys": [str(k) for k in sec_keys],
        "constant": bool(entry.get("constant", False)),
        "selective": bool(entry.get("selective", True)),
        "enabled": enabled,
        "position": int(entry.get("position", 0) or 0),
        "sort_order": int(entry.get("order", entry.get("sort_order", 100)) or 100),
        "extra": extra,
    }


def build_world_info_json(worldbook: dict[str, Any]) -> dict[str, Any]:
    """Serialize SSOT worldbook + entries into SillyTavern-compatible World Info JSON."""
    entries_map: dict[str, Any] = {}
    entries = sorted(worldbook.get("entries") or [], key=lambda e: (e.get("sort_order", 100), e.get("uid", 0)))
    for idx, entry in enumerate(entries):
        uid = entry.get("uid", idx)
        extra = dict(entry.get("extra") or {})
        st_entry = {
            **extra,
            "uid": uid,
            "key": list(entry.get("keys") or []),
            "keysecondary": list(entry.get("secondary_keys") or []),
            "comment": entry.get("comment", ""),
            "content": entry.get("content", ""),
            "constant": bool(entry.get("constant", False)),
            "selective": bool(entry.get("selective", True)),
            "order": int(entry.get("sort_order", 100)),
            "position": int(entry.get("position", 0)),
            "disable": not bool(entry.get("enabled", True)),
        }
        entries_map[str(uid if str(uid) not in entries_map else idx)] = st_entry

    wb_extra = dict(worldbook.get("extra") or {})
    out: dict[str, Any] = {
        **wb_extra,
        "name": worldbook.get("name", ""),
        "entries": entries_map,
    }
    if worldbook.get("description"):
        out["description"] = worldbook["description"]
    if worldbook.get("tags"):
        out["tags"] = list(worldbook["tags"])
    return out


def dump_world_info_json(worldbook: dict[str, Any]) -> str:
    return json.dumps(build_world_info_json(worldbook), ensure_ascii=False, indent=2)
