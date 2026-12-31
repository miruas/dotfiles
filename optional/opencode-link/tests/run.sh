#!/usr/bin/env bash
# Run from any working directory. All data stays local to the test processes.
set -euo pipefail
cd "$(dirname "$0")/.."
build="$(mktemp -d)"
trap 'find "$build" -depth -delete' EXIT
classes=android/src/main/java/dev/miruas/code
javac --release 17 -d "$build" \
    "$classes"/{SealedBox,Gestures,TaskPhase,ChatFormat}.java tests/jvm/*.java
for unit in SealedBoxTest TaskUiTest ChatFormatTest; do
    java -ea -cp "$build" "dev.miruas.code.$unit"
done
PYTEST_DISABLE_PLUGIN_AUTOLOAD=1 python3 -m pytest -q -W error --tb=short tests
