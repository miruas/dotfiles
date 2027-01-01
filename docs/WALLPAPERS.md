# Themes and wallpapers

**Super + Alt + T** opens the Dank Island gallery. I use twelve [presets](../home/.config/theme-manager/presets.json), with **Black / White** selected on first launch. A switch updates the shell, window borders, terminal and desktop color scheme. The gallery's **Settings** page has separate links for a still image and a live scene for each theme.

## First Light

The [palette helper](../home/.local/share/first-light-login/palette.py) reads the active preset and writes color values to `~/.local/share/first-light-login/palette.json`. The lock screen watches this file for changes. The clock and date use a contrasting tint on dark backgrounds, including when the desktop palette is light. The focused password field uses an accent picked against the input background.

Choose a **lock screen wallpaper** in DMS if you want an image behind the clock. A dark image with space on the left works best. The flat background also works on its own. The operating system's login screen is managed separately.

## Wallpaper links

1. Put your own still images in `~/Pictures/Wallpapers`. Open the still browser with **Super + Alt + W**.
2. In the gallery settings, choose the theme, assign its images or scenes, then save the links. Enable **Change Wallpaper With Theme** when ready.
3. **Super + W** opens the live picker. **Super + Shift + W** switches live mode on or off.

First Light loads the chosen scene on demand. Each output tracks its active renderer independently. Switching the palette in live mode requests the linked scene directly, without a still image in between. In still mode it uses the linked image. A new scene may take time to render. Inactive GPU scenes are not prewarmed in this variant.

### Live engine

Install Steam Wallpaper Engine, subscribe to supported scenes and build the patched Linux renderer with [build-wallpaper-engine.sh](../build-wallpaper-engine.sh). It needs a C++20 compiler, CMake, Ninja or Make, Wayland development tools, OpenGL, GLEW, GLUT, SDL2, MPV, FFmpeg, PulseAudio, D-Bus, FreeType, LZ4 and zlib. The builder fetches upstream submodules and a large CEF runtime. The default is four build jobs.

```sh
./build-wallpaper-engine.sh
```

Enable the Linux Wallpaper Engine plugin in DMS after the build. The installer ships empty links and a disabled plugin. It leaves your artwork, Workshop subscriptions and scene files on your machine.

## Optional caches

My current desktop runs without the cache daemons. For the **alternate Dux interface**, the optional RAM and NVIDIA services support the older adaptive prewarming setup. Review the memory thresholds below before enabling either service. To use both with that variant, run the following in the graphical session.

```sh
systemctl --user enable --now wallpaper-ram-cache.service wallpaper-gpu-cache-policy.service
```

To return to on-demand operation when switching to First Light, disable any previously enabled cache daemons with `systemctl --user disable --now wallpaper-ram-cache.service wallpaper-gpu-cache-policy.service`.

### RAM policy

The source daemon copies linked scene files and shared assets into a private `/dev/shm/wallpaper-ram-cache-<uid>` directory. It polls every five seconds. It clears the source cache when total system memory usage exceeds **50 decimal GB**, and rebuilds below **48 GB**. Disabling theme wallpaper links also releases the cache. The thresholds assume a 64 GB machine. Edit the daemon before using it on a smaller system. RAM storage accelerates reads; it is not a cache of fully decoded GPU scenes.

### NVIDIA VRAM policy for the alternate Dux interface

The policy daemon checks GPU memory and AI processes every two seconds. Inactive renderers are eligible for prewarming when memory permits. It releases parked renderers above approximately **4 GiB** of relevant GPU load or when Ollama, LM Studio or their worker processes are detected. Recovery uses a projected **3.75 GiB** budget to avoid oscillation. The policy accounts for its own parked allocations. An initial cache cost estimate is refined at runtime.

Parked renderers retain GPU allocations and are stopped with signals. Promotion uses the patched engine's first-frame marker and layer handoff, without screenshot polling. If prewarming is blocked, the old live wallpaper remains visible while the new one prepares. Active rendering still consumes VRAM. Unsupported GPU metrics disable prewarming rather than assuming free memory. The AI process detector is name-based, not a universal workload detector.

Status is generated under `~/.local/state/theme-manager/`. Do not commit it. Cache contents and scene files are excluded from this repository. Workshop content compatibility varies; the Linux renderer is a separate upstream project and does not implement every Windows Wallpaper Engine feature.
