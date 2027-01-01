#!/bin/sh
set -eu
exec /usr/bin/python3 -I "$HOME/.config/hypr/launch-app.py" "$@"
