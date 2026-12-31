# OpenCode Link

I use this Android app to work in the same [OpenCode](https://opencode.ai/) session on my phone and my Hyprland desktop. For example, I can ask about the [Control Center shortcut](../../docs/SHORTCUTS.md) on the phone and open that conversation in Konsole to edit the binding.

[Download the 12-second Android demo (MP4, 1.8 MiB)](https://github.com/miruas/dotfiles/releases/download/opencode-link-v1.2/opencode-link-demo.mp4) · [Source map](#source-map) · [Build the APK](#build-the-apk) · [Offline tests](#test-without-a-phone)

![An example conversation about Super + B in the Android app and Konsole, connected through an encrypted relay](../../docs/opencode-link.svg)

The [rice installer](../../install.py) leaves this component alone. The Android client, desktop bridge, terminal plugin and offline tests are here. My paired network transport runs separately. To connect your own devices, supply a same-signer Android host and a private connection using the [transport contract](transport/README.md).

## Connection diagram

```mermaid
flowchart TB
    app["OpenCode Link on Android"] <-->|"Signature permission"| host["Android host"]
    host <-->|"Mutual TLS"| relay["Private relay"]
    relay <-->|"Outbound from desktop"| gate["Hyprland seat and DMS lock check"]
    gate <--> bridge["Desktop bridge"]
    bridge <-->|"Loopback API"| api["OpenCode service"]
    bridge <-->|"Select session"| tui["Konsole + TUI plugin"]
    tui <-->|"Same session"| api
    classDef phone fill:#1e304c,stroke:#92baff,color:#f3f6ff
    classDef desktop fill:#143733,stroke:#76dbab,color:#f2fff7
    classDef link fill:#242832,stroke:#acb7ca,color:#f3f4f7
    class app,host phone
    class gate,bridge,api,tui desktop
    class relay link
```

The phone encrypts each request before handing it to the host. The relay sees message sizes and timing. Only the desktop bridge opens the request, checks its age and ID, and runs an allowed operation. The desktop makes the persistent outbound connection. OpenCode listens on loopback.

A session ID ties the two views together. The phone reads structured messages from the local service through the bridge. The terminal plugin takes care of switching the visible conversation. Closing the app leaves the terminal and session running.

## How I use it

| On the phone | What happens |
| --- | --- |
| Choose **Applications → OpenCode** in the island | Start a chat on the phone and open the same session in Konsole. |
| Open the app directly | Resume the last conversation viewed on the phone. |
| Tap the monitor | Focus the managed Konsole window or open it once. A blue monitor means the same session is already selected. |
| Start a new chat | Reuse the unused home draft until the first message arrives. Existing history stays intact. |
| Swipe right | Search sessions by title or folder. Choosing a chat on the phone leaves the terminal alone until you tap the monitor. |
| Tap **+** | Attach up to three photos and one workspace skill, browse commands or switch between Build and Plan. |
| Type `/` | Pick a shortcut such as `/models`, `/agent` or `/context`. Commands that can start work, including `/review`, ask for confirmation. |
| Tap the context percentage | Inspect used and available tokens, the most recent measurement and the compaction threshold. Estimates include tools and instructions. |
| Expand **Shell** or **Thinking** | Load the reported command output or provider-supplied summary. Some models only report a token count. |

The model picker shows the providers and effort levels available to the active project. **Images** filters the list to compatible models. A new session starts with the default model in [the bridge](desktop/opencode_bridge.py). Check that your provider offers it, or choose another model before sending.

The app uses Android’s photo picker. It resizes each selection to at most 1,600 pixels on the long edge and encodes a fresh JPEG up to 320 KiB. The bridge decrypts and assembles the chunks in memory, uses each upload once and expires unfinished uploads after five minutes. Sent messages and media follow the history settings of OpenCode and the model provider.

**Live tasks** shows progress while the app is in the background. On compatible HyperOS setups it can also appear in the island. Tap a result to reopen its chat. Notification text contains only task state. A locked phone can check an existing task with a short-lived status key. Starting work, reading messages and granting permissions require the phone to be unlocked. The PC’s seat and DMS lock checks apply to every request.

## Source map

| Part | Start here |
| --- | --- |
| Android 1.2, API 33+ | [Manifest](android/src/main/AndroidManifest.xml), [chat](android/src/main/java/dev/miruas/code/ChatActivity.java), [resources](android/src/main/res) |
| Phone transport | [Channel](android/src/main/java/dev/miruas/code/Channel.java), [encryption](android/src/main/java/dev/miruas/code/SealedBox.java), [host adapter](transport/LinkProvider.java) |
| Desktop | [Seat and lock checks](desktop/feed.py), [OpenCode bridge](desktop/opencode_bridge.py), [skills, context and activity](desktop/opencode_features.py) |
| Window routing | [OpenCode TUI plugin](desktop/opencode_tui.ts), [rice shortcuts](../../docs/SHORTCUTS.md) |
| Pairing and desktop control | [USB pairing](tools/pair_opencode.py), [Computer Use skill](desktop/skills/computer-use/SKILL.md), [optional installer](tools/install_opencode_desktop.py) |
| Verification | [Local test runner](tests/run.sh), [desktop checks](tests/test_feed.py), [Java and Python interop](tests/test_opencode.py), [attachment and activity tests](tests/test_opencode_features.py) |

## Build the APK

Start in this directory (`optional/opencode-link`). The build script uses Bash, JDK 17 or newer, Android SDK Platform 37 and Build Tools with `aapt2`, `d8`, `zipalign` and `apksigner`. Use absolute paths for the SDK, keystore and APK. Change the Build Tools version to match your installation.

For a first local build, create your own signing key outside the checkout. Skip this step if you already have a signing key for your Android host.

```bash
install -d -m 700 "$HOME/.local/share/link-signing"
keytool -genkeypair -keystore "$HOME/.local/share/link-signing/link.p12" \
  -storetype PKCS12 -alias link -keyalg RSA -keysize 3072 -validity 10000
```

Run the build in a subshell so the password leaves the environment when the build finishes. The example uses the same password for the key and the keystore.

```bash
(
  set -eu
  export ANDROID_PLATFORM_JAR="$ANDROID_SDK_ROOT/platforms/android-37.0/android.jar"
  export ANDROID_BUILD_TOOLS="$ANDROID_SDK_ROOT/build-tools/36.0.0"
  export APK_KEYSTORE="$HOME/.local/share/link-signing/link.p12"
  export APK_KEY_ALIAS=link
  export APK_OUTPUT="$PWD/build/opencode-link.apk"
  mkdir -p "$PWD/build"
  read -rsp "Keystore password: " APK_KEY_PASS
  printf '\n'
  export APK_KEY_PASS
  ./android/build.sh
)
```

The script verifies the signature on `build/opencode-link.apk`. Keep your key for future updates and use the same certificate for the host. The client has no `INTERNET` permission. An APK built here can launch by itself. Live sessions require the host, desktop transport and pairing below.

## Test without a phone

Use JDK 17+ and Python 3.11+ on Linux. These tests use temporary keys, synthetic conversations and mocked desktop responses. They never install an app, open a terminal or spend model quota.

```bash
python3 -m venv .venv
. .venv/bin/activate
python3 -m pip install pytest cryptography
./tests/run.sh
```

The interop test passes a real encrypted Java request to the Python bridge and opens the Python reply in Java. The other checks exercise session reuse, desktop locks, live events, image uploads, command restrictions, permissions and task notifications.

## Connect a desktop

This setup uses OpenCode 2.6.7, Konsole, systemd user services, Hyprland and DMS. The desktop bridge expects `/usr/bin/opencode`, `/usr/bin/konsole`, `/usr/bin/dms` and `/usr/bin/hyprctl`. Its isolated system Python needs the distribution’s `cryptography` package.

1. Configure OpenCode and your model provider in the desktop account. Run `opencode service status`. Keep the service on loopback and its password in the user-owned, mode-0600 `~/.config/opencode/service.json`. The bridge can start a stopped service.
2. Install the TUI plugin as the desktop user. If you already have a version at this path, review it before replacing it.

   ```bash
   plugin="$HOME/.config/opencode/plugins/infra-code-link"
   install -d -m 700 "$plugin"
   install -m 600 desktop/opencode_tui.ts "$plugin/tui.ts"
   /usr/bin/python3 -I -c 'from cryptography.hazmat.primitives.ciphers.aead import AESGCM'
   ```

3. Connect your [signed Android host and authenticated transport](transport/README.md). On Linux, keep the three Python modules together. Launch `/usr/bin/python3 -I -B desktop/feed.py` under the graphical account on the private connection. Reuse one process for the connection. It checks the current session and DMS lock before passing an envelope to the helper.
4. Install the signed host on your phone first. Connect only the intended Android device over trusted USB, then install and start OpenCode Link.

   ```bash
   adb install -r build/opencode-link.apk
   adb shell am start -n dev.miruas.code/.Launcher
   ```

5. Compare the key fingerprint shown on the phone and supply it to the pairing helper on the PC. The script checks the public key read over USB and only transfers a wrapped copy of the pairing secret.

   ```bash
   read -rp "Fingerprint on phone: " fingerprint
   python3 tools/pair_opencode.py --fingerprint "$fingerprint"
   ```

6. Tap **Check** in the app. Confirm **PC connected**, choose the model and tap the monitor twice. Expect one Konsole window and one empty draft. You can test all three steps without submitting a prompt.

The managed terminal runs in the user unit `infra-opencode-link.service`. The TUI plugin activates only in that window. It exchanges a current-session query or a validated session ID through an owner-only Unix socket. The bridge verifies the CLI process and its Konsole parent before switching sessions. Other terminal windows stay independent.

## Optional Computer Use

The [Computer Use skill](desktop/skills/computer-use/SKILL.md) operates a requested window in the unlocked graphical session. Install a trusted [computer-use-linux](https://github.com/agent-sh/computer-use-linux) build and its desktop dependencies separately. This integration was tested with version 0.7.36. Run the following as the desktop user after any current task finishes.

```bash
computer-use-linux doctor
python3 tools/install_opencode_desktop.py --binary "$(command -v computer-use-linux)"
opencode reload
```

The installer backs up an existing configuration before editing it. It accepts plain JSON in one global configuration file and stops on conflicting settings or commented JSON. It registers a local MCP server, requests approval for desktop operations and denies the setup tools. Check the effective project and agent permissions. In **+ → Skills**, refresh and select **Computer Use**. Review the target before granting **Allow once**. Window contents, screenshots and command output can contain private information and may reach your model provider.

## If something goes wrong

| Symptom | Check |
| --- | --- |
| Host or pairing error | Verify the host package and signing certificate, the public key fingerprint and the private connection. Keep device clocks in sync. |
| No desktop or locked | Check the active local Wayland seat and `dms ipc call lock status`. Unlock the desktop before retrying. |
| Chat works but the monitor fails | Check the plugin path, Konsole and the systemd user unit. The project must be under the desktop home directory. |
| A command’s outcome is unclear | Reopen the session to check history before sending again. The client never automatically retries a write. |
| Lost phone | Revoke that device on your transport, remove the desktop pairing key from its active location and stop the feed. Generate fresh key material when pairing a replacement. |
