<div align="center">

<img src="docs/logo.svg" width="112" alt="Fling logo: a ring with a dot flying out of it">

# Fling

**Send photos, videos, files and text between your Android phone and your Linux laptop, both ways. Keep one to-do list on both.**

[![Build](https://github.com/Ankur17nith/fling/actions/workflows/build.yml/badge.svg)](https://github.com/Ankur17nith/fling/actions/workflows/build.yml)

<img src="docs/screens.png" width="760" alt="The app's gallery, three photos and videos chosen to send, and the dark theme">

</div>

## What it does

- **Choose and send.** Tap as many photos and videos as you like, then press Send. Tap **Gallery** to see only one album or only videos.
- **Send from Google Photos.** Also those that are only backed up online, when the phone has internet.
- **Send from other apps.** Use Share → Send to laptop.
- **Send any file.** Pick documents, music or archives with Files.
- **Send from the laptop to the phone.** Use the notch, the right-click menu of your file manager, or the terminal. Photos and videos land in the phone's gallery, other files in its downloads.
- **Send text both ways.** Links, codes, addresses or notes: copy them on the other side with one tap, or open a link at once.
- **Share one to-do list.** Write a to-do on the phone in class, and tick it off in the notch on your laptop.
- **Read phone notifications** in the notch, with a switch to turn them off at any time.
- **Control your music** from the notch.
- **See your LeetCode and Codeforces stats** in the notch.
- **Stay local.** Files, texts, to-dos and notifications travel straight over your Wi-Fi or hotspot. No account, no cloud.

It needs Android 7 or newer and a Linux desktop on x86-64 or ARM64. It does not depend on a particular distribution or desktop environment.

## The notch

<img src="docs/notch.png" width="760" alt="The closed notch while music plays, and its to-do, music, phone and code pages in the Glass, Frost, Dusk and Ink themes">

The notch hangs from the top edge of the screen, like the one of a phone. Closed, it shows the time and how many to-dos are left. While music plays, it shows the album cover and moving bars.

**Click it to open it.** The very top edge of the screen works too. Pick an option, and only that page is shown:

- **To-do:** type and press Enter to add one, click one to tick it off, or click its × to delete it. **Super+T** opens this page at once.
- **Music:** play, pause, skip, or click the bar to jump within the song. It works with Spotify, YouTube in a browser, and most other players.
- **Phone:** type a text and press Enter to send it, or press **Send files**. The last text from your phone and its notifications are below, with a switch to turn the notifications off.
- **Code:** your LeetCode and Codeforces solved problems, streak and rating. Click a card to open your profile.
- **Settings:** the theme. Glass (clear and dark) and Frost (clear and light) let your wallpaper show through, open or closed. Ink, Paper and Dusk are solid.

Photos, texts and new notifications from your phone pop up in the notch for a few seconds.

On GNOME 46 to 51 the notch takes the place of the clock, and Settings has a button for the usual calendar. On other desktops it is a separate window at the top of the screen.

The notch is optional. Sending files works without it.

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

Choose photos and videos and press **Send**. They arrive in `Downloads/Fling`. Tap **To-do** in the app for the list, or long-press the app's icon and choose **New to-do**. The × next to a to-do deletes it, and **Undo** brings it back.

To send text, tap **Text** in the app, or select text in any app and use Share → Send to laptop.

The phone also stays ready to receive from the laptop, and shows a quiet notification while it does. Turn off **Receive from laptop** in the app to stop that. Many phones, such as Xiaomi, stop apps in the background: in the phone's settings, allow **Autostart** for Fling and set its battery use to **No restrictions**.

### 4. Add the notch

In the folder with the downloaded files, or in a copy of this repository:

```bash
sh notch/install.sh
```

**On GNOME,** log out and back in, then press Super+T.

**On other desktops,** the script tells you if a package is missing. Then bind this command to a shortcut:

```bash
~/.local/bin/fling-notch --toggle
```

Sway and Hyprland do not start programs from the autostart folder, so start `~/.local/bin/fling-notch` in their config. For blur behind the glass on Hyprland, add a layer rule for the namespace `fling-notch`.

### Send from the laptop

- **In the notch:** open **Phone** and press **Send files**, or type a text and press Enter.
- **In the file manager:** right-click the files and choose **Send to phone**. In Files, Nemo and Caja it is under **Scripts**. `fling install` adds this for the file managers it finds.
- **In a terminal:**

```bash
fling send photo.jpg notes.pdf
```

```bash
fling text "See you at 5"
```

If the phone is not connected, they wait until you open Fling there. They are forgotten when the laptop program stops.

### 5. Add your coding stats

Give your usernames once, for either site or both:

```bash
~/.local/bin/fling stats leetcode YOUR_USERNAME
```

```bash
~/.local/bin/fling stats codeforces YOUR_HANDLE
```

The cards appear in the notch at once.

### 6. Show phone notifications

1. In the app, turn on **Show notifications on laptop**.
2. Tap **Open settings** and allow Fling to read notifications.

On Android 13 and newer, the setting may be greyed out or called restricted, because the app does not come from a store. If so:

1. In the app, turn the switch on again and tap **App info**.
2. Tap **⋮** at the top and choose **Allow restricted settings**.
3. Go back to Fling and turn the switch on again.

The **Phone notifications** switch then appears in the notch. On Android 12 and newer, the same settings screen lets you choose which apps Fling can read.

## Commands

| Command | What it does |
|---|---|
| `fling install` | Start now and at every login |
| `fling pair` | Show the QR code for pairing |
| `fling send FILES` | Send files to the phone |
| `fling send --cancel` | Stop what is waiting for the phone |
| `fling text TEXT` | Send text to the phone; without TEXT, send what is piped in |
| `fling run` | Receive files in this terminal |
| `fling dir [PATH]` | Show or change where files are saved |
| `fling stats` | Show your LeetCode and Codeforces stats |
| `fling stats SITE USERNAME` | Show a site in the notch (`leetcode` or `codeforces`) |
| `fling stats SITE --off` | Stop showing a site |
| `fling reset` | Forget every paired phone |
| `fling uninstall` | Stop starting at login |

After `dir` or `reset`, run `fling install` again to apply the change.

## How it works

```mermaid
sequenceDiagram
    participant L as Laptop
    participant P as Phone
    L->>P: QR code: address, certificate fingerprint, secret
    Note over P: Choose and press Send
    P->>L: Check the certificate, then show the secret
    P->>L: Send the file over TLS
    L->>L: Save it and show a notification
```

To receive, the phone keeps a connection to the laptop open and asks what is waiting. So the phone always starts the connection, and nothing on it can be reached from the network. With several phones paired, the first one that is connected takes the files.

The phone and the laptop each keep the whole to-do list, so both work offline. The phone syncs when you open the list or change something, and about every 15 minutes in the background. If both changed the same to-do, the newer change wins, except that a deleted to-do stays deleted. Ticked to-dos disappear the next day.

The phone sends its current notifications whenever they change. Clearing one in the notch does not clear it on the phone. Silent notifications, music players and downloads are left out. With the notch's switch off, the phone still sends them, but the laptop shows nothing. The switch in the app stops the sending.

Music controls use MPRIS, the standard way to control players on Linux. When a player gives a web address for the album cover, as Spotify does, Fling downloads that picture and keeps only the latest one, in `~/.cache/fling`.

Coding stats come straight from leetcode.com and codeforces.com, every 30 minutes and when you open the notch. They use your public profile, so Fling never needs a password. Without a username, Fling contacts neither site. The streak counts days with a submission. LeetCode's day starts at midnight UTC, and "at risk" means there is no submission yet today.

If the laptop's address changes, the phone asks the local network for it and checks the certificate again.

## Security

- The phone sends only to the laptop whose certificate was in the QR code.
- The laptop accepts files, to-dos and notifications only from phones that have the secret in that code, so **keep the code private**.
- Sent files stay where they are on the laptop; Fling keeps no copy. Texts are kept in memory only, except that a text from the phone is saved as a file when there is no notch to show it.
- Received files never replace existing ones, and are never opened automatically. An interrupted transfer leaves no half file.
- Notifications can hold private messages and codes. The laptop keeps them in memory only and never writes them to disk. Anyone who can see your screen can read them, so use the switch before you present.
- The pairing secret is left out of Android backups.

## Troubleshooting

**The phone cannot reach the laptop.** Both must be on the same network. Some college, office and guest networks block devices from talking to each other. Use your phone's hotspot there.

**It still cannot reach it.** Allow TCP and UDP port 47823 in your firewall.

**Files from the laptop do not arrive.** Open Fling on the phone; that connects it again. If it helps only for a while, the phone stops apps in the background: allow **Autostart** and set the battery use to **No restrictions** (Xiaomi) or **Unrestricted**.

**Send to phone is missing from the right-click menu.** Run `fling install` again, and restart the file manager. In Files, look under **Scripts**. It takes files, not folders.

**A to-do from the notch is not on the phone yet.** The phone starts every sync. Open the to-do list on the phone to sync at once.

**The phone says App not installed.** In some countries, Google Play Protect blocks apps that can read notifications when they come from a browser, chat app or file manager. Install it from the laptop over USB instead: turn on USB debugging on the phone, then run `adb install -r fling.apk`. The same message appears when an older Fling was signed with another key; uninstall that one first.

**Notifications arrive late or not at all.** Some phones stop apps in the background. In the phone's settings, set Fling's battery use to **Unrestricted**. On GNOME, Do Not Disturb stops the pop-ups, but the list still fills.

**A player does not show up under Music.** It has to support MPRIS. Most do, but some need a plugin for it, such as mpv with `mpv-mpris`. Spotify and browsers work as they are.

**The notch says Fling is not running.** Run `fling install`.

**Stats say "Not loaded".** Check the internet connection, then run `fling stats` to see the reason. LeetCode has no official API for this, so a change on their side can break it.

**To remove the notch,** run `gnome-extensions uninstall fling@ankur17nith.github.io` on GNOME. On other desktops, delete `~/.local/bin/fling-notch`, `~/.config/autostart/fling-notch.desktop` and the `fling-*` icons in `~/.local/share/icons/hicolor/scalable/actions`.

**No notification on the laptop.** With the notch, files show up there instead. Without it, install `notify-send`, usually packaged as `libnotify` or `libnotify-bin`. Files arrive without it too.

**The app does not show all my photos.** You may have allowed only some. Tap the line above the photos, or allow all photos and videos for Fling in the phone's settings. Photos that are only in Google Photos appear under **Google Photos**.

**How do I send from WhatsApp or Instagram?** Open the photo there and use Share → Send to laptop.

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
| `notch/gnome/` | The notch for GNOME, an extension in JavaScript |
| `notch/desktop/` | The notch for other desktops, in Python with GTK |
| `docs/` | Logo and screenshots |

## Roadmap

- [x] Choose and send, Google Photos, share menu, file picker
- [x] Animated notch with themes, on GNOME and other desktops
- [x] To-do list that syncs with the phone
- [x] LeetCode and Codeforces stats in the notch
- [x] Music controls in the notch
- [x] Phone notifications in the notch, with an on/off switch
- [x] Send files from the laptop to the phone
- [x] Send text both ways

## Licence

Fling is free to use, change and share under the [MIT Licence](LICENSE).
