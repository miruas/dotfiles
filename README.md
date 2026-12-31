# Hyprland + Dank rice

My Hyprland setup with Dux Shell (DMS), an animated theme gallery and matching wallpapers.

## Showcase

https://github.com/user-attachments/assets/2151c0fd-abd3-4091-ad43-17cc03ee7bbd

## Features

- Twelve color themes, switched from the native Dank Island gallery.
- Separate still and live wallpaper links for each theme.
- Adaptive RAM and NVIDIA VRAM wallpaper caching.
- Small gaps, flat mouse acceleration and focus follows the pointer.
- Floating settings and media windows; screenshots copy to the clipboard and open in Satty.
- Optional cooling and CPU/GPU profiles in Control Center.

## OpenCode Link

I built an Android companion for this rice. I can start a chat on my phone, tap the monitor icon and pick up the same OpenCode session in Konsole. Hyprland brings the window forward, and the bridge checks the DMS lock before each request.

[![OpenCode Link on my phone. The Applications shortcut opens above a blank chat, the Skills menu lists Computer Use, and Context shows token usage.](https://github.com/miruas/dotfiles/releases/download/opencode-link-v1.2/opencode-link-preview.webp)](https://github.com/miruas/dotfiles/releases/download/opencode-link-v1.2/opencode-link-demo.mp4)

[12-second demo (MP4)](https://github.com/miruas/dotfiles/releases/download/opencode-link-v1.2/opencode-link-demo.mp4) · [Android source](optional/opencode-link/android/src/main) · [Connection diagram](optional/opencode-link/README.md#connection-diagram) · [Desktop bridge](optional/opencode-link/desktop) · [Build the APK](optional/opencode-link/README.md#build-the-apk)

## Setup

**Hyprland 0.56.2 (Lua) · DMS 2.2.1 · Quickshell 0.3.2**

[Install instructions and dependencies](docs/INSTALL.md)

```sh
# Preview the configuration in a staging directory.
python3 install.py --stage ./staged-home

# Install with backups, using a fresh staging directory.
python3 install.py --stage ./staged-home-install --apply
```

## Configuration

[Shortcuts](docs/SHORTCUTS.md) · [Themes and wallpapers](docs/WALLPAPERS.md) · [Media](docs/MEDIA.md) · [Hardware profiles](docs/PROFILE-MANAGER.md) · [OpenCode Link](optional/opencode-link) · [Troubleshooting](docs/TROUBLESHOOTING.md)

[Upstream projects and licenses](docs/UPSTREAM.md)

---

made by miruas with ❤️
