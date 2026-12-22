<div align="center">

<img src="docs/logo.svg" width="112" alt="Fling logo: a ring with a dot flying out of it">

# Fling

**Hold a photo on your Android phone. It lands on your Linux laptop.**

[![Build](https://github.com/Ankur17nith/fling/actions/workflows/build.yml/badge.svg)](https://github.com/Ankur17nith/fling/actions/workflows/build.yml)

<img src="docs/screens.png" width="760" alt="Holding a photo to send it, several photos selected, and the dark theme">

</div>

## What it does

- **Hold to send.** Hold a photo or video for 4 seconds. When the ring closes, it is on its way.
- **Send many at once.** Tap to select, then hold any photo or press Send.
- **Send from other apps.** Use Share → Send to laptop.
- **Send any file.** Pick documents, music or archives with Files.
- **Stay local.** Files travel straight over your Wi-Fi or hotspot. No account, no cloud.

It needs Android 7 or newer and a Linux desktop on x86-64 or ARM64. It does not depend on a particular distribution or desktop environment.

## Get started

### 1. Get the files

Open the latest successful run on the [Actions page](https://github.com/Ankur17nith/fling/actions/workflows/build.yml) while signed in to GitHub, and download the `fling` artifact. You can also [build it yourself](#build-from-source).

### 2. Set up the laptop

In the folder with the downloaded files (on ARM64, use `fling-linux-arm64`):

```bash
install -Dm755 fling-linux-amd64 ~/.local/bin/fling
~/.local/bin/fling install
~/.local/bin/fling pair
```

`install` starts Fling at every login. `pair` shows a QR code.

### 3. Set up the phone

Install `fling.apk`, tap **Pair**, and scan the code. Without a camera, use **Paste link** instead.

Files arrive in `Downloads/Fling`.

## Commands

| Command | What it does |
|---|---|
| `fling install` | Start now and at every login |
| `fling pair` | Show the QR code for pairing |
| `fling run` | Receive files in this terminal |
| `fling dir [PATH]` | Show or change where files are saved |
| `fling reset` | Forget every paired phone |
| `fling uninstall` | Stop starting at login |

After `dir` or `reset`, run `fling install` again to apply the change.

## How it works

```mermaid
sequenceDiagram
    participant L as Laptop
    participant P as Phone
    L->>P: QR code: address, certificate fingerprint, secret
    Note over P: Hold for 4 seconds
    P->>L: Check the certificate, then show the secret
    P->>L: Send the file over TLS
    L->>L: Save it and show a notification
```

If the laptop's address changes, the phone asks the local network for it and checks the certificate again.

## Security

- The phone sends only to the laptop whose certificate was in the QR code.
- The laptop accepts files only from phones that have the secret in that code, so **keep the code private**.
- Received files never replace existing ones, and are never opened automatically. An interrupted transfer leaves no half file.
- The pairing secret is left out of Android backups.

## Troubleshooting

**The phone cannot reach the laptop.** Both must be on the same network. Some college, office and guest networks block devices from talking to each other. Use your phone's hotspot there.

**It still cannot reach it.** Allow TCP and UDP port 47823 in your firewall.

**No notification on the laptop.** Install `notify-send`, usually packaged as `libnotify` or `libnotify-bin`. Files arrive without it too.

**Why can't I hold a photo inside WhatsApp or Instagram?** Android does not let one app read a long press, or the file under it, in another app. Use Share there.

## Build from source

You need Go 1.23 or newer, JDK 17 or newer, and the Android SDK.

```bash
cd linux
go test ./...
CGO_ENABLED=0 go build -o fling .
```

```bash
cd android
./gradlew assembleDebug
```

To test the phone's code against the real Linux program:

```bash
cd android
FLING_BIN="$PWD/../linux/fling" ./gradlew testDebugUnitTest
```

| Folder | Contents |
|---|---|
| `android/` | The phone app, in Kotlin |
| `linux/` | The laptop program, in Go |
| `docs/` | Logo and screenshots |

## Roadmap

- [x] Hold to send, share menu, file picker
- [ ] Animated notch for GNOME, with a to-do list that syncs with the phone
- [ ] LeetCode and Codeforces stats in the notch
- [ ] Music controls in the notch
- [ ] Phone notifications in the notch, with an on/off switch
- [ ] The notch on KDE, Hyprland and other desktops

## Licence

Fling is free to use, change and share under the [MIT Licence](LICENSE).
