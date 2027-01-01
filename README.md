# Arch Linux · Hyprland + Dank

My Hyprland rice for Arch Linux. I use Dank Island to switch between twelve themes. Each one has its own still image and live scene, and the First Light lock screen picks up the same colors.

## Showcase

https://github.com/user-attachments/assets/2151c0fd-abd3-4091-ad43-17cc03ee7bbd

## Features

- **Super + Alt + T** opens the animated [theme gallery](docs/WALLPAPERS.md). Live scenes load on demand.
- **Super + 1–9** and **Super + 0** switch between ten workspaces on each configured screen. Apps open where I launched them, even if I switch away.
- **Super + Ctrl + Shift + S** puts the monitors to sleep while a virtual output keeps the desktop rendering.
- **Super + B** opens Control Center with an optional [cooling and performance card](docs/PROFILE-MANAGER.md).
- **Print** copies a region to the clipboard and opens it in Satty. I use [Layer](https://github.com/miruas/layer-recorder) for recordings.
- Alacritty follows the selected theme. Fastfetch uses the Arch logo, and GTK apps use Noto Sans with Breeze icons and cursors.
- Hyprland uses small gaps, flat pointer acceleration and variable refresh rate.

## OpenCode Link

I built an Android companion for this rice. I can start a chat on my phone, tap the monitor icon and pick up the same OpenCode session in Konsole. Hyprland brings the window forward, and the bridge checks the DMS lock before each request.

[![OpenCode Link on my phone. The Applications shortcut opens above a blank chat, the Skills menu lists Computer Use, and Context shows token usage.](https://github.com/miruas/dotfiles/releases/download/opencode-link-v1.2/opencode-link-preview.webp)](https://github.com/miruas/dotfiles/releases/download/opencode-link-v1.2/opencode-link-demo.mp4)

[12-second demo (MP4)](https://github.com/miruas/dotfiles/releases/download/opencode-link-v1.2/opencode-link-demo.mp4) · [Android source](optional/opencode-link/android/src/main) · [Connection diagram](optional/opencode-link/README.md#connection-diagram) · [Desktop bridge](optional/opencode-link/desktop) · [Build the APK](optional/opencode-link/README.md#build-the-apk)

## Setup

My current session uses **Hyprland 0.57.2** with Lua, **Dux Shell 2.1.2** and **Quickshell 0.3.2**. First Light is my custom interface based on the 1.6.2 QML tree. The installer also supports the 2.2.1 interface with `--shell dux`.

Read the [Arch Linux setup guide](docs/INSTALL.md) before applying the files. The preview runs without restarting the desktop.

```sh
# Preview the configuration in a staging directory.
python3 install.py --stage ./staged-home

# Install with backups, using a fresh staging directory.
python3 install.py --stage ./staged-home-install --apply
```

## Configuration

[Shortcuts](docs/SHORTCUTS.md) · [Displays and workspaces](docs/DISPLAYS.md) · [Themes and wallpapers](docs/WALLPAPERS.md) · [Media](docs/MEDIA.md) · [Hardware profiles](docs/PROFILE-MANAGER.md) · [OpenCode Link](optional/opencode-link) · [Troubleshooting](docs/TROUBLESHOOTING.md)

[Upstream projects and licenses](docs/UPSTREAM.md)

---

made by miruas with ❤️
