#!/usr/bin/python3 -I
"""The desktop end of the private Android OpenCode channel.

Accept bounded transactions from the authenticated direct feed.
OpenCode credentials, desktop paths and model execution stay in this account.
"""
from __future__ import annotations

import base64
import fcntl
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import select
import socket
import stat
import struct
import subprocess
import sys
import tempfile
import threading
import time
from urllib.parse import urlencode, urlsplit

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

if __package__:
    from . import opencode_features as features
else:
    # The isolated worker loads only the companion module installed beside this executable.
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import opencode_features as features

CLI = "/usr/bin/opencode"
KEYS = Path(".config/infra-control/opencode.keys")
MODEL = {"providerID": "opencode", "id": "deepseek-v4.1-flash-free"}
SESSION = re.compile(r"ses_[A-Za-z0-9_-]{8,80}")
MESSAGE = re.compile(r"msg_[A-Za-z0-9_-]{1,96}")
REQUEST = re.compile("[0-9a-f]{32}")
PERMISSION = re.compile(r"per_[A-Za-z0-9_-]{8,80}")
MAX_CLOCK_SKEW = 75
MAX_CHAT = 12288
MAX_REPLY = 44000
MAX_PHOTO = 320 * 1024
PHOTO_CHUNK = 13200


class Stop(Exception):
    """Only a fixed error code leaves this helper."""


def check(value, code="invalid"):
    if not value:
        raise Stop(code)


def encode(value):
    return json.dumps(value, separators=(",", ":"), ensure_ascii=False, allow_nan=False).encode()


def private(path, limit):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as stream:
        meta = os.fstat(fd)
        check(stat.S_ISREG(meta.st_mode) and meta.st_uid == os.getuid()
              and not meta.st_mode & 0o077 and meta.st_size <= limit, "pair")
        return stream.read(limit + 1)


def remember(path, request, now):
    """Consume the authenticated transaction ID before any local side effect."""
    fd = os.open(path, os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW | os.O_NONBLOCK, 0o600)
    with os.fdopen(fd, "r+", encoding="ascii") as stream:
        meta = os.fstat(fd)
        check(stat.S_ISREG(meta.st_mode) and meta.st_uid == os.getuid() and not meta.st_mode & 0o077)
        fcntl.flock(stream, fcntl.LOCK_EX)
        data = stream.read(131073)
        check(len(data) <= 131072, "busy")
        seen = json.loads(data or "{}")
        seen = {k: expiry for k, expiry in seen.items() if expiry >= now}
        check(request not in seen, "duplicate")
        check(len(seen) < 2000, "busy")
        seen[request] = now + MAX_CLOCK_SKEW * 2 + 2
        stream.seek(0)
        json.dump(seen, stream, separators=(",", ":"))
        stream.truncate()
        stream.flush()


def open_request(envelope, keys, runtime, now):
    request = envelope["request"]
    check(isinstance(request, str) and REQUEST.fullmatch(request))
    box = base64.b64decode(envelope["box"], validate=True)
    check(28 < len(box) <= 20000)
    payload = json.loads(AESGCM(keys[:32]).decrypt(box[:12], box[12:], request.encode("ascii")))
    check(isinstance(payload, dict) and type(payload.get("at")) is int)
    check(abs(payload.pop("at") - now) <= MAX_CLOCK_SKEW, "clock")
    remember(runtime / "infra-code-recent", request, now)
    return payload


def sealed(request, keys, result):
    body = encode(result)
    if len(body) > MAX_REPLY:
        body = encode({"ok": False, "code": "large"})
    nonce = os.urandom(12)
    box = nonce + AESGCM(keys[32:]).encrypt(nonce, body, request.encode("ascii"))
    return {"ok": True, "box": base64.b64encode(box).decode("ascii")}


def run(args, timeout=2):
    return subprocess.run(args, stdin=subprocess.DEVNULL, capture_output=True, timeout=timeout, check=False)


def service_port(allow_start):
    def lookup():
        result = run([CLI, "service", "status", "--log-level", "none"])
        # The v2 CLI exits successfully and prints "stopped" when the service is down.
        if result.stdout.strip() == b"stopped":
            return None
        check(result.returncode == 0, "service")
        url = urlsplit(result.stdout.decode("ascii").strip())
        check(url.scheme == "http" and url.hostname == "127.0.0.1" and url.port
              and not url.username and not url.password and url.path in ("", "/")
              and not url.query and not url.fragment, "service")
        return url.port

    port = lookup()
    if not port and allow_start:
        # Run under the user's manager so the normal CLI and GUI share a service.
        started = run(["/usr/bin/systemd-run", "--user", "--collect", "--quiet", "--service-type=exec",
                       "--working-directory=" + str(Path.home()), "--", CLI, "serve", "--service",
                       "--hostname", "127.0.0.1", "--port", "0", "--log-level", "warn"])
        check(started.returncode == 0, "service")
        until = time.monotonic() + 4
        while not port and time.monotonic() < until:
            time.sleep(.20)
            port = lookup()
    check(port, "service")
    return port


class LocalAPI:
    """No configurable target, redirects, proxy or caller-provided HTTP paths."""
    def __init__(self, home, allow_start):
        try:
            config = json.loads(private(home / ".config/opencode/service.json", 65536))
        except (Stop, ValueError, OSError) as exc:
            raise Stop("service") from exc
        check(isinstance(config, dict) and not config.get("disabled"), "service")
        password = config.get("password")
        check(isinstance(password, str) and password, "service")
        self.port = service_port(allow_start)
        token = base64.b64encode(("opencode:" + password).encode()).decode("ascii")
        self.http = http.client.HTTPConnection("127.0.0.1", self.port, timeout=3)
        self.headers = {"Authorization": "Basic " + token, "Content-Type": "application/json",
                        "Accept-Encoding": "identity"}

    def call(self, path, body=None, query=None):
        suffix = "?" + urlencode(query) if query else ""
        self.http.request("POST" if body is not None else "GET", "/api/" + path + suffix,
                          body=None if body is None else encode(body), headers=self.headers)
        response = self.http.getresponse()
        data = response.read(4_194_305)
        if response.status == 404:
            raise Stop("missing")
        if response.status == 409:
            raise Stop("changed")
        check(200 <= response.status < 300, "service")
        check(len(data) <= 4_194_304, "large")
        result = json.loads(data) if data else {}
        check(isinstance(result, dict), "service")
        return result

    def close(self):
        self.http.close()


def short(value, size):
    return value[:size] if isinstance(value, str) else ""


def model_id(value, limit=256):
    return isinstance(value, str) and 0 < len(value) <= limit and value.isprintable() and value.strip() == value


def effort_id(model):
    # The desktop UI represents the implicit variant as the literal "default" after a switch.
    value = model.get("variant")
    return "" if not value or value == "default" else value


def selection(model):
    # A change of model or effort on the PC must never silently redirect a mobile prompt.
    return hashlib.sha256(encode([model.get("providerID"), model.get("id"), effort_id(model)])).hexdigest()[:32]


def models(api, directory):
    # Use only the session location that OpenCode provided. Never expose provider config,
    # custom headers, credentials, model request bodies or a path supplied by the phone.
    query = {"location[directory]": directory}
    names = {row["id"]: short(row.get("name"), 100) or row["id"]
             for row in api.call("provider", query=query)["data"]
             if model_id(row.get("id"), 100) and row.get("activation") in ("enabled", "auto")}
    for item in api.call("model", query=query)["data"]:
        provider, key = item.get("providerID"), item.get("id")
        if (provider not in names or not model_id(key) or item.get("enabled") is not True
                or item.get("status") not in ("active", "alpha", "beta")):
            continue
        efforts = list(dict.fromkeys(v["id"] for v in item.get("variants", []) if model_id(v.get("id"), 80)))
        model = {"provider": provider, "id": key, "name": short(item.get("name"), 150) or key, "efforts": efforts}
        if "image" in (item.get("capabilities") or {}).get("input", []):
            model["image"] = True
        capacity = features.number((item.get("limit") or {}).get("context"))
        if capacity:
            model["capacity"] = capacity
        default = (item.get("experimental") or {}).get("defaultVariant")
        if default in efforts:
            model["default"] = default
        yield names[provider], model


def catalog(api, directory, offset):
    page = {"providers": {}, "models": []}
    size = 0
    for i, (name, model) in enumerate(models(api, directory)):
        if i < offset:
            continue
        provider = model["provider"]
        size += len(encode(model)) + 1
        if provider not in page["providers"]:
            size += len(encode({provider: name}))
        if size > 39000:
            check(page["models"], "large")
            page["next"] = str(i)
            break
        page["models"].append(model)
        page["providers"][provider] = name
    return page


def selected_model(api, directory, action):
    for _, row in models(api, directory):
        if (row["provider"], row["id"]) == (action["provider"], action["model"]):
            ref = {"providerID": row["provider"], "id": row["id"]}
            if effort := action["effort"]:
                check(effort in row["efforts"], "model")
                ref["variant"] = effort
            return ref
    raise Stop("model")


def session_info(row):
    sid = row.get("id")
    check(isinstance(sid, str) and SESSION.fullmatch(sid), "missing")
    check(not row.get("parentID") and not row.get("time", {}).get("archived"), "missing")
    path = Path(row["location"]["directory"])
    model = row.get("model") or {}
    return {"id": sid, "title": short(row.get("title"), 180) or "New session",
            "folder": "Home" if path == Path.home() else short(path.name, 90), "home": path == Path.home(),
            "updated": int(row["time"]["updated"]), "agent": short(row.get("agent"), 40),
            "model": short(model.get("id"), 256), "provider": short(model.get("providerID"), 100),
            "effort": short(effort_id(model), 80), "selection": selection(model)}


def messages(rows):
    """Ordinary history includes compact activity metadata. Detailed text needs a deliberate expansion."""
    for row in rows:
        kind = row.get("type")
        if kind not in ("user", "assistant"):
            continue
        entry = {"id": short(row.get("id"), 96), "role": kind,
                 "time": int(row.get("time", {}).get("created", 0))}
        if kind == "user":
            entry["text"] = row.get("text") or ""
            images = sum(1 for f in row.get("files", []) if str(f.get("mime", "")).startswith("image/"))
            if images:
                entry["photos"] = images
            elif row.get("files") and not entry["text"]:
                entry["text"] = "Attachment"
            skills = [features.visible(v.get("id"), 90) for v in row.get("skills", []) if v.get("id")]
            if skills:
                entry["skills"] = skills[:4]
        else:
            text, tools = [], []
            for part in row.get("content", []):
                if part.get("type") == "text" and isinstance(part.get("text"), str):
                    text.append(part["text"])
                elif part.get("type") == "tool":
                    name = short(part.get("name"), 48)
                    if name not in features.SHELL_TOOLS and re.fullmatch("[a-zA-Z0-9_.-]+", name):
                        tools.append(name)
            entry["text"] = "\n\n".join(text)
            if tools:
                entry["tools"] = list(dict.fromkeys(tools))[:6]
            if row.get("error"):
                entry["error"] = True
            if activity := features.steps(row):
                entry["activity"] = activity
        if entry["text"] or any(k in entry for k in ("tools", "error", "activity", "photos", "skills")):
            yield entry


def page(api, path, cursor, size):
    query = {"limit": str(size)}
    if cursor:
        query["cursor"] = cursor
    else:
        query["order"] = "desc"
        if path == "session":
            query.update(parentID="null", archived="false")
    response = api.call(path, query=query)
    # OpenCode emits an end cursor even on a short, final page.
    after = response.get("cursor", {}).get("next") if len(response["data"]) >= size else ""
    return response["data"], after or ""


class LiveText:
    """Selected assistant text and activity. OpenCode history remains authoritative."""
    TYPES = ("session.text.started", "session.text.delta", "session.text.ended") + features.LiveSteps.TYPES

    def __init__(self):
        self.tickets = TaskTickets()
        self.photos = Photos()
        self.usage = features.ContextCache()
        self.steps = features.LiveSteps()
        self.lock = threading.Lock()
        self.sid = None
        self.http = None
        self.mid = ""
        self.parts = {}
        self.overflow = False

    def clear(self):
        self.mid = ""
        self.parts.clear()
        self.steps.clear()
        self.overflow = False

    def close(self):
        with self.lock:
            old = self.http
            self.http = self.sid = None
            self.clear()
        if old and old.sock:
            try:
                old.sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def watch(self, api, sid):
        with self.lock:
            if self.http and self.sid == sid and self.http.port == api.port:
                return
        self.close()
        client = http.client.HTTPConnection("127.0.0.1", api.port, timeout=30)
        with self.lock:
            self.http = client
            self.sid = sid
        connected = threading.Event()
        threading.Thread(target=self.listen, args=(client, api.headers, connected), daemon=True).start()
        connected.wait(.25)

    def listen(self, client, headers, connected):
        try:
            query = urlencode({"types": self.TYPES}, doseq=True)
            client.request("GET", "/api/event?" + query, headers={**headers, "Accept": "text/event-stream"})
            with client.getresponse() as response:
                if response.status != 200 or response.headers.get_content_type() != "text/event-stream":
                    return
                connected.set()
                while self.http is client:
                    line = response.readline(131073)
                    if not line or len(line) > 131072:
                        return
                    if line.startswith(b"data:"):
                        event = json.loads(line[5:])
                        with self.lock:
                            if self.http is client:
                                self.consume(event)
        except (OSError, ValueError, http.client.HTTPException, RecursionError):
            pass  # Continue from durable history on the next read. Never retry a prompt.
        finally:
            connected.set()
            client.close()
            with self.lock:
                if self.http is client:
                    self.http = None
                    self.clear()

    def consume(self, event):
        if not isinstance(event, dict) or event.get("type") not in self.TYPES:
            return
        data = event.get("data")
        if not isinstance(data, dict) or data.get("sessionID") != self.sid:
            return
        mid, index = data.get("assistantMessageID"), data.get("ordinal")
        if not isinstance(mid, str) or not MESSAGE.fullmatch(mid):
            return
        kind = event["type"]
        if kind in features.LiveSteps.TYPES:
            if mid != self.mid:
                if not kind.endswith(".started"):
                    return
                self.clear()
                self.mid = mid
            self.steps.consume(kind, data, features.number(event.get("created")))
            return
        if type(index) is not int or index < 0 or index > 4096:
            return
        if kind == "session.text.started":
            if mid != self.mid:
                self.clear()
                self.mid = mid
            if len(self.parts) < 48:
                self.parts[index] = ""
            return
        if mid != self.mid or index not in self.parts or self.overflow:
            return
        if kind == "session.text.ended":
            value = data.get("text")
        else:
            delta = data.get("delta")
            if not isinstance(delta, str):
                return
            value = self.parts[index] + delta
        if isinstance(value, str):
            self.parts[index] = value
            if sum(len(v) for v in self.parts.values()) > 28000:
                self.overflow = True
                self.parts.clear()

    def detail(self, api, sid, mid, kind):
        with self.lock:
            if self.sid == sid and mid == self.mid and kind in features.steps(self.steps.message()):
                return features.details(self.steps.message(), kind)
        row = api.call("session/" + sid + "/message/" + mid)["data"]
        check(row.get("id") == mid and row.get("type") == "assistant"
              and row.get("sessionID", sid) == sid, "missing")
        return features.details(row, kind)

    def merge(self, sid, state):
        with self.lock:
            if self.sid != sid:
                return
            if not state["running"]:
                self.clear()
                return
            mid = self.mid
            text = "\n\n".join(self.parts[k] for k in sorted(self.parts) if self.parts[k])
            activity = features.steps(self.steps.message())
        if not text and not activity:
            return
        rows = state["messages"]
        # Don't resurrect an old step after the next one is visible, or overwrite more complete history.
        previous = next((row for row in rows if row["id"] == mid), None)
        if previous and (previous is not rows[-1] or len(previous["text"]) >= len(text) and not activity):
            return
        if previous and len(previous["text"]) > len(text):
            text = previous["text"]
        live = {**(previous or {}), "id": mid, "role": "assistant", "text": text, "streaming": True}
        if activity:
            live["activity"] = {**live.get("activity", {}), **activity}
        if len(encode(live)) > 32000:
            live["text"] = text.encode()[-25000:].decode("utf-8", "ignore")
            live["partial"] = True
        if previous:
            rows[-1] = live
        else:
            rows.append(live)
        if len(encode(rows)) > 33500:
            state["messages"] = [live]
            state["windowed"] = True


def pending_permission(api, path, sid):
    rows = api.call(path + "/permission")["data"]
    for row in rows:
        if row.get("sessionID") != sid:
            continue
        resources = row.get("resources", [])
        action = row.get("action")
        message = row.get("message") or ""
        if (not PERMISSION.fullmatch(row.get("id", "")) or not isinstance(action, str)
                or not isinstance(message, str) or not isinstance(resources, list)
                or not all(isinstance(t, str) for t in resources) or action.startswith("computer_use_setup_")):
            return {"desktop": True}
        if action.startswith("computer_use_"):
            message = "\n\n".join(filter(None, (features.desktop_review(row), message)))
        if len(encode([action, resources, message])) > 3000:
            return {"desktop": True}
        return {"id": row["id"], "action": action, "resources": resources, "message": message}
    return None


def history(api, path, cursor):
    # Re-read a smaller page if an OpenCode tool result is unusually large. Reads are idempotent.
    for size in (32, 12, 4, 1):
        try:
            rows, after = page(api, path + "/message", cursor, size)
        except Stop as problem:
            if str(problem) != "large" or size == 1:
                raise
            api.http.close()
            continue
        items = list(reversed(list(messages(rows))))
        if len(encode(items)) < 33500:
            break
        if size == 1 and items:
            item = items[0]
            item["text"] = item["text"].encode()[-28000:].decode("utf-8", "ignore")
            item["partial"] = True
    return {"messages": items, "older": after}


def snapshot(api, info, known="", live=None):
    sid = info["id"]
    path = "session/" + sid
    active = api.call("session/active")["data"]
    state = {"session": info, "running": sid in active, **history(api, path, "")}
    if live is not None:
        live.merge(sid, state)
        state["attached"] = terminal_route() == sid
        if usage := live.usage.read(api, info, state["running"]):
            state["context"] = usage
    pending = pending_permission(api, path, sid)
    if pending:
        state["permission"] = pending
    forms = api.call(path + "/form")["data"]
    if forms:
        state["form"] = short(forms[0].get("title"), 120) or "Answer on PC"
    queued = api.call(path + "/inbox")["data"]
    waiting = [q for q in queued if q.get("type") == "user"]
    if waiting:
        state["queued"] = len(waiting)
    revision = hashlib.sha256(encode(state)).hexdigest()[:32]
    if known == revision:
        return {"unchanged": True}
    if live is not None and (state["running"] or waiting or pending or forms):
        state["watch"] = live.tickets.issue(sid)
    return {**state, "revision": revision}


WINDOW_UNIT = "infra-opencode-link.service"
DRAFT = Path(".local/state/infra-control/opencode-draft")
WATCH_PREFIX = "00000000"


def ui_directory():
    base = Path(f"/run/user/{os.getuid()}") / "infra-code-ui"
    base.mkdir(mode=0o700, exist_ok=True)
    meta = base.lstat()
    check(stat.S_ISDIR(meta.st_mode) and meta.st_uid == os.getuid() and not meta.st_mode & 0o077, "terminal")
    return base


def unit_pid(name):
    result = run(["/usr/bin/systemctl", "--user", "show", "-p", "MainPID", "--value", name])
    pid = result.stdout.strip()
    return int(pid) if not result.returncode and pid.isdigit() and int(pid) > 1 else 0


def managed_child(pid, uid):
    """KDE moves the window and tab to separate scopes. Verify direct parentage instead."""
    if uid != os.getuid() or pid <= 1:
        return False
    proc = Path("/proc") / str(pid)
    parent = unit_pid(WINDOW_UNIT)
    if parent <= 1 or (proc / "exe").resolve() != Path(CLI).resolve():
        return False
    if (Path("/proc") / str(parent) / "exe").resolve() != Path("/usr/bin/konsole").resolve():
        return False
    return any(line.split() == ["PPid:", str(parent)] for line in (proc / "status").read_text().splitlines())


def terminal_route(target="?"):
    """Talk only to the OpenCode child inside our single user service."""
    check(target == "?" or SESSION.fullmatch(target))
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
            sock.settimeout(.28 if target == "?" else 2.1)
            sock.connect(str(ui_directory() / "terminal.sock"))
            pid, uid, _ = struct.unpack("3i", sock.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, 12))
            check(managed_child(pid, uid), "terminal")
            sock.sendall(target.encode("ascii") + b"\n")
            with sock.makefile("rb") as stream:
                line = stream.readline(100)
            if line.endswith(b"\n"):
                sid = line[:-1].decode("ascii")
                return sid if SESSION.fullmatch(sid) else ""
    except (OSError, UnicodeError):
        pass
    return ""


def focus_link(pid):
    # Resolve only the Konsole we launched. Hyprland supplies the address, never the phone.
    try:
        instances = json.loads(run(["/usr/bin/hyprctl", "-j", "instances"]).stdout)
        if len(instances) != 1:
            return
        command = ["/usr/bin/hyprctl", "-i", "0"]
        windows = json.loads(run(command + ["-j", "clients"]).stdout)
        candidates = [w["address"] for w in windows if w.get("pid") == pid and w.get("mapped")
                      and w.get("class") == "org.kde.konsole" and re.fullmatch("0x[0-9a-f]+", w.get("address", ""))]
        if len(candidates) == 1:
            action = f'hl.dsp.focus({{window="address:{candidates[0]}"}})'
            run(command + ["dispatch", action], timeout=1)
    except (OSError, ValueError, subprocess.SubprocessError):
        pass


def terminal(sid, directory):
    """One Konsole, one CLI. The TUI confirms the active route after each switch."""
    check(SESSION.fullmatch(sid))
    path = Path(directory)
    check(path.is_absolute() and path.is_dir() and path.resolve().is_relative_to(Path.home().resolve()), "directory")
    pid = unit_pid(WINDOW_UNIT)
    if pid:
        current = terminal_route()
        if current != sid:
            check(terminal_route(sid) == sid, "terminal")
        focus_link(pid)
        return "open" if current == sid else "switched"
    # Never stack another window on top of a pre-upgrade terminal.
    old = run(["/usr/bin/systemctl", "--user", "list-units", "--no-legend", "--no-pager",
               "--state=active,activating", "infra-opencode-ses_*.service"])
    check(not old.returncode and not old.stdout.strip(), "old_terminal")
    plugin = Path.home() / ".config/opencode/plugins/infra-code-link/tui.ts"
    check(plugin.is_file(), "plugin")
    endpoint = ui_directory() / "terminal.sock"
    if endpoint.is_socket():
        endpoint.unlink()
    # Qt consumes --session before Konsole runs the child. Use OpenCode's short option.
    launched = run(["/usr/bin/systemd-run", "--user", "--quiet", "--collect", "--service-type=exec",
                    "--unit=" + WINDOW_UNIT, "--setenv=INFRA_CODE_WINDOW=1", "--working-directory=" + str(path),
                    "--", "/usr/bin/konsole", "--separate", "--workdir", str(path), "-e", CLI, "-s", sid], timeout=4)
    check(launched.returncode == 0, "terminal")
    deadline = time.monotonic() + 5
    while time.monotonic() < deadline:
        if terminal_route() == sid:
            return "started"
        time.sleep(.08)
    raise Stop("terminal")


class Photos:
    """A bounded, sequential upload in the authenticated feed's RAM. Never accept a URL or path."""
    def __init__(self):
        self.items = {}
        self.pair = None

    def bind(self, keys):
        key = hashlib.sha256(keys).digest()
        if self.pair != key:
            self.items.clear()
            self.pair = key
        self.expire()

    def expire(self):
        now = time.monotonic()
        self.items = {k: v for k, v in self.items.items() if v["until"] > now}

    def add(self, action):
        sid, token = action["sid"], action["upload"]
        pos, total = int(action["offset"]), int(action["size"])
        chunk = base64.b64decode(action["data"], altchars=b"-_", validate=True)
        check(0 < len(chunk) <= PHOTO_CHUNK and pos + len(chunk) <= total <= MAX_PHOTO, "photo")
        if not pos:
            check(token not in self.items and chunk.startswith(b"\xff\xd8\xff"), "photo")
            while len(self.items) >= 9:
                del self.items[next(iter(self.items))]
            self.items[token] = {"size": total, "sid": sid, "bytes": bytearray(), "until": time.monotonic() + 300}
        item = self.items.get(token)
        check(item and item["size"] == total and item["sid"] == sid and len(item["bytes"]) == pos, "photo")
        item["bytes"].extend(chunk)
        received = len(item["bytes"])
        if received == total:
            check(item["bytes"].endswith(b"\xff\xd9"), "photo")
        return {"received": received}

    def take(self, sid, tokens):
        files = []
        for token in tokens:
            item = self.items.get(token)
            check(item and item["sid"] == sid and item["until"] > time.monotonic()
                  and len(item["bytes"]) == item["size"] and item["bytes"].endswith(b"\xff\xd9"), "photo")
            data = base64.b64encode(item["bytes"]).decode("ascii")
            files.append({"uri": "data:image/jpeg;base64," + data, "name": f"Photo-{len(files)+1}.jpg"})
        for token in tokens:
            del self.items[token]
        return files


def supports_images(api, row):
    selected = row.get("model") or {}
    return any(model.get("image") and model["provider"] == selected.get("providerID")
               and model["id"] == selected.get("id") for _, model in models(api, row["location"]["directory"]))


class TaskTickets:
    """Short-lived, read-only handles. No prompt, model, path or session ID in a status reply."""
    def __init__(self):
        self.entries = {}
        self.pairing = None

    def bind(self, keys):
        stamp = hashlib.sha256(keys).digest()
        if self.pairing != stamp:
            self.entries.clear()
            self.pairing = stamp
        now = time.monotonic()
        self.entries = {k: v for k, v in self.entries.items() if v["expires"] > now}

    def issue(self, sid, message="", submitted=0):
        for prefix, item in reversed(self.entries.items()):
            if item["sid"] == sid and not item.get("done") and (not message or message == item["message"]):
                return self.ticket(prefix, item)
        while len(self.entries) >= 16:
            del self.entries[next(iter(self.entries))]
        prefix = WATCH_PREFIX + os.urandom(4).hex()
        while prefix in self.entries:
            prefix = WATCH_PREFIX + os.urandom(4).hex()
        item = {"sid": sid, "keys": os.urandom(64), "message": message, "submitted": submitted,
                "expires": time.monotonic() + 6 * 3600}
        self.entries[prefix] = item
        return self.ticket(prefix, item)

    @staticmethod
    def ticket(prefix, item):
        return {"prefix": prefix, "secret": base64.b64encode(item["keys"]).decode("ascii")}

    def find(self, request):
        item = self.entries.get(request[:16])
        check(item and item["expires"] > time.monotonic(), "invalid")
        return item


def task_phase(api, ticket):
    if ticket.get("done"):
        return ticket["done"]
    sid = ticket["sid"]
    path = "session/" + sid
    row = api.call(path)["data"]
    check(row.get("id") == sid and not row.get("parentID") and not row.get("time", {}).get("archived"), "missing")
    outcomes = {"succeeded": "done", "failed": "failed", "interrupted": "stopped"}
    submitted = ticket.get("submitted", 0)
    # The user might have started another turn in Konsole between two phone polls.
    # Only the first recorded idle event after this prompt can determine its outcome.
    idle = row.get("time", {}).get("idle") or 0
    if submitted and idle >= submitted:
        items = api.call(path + "/message", query={"type": "idle", "order": "desc", "limit": "16"})["data"]
        completed = [m for m in items if m.get("time", {}).get("created", 0) >= submitted]
        if completed and len(completed) < 16:
            phase = outcomes.get(completed[-1].get("outcome"))
            if phase:
                ticket.update(done=phase, expires=time.monotonic() + 180)
                return phase
    if api.call(path + "/permission")["data"] or api.call(path + "/form")["data"]:
        return "review"
    if sid in api.call("session/active")["data"]:
        return "working"
    if api.call(path + "/inbox")["data"]:
        return "queued"
    if submitted and idle < submitted:
        return "waiting"
    # The last completed turn may still be visible while the new prompt is being delivered.
    if ticket["message"]:
        latest = api.call(path + "/message", query={"type": "user", "order": "desc", "limit": "1"})["data"]
        if not latest or latest[0].get("id") != ticket["message"]:
            return "waiting"
    phase = outcomes.get(row.get("outcome"))
    if not phase:
        return "waiting"
    ticket.update(done=phase, expires=time.monotonic() + 180)
    return phase


def empty_session(api, row):
    """Exclude active, queued, archived, forked, named and previously used conversations."""
    timing = row.get("time", {})
    if (row.get("title") or row.get("parentID") or row.get("fork") or row.get("outcome")
            or timing.get("busy") or timing.get("idle") or timing.get("archived")):
        return False
    path = "session/" + row["id"]
    if api.call(path + "/inbox")["data"]:
        return False
    # Model changes leave events in history. They are not user messages.
    if api.call(path + "/message", query={"type": "user", "limit": "1"})["data"]:
        return False
    rows = api.call(path + "/message", query={"limit": "8", "order": "desc"})["data"]
    return all(r.get("type") in ("model-switched", "agent-switched") for r in rows)


def saved_draft(api):
    try:
        sid = private(Path.home() / DRAFT, 128).decode("ascii").strip()
    except FileNotFoundError:
        return None
    if not SESSION.fullmatch(sid):
        return None
    try:
        row = api.call("session/" + sid)["data"]
    except Stop as exc:
        if str(exc) == "missing":
            return None
        raise
    if (row.get("id") != sid or row.get("agent") not in features.PRIMARY
            or row.get("location", {}).get("directory") != str(Path.home())
            or sid in api.call("session/active")["data"] or not empty_session(api, row)):
        return None
    return row


def remember_draft(sid):
    check(SESSION.fullmatch(sid))
    path = Path.home() / DRAFT
    path.parent.mkdir(parents=True, mode=0o700, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent)
    try:
        with os.fdopen(fd, "w", encoding="ascii") as out:
            out.write(sid + "\n")
        os.replace(tmp, path)
    finally:
        Path(tmp).unlink(missing_ok=True)


def new_or_empty(api, target=None):
    row = saved_draft(api)
    reused = row is not None
    if row is None:
        row = api.call("session", {"location": {"directory": str(Path.home())},
                                   "agent": "build", "model": target or MODEL})["data"]
        remember_draft(session_info(row)["id"])
    elif target and selection(row.get("model") or {}) != selection(target):
        row = switch_model(api, row["id"], target)
    return row, reused


def switch_model(api, sid, target):
    check(sid not in api.call("session/active")["data"], "running")
    api.call("session/" + sid + "/model", {"model": target})
    row = api.call("session/" + sid)["data"]
    check(row.get("id") == sid, "missing")
    check(session_info(row)["selection"] == selection(target), "changed")
    return row


def validate(action):
    fields = {
        "list": (set(), {"cursor"}), "draft": (set(), set()),
        "create": (set(), set()), "open": (set(), {"sid"}),
        "read": ({"sid"}, {"revision"}), "history": ({"sid", "cursor"}, set()),
        "catalog": (set(), {"sid", "offset"}),
        "library": (set(), {"sid", "offset"}),
        "detail": ({"sid", "mid", "kind"}, set()),
        "photo": ({"sid", "upload", "offset", "size", "data"}, set()),
        "agent": ({"agent"}, {"sid", "selection"}),
        "command": ({"sid", "name", "selection", "text"}, set()),
        "choose": ({"provider", "model", "effort"}, {"sid", "selection"}),
        "prompt": ({"sid", "text", "selection"}, {"skill", "photos", "agent"}), "stop": ({"sid"}, set()),
        "decision": ({"sid", "permission", "decision"}, set()),
    }
    check(isinstance(action, dict) and isinstance(action.get("op"), str) and action["op"] in fields)
    op = action["op"]
    required, optional = fields[op]
    check(required <= set(action) and not set(action) - required - optional - {"op"})
    check(all(isinstance(s, str) for s in action.values()))
    if "sid" in action:
        check(SESSION.fullmatch(action["sid"]))
    if "cursor" in action:
        check(0 < len(action["cursor"]) <= 2048 and action["cursor"].isprintable())
    if "revision" in action:
        check(REQUEST.fullmatch(action["revision"]))
    if "selection" in action:
        check(REQUEST.fullmatch(action["selection"]))
    if "offset" in action and op != "photo":
        check(re.fullmatch("[1-9][0-9]{0,5}", action["offset"]))
    if op == "detail":
        check(MESSAGE.fullmatch(action["mid"]) and action["kind"] in {"thinking", "shell"})
    if op == "photo":
        check(REQUEST.fullmatch(action["upload"]) and re.fullmatch("[0-9]{1,6}", action["offset"])
              and re.fullmatch("[1-9][0-9]{0,5}", action["size"])
              and re.fullmatch("[A-Za-z0-9_-]{2,17600}={0,2}", action["data"])
              and len(action["data"]) % 4 == 0, "photo")
    if op == "command":
        check(action["name"] in features.COMMANDS and len(action["text"].encode()) <= 2048
              and "\x00" not in action["text"] and (action["name"] != "compact" or not action["text"]))
    if op == "agent":
        check(("sid" in action) == ("selection" in action) and action["agent"] in features.PRIMARY)
    if op == "choose":
        check(("sid" in action) == ("selection" in action))
        check(model_id(action["provider"], 100) and model_id(action["model"])
              and (not action["effort"] or model_id(action["effort"], 80)))
    if op == "prompt":
        check((action["text"].strip() or action.get("photos"))
              and len(action["text"].encode()) <= MAX_CHAT and "\x00" not in action["text"])
        if "photos" in action:
            tokens = action["photos"].split(",")
            check(1 <= len(tokens) <= 3 and len(set(tokens)) == len(tokens)
                  and all(REQUEST.fullmatch(t) for t in tokens), "photo")
        if "skill" in action:
            check(features.valid_key(action["skill"]), "skill")
        if "agent" in action:
            check(model_id(action["agent"], 40))
    if op == "decision":
        check(PERMISSION.fullmatch(action["permission"]) and action["decision"] in ("once", "reject"))
    return op


def process(api, action, request, live=None):
    op = validate(action)
    if op in {"draft", "open", "create", "choose", "agent"}:
        # Serialize new-chat decisions even across direct-feed reconnections.
        path = ui_directory() / "selection.lock"
        fd = os.open(path, os.O_RDWR | os.O_NOFOLLOW | os.O_CREAT | os.O_NONBLOCK, 0o600)
        with os.fdopen(fd, "r+") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            return handle(api, action, request, live)
    return handle(api, action, request, live)


def handle(api, action, request, live=None):
    op = action["op"]
    sid = action.get("sid")
    if op == "draft":
        draft = saved_draft(api)
        return {"session": session_info(draft)} if draft else {}
    if op == "list":
        rows, after = page(api, "session", action.get("cursor"), 40)
        active = api.call("session/active")["data"]
        sessions = []
        for row in rows:
            if row.get("parentID") or row.get("time", {}).get("archived"):
                continue
            info = session_info(row)
            if info["id"] not in active and empty_session(api, row):
                continue
            sessions.append({**info, "running": info["id"] in active})
        return {"sessions": sessions, "next": after}
    if sid:
        row = api.call("session/" + sid)["data"]
        check(row.get("id") == sid, "missing")
        info = session_info(row)
        if "selection" in action:
            check(action["selection"] == info["selection"], "changed")
        directory = row["location"]["directory"]
    else:
        directory = str(Path.home())
    if op == "catalog":
        return catalog(api, directory, int(action.get("offset", "0")))
    if op == "library":
        return features.library(api, directory, int(action.get("offset", "0")))
    if op == "detail":
        check(live is not None, "service")
        return live.detail(api, sid, action["mid"], action["kind"])
    if op == "photo":
        check(live is not None, "service")
        return live.photos.add(action)
    if op == "agent":
        check(features.registered(api, directory, "agent", action["agent"]), "agent")
        if not sid:
            row, _ = new_or_empty(api)
            sid = session_info(row)["id"]
        check(sid not in api.call("session/active")["data"], "running")
        api.call("session/" + sid + "/agent", {"agent": action["agent"]})
        changed = api.call("session/" + sid)["data"]
        check(changed.get("id") == sid and changed.get("agent") == action["agent"], "changed")
        return {"session": session_info(changed)}
    target = None
    reused = False
    if op == "choose":
        target = selected_model(api, directory, action)
        if sid:
            return {"session": session_info(switch_model(api, sid, target))}
    if not sid:
        check(op in ("open", "create", "choose"))
        row, reused = new_or_empty(api, target)
        info = session_info(row)
    sid = info["id"]
    path = "session/" + sid
    if op == "open":
        result = terminal(sid, row["location"]["directory"])
        return {"session": info, "terminal": result, "reused": reused}
    if op in ("create", "choose"):
        return {"session": info, "reused": reused}
    if op == "history":
        return history(api, path, action["cursor"])
    if op == "read":
        if live is not None:
            live.watch(api, sid)
        return snapshot(api, info, action.get("revision", ""), live)
    if op == "prompt":
        prompt = {"id": "msg_" + request, "text": action["text"]}
        if "agent" in action:
            check(info["agent"] == action["agent"], "changed")
        if "skill" in action:
            check(features.registered(api, directory, "skill", action["skill"]), "skill")
            prompt["skills"] = [{"id": action["skill"]}]
        if "photos" in action:
            check(live is not None and supports_images(api, row), "vision")
            prompt["files"] = live.photos.take(sid, action["photos"].split(","))
        if live is not None:
            live.watch(api, sid)
        # A stable OpenCode message ID also prevents duplicate enqueue in the local API.
        submitted = api.call(path + "/prompt", prompt)
        check(submitted["data"].get("sessionID") == sid, "unconfirmed")
        result = {"submitted": submitted["data"]["id"]}
        if live is not None:
            result["watch"] = live.tickets.issue(sid, result["submitted"],
                                                  submitted["data"].get("time", {}).get("created", 0))
        return result
    if op == "command":
        name = action["name"]
        check(sid not in api.call("session/active")["data"], "running")
        check(not api.call(path + "/inbox")["data"], "running")
        check(name == "compact" or features.registered(api, directory, "command", name), "command")
        if live is not None:
            live.watch(api, sid)
        started = int(time.time() * 1000)
        if name == "compact":
            api.call(path + "/compact", {"id": "msg_" + request})
        else:
            api.call(path + "/command", {"name": name, "text": action["text"]})
        return {"accepted": True, **({"watch": live.tickets.issue(sid, "cmd_" + request, started)}
                                    if live is not None else {})}
    if op == "stop":
        api.call(path + "/interrupt", {}, {"resume": "false"})
        return {"stopped": True}
    if op == "decision":
        pending = pending_permission(api, path, sid)
        check(pending and pending.get("id") == action["permission"], "changed")
        api.call(path + "/permission/" + pending["id"] + "/reply", {"decision": action["decision"]})
        return {"answered": True}
    raise Stop("invalid")


def exchange(envelope, home, runtime, live=None):
    try:
        keys = private(home / KEYS, 64)
        check(len(keys) == 64, "pair")
    except OSError as exc:
        raise Stop("pair") from exc
    request = envelope["request"]
    ticket = None
    if live is not None:
        live.tickets.bind(keys)
        live.photos.bind(keys)
    if request.startswith(WATCH_PREFIX):
        check(live is not None, "invalid")
        ticket = live.tickets.find(request)
        keys = ticket["keys"]
    action = open_request(envelope, keys, runtime, int(time.time()))
    api = None
    try:
        if ticket is not None:
            check(action == {"op": "task"})
            api = LocalAPI(home, False)
            return sealed(request, keys, {"ok": True, "phase": task_phase(api, ticket)})
        op = validate(action)
        api = LocalAPI(home, op in ("open", "create", "list", "catalog", "choose", "read", "draft", "agent", "library"))
        reply = {"ok": True, **process(api, action, request, live)}
    except Stop as exc:
        reply = {"ok": False, "code": str(exc)}
    except Exception:
        reply = {"ok": False, "code": "unconfirmed"}
    finally:
        if api is not None:
            api.close()
    return sealed(request, keys, reply)


def transaction(raw, live=None):
    try:
        check(os.getuid() == os.geteuid() >= 1000)
        check(len(raw) <= 28000)
        response = exchange(json.loads(raw), Path.home(), Path(f"/run/user/{os.getuid()}"), live)
    except Stop as exc:
        response = {"ok": False, "code": str(exc)}
    except Exception:
        response = {"ok": False, "code": "invalid"}
    return encode(response)


def main():
    os.umask(0o077)
    if sys.argv[1:] != ["--feed"]:
        print(transaction(sys.stdin.buffer.read(28001)).decode("ascii"))
        return
    live = LiveText()
    with socket.socket(fileno=0) as wire:
        try:
            while True:
                if not select.select([wire], [], [], 8)[0]:
                    live.close()
                    live.photos.expire()
                    # A stalled upload must also expire if the phone never sends another request.
                    if live.photos.items:
                        continue
                data = wire.recv(28001)
                if not data:
                    return
                wire.send(transaction(data, live))
        finally:
            live.close()


if __name__ == "__main__":
    main()
