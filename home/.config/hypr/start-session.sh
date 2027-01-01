#!/bin/sh
set -eu
case "${XDG_CURRENT_DESKTOP:-}" in *Hyprland*) ;; *) exit 0;; esac
export MANGOHUD=0
export QT_QPA_PLATFORM='wayland;xcb'
export ELECTRON_OZONE_PLATFORM_HINT=auto
export TERMINAL=alacritty
export XDG_SESSION_TYPE=wayland
export LANG=en_US.UTF-8
export LC_CTYPE=en_US.UTF-8
export LC_NUMERIC=en_US.UTF-8
export LC_TIME=en_US.UTF-8
export LC_COLLATE=en_US.UTF-8
export LC_MONETARY=en_US.UTF-8
export LC_MESSAGES=en_US.UTF-8
export LC_PAPER=en_US.UTF-8
export LC_NAME=en_US.UTF-8
export LC_ADDRESS=en_US.UTF-8
export LC_TELEPHONE=en_US.UTF-8
export LC_MEASUREMENT=en_US.UTF-8
export LC_IDENTIFICATION=en_US.UTF-8
export LANGUAGE=en_US:en
# Complete wallet startup only when the session already supplied its socket.
if [ -x /usr/lib/pam_kwallet_init ] && [ -n "${PAM_KWALLET5_LOGIN:-}" ] && [ -S "$PAM_KWALLET5_LOGIN" ]; then
    /usr/lib/pam_kwallet_init || true
fi
if uwsm check is-active compositor-only; then
    uwsm finalize HYPRLAND_INSTANCE_SIGNATURE XDG_CURRENT_DESKTOP XDG_SESSION_TYPE MANGOHUD QT_QPA_PLATFORM ELECTRON_OZONE_PLATFORM_HINT TERMINAL LANG LC_CTYPE LC_NUMERIC LC_TIME LC_COLLATE LC_MONETARY LC_MESSAGES LC_PAPER LC_NAME LC_ADDRESS LC_TELEPHONE LC_MEASUREMENT LC_IDENTIFICATION LANGUAGE
else
    dbus-update-activation-environment --systemd WAYLAND_DISPLAY DISPLAY HYPRLAND_INSTANCE_SIGNATURE XDG_CURRENT_DESKTOP XDG_SESSION_TYPE MANGOHUD QT_QPA_PLATFORM ELECTRON_OZONE_PLATFORM_HINT TERMINAL LANG LC_CTYPE LC_NUMERIC LC_TIME LC_COLLATE LC_MONETARY LC_MESSAGES LC_PAPER LC_NAME LC_ADDRESS LC_TELEPHONE LC_MEASUREMENT LC_IDENTIFICATION LANGUAGE
    systemctl --user start hyprland-dank-session.target
fi
set -- dank-hyprland.service udiskie-hyprland.service screen-active-hyprland.service
if command -v gsr-ui >/dev/null 2>&1; then
    set -- "$@" gsr-ui-hyprland.service
fi
if PATH="$HOME/.local/bin:$PATH" command -v wl-clip-persist >/dev/null 2>&1; then
    set -- "$@" clipboard-persist-hyprland.service
fi
systemctl --user start --no-block "$@"
