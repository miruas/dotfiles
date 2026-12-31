"""Isolated checks for the phone-to-PC OpenCode feature. No CLI, model calls or user sessions."""
from __future__ import annotations

import base64
import json
import os
from pathlib import Path
import shutil
import subprocess
from types import SimpleNamespace
from unittest.mock import Mock

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding, rsa
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
import pytest

from desktop import feed
from desktop import opencode_bridge as code
from tools import pair_opencode

ID = "a" * 32
SID = "ses_test_chat_12345"
ROW = {"id": SID, "title": "Fixture", "location": {"directory": "/work/example"},
       "model": code.MODEL, "time": {"updated": 1234}}
FRAME = {"request": ID, "box": "z" * 72}


@pytest.fixture(autouse=True)
def isolated(monkeypatch, tmp_path):
    def blocked(*args, **kwargs):
        pytest.fail("Unexpected access to a real service")
    monkeypatch.setattr(code, "run", blocked)
    monkeypatch.setattr(code, "ui_directory", lambda: tmp_path)
    monkeypatch.setattr(code, "DRAFT", tmp_path / "opencode-draft")
    monkeypatch.setattr(code.http.client, "HTTPConnection", blocked)
    monkeypatch.setattr(feed, "_desktop_state", blocked)


def envelope(keys, data):
    nonce = os.urandom(12)
    result = AESGCM(keys[:32]).encrypt(nonce, code.encode(data), ID.encode())
    return {"request": ID, "box": base64.b64encode(nonce + result).decode()}


@pytest.mark.skipif(not (shutil.which("javac") and shutil.which("java")), reason="JDK required")
def test_actual_mobile_class_interoperates_with_pc(tmp_path):
    root = Path(__file__).resolve().parents[1]
    subprocess.run(["javac", "--release", "17", "-d", tmp_path, root / "tests/jvm/SealedBoxTest.java",
                    root / "android/src/main/java/dev/miruas/code/SealedBox.java"], check=True, timeout=30)
    keys = os.urandom(64)
    action = {"op": "prompt", "text": "İyi günler", "sid": SID, "selection": code.selection(code.MODEL)}
    payload = code.encode(dict(action, at=100))
    expected = {"ok": True, "text": "Yanıt " * 5000}
    reply = code.sealed(ID, keys, expected)["box"]
    lines = [base64.b64encode(keys).decode(), ID, base64.b64encode(payload).decode(), reply]
    run = subprocess.run(["java", "-cp", tmp_path, "dev.miruas.code.SealedBoxTest", "--interop"],
                         text=True, input="\n".join(lines) + "\n", capture_output=True, timeout=20, check=True)
    sealed, received = run.stdout.splitlines()
    assert code.open_request({"request": ID, "box": sealed}, keys, tmp_path, 100) == action
    assert json.loads(base64.b64decode(received)) == expected


@pytest.mark.parametrize("sdk", [33, 35, 37])
def test_android_key_wrapping(sdk):
    secret = os.urandom(64)
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    public = key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
    wrapped = pair_opencode.wrap(public, secret, sdk)
    mgf1 = padding.MGF1(hashes.SHA256() if sdk >= 35 else hashes.SHA1())
    assert key.decrypt(wrapped, padding.OAEP(mgf1, hashes.SHA256(), None)) == secret


def test_one_use_and_separate_directional_keys(tmp_path):
    keys = os.urandom(64)
    packet = envelope(keys, {"op": "list", "at": 1000})
    assert code.open_request(packet, keys, tmp_path, 1030) == {"op": "list"}
    with pytest.raises(code.Stop, match="duplicate"):
        code.open_request(packet, keys, tmp_path, 1031)
    with pytest.raises(code.Stop, match="clock"):
        code.open_request(packet, keys, tmp_path, 1300)
    with pytest.raises(InvalidTag):
        code.open_request(dict(packet, request="b"*32), keys, tmp_path, 1020)
    reply = code.sealed(ID, keys, {"ok": True, "text": "Turkish çığ"})
    data = base64.b64decode(reply["box"])
    assert json.loads(AESGCM(keys[32:]).decrypt(data[:12], data[12:], ID.encode()))["text"] == "Turkish çığ"
    with pytest.raises(InvalidTag):
        AESGCM(keys[:32]).decrypt(data[:12], data[12:], ID.encode())
    assert (tmp_path / "infra-code-recent").stat().st_mode & 0o777 == 0o600


@pytest.mark.parametrize("op", [
    {}, {"op": "shell"}, {"op": "list", "url": "https://example.com"},
    {"op": "read", "sid": "../other"}, {"op": "open", "sid": SID + "/shell"},
    {"op": "open", "directory": "/tmp"}, {"op": "create", "model": "unknown"},
    {"op": "prompt", "sid": SID, "text": " "}, {"op": "prompt", "sid": SID, "text": "x"*12289},
    {"op": "prompt", "sid": SID, "text": "text", "files": []},
    {"op": "prompt", "sid": SID, "text": "text", "auto": "true"},
    {"op": "decision", "sid": SID, "permission": "per_12345678", "decision": "always"},
    {"op": "decision", "sid": SID, "permission": "../permission", "decision": "once"},
    {"op": "history", "sid": SID, "cursor": "a\nb"},
    {"op": "stop", "sid": False}, {"op": "delete", "sid": SID},
])
def test_no_user_supplied_routes_or_extra_arguments(op):
    api = Mock()
    with pytest.raises(code.Stop):
        code.process(api, op, ID)
    api.call.assert_not_called()


def test_shortcut_creates_fresh_session_then_opens_same_id(monkeypatch):
    api = Mock()
    api.call.return_value = {"data": ROW}
    opened = Mock(return_value="started")
    monkeypatch.setattr(code, "terminal", opened)
    result = code.process(api, {"op": "open"}, ID)
    assert result["session"]["id"] == SID
    api.call.assert_called_once_with("session", {"agent": "build", "model": code.MODEL,
                                               "location": {"directory": str(Path.home())}})
    opened.assert_called_once_with(SID, "/work/example")
    api.reset_mock()
    code.process(api, {"op": "open", "sid": SID}, ID)
    api.call.assert_called_once_with("session/" + SID)


def test_prompt_only_reaches_current_session_as_literal_text():
    api = Mock()
    text = "Çalışma notları\n/path $HOME"
    api.call.side_effect = [{"data": ROW}, {"data": {"id": "msg_"+ID, "sessionID": SID}}]
    result = code.process(api, {"op": "prompt", "sid": SID, "selection": code.selection(code.MODEL),
                                "text": text}, ID)
    assert result == {"submitted": "msg_" + ID}
    assert api.call.call_args.args == ("session/" + SID + "/prompt", {"text": text, "id": "msg_" + ID})


def test_read_omits_reasoning_tool_internals_and_secrets():
    raw = [{"type": "assistant", "id": "msg_test", "native": "secret",
            "content": [{"type": "reasoning", "text": "secret"},
                        {"type": "text", "text": "Hello"},
                        {"type": "tool", "name": "read", "state": {"input": "secret"}}]},
           {"type": "system", "text": "secret"}, {"type": "synthetic", "text": "secret"},
           {"type": "user", "text": "Start", "id": "msg_user"}]
    items = list(code.messages(raw))
    assert [item["text"] for item in items] == ["Hello", "Start"]
    assert items[0]["tools"] == ["read"] and "secret" not in json.dumps(items)


def test_read_uses_revision_and_shows_updates():
    api = Mock()
    messages = [{"id": "msg_a", "type": "assistant", "content": [{"type": "text", "text": "part"}]}]
    data = {"session/" + SID: ROW, "session/active": {SID: {}}, "session/" + SID + "/message": messages}
    api.call.side_effect = lambda path, **kw: {"data": data.get(path, [])}
    result = code.process(api, {"op": "read", "sid": SID}, ID)
    assert result["running"] and result["messages"][0]["text"] == "part"
    req = {"op": "read", "sid": SID, "revision": result["revision"]}
    assert code.process(api, req, ID) == {"unchanged": True}
    messages[0]["content"][0]["text"] = "partial text"
    assert code.process(api, req, ID)["messages"][0]["text"] == "partial text"


def test_pending_permission_must_match_before_reply():
    api = Mock()
    api.call.side_effect = [{"data": ROW}, {"data": []}]
    answer = {"op": "decision", "sid": SID, "permission": "per_12345678", "decision": "once"}
    with pytest.raises(code.Stop, match="changed"):
        code.process(api, answer, ID)
    assert api.call.call_count == 2


def plugin_setup(monkeypatch, tmp_path):
    monkeypatch.setattr(Path, "home", classmethod(lambda cls: tmp_path))
    plugin = tmp_path / ".config/opencode/plugins/infra-code-link/tui.ts"
    plugin.parent.mkdir(parents=True)
    plugin.touch()
    monkeypatch.setattr(code, "unit_pid", lambda _: 0)


def test_terminal_uses_fixed_exec_and_distinct_arguments(monkeypatch, tmp_path):
    plugin_setup(monkeypatch, tmp_path)
    exe = Mock(return_value=SimpleNamespace(returncode=0, stdout=b""))
    monkeypatch.setattr(code, "terminal_route", Mock(return_value=SID))
    monkeypatch.setattr(code, "run", exe)
    assert code.terminal(SID, str(Path.home())) == "started"
    args = exe.call_args.args[0]
    assert args[-4:] == ["-e", "/usr/bin/opencode", "-s", SID]
    assert "--unit=infra-opencode-link.service" in args
    assert "--setenv=INFRA_CODE_WINDOW=1" in args
    assert "--auto" not in args
    with pytest.raises(code.Stop):
        code.terminal("not-a-session", str(Path.home()))


@pytest.mark.parametrize("request_id", [ID, code.WATCH_PREFIX + "b" * 24])
@pytest.mark.parametrize("seat", ["locked", "no_session", "ready"])
def test_seat_is_checked_before_ciphertext_is_passed_on_stdin(monkeypatch, seat, request_id):
    monkeypatch.setattr(feed.os, "getuid", lambda: 1000)
    monkeypatch.setattr(feed.os, "geteuid", lambda: 1000)
    monkeypatch.setattr(feed.pwd, "getpwuid", lambda _: SimpleNamespace(pw_dir="/work/fixture", pw_name="test"))
    monkeypatch.setattr(feed, "_desktop_state", lambda *_: seat)
    helper = Mock(return_value={"ok": True, "box": "reply"})
    monkeypatch.setattr(feed.CODE_PIPE, "exchange", helper)
    frame = dict(FRAME, request=request_id)
    result = feed.exchange(frame)
    if seat != "ready":
        assert result == {"ok": False, "code": seat}
        helper.assert_not_called()
        return
    assert result == {"ok": True, "box": "reply"}
    data, folder, env = helper.call_args.args
    assert json.loads(data) == frame
    assert folder == env["HOME"] == "/work/fixture"
    assert set(env) == {"USER", "LOGNAME", "PATH", "XDG_RUNTIME_DIR", "DBUS_SESSION_BUS_ADDRESS", "HOME"}


@pytest.mark.parametrize("bad", [None, {}, dict(FRAME, box=["data"]), dict(FRAME, text="plaintext"),
                                   dict(FRAME, request="a"), dict(FRAME, box="x"*27001)])
def test_invalid_relay_envelopes(bad):
    assert not feed.valid_code_payload(bad)


def fake_models():
    providers = [{"id": "test", "name": "Test", "activation": "auto", "headers": {"private": "secret"}},
                 {"id": "off", "name": "Other", "activation": "disabled"}]
    choice = {"providerID": "test", "id": "m1", "name": "Model one", "enabled": True, "status": "active",
              "settings": {"private": "secret"}, "experimental": {"defaultVariant": "low"},
              "variants": [{"id": "low", "settings": {"token": "secret"}}, {"id": "high", "body": "secret"}]}
    models = [choice, dict(choice, id="m2", variants=[]), dict(choice, id="disabled", enabled=False),
              dict(choice, id="old", status="deprecated"), dict(choice, providerID="off")]
    calls = []
    session = dict(ROW)
    active = {}

    def request(path, body=None, query=None):
        calls.append((path, body, query))
        if path == "session/" + SID + "/model":
            session.update(model=body["model"])
            return {}
        if path == "session":
            return {"data": dict(session, model=body["model"])}
        return {"data": {"session/" + SID: session, "provider": providers,
                         "model": models, "session/active": active}[path]}
    return SimpleNamespace(call=request, calls=calls, models=models, active=active, session=session)


def choice(**args):
    return dict({"op": "choose", "model": "m1", "provider": "test", "effort": "high",
                 "sid": SID, "selection": code.selection(code.MODEL)}, **args)


def test_catalog_is_scoped_sanitized_and_filtered():
    api = fake_models()
    result = code.process(api, {"op": "catalog", "sid": SID}, ID)
    assert all(query == {"location[directory]": "/work/example"} for _, _, query in api.calls[1:])
    assert result["providers"] == {"test": "Test"}
    assert result["models"][0] == {"provider": "test", "name": "Model one", "id": "m1",
                                   "efforts": ["low", "high"], "default": "low"}
    assert result["models"][1]["efforts"] == []
    assert len(result["models"]) == 2
    assert "secret" not in json.dumps(result)


def test_catalog_paging_fits_encrypted_frames():
    api = fake_models()
    api.models[:] = [dict(api.models[0], id=f"model-{i}") for i in range(700)]
    seen = []
    query = {"op": "catalog"}
    while True:
        result = code.process(api, query, ID)
        assert len(code.encode(result)) < code.MAX_REPLY
        seen.extend(m["id"] for m in result["models"])
        if "next" not in result:
            break
        assert int(result["next"]) == len(seen)
        query["offset"] = result["next"]
    assert seen == [m["id"] for m in api.models]


@pytest.mark.parametrize("effort", ["", "low", "high"])
def test_switch_is_local_to_session_and_requires_no_prompt(effort):
    api = fake_models()
    changed = code.process(api, choice(effort=effort), ID)["session"]
    assert changed["effort"] == effort and changed["model"] == "m1" and changed["provider"] == "test"
    model = {"providerID": "test", "id": "m1"}
    if effort:
        model["variant"] = effort
    assert [row[:2] for row in api.calls if row[1]] == [("session/" + SID + "/model", {"model": model})]
    assert code.selection(model) == changed["selection"]


def test_choose_before_first_message_creates_only_one_empty_session():
    api = fake_models()
    result = code.process(api, {"op": "choose", "model": "m2", "provider": "test", "effort": ""}, ID)
    assert result["session"]["model"] == "m2"
    assert [path for path, body, _ in api.calls if body] == ["session"]


@pytest.mark.parametrize("args", [
    {"provider": "off"}, {"model": "disabled"}, {"model": "old"}, {"model": "m2"},
    {"effort": "nonexistent"}, {"effort": "../x"}, {"selection": "1"*32},
    {"provider": "secret\n"}, {"selection": None}, {"url": "untrusted"}, {"model": "x"*257},
])
def test_invalid_and_stale_model_choices_send_nothing(args):
    api = fake_models()
    with pytest.raises(code.Stop):
        code.process(api, choice(**args), ID)
    assert not any(body for _, body, _ in api.calls)


def test_change_during_generation_is_rejected():
    api = fake_models()
    api.active[SID] = {}
    with pytest.raises(code.Stop, match="running"):
        code.process(api, choice(), ID)
    assert not any(body for _, body, _ in api.calls)


def test_changed_effort_on_pc_blocks_stale_mobile_prompt():
    api = fake_models()
    api.session["model"] = dict(code.MODEL, variant="low")
    with pytest.raises(code.Stop, match="changed"):
        code.process(api, {"op": "prompt", "text": "hello", "sid": SID,
                           "selection": code.selection(code.MODEL)}, ID)
    assert not any(body for _, body, _ in api.calls)


def test_qt_child_must_have_started_before_success(monkeypatch, tmp_path):
    plugin_setup(monkeypatch, tmp_path)
    monkeypatch.setattr(code, "terminal_route", Mock(return_value=""))
    monkeypatch.setattr(code, "run", Mock(return_value=SimpleNamespace(returncode=0, stdout=b"")))
    monkeypatch.setattr(code.time, "monotonic", Mock(side_effect=[0, 6]))
    with pytest.raises(code.Stop, match="terminal"):
        code.terminal(SID, str(Path.home()))


def test_explicit_and_implicit_default_effort_match():
    assert code.selection(dict(code.MODEL, variant="default")) == code.selection(code.MODEL)
    assert code.selection(dict(code.MODEL, variant="low")) != code.selection(code.MODEL)
    assert code.effort_id({"variant": "default"}) == ""


def test_cold_service_detects_successful_stopped_status_and_uses_loopback(monkeypatch):
    helper = Mock(side_effect=[SimpleNamespace(returncode=0, stdout=b"stopped\n"),
                               SimpleNamespace(returncode=0),
                               SimpleNamespace(returncode=0, stdout=b"http://127.0.0.1:5400\n")])
    monkeypatch.setattr(code, "run", helper)
    monkeypatch.setattr(code.time, "sleep", lambda _: None)
    assert code.service_port(True) == 5400
    cold = helper.call_args_list[1].args[0]
    assert cold[-9:] == [code.CLI, "serve", "--service", "--hostname", "127.0.0.1",
                         "--port", "0", "--log-level", "warn"]


@pytest.mark.parametrize("status", [b"stopped", b"http://example.test:4096", b"http://127.0.0.1:4000/other",
                                    b"http://user@localhost:4000", b"http://127.0.0.1:4000#test"])
def test_unavailable_or_nonlocal_status_is_rejected(monkeypatch, status):
    helper = Mock(return_value=SimpleNamespace(returncode=0, stdout=status))
    monkeypatch.setattr(code, "run", helper)
    with pytest.raises(code.Stop, match="service"):
        code.service_port(False)
    helper.assert_called_once()


def test_missing_config_cannot_start_service(tmp_path):
    with pytest.raises(code.Stop, match="service"):
        code.LocalAPI(tmp_path, True)


def test_no_empty_older_link_for_short_final_page():
    api = Mock()
    api.call.return_value = {"data": [{"type": "model-switched"}], "cursor": {"next": "empty-page"}}
    assert code.history(api, "session/" + SID, "") == {"messages": [], "older": ""}


def test_private_helper_is_reused_and_never_resends(monkeypatch):
    pipe = feed.CodePipe()
    child = Mock()
    process = Mock()
    process.poll.return_value = None
    start = Mock(return_value=process)
    sock = Mock()
    sock.send.return_value = 4
    sock.recv.side_effect = [b'{"ok":true,"box":"encrypted"}', TimeoutError]
    monkeypatch.setattr(feed.subprocess, "Popen", start)
    monkeypatch.setattr(feed.socket, "socketpair", lambda *a: (sock, Mock(__enter__=Mock(return_value=child),
                                                                             __exit__=Mock(return_value=False))))
    assert pipe.exchange(b"one!", "/work/fixture", {}) == {"ok": True, "box": "encrypted"}
    assert pipe.exchange(b"two!", "/work/fixture", {}) == {"ok": False, "code": "unavailable"}
    assert start.call_count == 1 and sock.send.call_count == 2
    assert start.call_args.args[0] == ["/usr/bin/python3", "-I", "-B", str(feed.HELPER), "--feed"]
    assert pipe.process is None and pipe.wire is None
    sock.close.assert_called_once()


def event(kind, text="", sid=SID, ordinal=0, mid="msg_response"):
    return {"type": "session." + kind, "data": {"sessionID": sid, "assistantMessageID": mid, "ordinal": ordinal,
                                              "text": text, "delta": text, "native": "hidden"}}


def test_filtered_stream_changes_before_final_response_and_drops_other_sessions():
    stream = code.LiveText()
    stream.sid = SID
    stream.consume(event("text.started"))
    stream.consume(event("text.delta", "First"))
    stream.consume(event("text.delta", "wrong", "ses_another"))
    stream.consume(event("reasoning.delta", "hidden"))
    stream.consume(event("tool.input.delta", "hidden"))
    state = {"running": True, "messages": []}
    stream.merge(SID, state)
    assert state["messages"] == [{"id": "msg_response", "role": "assistant", "text": "First", "streaming": True}]
    stream.consume(event("text.delta", " part"))
    stream.merge(SID, state)
    assert state["messages"][0]["text"] == "First part"
    stream.consume(event("text.ended", "First part."))
    stream.consume(event("text.started", ordinal=1))
    stream.consume(event("text.delta", "Second", ordinal=1))
    stream.merge(SID, state)
    assert state["messages"][0]["text"] == "First part.\n\nSecond"
    other = {"running": True, "messages": []}
    stream.merge("ses_another", other)
    assert not other["messages"]
    stream.merge(SID, {"running": False, "messages": []})
    assert not stream.parts


def test_stream_does_not_replace_a_more_complete_message():
    stream = code.LiveText()
    stream.sid = SID
    stream.consume(event("text.started"))
    stream.consume(event("text.delta", "A"))
    previous = {"id": "msg_response", "text": "A full message", "role": "assistant"}
    state = {"running": True, "messages": [previous]}
    stream.merge(SID, state)
    assert state["messages"] == [previous]
    stream.consume(event("text.delta", "x"*30000))
    assert not stream.parts and stream.overflow
    stream.close()
    assert stream.sid is None and not stream.overflow


def test_stream_watch_uses_scoped_activity_events_on_loopback(monkeypatch):
    import threading
    from email.message import Message
    from unittest.mock import MagicMock
    stream = code.LiveText()
    stream.sid = SID
    client = MagicMock()
    stream.http = client
    response = client.getresponse.return_value.__enter__.return_value
    response.status = 200
    response.headers = Message()
    response.headers["Content-Type"] = "text/event-stream"
    observed = []

    def chunks():
        for obj in (event("text.started"), event("text.delta", "Streaming"), event("text.delta", "…")):
            yield b"data: " + code.encode(obj) + b"\n"
            observed.append(stream.parts.get(0))
            yield b"\n"
        yield b""
    response.readline.side_effect = chunks()
    stream.listen(client, {}, threading.Event())
    assert observed == ["", "Streaming", "Streaming…"]
    assert client.request.call_args.args[0] == "GET"
    query = client.request.call_args.args[1]
    assert query.startswith("/api/event?types=session.text.started&types=session.text.delta&types=session.text.ended")
    assert "types=session.reasoning.started" in query and "types=session.tool.success" in query
    assert "session.tool.input.delta" not in query and "session.tool.progress" not in query
    assert not stream.parts and stream.http is None


def draft_api():
    rows, history, inbox, active = {}, {}, {}, {}
    api = Mock()

    def call(path, body=None, query=None):
        if path == "session" and body is not None:
            sid = SID + str(len(rows))
            rows[sid] = {**body, "id": sid, "time": {"updated": 5000}}
            return {"data": rows[sid]}
        if path == "session":
            return {"data": list(rows.values())}
        if path == "session/active":
            return {"data": active}
        _, sid, *action = path.split("/")
        if sid not in rows:
            raise code.Stop("missing")
        if not action:
            return {"data": rows[sid]}
        if action == ["model"]:
            rows[sid]["model"] = body["model"]
            history.setdefault(sid, []).append({"type": "model-switched"})
            return {}
        if action == ["inbox"]:
            return {"data": inbox.get(sid, [])}
        assert action == ["message"]
        values = history.get(sid, [])
        if query.get("type"):
            values = [m for m in values if m["type"] == query["type"]]
        return {"data": values[:int(query["limit"])]}

    api.call.side_effect = call
    return api, rows, history, inbox, active


def test_draft_is_lazy_shared_and_not_a_deletion(monkeypatch):
    api, rows, messages, inbox, active = draft_api()
    opened = Mock(return_value="open")
    monkeypatch.setattr(code, "terminal", opened)
    assert code.process(api, {"op": "draft"}, ID) == {}
    assert not rows
    first = code.process(api, {"op": "open"}, ID)["session"]
    sid = first["id"]
    assert code.DRAFT.read_text().strip() == sid
    assert code.DRAFT.stat().st_mode & 0o777 == 0o600
    for operation in ("open", "draft", "create", "open"):
        answer = code.process(api, {"op": operation}, ID)
        assert answer["session"] == first
        if operation != "draft":
            assert answer["reused"]
    assert len(rows) == 1 and opened.call_count == 3
    assert not code.process(api, {"op": "list"}, ID)["sessions"]
    other = {"id": "model-b", "providerID": "fixture", "variant": "high"}
    monkeypatch.setattr(code, "selected_model", lambda *args: other)
    choice = code.process(api, {"op": "choose", "provider": "fixture", "model": "model-b", "effort": "high"}, ID)
    assert choice["session"]["id"] == sid
    assert code.process(api, {"op": "open"}, ID)["session"]["effort"] == "high"
    assert len(rows) == 1
    messages[sid].append({"type": "user"})
    assert code.process(api, {"op": "draft"}, ID) == {}
    fork = code.process(api, {"op": "create"}, ID)
    assert not fork["reused"] and fork["session"]["id"] != sid
    assert len(rows) == 2
    assert [r["id"] for r in code.process(api, {"op": "list"}, ID)["sessions"]] == [sid]


@pytest.mark.parametrize("kind", ["inbox", "active", "named", "archived", "fork", "child", "used", "agent",
                                  "moved", "assistant", "old_user", "outcome", "missing"])
def test_reuse_does_not_claim_another_conversation(kind):
    api, rows, messages, inbox, active = draft_api()
    sid = code.process(api, {"op": "create"}, ID)["session"]["id"]
    row = rows[sid]
    if kind == "inbox":
        inbox[sid] = [{"type": "user"}]
    elif kind == "active":
        active[sid] = {}
    elif kind == "named":
        row["title"] = "Named"
    elif kind == "archived":
        row["time"]["archived"] = 1000
    elif kind == "fork":
        row["fork"] = {"id": "other"}
    elif kind == "child":
        row["parentID"] = SID
    elif kind == "used":
        row["time"]["idle"] = 1000
    elif kind == "agent":
        row["agent"] = "explore"
    elif kind == "moved":
        row["location"] = {"directory": "/tmp/elsewhere"}
    elif kind == "assistant":
        messages[sid] = [{"type": "assistant"}]
    elif kind == "old_user":
        messages[sid] = [{"type": "model-switched"}] * 12 + [{"type": "user"}]
    elif kind == "outcome":
        row["outcome"] = "failed"
    else:
        del rows[sid]
    assert code.process(api, {"op": "draft"}, ID) == {}
    assert code.process(api, {"op": "create"}, ID)["session"]["id"] != sid or kind == "missing"


def test_parallel_taps_allocate_only_one_draft(monkeypatch):
    from concurrent.futures import ThreadPoolExecutor
    api, rows, *_ = draft_api()
    monkeypatch.setattr(code, "terminal", Mock(return_value="open"))
    with ThreadPoolExecutor(max_workers=8) as pool:
        replies = list(pool.map(lambda op: code.process(api, {"op": op}, ID), ["open", "create"] * 8))
    assert len(rows) == 1
    assert sum(not r["reused"] for r in replies) == 1
    assert len({r["session"]["id"] for r in replies}) == 1


@pytest.mark.parametrize("current,result", [(SID, "open"), (SID + "x", "switched"), ("", "switched")])
def test_one_terminal_routes_or_focuses_without_spawning(monkeypatch, current, result):
    monkeypatch.setattr(code, "unit_pid", lambda name: 225)
    route = Mock(side_effect=[current, SID])
    focus = Mock()
    monkeypatch.setattr(code, "terminal_route", route)
    monkeypatch.setattr(code, "focus_link", focus)
    assert code.terminal(SID, Path.home()) == result
    assert route.call_count == (1 if current == SID else 2)
    focus.assert_called_once_with(225)


def test_terminal_refuses_to_stack_or_take_over_legacy_window(monkeypatch, tmp_path):
    plugin_setup(monkeypatch, tmp_path)
    run = Mock(return_value=SimpleNamespace(returncode=0, stdout=b"legacy"))
    monkeypatch.setattr(code, "run", run)
    with pytest.raises(code.Stop, match="old_terminal"):
        code.terminal(SID, tmp_path)
    run.assert_called_once()
    monkeypatch.setattr(code, "unit_pid", lambda name: 225)
    monkeypatch.setattr(code, "terminal_route", lambda *args: "")
    with pytest.raises(code.Stop, match="terminal"):
        code.terminal(SID, tmp_path)
    run.assert_called_once()
    with pytest.raises(code.Stop, match="directory"):
        code.terminal(SID, tmp_path.parent)


def test_task_status_only_separate_keys_and_replay_protection(monkeypatch, tmp_path):
    home_key = os.urandom(64)
    pair = tmp_path / code.KEYS
    pair.parent.mkdir(parents=True)
    pair.write_bytes(home_key)
    pair.chmod(0o600)
    stream = code.LiveText()
    stream.tickets.bind(home_key)
    grant = stream.tickets.issue(SID, "msg_this")
    assert grant == stream.tickets.issue(SID)
    key = base64.b64decode(grant["secret"])
    assert key != home_key
    api = Mock()
    data = {"session/" + SID: ROW, "session/active": {SID: {}}, "session/" + SID + "/message": []}
    api.call.side_effect = lambda path, **kwargs: {"data": data.get(path, [])}
    factory = Mock(return_value=api)
    monkeypatch.setattr(code, "LocalAPI", factory)

    def packet(payload, secret=key):
        request = grant["prefix"] + os.urandom(8).hex()
        nonce = os.urandom(12)
        raw = code.encode({**payload, "at": int(code.time.time())})
        box = nonce + AESGCM(secret[:32]).encrypt(nonce, raw, request.encode())
        return {"request": request, "box": base64.b64encode(box).decode()}

    def decoded(frame):
        result = code.exchange(frame, tmp_path, tmp_path, stream)
        assert len(result["box"]) <= 224
        box = base64.b64decode(result["box"])
        return json.loads(AESGCM(key[32:]).decrypt(box[:12], box[12:], frame["request"].encode()))

    frame = packet({"op": "task"})
    assert len(frame["box"]) <= 150
    assert decoded(frame) == {"ok": True, "phase": "working"}
    factory.assert_called_once_with(tmp_path, False)
    with pytest.raises(code.Stop, match="duplicate"):
        decoded(frame)
    with pytest.raises(InvalidTag):
        decoded(packet({"op": "task"}, home_key))
    for action in ({"op": "read", "sid": SID}, {"op": "task", "sid": SID},
                   {"op": "open"}, {"op": "list"}, {"op": "prompt", "text": "No"}):
        assert decoded(packet(action)) == {"ok": False, "code": "invalid"}
    factory.assert_called_once()
    with pytest.raises(code.Stop):
        code.validate({"op": "task"})
    pair.write_bytes(os.urandom(64))
    with pytest.raises(code.Stop, match="invalid"):
        decoded(packet({"op": "task"}))


def test_ticket_limit_expiry_and_independent_tasks(monkeypatch):
    registry = code.TaskTickets()
    monkeypatch.setattr(code.time, "monotonic", lambda: 10)
    registry.bind(b"a"*64)
    first = registry.issue(SID, "msg_1")
    second = registry.issue(SID, "msg_2")
    assert second != first and registry.issue(SID) == second
    for i in range(18):
        registry.issue(SID + str(i))
    assert len(registry.entries) == 16
    with pytest.raises(code.Stop):
        registry.find(first["prefix"])
    monkeypatch.setattr(code.time, "monotonic", lambda: 22000)
    registry.bind(b"a"*64)
    assert not registry.entries


@pytest.mark.parametrize("outcome,phase", [("succeeded", "done"), ("failed", "failed"), ("interrupted", "stopped")])
def test_task_waits_for_submitted_turn_then_freezes_outcome(outcome, phase):
    api = Mock()
    path = "session/" + SID
    data = {path: {**ROW, "outcome": outcome}, path + "/message": [{"id": "msg_older"}]}
    api.call.side_effect = lambda route, **kw: {"data": data.get(route, [])}
    ticket = {"sid": SID, "message": "msg_this"}
    assert code.task_phase(api, ticket) == "waiting"
    data[path + "/inbox"] = [{"type": "user"}]
    assert code.task_phase(api, ticket) == "queued"
    data["session/active"] = {SID: {}}
    assert code.task_phase(api, ticket) == "working"
    for kind in ("permission", "form"):
        data[path + "/" + kind] = [{}]
        assert code.task_phase(api, ticket) == "review"
        del data[path + "/" + kind]
    del data["session/active"], data[path + "/inbox"]
    data[path + "/message"] = [{"id": "msg_this"}]
    assert code.task_phase(api, ticket) == phase
    data.clear()
    api.reset_mock()
    assert code.task_phase(api, ticket) == phase
    api.call.assert_not_called()


def test_task_finishes_before_a_later_turn():
    path = "session/" + SID
    api = Mock()
    data = {path: {**ROW, "outcome": "failed", "time": {"idle": 35}},
            path + "/message": [{"outcome": "failed", "time": {"created": 35}},
                                {"outcome": "succeeded", "time": {"created": 28}},
                                {"outcome": "failed", "time": {"created": 10}}]}
    api.call.side_effect = lambda route, **kw: {"data": data.get(route, [])}
    assert code.task_phase(api, {"sid": SID, "message": "msg_this", "submitted": 25}) == "done"


def test_previous_idle_cannot_complete_a_newly_accepted_prompt():
    path = "session/" + SID
    api = Mock()
    data = {path: {**ROW, "outcome": "succeeded", "time": {"idle": 10}},
            path + "/message": [{"id": "msg_new"}]}
    api.call.side_effect = lambda route, **kw: {"data": data.get(route, [])}
    ticket = {"sid": SID, "message": "msg_new", "submitted": 25}
    assert code.task_phase(api, ticket) == "waiting"
    assert "done" not in ticket
    data["session/active"] = {SID: {}}
    assert code.task_phase(api, ticket) == "working"
    data[path + "/message"] = [{"type": "idle", "outcome": "succeeded", "time": {"created": 31}}]
    data[path]["time"]["idle"] = 31
    assert code.task_phase(api, ticket) == "done"


def test_active_read_has_scoped_ticket_and_idle_read_does_not(monkeypatch):
    path = "session/" + SID
    api = Mock()
    data = {path: ROW, "session/active": {SID: {}}, path + "/message": []}
    api.call.side_effect = lambda route, **kw: {"data": data.get(route, [])}
    stream = code.LiveText()
    monkeypatch.setattr(code, "terminal_route", lambda: SID)
    monkeypatch.setattr(stream, "watch", Mock())
    action = {"op": "read", "sid": SID}
    first = code.process(api, action, ID, stream)
    assert first["attached"] and first["running"]
    assert set(first["watch"]) == {"secret", "prefix"}
    assert code.process(api, {**action, "revision": first["revision"]}, ID, stream) == {"unchanged": True}
    data["session/active"] = {}
    assert "watch" not in code.process(api, action, ID, stream)
    data[path + "/inbox"] = [{"type": "user"}]
    assert first["watch"] == code.process(api, action, ID, stream)["watch"]


def test_plugin_requires_our_konsole_parent(monkeypatch):
    monkeypatch.setattr(code, "unit_pid", lambda name: 114)
    paths = {Path("/proc/115/exe"): Path(code.CLI), Path("/proc/114/exe"): Path("/usr/bin/konsole")}
    monkeypatch.setattr(Path, "resolve", lambda self: paths.get(self, self))
    monkeypatch.setattr(Path, "read_text", lambda self: "Name:\topencode\nPPid:\t114\n")
    assert code.managed_child(115, os.getuid())
    assert not code.managed_child(115, os.getuid() + 1)
    assert not code.managed_child(116, os.getuid())
    monkeypatch.setattr(Path, "read_text", lambda self: "PPid:\t1114\n")
    assert not code.managed_child(115, os.getuid())


def test_focus_targets_only_one_matching_hyprland_window(monkeypatch):
    calls = []
    window = {"pid": 175, "mapped": True, "address": "0xabed", "class": "org.kde.konsole"}
    clients = [window, {**window, "pid": 176}]

    def run(cmd, **kwargs):
        calls.append(cmd)
        return SimpleNamespace(stdout=code.encode([{}] if cmd[-1] == "instances" else clients))

    monkeypatch.setattr(code, "run", run)
    code.focus_link(175)
    assert calls[-1][-1] == 'hl.dsp.focus({window="address:0xabed"})'
    clients.append(window)
    calls.clear()
    code.focus_link(175)
    assert len(calls) == 2
