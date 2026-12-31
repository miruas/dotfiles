#!/usr/bin/env python3
"""Enroll the installed companion over trusted USB. Never send an unwrapped key via ADB."""
from __future__ import annotations

import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding, rsa

BASE = "/sdcard/Android/data/dev.miruas.code/files"


def wrap(public: bytes, keys: bytes, sdk: int) -> bytes:
    key = serialization.load_der_public_key(public)
    if not isinstance(key, rsa.RSAPublicKey) or key.key_size < 2048 or len(keys) != 64:
        raise ValueError("Invalid public key or key file")
    # Android Keystore gained configurable MGF1 digests in API 35.
    digest = hashes.SHA256() if sdk >= 35 else hashes.SHA1()
    return key.encrypt(keys, padding.OAEP(mgf=padding.MGF1(algorithm=digest),
                                        algorithm=hashes.SHA256(), label=None))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--fingerprint", required=True, help="Key fingerprint displayed on this phone")
    args = parser.parse_args()
    os.umask(0o077)
    if os.getuid() != os.geteuid() or os.getuid() < 1000:
        raise SystemExit("Use the Linux desktop account.")
    public = subprocess.check_output(["adb", "exec-out", "cat", BASE + "/public.der"], timeout=8)
    fingerprint = hashlib.sha256(public).hexdigest()[:24]
    if args.fingerprint.replace(" ", "").lower() != fingerprint:
        raise SystemExit("Check the fingerprint shown in OpenCode Link.")
    sdk = int(subprocess.check_output(["adb", "shell", "getprop", "ro.build.version.sdk"], timeout=8))
    private = Path.home() / ".config/infra-control/opencode.keys"
    private.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    if not private.exists():
        with private.open("xb") as target:
            target.write(os.urandom(64))
    if (not private.is_file() or private.is_symlink() or private.stat().st_mode & 0o077
            or private.stat().st_uid != os.getuid() or private.stat().st_size != 64):
        raise SystemExit("Check the private desktop key file.")
    wrapped = wrap(public, private.read_bytes(), sdk)
    with tempfile.TemporaryDirectory() as folder:
        source = Path(folder) / "desktop.bin"
        source.write_bytes(wrapped)
        subprocess.run(["adb", "push", str(source), BASE + "/desktop.bin"], check=True, timeout=10)
    print("Encrypted enrollment delivered. Open OpenCode Link again.")


if __name__ == "__main__":
    main()
