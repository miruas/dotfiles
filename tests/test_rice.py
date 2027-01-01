"""Offline checks for desktop templates and behavior. No active session is needed."""
import importlib.util
from importlib.machinery import SourceFileLoader
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch

REPO = Path(__file__).resolve().parents[1]
HOME = REPO / "home"


def load(path):
    loader = SourceFileLoader(path.stem, str(path))
    module = importlib.util.module_from_spec(importlib.util.spec_from_loader(loader.name, loader))
    loader.exec_module(module)
    return module


class Templates(unittest.TestCase):
    def test_template_links_are_distinct_from_personal_paths(self):
        validator = load(REPO / "scripts/validate.py")
        path = REPO / "docs/test.md"
        relative = "../" + "home/.config/hypr/keybinds.lua"
        good = f"[bindings]({relative})"
        check = validator.has_private_data
        self.assertFalse(check(path, good))
        self.assertTrue(check(path, good + " /" + "home/fixture/Downloads"))
        self.assertTrue(check(path, good.replace("../", "/")))
        self.assertTrue(check(path, good.replace("keybinds", "does-not-exist")))
        self.assertTrue(check(path, good.replace(".config", "somebody")))
        self.assertTrue(check(path.with_suffix(".py"), good))

    def test_lock_palette_follows_all_presets(self):
        palette = load(HOME / ".local/share/first-light-login/palette.py")
        folder = HOME / ".config/theme-manager"
        presets = json.loads((folder / "presets.json").read_text())
        self.assertEqual(len({p["id"] for p in presets}), 12)
        for item in presets:
            with self.subTest(theme=item["id"]):
                colors = palette.read_preset(folder, item["id"])
                self.assertEqual(colors["light"], item["light"])
                self.assertGreaterEqual(palette.contrast(colors["firstLightClock"], "#494d52"), 3.5)
                self.assertGreaterEqual(palette.contrast(colors["firstLightDate"], "#494d52"), 5)
                self.assertGreaterEqual(palette.contrast(colors["firstLightFocus"], colors["surfaceContainer"]), 4.5)
        with self.assertRaises(ValueError):
            palette.read_preset(folder, "../other")

    def test_overlay_is_portable(self):
        setup = load(REPO / "install.py")
        with tempfile.TemporaryDirectory() as d:
            stage = Path(d)
            for name in ["1.6.2-first-light", "2.2.1"]:
                setup.overlay(HOME, stage, Path("/example"), name)
                drop_in = stage / ".config/systemd/user/dank-hyprland.service.d/10-custom-ui.conf"
                self.assertIn("%h/.local/share/dms-custom-ui/" + name, drop_in.read_text())
                settings = json.loads((stage / ".config/dms/settings.json").read_text())
                self.assertEqual(settings["launchPrefix"], "/example/.config/hypr/launch-app.sh")
                self.assertTrue(os.access(stage / ".local/bin/screen-active", os.X_OK))
                self.assertFalse(list(stage.rglob("*.pyc")))
                self.assertTrue(all("@HOME@" not in p.read_text() for p in stage.rglob("*") if p.is_file()))

    def test_git_applies_patch_inside_default_staging_directory(self):
        setup = load(REPO / "install.py")
        with tempfile.TemporaryDirectory() as d:
            repo = Path(d)
            subprocess.run(["git", "init", "-q", str(repo)], check=True)
            setup.ROOT = repo
            (repo / "patches").mkdir()
            (repo / "patches/sample.patch").write_text(
                "--- a/theme.qml\n+++ b/theme.qml\n@@ -1 +1 @@\n-stock\n+@HOME@/custom\n")
            for location in (".local/share/dms-custom-ui/1.6.2-first-light", ".config/dms/plugins/example"):
                target = repo / "staged-home" / location
                target.mkdir(parents=True)
                file = target / "theme.qml"
                file.write_text("stock\n")
                with self.assertRaises(SystemExit):
                    setup.render_paths(target, ["theme.qml"], "/example")
                setup.patch(target, "sample.patch")
                setup.render_paths(target, ["theme.qml"], "/example")
                self.assertEqual(file.read_text(), "/example/custom\n")

    def test_profile_card_is_opt_in(self):
        setup = load(REPO / "install.py")
        for variant in ["first-light", "dms"]:
            with tempfile.TemporaryDirectory() as d:
                stage = Path(d)
                source = REPO / "overlays" / variant
                card = stage / "Modules/ControlCenter/ProfileManagerCard.qml"
                setup.overlay(source, stage, stage, variant, profile_ui=False)
                self.assertFalse(card.exists())
                setup.overlay(source, stage, stage, variant, profile_ui=True)
                self.assertIn("gpu_warning", card.read_text())

    @unittest.skipUnless(shutil.which("lua"), "Lua interpreter unavailable")
    def test_workspace_routing(self):
        subprocess.run(["lua", "tests/workspaces.lua"], cwd=REPO, check=True)


class ProfileCard(unittest.TestCase):
    def test_gpu_sensor_outage_does_not_abort_snapshot(self):
        # Load definitions with an in-memory configuration, without touching system services.
        with patch.dict("sys.modules", {"yaml": Mock()}), \
             patch.object(Path, "read_text", return_value='{"board_uid":"fixture"}'):
            profiles = load(REPO / "optional/profile-manager/manager.py")
        with patch.object(profiles, "run") as query:
            query.return_value = "42, 222, 123, 101, 25, 3"
            metrics, warning = profiles.gpu_telemetry()
            self.assertEqual(metrics[0], "42")
            self.assertIsNone(warning)
            for invalid in ("", "0, 1", "1, 2, 3, 4, 5, 6\n1, 2, 3, 4, 5, 6"):
                query.return_value = invalid
                self.assertEqual(profiles.gpu_telemetry()[0], [None] * 6)
            for failure in (FileNotFoundError(), RuntimeError("Driver/library version mismatch"),
                            subprocess.TimeoutExpired("sensor", 1)):
                query.side_effect = failure
                metrics, warning = profiles.gpu_telemetry()
                self.assertTrue(warning)
                self.assertEqual(metrics, [None] * 6)


class Launcher(unittest.TestCase):
    def setUp(self):
        self.launcher = load(HOME / ".config/hypr/launch-app.py")

    def test_flatpak_uses_inherited_file_descriptor(self):
        cmd = ["flatpak", "run", "org.example.Test"]
        with patch.dict(os.environ, {"HL_EXEC_RULE_TOKEN": "fixture"}, clear=True):
            with patch.object(os, "execvp") as execute:
                self.launcher.run_flatpak(cmd)
        argv = execute.call_args.args[1]
        self.assertNotIn("fixture", " ".join(argv))
        fd = int(argv[2].split("=")[1])
        with os.fdopen(fd, "rb") as stream:
            self.assertEqual(stream.read(), b"HL_EXEC_RULE_TOKEN=fixture\0")

    def test_claim_once_per_new_window(self):
        with tempfile.TemporaryDirectory() as d, patch.dict(os.environ, {"XDG_RUNTIME_DIR": d}):
            window = {"address": "0x1", "pid": 42}
            self.assertTrue(self.launcher.claim_window(window))
            self.assertFalse(self.launcher.claim_window(window))
            self.assertTrue(self.launcher.claim_window(dict(window, pid=43)))

    def test_launch_stays_on_original_workspace(self):
        launch = self.launcher
        with patch.dict(os.environ, {"HYPRLAND_INSTANCE_SIGNATURE": "fixture"}), \
             patch.object(launch, "start_watcher") as watch, \
             patch.object(launch.subprocess, "check_output", return_value=b'{"id":104,"name":"4"}'), \
             patch.object(launch.subprocess, "run") as run, \
             patch.object(launch.sys, "argv", ["launcher", "viewer", "film ]=] one.mp4"]):
            launch.main()
        watch.assert_called_once()
        command = run.call_args.args[0]
        self.assertEqual(command[:2], ["hyprctl", "dispatch"])
        self.assertIn("[workspace 104 silent]", command[2])
        self.assertIn("[==[", command[2])
        self.assertIn("'film ]=] one.mp4'", command[2])


class Screens(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        with patch.dict(os.environ, XDG_RUNTIME_DIR=tmp.name, HYPRLAND_INSTANCE_SIGNATURE="test"):
            self.display = load(HOME / ".local/bin/screen-active")
        self.display.sync_panel = Mock(return_value=False)
        self.display.ctl = Mock(return_value="ok")
        self.display.dsp = Mock()
        self.display.query = Mock()
        self.main = dict(name="DP-1", width=1920, height=1080, scale=1, x=0, y=0,
                         refreshRate=165, activeWorkspace={"id": 4}, focused=True, dpmsStatus=True)
        self.second = dict(self.main, name="SECOND_SCREEN", focused=False, activeWorkspace={"id": 101})
        self.virtual = dict(self.main, name="SCREEN_ACTIVE_MAIN", x=2020, focused=False)

    def test_no_outputs_and_reconnect(self):
        display = self.display
        display.query.return_value = []
        display.action("poll")
        display.ctl.assert_not_called()
        display.dsp.assert_not_called()
        state = {"off": True, "virtual": self.virtual["name"]}
        with self.assertRaises(RuntimeError):
            display.on(state)
        self.assertTrue(state["off"])
        self.assertEqual(state["virtual"], self.virtual["name"])

    def test_power_cycle_preserves_secondary_and_focus(self):
        display = self.display
        outputs = [self.main, self.second]
        workspaces = [{"id": 4, "monitor": "DP-1"}, {"id": 101, "monitor": "SECOND_SCREEN"}]
        replies = {"monitors": outputs, "workspaces": workspaces, "clients": [{"address":"0x1"}],
                   "activewindow": {"address":"0x1"}, "cursorpos": {"x":42, "y":21}}
        display.query.side_effect = replies.__getitem__

        def control(*args):
            if args[:2] == ("output", "create"):
                outputs.append(self.virtual)
            if args[:2] == ("output", "remove"):
                outputs.remove(self.virtual)
            return "ok"

        display.ctl.side_effect = control
        state = display.load()
        display.off(state)
        self.assertTrue(state["off"])
        display.dsp.assert_any_call("workspace.move", workspace=4, monitor="SCREEN_ACTIVE_MAIN")
        display.dsp.assert_any_call("dpms", action="off", monitor="DP-1")
        workspaces[0]["monitor"] = "SCREEN_ACTIVE_MAIN"
        display.on(state)
        self.assertFalse(state["off"])
        self.assertEqual(outputs, [self.main, self.second])
        display.dsp.assert_any_call("workspace.move", workspace=4, monitor="DP-1")
        display.dsp.assert_any_call("focus", window="address:0x1")
        for call in display.dsp.call_args_list:
            self.assertNotEqual(call.kwargs.get("workspace"), 101)
            self.assertNotEqual(call.kwargs.get("monitor"), "SECOND_SCREEN")


if __name__ == "__main__":
    unittest.main()
