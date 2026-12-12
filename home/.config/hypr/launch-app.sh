#!/bin/sh
set -eu
if uwsm check is-active compositor-only; then
    exec uwsm app -- "$@"
fi
# Give apps their own lifecycle even when launched by the desktop shell.
# Preserve Hyprland launch rules without putting token values in argv.
set -- -- "$@"
if [ -n "${HL_INITIAL_WORKSPACE_TOKEN:-}" ]; then
    set -- --setenv=HL_INITIAL_WORKSPACE_TOKEN "$@"
fi
if [ -n "${HL_EXEC_RULE_TOKEN:-}" ]; then
    set -- --setenv=HL_EXEC_RULE_TOKEN "$@"
fi
exec systemd-run --user --collect --quiet --service-type=exec --property=ExitType=cgroup --property=PartOf=graphical-session.target --slice=app.slice --working-directory="$HOME" "$@"
