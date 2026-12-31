"""No desktop, network access, configuration or device is required."""
import io
import json
import subprocess
from types import SimpleNamespace
from unittest.mock import Mock

import pytest

from desktop import feed


FRAME = {"request": "a" * 32, "box": "A" * 72}
SEAT = ("User=1000\nSeat=seat0\nClass=user\nActive=yes\nRemote=no\n"
        "State=active\nType=wayland\nLockedHint=no")
DMS = dict.fromkeys(("sessionLockSecure", "sessionLockLocked", "shouldLock", "pendingLock",
                     "loginctlLocked"), False)


@pytest.fixture(autouse=True)
def local_only(monkeypatch):
    def forbidden(*args, **kwargs):
        pytest.fail("Attempted to call the live desktop")
    monkeypatch.setattr(feed, "_desktop_command", forbidden)
    monkeypatch.setattr(feed, "CODE_PIPE", Mock())


def state(monkeypatch, session=SEAT, locks=DMS):
    command = Mock(side_effect=["session3", session, json.dumps(locks)])
    monkeypatch.setattr(feed, "_desktop_command", command)
    return feed._desktop_state(SimpleNamespace(pw_uid=1000), {})


def test_session_matches_desktop_and_lock_is_clear(monkeypatch):
    assert state(monkeypatch) == "ready"
    assert state(monkeypatch, locks={}) == "locked"
    assert state(monkeypatch, locks=None) == "locked"
    for condition in DMS:
        assert state(monkeypatch, locks={**DMS, condition: True}) == "locked"


@pytest.mark.parametrize("change", [
    ("Remote=no", "Remote=yes"), ("User=1000", "User=1001"), ("Seat=seat0", "Seat=seat1"),
    ("Type=wayland", "Type=x11"), ("Active=yes", "Active=no"), ("Class=user", "Class=greeter"),
    ("LockedHint=no", "LockedHint=yes"), ("LockedHint=no", ""),
])
def test_reject_wrong_or_locked_session(monkeypatch, change):
    assert state(monkeypatch, SEAT.replace(*change)) != "ready"


def test_lost_desktop_state_closes_the_pipe(monkeypatch):
    monkeypatch.setattr(feed.os, "getuid", lambda: 1000)
    monkeypatch.setattr(feed.os, "geteuid", lambda: 1000)
    monkeypatch.setattr(feed.pwd, "getpwuid", lambda uid: SimpleNamespace(
        pw_name="fixture", pw_dir="/work/fixture", pw_uid=uid))
    monkeypatch.setattr(feed, "_desktop_command", Mock(side_effect=subprocess.TimeoutExpired("fixture", 1)))
    assert feed.exchange(FRAME) == {"ok": False, "code": "no_session"}
    feed.CODE_PIPE.close.assert_called_once()
    feed.CODE_PIPE.exchange.assert_not_called()


def test_transport_only_accepts_complete_bounded_messages(monkeypatch):
    exchange = Mock(return_value={"ok": True, "box": "example"})
    monkeypatch.setattr(feed, "exchange", exchange)
    valid = json.dumps(FRAME).encode("ascii") + b"\n"
    replies = io.BytesIO()
    feed.serve(io.BytesIO(b'bad json\n' + valid + b"x" * 28001 + b"\n" + valid), replies)
    assert [json.loads(r) for r in replies.getvalue().splitlines()] == [
        {"ok": False, "code": "invalid"}, {"ok": True, "box": "example"}
    ]
    exchange.assert_called_once_with(FRAME)
    feed.CODE_PIPE.close.assert_called_once()
    feed.serve(io.BytesIO(valid[:-1]), replies)
    assert exchange.call_count == 1


def test_rejects_unsealed_fields():
    for invalid in (dict(FRAME, path="fixture"), {"op": "prompt"}, dict(FRAME, box="!?" * 30)):
        assert feed.exchange(invalid) == {"ok": False, "code": "invalid"}
    feed.CODE_PIPE.exchange.assert_not_called()
