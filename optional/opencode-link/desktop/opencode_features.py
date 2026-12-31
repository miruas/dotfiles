"""Narrow projections of the local OpenCode 2.x service for an unlocked phone."""
from __future__ import annotations

import json
import re
import time


SHELL_TOOLS = frozenset({"bash", "shell", "terminal", "run_shell", "shell_command"})
PRIMARY = frozenset({"build", "plan"})
COMMANDS = frozenset({"init", "review", "compact"})
GROUPS = frozenset({"codemode", "files", "shell", "agents", "media", "compaction", "notices", "skills",
                    "agents_global", "agents_local", "mcp", "cm_catalog", "baseline", "reasoning", "chat"})
# Only textual, user-visible fields are eligible. This is a best-effort second layer, not a secret scanner.
ANSI = re.compile(r"\x1b(?:\[[0-?]*[ -/]*[@-~]|\][^\a\x1b]*(?:\a|\x1b\\))")
KEY_BLOCK = re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----.*?(?:-----END [A-Z0-9 ]*PRIVATE KEY-----|\Z)", re.S)
SECRET = re.compile(
    r"(?i)(?:\b(?:gh[pousr]_|github_pat_|sk-(?:proj-)?)[\w-]{12,}|"
    r"\b(?:bearer|basic)\s+[a-z0-9+/_=.-]{6,}|"
    r"https?://[^/\s:@]{1,80}:[^/@\s]{1,256}@|"
    r"(?:^|(?<=[\s\x22\x27;?&]))(?:--?)?[\w.-]{0,80}(?:passw(?:or)?d|password|secret|authorization|"
    r"access[_-]?key|api[_-]?key|token|cookie|credential|private[_-]?key)[\x22\x27]?\s*(?:[:=]|\s)\s*[^\n]+)"
)


def visible(value, limit):
    if not isinstance(value, str):
        return ""
    value = KEY_BLOCK.sub("[redacted]", ANSI.sub("", value))
    value = SECRET.sub("[redacted]", value)
    value = "".join(ch for ch in value if ch == "\n" or ch == "\t" or ch.isprintable())
    return value if len(value) <= limit else value[:limit] + "…"


def number(value):
    return max(0, min(value, 2**53 - 1)) if type(value) is int else 0


def desktop_review(row):
    """Describe the requested desktop target without forwarding tool inputs or screen content."""
    method = row["action"].removeprefix("computer_use_")
    metadata = row.get("metadata")
    args = metadata.get("input") if isinstance(metadata, dict) else None
    args = args if isinstance(args, dict) else {}
    lines = []
    app = args.get("app_id")
    if isinstance(app, str) and re.fullmatch(r"[A-Za-z0-9_.-]{1,120}", app):
        lines.append("App  " + visible(app, 120))
    for key, name in (("window_id", "Window"), ("pid", "Process"), ("element_index", "Element")):
        n = args.get(key)
        if type(n) is int and 0 <= n < 2**53:
            lines.append(f"{name}  {n}")
    if method in {"list_apps", "list_windows"}:
        lines.append("Lists open apps or windows across the desktop.")
    elif method == "screenshot" and args.get("full_screen") is True:
        lines.append("Captures the full screen.")
    elif method not in {"doctor", "get_tree_page"} and not any(
            line.startswith(("App ", "Window ", "Process ")) for line in lines):
        lines.append("No specific app or window ID. Check the active window on your PC.")
    if method == "get_app_state" and args.get("include_screenshot") is False:
        lines.append("Reads interface content without a screenshot.")
    elif method in {"screenshot", "get_app_state"} or args.get("screenshot_after"):
        lines.append("A screenshot may be sent to the model.")
    if method in {"type_text", "set_value"}:
        value = args.get("text" if method == "type_text" else "value")
        if isinstance(value, str):
            lines.append(f"Enters {len(value)} characters. Check the text on your PC.")
    if method == "press_key":
        key = args.get("key")
        if isinstance(key, str) and re.fullmatch(r"[A-Za-z0-9_+ -]{1,40}", key):
            lines.append("Key  " + key)
    if method in {"click", "scroll"} and all(type(args.get(k)) is int for k in ("x", "y")):
        lines.append(f"Position  {args['x']}, {args['y']}")
    return "\n".join(lines)


def library_rows(api, directory):
    """Names for display only. Never send a skill file, path, command template or agent policy."""
    query = {"location[directory]": directory}
    for kind in ("skill", "agent", "command"):
        for item in api.call(kind, query=query)["data"]:
            key = item.get("name") if kind == "command" else item.get("id")
            if not valid_key(key):
                continue
            if kind == "agent" and (key not in PRIMARY or item.get("mode") != "primary" or item.get("hidden")):
                continue
            yield {"kind": kind, "id": key, "name": visible(item.get("name"), 90) or key,
                   "description": visible(item.get("description"), 220),
                   "available": kind != "command" or key in COMMANDS}


def valid_key(key):
    return (isinstance(key, str) and 0 < len(key) <= 180 and key.isprintable() and key.strip() == key
            and not key.startswith(("/", ".")) and ".." not in key and "\\" not in key)


def library(api, directory, offset):
    result = {"items": []}
    size = 0
    for n, item in enumerate(library_rows(api, directory)):
        if n < offset:
            continue
        size += len(json.dumps(item, ensure_ascii=False).encode()) + 1
        if size > 36000:
            result["next"] = str(n)
            break
        result["items"].append(item)
    return result


def registered(api, directory, kind, key):
    if not valid_key(key):
        return False
    items = api.call(kind, query={"location[directory]": directory})["data"]
    for item in items:
        if item.get("name" if kind == "command" else "id") != key:
            continue
        if kind == "agent":
            return key in PRIMARY and item.get("mode") == "primary" and not item.get("hidden")
        return kind == "skill" or kind == "command" and key in COMMANDS
    return False


def usage(api, sid):
    data = api.call("experimental/session/" + sid + "/context/usage",
                    query={"topItems": "1", "includeText": "false"})["data"]
    window = data.get("window") or {}
    limit = number(window.get("limit"))
    if data.get("sessionID") != sid or not limit:
        return {}
    measured = number(window.get("measured"))
    estimate = number(data.get("estimatedTotal"))
    # The estimate includes the current tool and skill catalog, even before the first turn.
    used = estimate or measured
    return {"limit": limit, "used": used, "measured": measured, "estimated": bool(estimate),
            "available": max(0, limit - used), "compactAt": number(window.get("compactionTrigger")),
            "reserved": number(window.get("reserve")), "compactions": number(data.get("compactionCount")),
            "buckets": {b["id"]: number(b.get("tokens")) for b in data.get("buckets", [])
                        if b.get("id") in GROUPS and number(b.get("tokens"))}}


class ContextCache:
    def __init__(self):
        self.key = None
        self.until = 0
        self.value = {}

    def read(self, api, info, active):
        now = time.monotonic()
        key = (info["id"], info["selection"], info["agent"], active, info["updated"] if not active else 0)
        if self.key != key or self.until <= now:
            self.key, self.until = key, now + (2.5 if active else 12)
            try:
                self.value = usage(api, info["id"])
            except Exception:
                # Context accounting is experimental. Never make a chat depend on it.
                self.value = {}
                if hasattr(api, "http"):
                    api.http.close()
        return self.value


def steps(message):
    """List only metadata by default. Text requires a separate, scoped detail read."""
    reasoning = number((message.get("tokens") or {}).get("reasoning"))
    parts = message.get("content") or []
    groups = {"thinking": [], "shell": []}
    for part in parts:
        if part.get("type") == "reasoning":
            groups["thinking"].append(part)
        if part.get("type") == "tool" and part.get("name") in SHELL_TOOLS:
            groups["shell"].append(part)
    result = {}
    for kind, values in groups.items():
        if not values and not (kind == "thinking" and reasoning):
            continue
        statuses = [(v.get("state") or {}).get("status") for v in values]
        live = any(s in ("running", "streaming") for s in statuses) or any(v.get("inProgress") for v in values)
        duration = 0
        for value in values:
            stamp = value.get("time") or {}
            start, end = number(stamp.get("ran") or stamp.get("created")), number(stamp.get("completed"))
            if end >= start > 0:
                duration += end - start
        result[kind] = {"status": "running" if live else "failed" if "error" in statuses else "done",
                        "ms": duration, "count": len(values)}
        if kind == "thinking":
            result[kind]["tokens"] = reasoning
    return result


def details(row, kind):
    """Project public reasoning text or shell I/O only, without provider-native data or arbitrary metadata."""
    meta = steps(row).get(kind, {})
    blocks = []
    for part in (row.get("content") or [])[-128:]:
        if kind == "thinking" and part.get("type") == "reasoning":
            summary = visible(part.get("text"), 10000).strip()
            if summary:
                blocks.append(summary)
        elif kind == "shell" and part.get("type") == "tool" and part.get("name") in SHELL_TOOLS:
            state = part.get("state") or {}
            args = state.get("input")
            command = visible(args.get("command") or args.get("script"), 2400) if isinstance(args, dict) else ""
            output = "\n".join(visible(c.get("text"), 9000) for c in (state.get("content") or [])[:12]
                               if c.get("type") == "text")
            title = "$ " + command if command else "Shell"
            if state.get("status") == "error":
                title += "\nCommand failed."
            blocks.append(title + ("\n" + output if output else ""))
    value = "\n\n".join(blocks).strip()
    # Bound the encoded response even for dense Unicode and control characters.
    if len(value.encode()) > 15000:
        value = value.encode()[:14990].decode("utf-8", "ignore") + "\n…"
    return {"kind": kind, "text": value, "stats": meta}


class LiveSteps:
    """One assistant message, independent of the durable message list and the notification service."""
    TYPES = ("session.reasoning.started", "session.reasoning.delta", "session.reasoning.ended",
             "session.tool.input.started", "session.tool.called", "session.tool.success", "session.tool.failed")

    def __init__(self):
        self.clear()

    def clear(self):
        self.parts = {}

    def consume(self, kind, data, stamp):
        key = data.get("ordinal") if ".reasoning." in kind else data.get("id")
        if ".reasoning." in kind:
            if type(key) is not int or key < 0 or key > 4096:
                return
            if kind.endswith(".started") and len(self.parts) < 24:
                self.parts[key] = {"type": "reasoning", "text": "", "inProgress": True,
                                   "time": {"created": stamp}}
            part = self.parts.get(key)
            if part is None:
                return
            if kind.endswith(".delta") and isinstance(data.get("delta"), str):
                part["text"] = (part["text"] + data["delta"])[:12000]
            elif kind.endswith(".ended"):
                if isinstance(data.get("text"), str):
                    part["text"] = data["text"][:12000]
                part["inProgress"] = False
                part["time"]["completed"] = stamp
            return
        if not isinstance(key, str) or not 0 < len(key) <= 180:
            return
        if kind.endswith(".input.started") and len(self.parts) < 24 and data.get("name") in SHELL_TOOLS:
            self.parts[key] = {"type": "tool", "name": data["name"], "time": {"created": stamp},
                               "state": {"status": "streaming"}}
        part = self.parts.get(key)
        if part is None:
            return
        status = part["state"]
        if kind.endswith(".called"):
            args = data.get("input")
            if isinstance(args, dict):
                status["input"] = {k: v[:2600] for k, v in args.items()
                                   if k in ("command", "script") and isinstance(v, str)}
            part["time"]["ran"] = stamp
            status["status"] = "running"
        if kind.endswith((".success", ".failed")):
            status["status"] = "completed" if kind.endswith(".success") else "error"
            status["content"] = [{"type": "text", "text": visible(t.get("text"), 9000)}
                                 for t in (data.get("content") or [])[:4] if t.get("type") == "text"]
            part["time"]["completed"] = stamp

    def message(self):
        return {"content": list(self.parts.values())}
