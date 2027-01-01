# Displays and workspaces

I use a 1920 × 1080 display at 165 Hz with VRR and an optional portrait output called `SECOND_SCREEN`. The [monitor template](../home/.config/hypr/dms/outputs.lua) starts with the preferred mode on the connected hardware. Check your own names, modes and coordinates with `hyprctl monitors` before setting a refresh rate. The configuration works with a single display.

## Number keys

The [workspace module](../home/.config/hypr/monitor-workspaces.lua) maps the same keys to different workspace IDs according to which output has focus. Super + 0 selects workspace 10. Add Shift to move the current window without following it.

| Output | Labels | Hyprland IDs |
| --- | --- | --- |
| Main display | 1–10 | 1–10 |
| `SECOND_SCREEN` | 1–10 | 101–110 |
| `SCREEN_ACTIVE_MAIN` while the displays sleep | 1–10 | The main display's existing workspaces |

To use a regular second monitor, set `secondary` at the top of the module to its output name. Set `primary` as well if you have more than one possible main display. The compositor handles any additional outputs normally. The module assigns workspaces to existing outputs. Creating a remote second display requires a separate tool.

On the First Light bar, each mouse wheel detent advances one step through the available workspaces on that output. Multiple steps in one event are preserved. Touchpad scrolling keeps its own threshold and cooldown.

## Opening applications

[The launcher](../home/.config/hypr/launch-app.py) captures the workspace before handing the command to uwsm or a systemd user unit. A new window from a running app may reuse its existing process. The launcher watches for that case and claims each matching window once. This is useful when opening a file and immediately switching workspaces. Apps with an unrelated window class can still choose their own destination.

## Turning off the displays

**Super + Ctrl + Shift + S** switches the physical panels off or on. [Screen Active](../home/.local/bin/screen-active) snapshots the visible workspace, focus and pointer, then keeps the main workspaces rendering on a temporary headless output. On wake it moves them back, removes the virtual output and restores focus. The session stays active and applications can still draw frames, so GPU usage can continue.

Use **Super + L** to lock the session before leaving the desk. Display power and session locking are separate actions.

```sh
~/.local/bin/screen-active status
~/.local/bin/screen-active on
```

The watcher starts with the Hyprland session. If you have your own executable at `~/.local/bin/second-screen-panel`, it can receive `on` and `off` for `SECOND_SCREEN`. This optional integration carries no device address or credentials in the rice. If a monitor is disconnected while asleep, reconnect it before requesting `on`.
