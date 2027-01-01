# Shortcuts

[keybinds.lua](../home/.config/hypr/keybinds.lua) defines the main bindings. [optional-apps.lua](../home/.config/hypr/optional-apps.lua) adds application shortcuts. The generated `dms/binds.lua` remains an unloaded reference.

| Keys | Action |
| --- | --- |
| Super + Enter / T | Alacritty |
| Super + E | Dolphin |
| Super + Space | App launcher with settings, clipboard, power and QR shortcuts |
| Super + V | Clipboard |
| Super + B | Control Center |
| Super + N | Notifications |
| Super + comma | DMS settings |
| Super + X | Power menu |
| Super + L | Lock |
| Super + Shift + / | Shortcut help |
| Super + Shift + E | Log out |
| Print / Super + Shift + S | Select screenshot region, copy, edit |
| Super + Print | Full screenshot, copy, edit |
| Super + Q | Close focused window |
| Super + F | Fullscreen toggle |
| Super + Shift + F | Maximized toggle |
| Super + Shift + Space | Floating toggle |
| Super + J | Toggle split |
| Super + arrows | Focus neighboring window |
| Super + Shift + arrows | Move window |
| Super + 1–9 / 0 | Workspace 1–9 / 10 |
| Super + Shift + 1–9 / 0 | Send the window to a workspace on the focused screen without following it |
| Super + left drag | Move window |
| Super + right drag | Resize window |
| Super + W | Live wallpaper picker |
| Super + Shift + W | Live wallpaper on/off |
| Super + Alt + W | Still wallpaper browser |
| Super + Alt + T | Theme gallery toggle |
| Super + Ctrl + Shift + S | [Toggle display power](DISPLAYS.md) while keeping the workspace rendering |
| Super + Shift + C | Toggle the Codex special workspace |
| Audio and media keys | Volume, mute, microphone and playback |

The launcher uses `?` for settings, `cb` for clipboard search, `pw` for power and `qrg` for a QR code. The pointer focuses the window underneath it. Super + Q closes that window. Settings, Satty, gThumb and supported video players open floating. The rules keep Genshin Impact and Honkai: Star Rail rendering on inactive workspaces.

## Optional applications

| Keys | Action | Local executable |
| --- | --- | --- |
| Super + Alt + Z | Open the floating [Layer editor](https://github.com/miruas/layer-recorder) | `~/.local/bin/layer` |
| F8 | Toggle the F8 profile in OmniClicker | `/usr/bin/omniclicker` |
| Super + Alt + L | Toggle input for an isolated Sober window | `~/.local/bin/sober-isolated` |

These three bindings are registered when the corresponding file is present at configuration load time. The programs and their profiles are separate installations. The Codex workspace is available independently. No application starts automatically when it is toggled.

## Editing

Edit `~/.config/hypr/keybinds.lua` with any text editor. Edit `hyprland.lua` for input and general behavior, `windowrules.lua` for floating rules, and `dms/outputs.lua` for monitors. DMS can regenerate its own color/layout files. Run `hyprctl reload` after manual changes and check `hyprctl configerrors` if something fails.
