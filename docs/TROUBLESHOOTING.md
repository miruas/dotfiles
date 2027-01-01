# Troubleshooting

## Blank session or the wrong shell

From a working session or TTY, check the desktop version and the unit that actually started.

```sh
Hyprland --verify-config --config "$HOME/.config/hypr/hyprland.lua"
dms version
systemctl --user cat dank-hyprland.service
systemctl --user status dank-hyprland.service
journalctl --user -u dank-hyprland.service -b -n 50
```

The [default export](INSTALL.md) pairs Dux Shell 2.1.2 with the First Light interface in `~/.local/share/dms-custom-ui/1.6.2-first-light`. The `--shell dux` variant uses 2.2.1 for both parts. Check that the effective `DMS_SHELL_DIR` points to the version you installed. A later systemd drop-in can override the staged value. After reviewing the drop-ins, run `systemctl --user daemon-reload` and return to Hyprland at the next login.

If the journal shows an unavailable `libdux-qt-runtime.so.0` or `libdux-qt-base.so.0`, check the runtime libraries for your installed core. Run `systemctl --user reset-failed dank-hyprland.service` after fixing the package. Keep just one instance of the shell in the graphical session. Review logs for personal information before sharing.

## Theme colors look stale

Run `command -v plasma-apply-colorscheme`, check that DMS is generating Alacritty and KDE colors and verify that `~/.config/theme-manager/selected` names a preset. After a successful theme switch, First Light reads its clock, date and focus colors from `~/.local/share/first-light-login/palette.json`. To refresh just those colors, run the following as the desktop user.

```sh
python3 -I "$HOME/.local/share/first-light-login/palette.py"
```

The First Light lock background is dark until you select an image in DMS. See [Themes and wallpapers](WALLPAPERS.md) for live scenes and the separate lock screen setting.

## Apps open on another screen

Check `hyprctl monitors` and `hyprctl workspaces`. Verify the [output names](DISPLAYS.md), then confirm DMS uses `~/.config/hypr/launch-app.sh` as its launch prefix. Leave the adjacent Python launcher executable. The launch rule requests the original workspace. Applications that reuse a process can use the fallback window watcher.

## Monitor stays dark

Reconnect the monitor, run `~/.local/bin/screen-active on` from the graphical session and check `systemctl --user status screen-active-hyprland.service`. Inspect the physical outputs before removing a virtual output. It may still contain the active workspace.

## Screenshot or clipboard shortcut fails

Check Satty, wl-clipboard, the portal services and [the active bindings](SHORTCUTS.md). The screenshot script copies the original region immediately. Saving the edited image in Satty is a separate action. For clipboard persistence, check that `wl-clip-persist` supports `--disable-timestamps` and that its user unit is running.

## Wallpaper takes time to appear

Verify the patched engine, its libraries, the plugin settings and your scene paths. First Light loads each requested scene on demand. Inactive cache services are expected on this setup. If you opted into caching on Dux 2.2.1, inspect the cache service logs and the state in `~/.local/state/theme-manager/`.
