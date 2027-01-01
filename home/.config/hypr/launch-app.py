#!/usr/bin/python3
"""Launch in the invoking Hyprland workspace, across systemd and Flatpak."""
import json
import fcntl
import os
import re
from pathlib import Path
import shlex
import subprocess
import sys
import socket
import time
import uuid

TOKENS = ("HL_INITIAL_WORKSPACE_TOKEN", "HL_EXEC_RULE_TOKEN")

def claim_window(client):
    # Concurrent launches must not move the same new window to two destinations.
    path = Path(os.environ["XDG_RUNTIME_DIR"]) / "hypr-workspace-launch-claims.json"
    with path.open("a+") as stream:
        fcntl.flock(stream, fcntl.LOCK_EX)
        stream.seek(0)
        try:
            claims = json.load(stream)
        except (ValueError, OSError):
            claims = {}
        now = time.monotonic()
        claims = {key: when for key, when in claims.items() if now - when < 120}
        key = client["address"] + ":" + str(client["pid"])
        if key in claims:
            return False
        claims[key] = now
        stream.seek(0)
        stream.truncate()
        json.dump(claims, stream)
        return True

def watch_window(events, workspace, unit, classes, existing_pids):
    """Catch new windows from an existing app process that cannot inherit tokens."""
    deadline = time.monotonic() + 120
    buffer = ""
    while time.monotonic() < deadline:
        try:
            data = events.recv(65536)
        except socket.timeout:
            continue
        if not data:
            return
        buffer += data.decode(errors="replace")
        while "\n" in buffer:
            event, buffer = buffer.split("\n", 1)
            if not event.startswith("openwindow>>"):
                continue
            address = "0x" + event.split(">>", 1)[1].split(",", 1)[0]
            clients = json.loads(subprocess.check_output(["hyprctl", "-j", "clients"]))
            client = next((c for c in clients if c["address"] == address), None)
            if not client:
                continue
            try:
                own_process = unit in Path(f"/proc/{client['pid']}/cgroup").read_text()
            except OSError:
                own_process = False
            app_class = client.get("initialClass", "").lower()
            same_existing_app = client["pid"] in existing_pids and (
                app_class in classes or client.get("class", "").lower() in classes)
            if not own_process and not same_existing_app:
                continue
            if not claim_window(client):
                continue
            if client["workspace"]["id"] != workspace["id"]:
                target = str(workspace["id"]) if workspace["id"] > 0 else workspace["name"]
                lua = 'hl.dsp.window.move({window = "address:' + address + '", workspace = ' + json.dumps(target) + ', follow = false})'
                subprocess.run(["hyprctl", "dispatch", lua], stdout=subprocess.DEVNULL)
            return

def start_watcher(workspace, unit, args):
    # Subscribe before launching so even very fast windows cannot be missed.
    events = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    events.connect(os.path.join(os.environ["XDG_RUNTIME_DIR"], "hypr",
                   os.environ["HYPRLAND_INSTANCE_SIGNATURE"], ".socket2.sock"))
    events.settimeout(1)
    classes = {Path(args[0]).name.lower()}
    if Path(args[0]).name == "flatpak":
        classes.update(a.lower() for a in args[1:] if not a.startswith("-") and a.count(".") >= 2)
    existing_pids = {c["pid"] for c in json.loads(subprocess.check_output(["hyprctl", "-j", "clients"]))}
    if os.fork() == 0:
        os.setsid()
        with open(os.devnull, "r+b") as null:
            for fd in (0, 1, 2):
                os.dup2(null.fileno(), fd)
        try:
            watch_window(events, workspace, unit, classes, existing_pids)
        finally:
            os._exit(0)
    events.close()

def run_flatpak(args):
    """Forward workspace tokens after entering the user unit, out of the argument list."""
    variables = [f"{key}={os.environ[key]}" for key in TOKENS if key in os.environ]
    if variables:
        fd = os.memfd_create("workspace-env", flags=0)
        os.write(fd, ("\0".join(variables) + "\0").encode())
        os.lseek(fd, 0, os.SEEK_SET)
        args.insert(args.index("run") + 1, f"--env-fd={fd}")
    os.execvp(args[0], args)


def main():
    args = sys.argv[1:]
    if args[:1] == ["--flatpak-child"]:
        return run_flatpak(args[1:])
    child = args[:1] == ["--hyprland-child"]
    if child:
        if len(args) < 3 or not re.fullmatch(r"workspace-launch-[0-9a-f]{32}[.]service", args[1]):
            raise SystemExit("Invalid workspace launch")
        unit = args[1]
        args = args[2:]
    if not args:
        raise SystemExit("Usage: launch-app.sh command [arguments ...]")
    if not child and os.environ.get("HYPRLAND_INSTANCE_SIGNATURE"):
        workspace = json.loads(subprocess.check_output(["hyprctl", "-j", "activeworkspace"]))
        target = str(workspace["id"]) if workspace["id"] > 0 else "name:" + workspace["name"]
        if workspace["name"].startswith("special:"):
            target = workspace["name"]
        if not re.fullmatch(r"[A-Za-z0-9_.:-]+", target):
            raise SystemExit("Unsupported workspace name")
        unit = "workspace-launch-" + uuid.uuid4().hex + ".service"
        try:
            start_watcher(workspace, unit, args)
        except (OSError, ValueError, subprocess.SubprocessError):
            # Launch rules still apply if the optional window event socket is unavailable.
            pass
        command = f"[workspace {target} silent] " + shlex.join(
            [sys.executable, "-I", str(Path(__file__).resolve()), "--hyprland-child", unit, *args]
        )
        # A Lua long string preserves arbitrary command arguments without interpolation.
        equals = "="
        while "]" + equals + "]" in command:
            equals += "="
        lua = "hl.dsp.exec_cmd([" + equals + "[" + command + "]" + equals + "])"
        subprocess.run(["hyprctl", "dispatch", lua], check=True, stdout=subprocess.DEVNULL)
        return

    # Flatpak filters the host environment: explicitly retain launch tokens inside it.
    if Path(args[0]).name == "flatpak" and "run" in args:
        args = [sys.executable, "-I", str(Path(__file__).resolve()), "--flatpak-child", *args]
    if subprocess.run(["uwsm", "check", "is-active", "compositor-only"],
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
        os.execvp("uwsm", ["uwsm", "app", "--", *args])
    command = ["systemd-run", "--user", "--collect", "--quiet", "--service-type=exec",
               "--property=ExitType=cgroup", "--property=PartOf=graphical-session.target",
               "--slice=app.slice", "--working-directory=" + os.environ["HOME"]]
    if child:
        command += ["--unit=" + unit]
    command += [f"--setenv={key}" for key in TOKENS if key in os.environ]
    os.execvp(command[0], [*command, "--", *args])

if __name__ == "__main__":
    main()
