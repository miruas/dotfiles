# Media tools

My current packages include gThumb 4.0.4 and Video Trimmer 26.03.1. Hyprland floats both windows. The Video Trimmer wrapper uses the locally patched player when present and falls back to the installed package.

## Recording and editing

I use [Layer](https://github.com/miruas/layer-recorder) for replay capture and editing. When `~/.local/bin/layer` exists, **Super + Alt + Z** opens the editor in a centered floating window. Install Layer separately. The standard `gsr-ui` user service starts when available. If you use your own recorder daemon, check its startup configuration to avoid launching two copies.

## Optional gThumb 3.12 button

The [extension source](../media/trim_bridge.c) targets the 3.12.12 extension API. Use it only with a matching 3.12 build. Skip this step on the current gThumb 4 setup.

Build the source extension with `cd media && ./build-extension.sh`. It needs the matching gThumb development headers, GCC, GTK 3 and gio-unix pkg-config metadata. Manually install `libtrim_bridge.so` and `trim_bridge.extension` in your distribution's gThumb extension directory, normally `/usr/lib/gthumb/extensions/`, using root privileges. This path is distribution-specific.

Enable **Video Trimmer Bridge** in gThumb's extension preferences. The button is shown for video files. It launches Video Trimmer through its desktop entry and closes only the originating viewer window after a successful launch. An error keeps the viewer open. Restart gThumb after installing the extension. Do not copy binaries between incompatible gThumb versions.

## Selected-range playback

Run `./media/build-video-trimmer.sh` with Rust/Cargo, GTK 4/libadwaita, GStreamer development libraries and the matching 26.03.1 distribution resources installed. The script fetches the pinned upstream revision, applies `selected-preview.patch`, and installs a local executable under `~/.local/opt/video-trimmer-selected/`. The desktop template and local wrapper select this executable. Keep the distribution package installed for its dependencies and resources.

Playback seeks to the selection start when outside the interval, and pauses at the selected end. Pressing Play again starts the interval again. Manual paused scrubbing remains available outside the selection. Video timestamps/frame scheduling can produce a small endpoint tolerance; this does not change the exported cut boundaries.

## Defaults

I open GIFs and videos in Video Trimmer by default. Here are the optional commands for these associations.

```sh
xdg-mime default org.gnome.gitlab.YaLTeR.VideoTrimmer.desktop image/gif
xdg-mime default org.gnome.gitlab.YaLTeR.VideoTrimmer.desktop video/mp4
xdg-mime default org.gnome.gitlab.YaLTeR.VideoTrimmer.desktop video/webm
```

The installer leaves your existing MIME preferences alone.
