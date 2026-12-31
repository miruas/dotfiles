#!/usr/bin/python3 -I
"""Desktop entry point for OpenCode Link.

Run once per authenticated connection, under the local desktop user. Read
one encrypted envelope per line from the carrier. Never listen on a network
socket, print payloads to logs or retry an exchange on a new connection.
"""
import json
import os
from pathlib import Path
import pwd
import re
import socket
import subprocess
import sys
import threading

HELPER = Path(__file__).resolve().with_name("opencode_bridge.py")
CODE_SLOT = threading.Lock()


def _desktop_command(args, env, timeout=1.5):
    return subprocess.run(args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, text=True, timeout=timeout,
                          check=True, env=env).stdout.strip()


def _desktop_state(account, env):
    session = _desktop_command(
        ["/usr/bin/loginctl", "show-seat", "seat0", "-p", "ActiveSession", "--value"], env)
    if not re.fullmatch("[a-zA-Z0-9_][a-zA-Z0-9_-]{0,31}", session):
        return "no_session"
    expected = {"User": str(account.pw_uid), "Seat": "seat0", "Class": "user",
                "Active": "yes", "Remote": "no", "State": "active", "Type": "wayland"}
    args = ["/usr/bin/loginctl", "show-session", session, "-p", "LockedHint"]
    for key in expected:
        args.extend(["-p", key])
    props = _desktop_command(args, env)
    row = dict(line.split("=", 1) for line in props.splitlines() if "=" in line)
    if any(row.get(key) != value for key, value in expected.items()):
        return "no_session"
    if row.get("LockedHint") != "no":
        return "locked"
    state = json.loads(_desktop_command(["/usr/bin/dms", "ipc", "call", "lock", "status"], env))
    if not isinstance(state, dict) or any(state.get(key) is not False for key in (
            "sessionLockSecure", "sessionLockLocked", "shouldLock", "pendingLock", "loginctlLocked")):
        return "locked"
    return "ready"


def valid_code_payload(value):
    """Check only the outer envelope. The bridge authenticates its contents."""
    return (isinstance(value, dict) and set(value) == {"request", "box"}
            and isinstance(value["request"], str) and re.fullmatch("[0-9a-f]{32}", value["request"]) is not None
            and isinstance(value["box"], str) and 40 <= len(value["box"]) <= 27000
            and re.fullmatch("[A-Za-z0-9+/]+={0,2}", value["box"]) is not None)


class CodePipe:
    """Pair of private file descriptors. One request at a time, no listener, no retries."""
    process = None
    wire = None

    def close(self):
        if self.wire is not None:
            self.wire.close()
            self.wire = None
        if self.process is not None:
            try:
                self.process.wait(timeout=.2)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait(timeout=1)
            self.process = None

    def exchange(self, data, home, env):
        try:
            if self.process is None or self.process.poll() is not None:
                self.close()
                self.wire, child = socket.socketpair(socket.AF_UNIX, socket.SOCK_SEQPACKET)
                with child:
                    self.process = subprocess.Popen(
                        ["/usr/bin/python3", "-I", "-B", str(HELPER), "--feed"],
                        stdin=child, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                        cwd=home, env=env)
                self.wire.settimeout(12)
            if self.wire.send(data) != len(data):
                raise ValueError("Incomplete request")
            response = self.wire.recv(61001)
            if not response or len(response) > 61000:
                raise ValueError("Incomplete response")
            value = json.loads(response)
            if not isinstance(value, dict):
                raise ValueError("Invalid response")
            return value
        except (OSError, ValueError, subprocess.SubprocessError):
            self.close()
            return {"ok": False, "code": "unavailable"}


CODE_PIPE = CodePipe()


def exchange(envelope):
    """Verify the physical seat on each call, including task status requests."""
    if not valid_code_payload(envelope):
        return {"ok": False, "code": "invalid"}
    data = json.dumps(envelope, separators=(",", ":")).encode("ascii")
    if not CODE_SLOT.acquire(blocking=False):
        return {"ok": False, "code": "busy"}
    try:
        uid = os.getuid()
        if uid < 1000 or uid != os.geteuid():
            CODE_PIPE.close()
            return {"ok": False, "code": "no_session"}
        account = pwd.getpwuid(uid)
        runtime = f"/run/user/{uid}"
        env = dict(HOME=account.pw_dir, USER=account.pw_name, LOGNAME=account.pw_name,
                   PATH="/usr/local/bin:/usr/bin:/bin", XDG_RUNTIME_DIR=runtime,
                   DBUS_SESSION_BUS_ADDRESS=f"unix:path={runtime}/bus")
        state = _desktop_state(account, env)
        if state != "ready":
            CODE_PIPE.close()
            return {"ok": False, "code": state}
        return CODE_PIPE.exchange(data, account.pw_dir, env)
    except (OSError, KeyError, ValueError, subprocess.SubprocessError):
        CODE_PIPE.close()
        return {"ok": False, "code": "no_session"}
    finally:
        CODE_SLOT.release()


def serve(source, sink):
    """Handle a private, ordered byte stream. Never parse a truncated frame as a second request."""
    try:
        while True:
            line = source.readline(28002)
            if not line:
                return
            if len(line) > 28001 or not line.endswith(b"\n"):
                return
            try:
                reply = exchange(json.loads(line))
            except (ValueError, RecursionError):
                reply = {"ok": False, "code": "invalid"}
            sink.write(json.dumps(reply, separators=(",", ":")).encode("ascii") + b"\n")
            sink.flush()
    finally:
        CODE_PIPE.close()


if __name__ == "__main__":
    os.umask(0o077)
    serve(sys.stdin.buffer, sys.stdout.buffer)
