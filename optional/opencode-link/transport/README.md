# Connecting OpenCode Link

[Back to the app](../README.md) · [Connection diagram](../README.md#connection-diagram) · [Host adapter](LinkProvider.java) · [Desktop entry point](../desktop/feed.py)

I keep the network connection in a separate Android app. OpenCode Link can read and write chats without holding a network permission. The host checks the caller and passes encrypted messages between my phone and the desktop. This directory documents the interface so you can use your own connection.

## Android host

Build a separate package named `dev.miruas.infra` and sign both apps with the same certificate. Include [LinkProvider.java](LinkProvider.java) in the host and implement its two callbacks in a concrete subclass named `DesktopProvider`. This is the relevant part of the host manifest.

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <permission android:name="dev.miruas.infra.permission.CODE"
        android:protectionLevel="signature" />
    <uses-permission android:name="dev.miruas.infra.permission.CODE" />
    <uses-permission android:name="android.permission.INTERNET" />
    <queries>
        <package android:name="dev.miruas.code" />
    </queries>
    <application android:usesCleartextTraffic="false">
        <provider android:name=".DesktopProvider"
            android:authorities="dev.miruas.infra.code"
            android:exported="true"
            android:permission="dev.miruas.infra.permission.CODE" />
    </application>
</manifest>
```

**Opening from a shortcut.** After a tap on an unlocked phone, generate a random, short-lived `long` other than `Long.MIN_VALUE`. Save it in memory and call `startActivity(LinkProvider.open(page))` with that value. The client calls `join` before opening the desktop session. In `consumeLaunch(page)`, atomically accept the matching value once and reject missing, expired or reused values. The regular launcher resumes the phone view and skips this handshake.

**Carrying a request.** In `forward(request, box, task)`, forward one envelope on the paired connection, wait for its reply and return only the reply’s `box` string. Throw on an unknown outcome or a transport error. Set a bounded timeout and serialize exchanges on each connection. An interrupted write might have reached the desktop. Check the session before trying it again.

[Channel.java](../android/src/main/java/dev/miruas/code/Channel.java) verifies the host signature. The adapter verifies the signature, permission and calling package on the way back into the host. Keep those checks in place even if the carrier authenticates every device.

## Desktop connection

I use mutual TLS from the phone to a private relay. The desktop connects out to the relay and the relay pairs the two authenticated ends. Provision those identities separately from [USB pairing](../tools/pair_opencode.py). Keep the pairing keys on the phone and desktop. The relay only needs the outer envelope, and can observe its length, routing information and timing.

Run the following from the module directory as the desktop user with the authenticated connection attached to standard input and output. Keep the process alive across requests so the bridge can hold temporary photo chunks and task tickets in memory.

```sh
/usr/bin/python3 -I -B desktop/feed.py
```

Write a single UTF-8 JSON object followed by LF, then read one JSON line before sending the next. These examples show field shapes with placeholders.

```json
{"request":"<32 lowercase hex digits>","box":"<base64 encrypted request>"}
```

```json
{"ok":true,"box":"<base64 encrypted reply>"}
```

An outer failure such as `{"ok":false,"code":"locked"}` has no box. A successful outer reply can still contain an encrypted application error. Pass that reply through unchanged. Send diagnostics to a separate stream and keep message bodies out of logs.

| Call | Request limit | Reply box limit | When available |
| --- | ---: | ---: | --- |
| `exchange` | 28,000 ASCII bytes before LF | 60,000 characters | Unlocked phone and active, unlocked desktop |
| `task` | 260 ASCII bytes before LF | 224 characters | Status of an existing task, including while the phone is locked. The desktop must still be unlocked. |

The `task` flag comes from the method and the reserved `00000000` request prefix. It never appears as a third field. The desktop requires a valid, unexpired ticket and accepts only the status operation with that ticket. It checks the active Wayland seat and DMS on every exchange.

The [bridge](../desktop/opencode_bridge.py) authenticates the request ID, allows up to 75 seconds of clock skew and consumes the ID before acting. Keep the original ID with its box. A disconnect ends the feed. On reconnect, let the app refresh its state. Keep OpenCode’s HTTP service on desktop loopback.

## Check the integration

1. Run [the offline tests](../README.md#test-without-a-phone) before adding the network path.
2. Follow [the pairing steps](../README.md#connect-a-desktop), then open the launcher and check for **PC connected**.
3. Open the shortcut twice without sending a message. The same empty draft and Konsole window should be reused.
4. Lock the desktop and refresh. The desktop should reject the request. Unlock it and check that the existing session is still there.
