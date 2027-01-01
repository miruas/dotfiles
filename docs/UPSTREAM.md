# Upstream revisions and licensing

| Component | Source | Revision |
| --- | --- | --- |
| First Light QML base | [DankMaterialShell 1.6.2](https://github.com/duxlabs-dev/dux-shell/tree/2db7646fe3ab47fddfdb8723f2da07d61a0d47ac) | 2db7646fe3ab47fddfdb8723f2da07d61a0d47ac |
| Dank QML Common | 1.6.2 submodule | 26396ce432d6c71c3f5367438f96f4a8d667e160 |
| First Light desktop core | [Dux Shell 2.1.2](https://github.com/duxlabs-dev/dux-shell/tree/43255a46ea01e9d0de1fe8ce9897c0d71566b2a8) | Installed separately |
| Alternate Dux interface and core | [Dux Shell 2.2.1](https://github.com/duxlabs-dev/dux-shell/tree/52f8e6d44ec9b71078787df55e31fa548709e003) | 52f8e6d44ec9b71078787df55e31fa548709e003 |
| Dux QML Common | 2.2.1 submodule | e34fbea8972dfa64049ffc4cfd009d94cde0ee9e |
| Dux Qt Runtime | 2.2.1 submodule | f87837a7af6e4307d8e806c6887276d23563dd79 |
| DMS Wallpaper Engine plugin | https://github.com/sgtaziz/dms-wallpaperengine | e96718f5038f54546311a239ef0f6622f15c515a |
| linux-wallpaperengine | https://github.com/Almamu/linux-wallpaperengine | b016d7d1fdcf4e5fd2f9c9fa420a8aaa07fee02d |
| Video Trimmer | https://gitlab.gnome.org/YaLTeR/video-trimmer | 1c75471cc01ac3b58f2995814870ce5074932d3b (v26.03.1) |
| gThumb extension ABI | https://gitlab.gnome.org/GNOME/gthumb | 3.12.12 |

The [First Light patch](../patches/first-light.patch) updates the bar, Island, lock screen and DMS storage paths. [Local QML components](../overlays/first-light) provide the theme gallery and optional profile card. The alternate interface uses [separate overrides](../overlays/dms). The wallpaper plugin gets a [shared patch](../patches/wallpaper-plugin.patch) and an [on-demand patch](../patches/wallpaper-on-demand.patch) for First Light.

[Layer](https://github.com/miruas/layer-recorder) runs separately. The rice supplies window rules and an optional shortcut.

[OpenCode Link](../optional/opencode-link/README.md) includes my Android client, desktop integration and terminal plugin. It uses a separate installation of [OpenCode](https://opencode.ai/) and can use [computer-use-linux](https://github.com/agent-sh/computer-use-linux) for desktop interaction. The repository contains the integration source. Install these external programs separately.

Original custom scripts, documentation and patches in this repository are GPL-3.0-or-later. DMS-derived QML retains its upstream MIT terms; see `licenses/DMS-MIT.txt`. The Linux wallpaper engine and Video Trimmer are GPL projects; their license texts are retained in `licenses/`. The gThumb bridge is source only and uses the GPL-compatible application API.

The pinned third-party wallpaper plugin repository does not provide a standalone license file. Its custom changes are distributed as a patch against the pinned upstream source, with upstream attribution retained; no license grant for the upstream project is inferred. Check the upstream project's terms before redistributing its full source.

No proprietary Steam assets, Workshop scenes, wallpaper artwork, binaries, CEF runtime or distribution packages are included. Builders fetch upstream source and retain its license obligations. Updating a pin requires reviewing and validating the overlays/patches against that new revision.
