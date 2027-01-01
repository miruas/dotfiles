# Arch Linux setup

I run Hyprland 0.57.2 with the Lua configuration, Dux Shell 2.1.2 and Quickshell 0.3.2. The DMS executable and the QML it loads have independent versions. My current session uses the **First Light** interface. Choose the matching files for your setup.

| Installer option | DMS core | QML base | Desktop |
| --- | --- | --- | --- |
| `--shell first-light` (default) | 2.1.2 | 1.6.2 | First Light lock screen, per-output wheel handling, on-demand wallpapers |
| `--shell dux` | 2.2.1 | 2.2.1 | Alternate Dux interface with adaptive wallpaper prewarming |

Both variants install the same Hyprland configuration, user services and palettes. The installer fetches [pinned interface sources](UPSTREAM.md) and the wallpaper plugin. Install the matching core, its runtime dependencies and the rest of the desktop separately. Local package versions can drift on a rolling system.

## Dependencies

| Component | What I use |
| --- | --- |
| Session | Hyprland with Lua support, uwsm, systemd user services, D-Bus, DMS (`dux-shell`) and Quickshell |
| Portal and files | `xdg-desktop-portal-hyprland`, `xdg-desktop-portal-gtk`, Dolphin, udiskie and UDisks2 |
| Theme tools | Python 3.11+, PyGObject, GTK 4, Git, the DMS theme generator and `plasma-apply-colorscheme` from `plasma-workspace` |
| Terminal and capture | Alacritty, wl-clipboard and Satty. Fastfetch is optional. |
| Fonts and icons | Noto Sans, Noto Sans Mono, DejaVu Sans, Breeze icons and the Breeze cursor |
| Status and controls | PipeWire, WirePlumber, NetworkManager and BlueZ |

I use an English session with `en_US.UTF-8` and a US keyboard. Check `locale -a` and change the locale and `kb_layout` in the templates if needed. Enable the audio, network and Bluetooth services you use. The launcher completes KWallet startup only when an existing session supplies the socket and helper.

Optional tools include [Layer](https://github.com/miruas/layer-recorder), GPU Screen Recorder UI, `wl-clip-persist` with `--disable-timestamps` support and the [media tools](MEDIA.md). Session startup skips the recorder and clipboard services when their executables are missing. Clipboard persistence keeps the current selection available after the source app exits. Leave it off if you prefer selections to disappear with the source app.

## Preview the files

From the checkout, use an empty directory for each preview. No desktop session is needed to stage files.

```sh
python3 scripts/validate.py
python3 -B -m unittest discover -s tests -v
python3 install.py --stage ./staged-home
```

Use `--shell dux` for the alternate interface. Add `--profile-ui` only when configuring the [optional hardware bridge](PROFILE-MANAGER.md). Use the same options for the preview and installation. A different target home can be rendered with `--home`. Use a standard absolute home path without spaces or quote characters.

Review these files before installing.

- `.config/hypr/` contains the [shortcuts](SHORTCUTS.md), [monitor rules](DISPLAYS.md), launcher and session startup.
- `.config/dms/`, `.config/theme-manager/` and `.local/share/dms-custom-ui/` hold preferences, themes and the patched QML. The First Light patch sends its legacy settings and state paths to `dms`. It leaves any existing legacy directories alone.
- `.config/systemd/user/` holds the service units. Check `systemctl --user cat dank-hyprland.service` for older overrides, especially `10-ui-logo.conf` or `20-first-light-lock.conf`. Keep one effective `DMS_SHELL_DIR`.
- `.config/gtk-3.0/`, `.config/gtk-4.0/`, `.config/alacritty/`, `.config/fastfetch/` and `.config/xdg-desktop-portal/` also affect applications outside Hyprland. Review them if you share a home directory with another desktop.

Keep the rendered tree private. It contains the local home path. The default source cache lives at `~/.cache/dotfiles-sources`. If a cached checkout has local changes or extra files, pass a fresh directory with `--cache` to preserve those edits. Patches apply only to the staged copies.

## Install

Keep a working session or TTY available. The command below re-stages the default variant, backs up each existing managed file and copies the new files into your home. It leaves unmanaged files alone and does not restart the compositor.

```sh
python3 install.py --stage ./staged-home-install --apply
systemctl --user daemon-reload
```

Log out and select the Hyprland session, preferably the uwsm entry. If you use a direct session, the startup script imports the environment into the user manager. Then check `hyprctl configerrors` and `systemctl --user status dank-hyprland.service`.

Open **Super + Alt + T** to choose a palette. Set a lock screen image in DMS and configure your own [wallpaper links](WALLPAPERS.md). The initial profile uses a plain dark lock screen, empty wallpaper links and a disabled live plugin. The installer leaves the system greeter, authentication settings, hardware services and wallpaper cache services alone.

## OpenCode Link

[OpenCode Link](../optional/opencode-link/README.md) is my Android companion for a shared OpenCode session in Konsole. The desktop installer leaves the phone, OpenCode settings and pairing untouched. You can [build the APK](../optional/opencode-link/README.md#build-the-apk) and run its offline checks independently. Live chat also needs a matching Android host and an authenticated link to the desktop.

## Restore previous files

Exit Hyprland before restoring. Find the backup directory printed during installation under `~/.local/state/dotfiles/backups/`. Each backup contains the files or symlinks that were replaced. Restore the affected paths, remove any newly installed files you no longer want and reload the user manager with `systemctl --user daemon-reload`. Disable any cache services you explicitly enabled if you are removing their scripts. See [Troubleshooting](TROUBLESHOOTING.md) for session checks.
