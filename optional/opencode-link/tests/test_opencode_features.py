"""Focused mobile additions. All activity, messages, photos and configurations are synthetic."""
import base64
import json
import os
from pathlib import Path
from unittest.mock import Mock

import pytest

from desktop import opencode_bridge as code, opencode_features as features
from tools import install_opencode_desktop as desktop


SID = "ses_mobile_test_session"
MID = "msg_sample"
ID = "a"*32
REF = "b"*32
PATH = "session/" + SID
MODEL = {"providerID": "fixture", "id": "vision"}
ROW = {"id": SID, "agent": "build", "model": MODEL, "location": {"directory": "/work/fixture"}, "time": {"updated": 10}}
PROMPT = {"op": "prompt", "sid": SID, "text": "Look at this.", "selection": code.selection(MODEL)}


@pytest.fixture
def fixture(tmp_path, monkeypatch):
    monkeypatch.setattr(code, "ui_directory", lambda: tmp_path)
    monkeypatch.setattr(code, "DRAFT", tmp_path / "draft")
    monkeypatch.setattr(code, "run", lambda *a, **kw: pytest.fail("No subprocess in offline tests"))
    data = {
        PATH: dict(ROW),
        "session/active": {},
        PATH + "/inbox": [],
        PATH + "/prompt": {"id": MID, "sessionID": SID, "time": {"created": 101}},
        "agent": [{"id": "build", "mode": "primary"}, {"id": "plan", "mode": "primary"},
                  {"id": "explore", "mode": "subagent"}],
        "skill": [{"id": "computer-use", "name": "Computer Use", "path": "/secret", "content": "secret",
                   "description": "Handle a local window."}],
        "command": [{"name": "init", "template": "secret"}, {"name": "review"}, {"name": "custom"}],
        "provider": [{"id": "fixture", "activation": "enabled"}],
        "model": [{**MODEL, "name": "Vision", "enabled": True, "status": "active",
                   "capabilities": {"input": ["image", "text"]}, "limit": {"context": 200000}}],
    }
    api = Mock()
    def call(path, body=None, query=None):
        if path == PATH + "/agent":
            data[PATH]["agent"] = body["agent"]
            return {}
        if path in (PATH + "/command", PATH + "/compact"):
            return {}
        return {"data": data[path]}
    api.call.side_effect = call
    live = code.LiveText()
    live.watch = Mock()
    live.photos.bind(b"x"*64)
    return api, data, live


def test_only_names_descriptions_and_supported_primary_agents(fixture):
    api, data, live = fixture
    result = code.process(api, {"op": "library", "sid": SID}, ID, live)
    assert "secret" not in json.dumps(result)
    assert {i["id"] for i in result["items"]} == {"init", "review", "custom", "computer-use", "build", "plan"}
    assert next(i for i in result["items"] if i["id"] == "custom")["available"] is False
    for c in api.call.call_args_list[1:]:
        assert c.kwargs["query"] == {"location[directory]": "/work/fixture"}
    data["skill"] = [dict(data["skill"][0], id=f"skill-{i}", description="✓"*300) for i in range(300)]
    page = features.library(api, "/work/fixture", 0)
    assert len(code.encode(page)) < code.MAX_REPLY and int(page["next"]) == len(page["items"])


def test_change_agent_and_model_capabilities(fixture):
    api, data, live = fixture
    result = code.process(api, {"op": "agent", "agent": "plan", "sid": SID, "selection": PROMPT["selection"]}, ID)
    assert result["session"]["agent"] == "plan"
    assert code.catalog(api, "/work/fixture", 0)["models"][0]["image"]
    assert code.catalog(api, "/work/fixture", 0)["models"][0]["capacity"] == 200000
    with pytest.raises(code.Stop, match="changed"):
        code.process(api, dict(PROMPT, agent="build"), ID, live)
    assert all(c.args[0] != PATH + "/prompt" for c in api.call.call_args_list)


def packet(value, offset=0, total=None, ref=REF):
    return {"op": "photo", "sid": SID, "upload": ref, "offset": str(offset), "size": str(total or len(value)),
            "data": base64.urlsafe_b64encode(value).decode()}


def test_real_frame_sizes_native_skill_and_jpeg_only_once(fixture):
    api, data, live = fixture
    photo = b"\xff\xd8\xff" + os.urandom(code.MAX_PHOTO - 5) + b"\xff\xd9"
    for start in range(0, len(photo), code.PHOTO_CHUNK):
        part = photo[start:start+code.PHOTO_CHUNK]
        op = packet(part, start, len(photo))
        assert len(code.encode(dict(op, at=1000000000))) < 19900
        assert code.process(api, op, ID, live)["received"] == start + len(part)
    action = dict(PROMPT, text="", skill="computer-use", agent="build", photos=REF)
    reply = code.process(api, action, ID, live)
    assert reply["submitted"] == MID and "watch" in reply
    body = api.call.call_args.args[1]
    assert body["skills"] == [{"id": "computer-use"}] and body["id"] == "msg_"+ID
    assert len(body["files"]) == 1
    prefix, encoded = body["files"][0]["uri"].split(",")
    assert prefix == "data:image/jpeg;base64" and base64.b64decode(encoded) == photo
    with pytest.raises(code.Stop, match="photo"):
        code.process(api, action, ID, live)
    assert sum(1 for item in api.call.call_args_list if item.args[0] == PATH + "/prompt") == 1


def test_upload_bound_to_session_device_and_time(fixture, monkeypatch):
    api, data, live = fixture
    t = [2]
    monkeypatch.setattr(code.time, "monotonic", lambda: t[0])
    for changed in ("pair", "expiry"):
        first = packet(b"\xff\xd8\xff", total=6)
        code.process(api, first, ID, live)
        with pytest.raises(code.Stop):
            code.process(api, first, ID, live)
        with pytest.raises(code.Stop):
            code.process(api, packet(b"x", 2, 6), ID, live)
        with pytest.raises(code.Stop):
            live.photos.take(SID, [REF])
        code.process(api, packet(b"x\xff\xd9", 3, 6), ID, live)
        with pytest.raises(code.Stop):
            live.photos.take(SID+"a", [REF])
        if changed == "pair":
            live.photos.bind(b"z"*64)
        else:
            t[0] += 301
            live.photos.expire()
        assert not live.photos.items
        with pytest.raises(code.Stop):
            live.photos.take(SID, [REF])


def test_three_photos_are_ordered_bounded_and_consumed_together(fixture):
    api, data, live = fixture
    tokens = [letter * 32 for letter in "bcde"]
    photos = [b"\xff\xd8\xff" + bytes([i]) + b"\xff\xd9" for i in range(3)]
    for token, photo in zip(tokens, photos):
        code.process(api, packet(photo, ref=token), ID, live)
    with pytest.raises(code.Stop):
        code.process(api, dict(PROMPT, photos=",".join(tokens)), ID, live)
    with pytest.raises(code.Stop):
        code.process(api, dict(PROMPT, photos=",".join(tokens[1:])), ID, live)
    assert set(live.photos.items) == set(tokens[:3])
    code.process(api, dict(PROMPT, photos=",".join(tokens[:3][::-1])), ID, live)
    files = api.call.call_args.args[1]["files"]
    assert [base64.b64decode(f["uri"].split(",")[1]) for f in files] == photos[::-1]
    assert not live.photos.items


def test_cross_session_activity_is_rejected(fixture):
    api, data, live = fixture
    data[PATH+"/message/"+MID] = {"type":"assistant", "id":MID, "sessionID":SID+"x",
                                 "content":[{"type":"reasoning","text":"another session"}]}
    with pytest.raises(code.Stop, match="missing"):
        code.process(api, {"op":"detail", "sid":SID, "mid":MID, "kind":"thinking"}, ID, live)


def test_unsupported_image_or_skill_never_enqueued(fixture):
    api, data, live = fixture
    data["model"][0]["capabilities"]["input"] = ["text"]
    with pytest.raises(code.Stop, match="vision"):
        code.process(api, dict(PROMPT, photos=REF), ID, live)
    with pytest.raises(code.Stop, match="skill"):
        code.process(api, dict(PROMPT, skill="unknown"), ID, live)
    assert all(len(call.args) == 1 for call in api.call.call_args_list)


@pytest.mark.parametrize("bad", [
    dict(PROMPT, photos=REF+","+REF), dict(PROMPT, photos="file:///etc/test"), dict(PROMPT, skill="../bad"),
    dict(PROMPT, files="file:/etc/test"), dict(PROMPT, skills="arbitrary"),
    {"op":"detail", "sid":SID, "kind":"native", "mid":MID},
    {"op":"detail", "sid":SID, "kind":"shell", "mid":"msg_../x"},
    {"op":"agent", "agent":"explore"}, {"op":"library", "path":"/tmp"},
    {"op":"command", "sid":SID, "name":"shell", "text":"false", "selection":PROMPT["selection"]},
    {"op":"command", "sid":SID, "name":"automation", "text":"", "selection":PROMPT["selection"]},
    packet(b"not a photo"), packet(b"\xff\xd8\xff",total=code.MAX_PHOTO+1),
    packet(b"\xff\xd8\xff\x00"), packet(b"x"*(code.PHOTO_CHUNK+1))])
def test_refuse_unavailable_or_malformed_inputs(fixture, bad):
    api, data, live = fixture
    with pytest.raises(code.Stop):
        code.process(api, bad, ID, live)
    assert all(len(call.args) == 1 for call in api.call.call_args_list)


@pytest.mark.parametrize("name", ["init", "review", "compact"])
def test_only_fixed_native_commands(fixture, name):
    api, data, live = fixture
    op = {"op":"command", "name":name, "sid":SID, "selection":PROMPT["selection"], "text":""}
    assert code.process(api, op, ID, live)["accepted"]
    expected = (PATH + "/compact", {"id": "msg_"+ID}) if name == "compact" else (PATH+"/command", {"name":name,"text":""})
    assert api.call.call_args.args == expected
    data["session/active"] = {SID: {}}
    with pytest.raises(code.Stop, match="running"):
        code.process(api, op, ID, live)


def test_usage_has_no_raw_context_and_is_cached(fixture):
    api, data, live = fixture
    path = "experimental/session/" + SID + "/context/usage"
    data[path] = {"sessionID":SID, "estimatedTotal":400, "window":{"limit":1000, "measured":300,
                  "reserve":100,"compactionTrigger":900}, "prompt":"secret", "buckets":[
                  {"id":"skills","tokens":200,"items":["secret"]}, {"id":"secret","tokens":1}]}
    session = code.session_info(ROW)
    result = live.usage.read(api, session, False)
    assert result["used"] == 400 and result["available"] == 600 and result["measured"] == 300
    assert result["compactAt"] == 900 and result["buckets"] == {"skills":200}
    assert "secret" not in json.dumps(result)
    assert result == live.usage.read(api, session, False)
    api.call.assert_called_once_with(path, query={"topItems":"1", "includeText":"false"})
    data[path]["estimatedTotal"] = 1200
    assert live.usage.read(api, session, True)["available"] == 0
    del data[path]
    assert live.usage.read(api, session, False) == {}


def test_details_are_explicit_scoped_bounded_and_redacted(fixture):
    api, data, live = fixture
    row = {"type":"assistant", "id":MID, "tokens":{"reasoning":123}, "content":[
        {"type":"reasoning","text":"Checking a local window","native":{"text":"secret"},
         "time":{"created":100,"completed":400}},
        {"type":"tool","name":"shell","state":{"status":"completed","input":{"command":"echo hello","env":"secret"},
         "content":[{"type":"text","text":"hello\nAPI_KEY=secret\n" + "✓"*9000},
                    {"type":"file","data":"secret"}],"metadata":"secret"}},
        {"type":"tool","name":"read","state":{"input":"secret"}}]}
    data[PATH+"/message/"+MID] = row
    normal = list(code.messages([row]))[0]
    assert not any(s in str(normal) for s in ("secret","hello","Checking"))
    assert normal["activity"]["thinking"] == {"status":"done","ms":300,"count":1,"tokens":123}
    args = {"op":"detail","sid":SID,"mid":MID,"kind":"thinking"}
    assert code.process(api, args, ID, live)["text"] == "Checking a local window"
    shell = code.process(api, dict(args,kind="shell"), ID, live)
    assert shell["text"].startswith("$ echo hello\nhello")
    assert "secret" not in str(shell) and "[redacted]" in shell["text"] and len(code.encode(shell)) < 37000
    row["id"] = "msg_other"
    with pytest.raises(code.Stop):
        code.process(api, args, ID, live)


def test_live_activity_isolated_until_expanded(fixture):
    api, data, live = fixture
    live.sid = SID
    def feed(kind, stamp, **fields):
        d = {"sessionID":SID,"assistantMessageID":MID,"ordinal":0,**fields}
        live.consume({"type":"session."+kind,"created":stamp,"data":d})
    feed("reasoning.started",100)
    feed("reasoning.delta",145,delta="Checking…")
    feed("reasoning.delta",146,delta="secret",sessionID=SID+"a")
    feed("tool.input.started",150,id="call",name="shell")
    feed("tool.called",170,id="call",input={"command":"echo hello"})
    state = {"running":True,"messages":[]}
    live.merge(SID,state)
    assert not any(s in str(state) for s in ("hello","Checking","secret"))
    assert state["messages"][0]["activity"]["shell"]["status"]=="running"
    assert live.detail(api,SID,MID,"thinking")["text"] == "Checking…"
    feed("reasoning.ended",200,text="Checked.")
    feed("tool.success",230,id="call",content=[{"type":"text","text":"hello"}])
    assert live.detail(api,SID,MID,"shell")["text"]=="$ echo hello\nhello"
    assert live.detail(api,SID,MID,"thinking")["stats"]["ms"]==100
    live.clear()
    assert not live.steps.parts


def test_desktop_review_shows_safe_target_and_no_text_or_arbitrary_metadata(fixture):
    api, data, _ = fixture
    request = {"id":"per_desktop01", "sessionID":SID, "action":"computer_use_get_app_state",
               "resources":["*"], "metadata":{"input":{"pid":12345, "include_screenshot":False,
               "text":"sensitive text", "title":"private title", "window_id":7}, "name":"private name"}}
    data[PATH+"/permission"] = [request]
    review = code.pending_permission(api, PATH, SID)
    assert "Process  12345" in review["message"] and "Window  7" in review["message"]
    assert "without a screenshot" in review["message"]
    assert "private" not in str(review) and "sensitive" not in str(review)
    request["action"] = "computer_use_type_text"
    review = code.pending_permission(api, PATH, SID)
    assert "14 characters" in review["message"] and "sensitive" not in str(review)
    request["action"] = "computer_use_screenshot"
    request["metadata"] = {"input":{"full_screen":True}}
    assert "full screen" in code.pending_permission(api, PATH, SID)["message"]
    request["action"] = "computer_use_setup_accessibility"
    assert code.pending_permission(api, PATH, SID) == {"desktop": True}
    with pytest.raises(code.Stop, match="changed"):
        code.process(api, {"op":"decision", "sid":SID,"permission":request["id"], "decision":"once"}, ID)


def test_installer_preserves_config_and_asks_before_control(tmp_path):
    root = tmp_path/"opencode"
    root.mkdir()
    config = root/"opencode.jsonc"
    original = {"mcp":{"servers":{"other":{"type":"local","command":["other"]}}},"providers":{"keep":1}}
    config.write_text(json.dumps(original))
    for _ in range(2):
        desktop.install(root, Path("/bin/true"))
    result = json.loads(config.read_bytes())
    assert result["providers"] == original["providers"]
    assert result["mcp"]["servers"]["other"] == original["mcp"]["servers"]["other"]
    assert result["permissions"] == desktop.RULES
    assert (root/"skills/computer-use/SKILL.md").is_file()
    assert len(list((root/"backups").glob("*.json"))) == 1
    assert os.stat(config).st_mode & 0o777 == 0o600
    with pytest.raises(ValueError):
        desktop.configure({"permissions":[{"action":"*","effect":"deny"}]}, Path("/bin/true"))
