#!/usr/bin/env python3
"""Install the OpenCode 2.x desktop skill and register an existing local MCP binary."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import shutil
import tempfile
import time

SKILL = Path(__file__).resolve().parents[1] / "desktop/skills/computer-use/SKILL.md"
SERVER = "computer_use"
RULES = [
    {"action": "computer_use_*", "resource": "*", "effect": "ask"},
    {"action": "computer_use_setup_*", "resource": "*", "effect": "deny"},
]


def configure(document, binary):
    """Preserve user providers, policies and unrelated MCP entries."""
    tools = str(binary.parent)
    server = {"type": "local", "command": [str(binary), "mcp"],
              "environment": {"PATH": tools + ":/usr/local/bin:/usr/bin:/bin"}}
    servers = document.setdefault("mcp", {}).setdefault("servers", {})
    if SERVER in servers and servers[SERVER] != server:
        raise ValueError("An existing computer_use server differs. Review its command and environment first.")
    rules = document.setdefault("permissions", [])
    if not isinstance(rules, list):
        raise ValueError("Expected the OpenCode 2.x permissions array.")
    existing = [r for r in rules if r.get("action", "").startswith("computer_use")]
    if existing and existing != RULES:
        raise ValueError("Existing desktop rules differ. Review permissions before installing.")
    if not existing:
        if any(r.get("action") == "*" and r.get("effect") == "deny" for r in rules):
            raise ValueError("This profile denies all tools. Review it before enabling desktop access.")
        rules.extend(dict(r) for r in RULES)
    servers[SERVER] = server
    return document


def write_private(dest, value):
    dest.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=dest.parent)
    try:
        with os.fdopen(fd, "wb") as out:
            out.write(value)
            out.flush()
            os.fsync(out.fileno())
        os.replace(tmp, dest)
    finally:
        Path(tmp).unlink(missing_ok=True)


def install(root, binary):
    if not binary.is_absolute() or not binary.is_file() or not os.access(binary, os.X_OK):
        raise ValueError("Provide an absolute path to the installed computer-use-linux executable.")
    candidates = [root / name for name in ("opencode.json", "opencode.jsonc") if (root / name).exists()]
    if len(candidates) > 1:
        raise ValueError("More than one global configuration exists. Merge the server manually.")
    config = candidates[0] if candidates else root / "opencode.json"
    target = root / "skills/computer-use/SKILL.md"
    if config.is_symlink() or target.is_symlink():
        raise ValueError("Refusing to overwrite a symlink.")
    original = config.read_bytes() if config.exists() else b"{}"
    try:
        old = json.loads(original)
    except ValueError as exc:
        raise ValueError("Configuration contains JSONC syntax. Merge manually to retain comments.") from exc
    updated = configure(json.loads(original), binary)
    skill = SKILL.read_bytes()
    if target.exists() and target.read_bytes() != skill:
        raise ValueError("An existing computer-use skill differs. Review it first.")
    if old != updated and config.exists():
        backup = root / "backups" / f"before-computer-use-{time.time_ns()}.json"
        write_private(backup, original)
    if not target.exists():
        write_private(target, skill)
    if old != updated:
        if config.exists() and config.read_bytes() != original:
            raise ValueError("Configuration changed during installation. Run the installer again.")
        write_private(config, (json.dumps(updated, ensure_ascii=False, indent=2) + "\n").encode())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--binary", type=Path, default=shutil.which("computer-use-linux"))
    args = parser.parse_args()
    if not args.binary:
        parser.error("Install computer-use-linux first or specify --binary.")
    if os.geteuid() == 0:
        parser.error("Run as the desktop owner, without sudo.")
    try:
        install(Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "opencode",
                Path(args.binary).expanduser())
    except (ValueError, TypeError, AttributeError) as exc:
        parser.error(str(exc))
    print("Computer Use is installed. Run opencode reload for an existing service.")


if __name__ == "__main__":
    main()
