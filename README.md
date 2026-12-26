<div align="center">

<img src="docs/logo.svg" width="112" alt="Fling logo: a ring with a dot flying out of it">

# Fling

**Your Android phone and your Linux laptop, working as one.**

Send photos, files and text both ways, share a to-do list, and see it all in a notch at the top of your screen.<br>
Over your own Wi-Fi. No account, no cloud.

[![Build](https://github.com/Ankur17nith/fling/actions/workflows/build.yml/badge.svg)](https://github.com/Ankur17nith/fling/actions/workflows/build.yml)
[![Licence: MIT](https://img.shields.io/badge/licence-MIT-black)](LICENSE)
[![Contributions welcome](https://img.shields.io/badge/contributions-welcome-ff5a36)](#contributing)

[Get started](#get-started) · [Use it](#use-it) · [Troubleshooting](#troubleshooting) · [Contributing](#contributing)

<img src="docs/notch.png" width="760" alt="The closed notch while music plays, and its to-do, music, phone and stats pages in the Glass, Frost, Dusk and Ink themes">

</div>

## Features

| Feature | What you get |
|---|---|
| **Send both ways** | Photos, videos and any other file, at full quality |
| **Share text** | Send a link, a code or a note, and copy or open it on the other side |
| **One to-do list** | Write it on the phone in class, tick it off on the laptop. Works offline too |
| **Phone notifications** | Read them on the laptop, and switch them off at any time |
| **Music** | Control Spotify, YouTube and most other players |
| **Coding stats** | Your LeetCode and Codeforces progress at a glance |
| **Themes** | Glass, Frost, Ink, Paper and Dusk |

**Works with** Android 7 or newer, and any Linux desktop on x86-64 or ARM64. On GNOME 46 to 51 the notch takes the place of the clock. On KDE Plasma, Hyprland, Sway, Xfce and others it is a small window at the top. The notch is optional; sending works without it.

## Get started

### 1. Download

Sign in to GitHub, open the latest successful run on the [Actions page](https://github.com/Ankur17nith/fling/actions/workflows/build.yml), and download the `fling` artifact. Unpack it and open a terminal in that folder. You can also [build it yourself](#build-from-source).

### 2. Set up the laptop

On ARM64, use `fling-linux-arm64` instead.

```bash
install -Dm755 fling-linux-amd64 ~/.local/bin/fling
~/.local/bin/fling install
~/.local/bin/fling pair
```

Fling now starts at every login, and the terminal shows a QR code.

### 3. Set up the phone

Install `fling.apk`, open it, tap **No laptop yet** and scan the code. If the phone refuses to install it, see [Troubleshooting](#troubleshooting).

Files from the laptop now arrive when you open Fling, or within about 15 minutes. To [receive at any time](#receive-at-any-time), allow one more setting.

### 4. Add the notch

```bash
sh notch/install.sh
```

- **GNOME:** log out and back in, then press **Super+T**.
- **Other desktops:** the script tells you if a package is missing. Then bind `~/.local/bin/fling-notch --toggle` to a shortcut.
- **Sway and Hyprland:** also start `~/.local/bin/fling-notch` in your config, because they skip the autostart folder. On Hyprland, a layer rule for the namespace `fling-notch` adds blur behind the glass.

## Use it

<img src="docs/screens.png" width="760" alt="The app's first page, three photos and videos chosen to send, and the first page in the dark theme">

### Phone to laptop

Open Fling and choose what to send:

- **Photos:** tap the photos and videos you want, then press **Send**. **Everything** also shows a single album, and **Google Photos** has those that are only backed up online.
- **Files:** pick any files, from as many folders as you like, and send them together.
- **Text:** type or paste it.
- **To-do:** the same list as in the notch.
- **From any other app:** use Share → **Send to laptop**.

Files arrive in `Downloads/Fling`. Text pops up in the notch, ready to copy.

**Hidden photos:** Fling leaves out hidden folders, and albums with a name such as "Hidden" or "Private". Android does not tell apps what you have hidden in the phone's own gallery, so choose those albums once under **Everything** → **Hide albums**.

### Laptop to phone

- **In the notch:** open **Phone**, then press **Send files**, or type a text and press Enter.
- **In the file manager:** right-click a file and choose **Send to phone**. In Files, Nemo and Caja it is under **Scripts**.
- **In a terminal:** `fling send photo.jpg` or `fling text "See you at 5"`.

Photos and videos land in the phone's gallery, other files in its downloads, and text in a notification. If the phone is not connected, they wait until it is, or until the laptop program stops.

#### Receive at any time

Fling shows no lasting notification. Android only lets such an app wait in the background if it may read notifications, so without that, files arrive when you open Fling or within about 15 minutes.

To receive at any time, open the settings in the app, tap **Receive at any time** and allow it. If the setting is greyed out, see [Phone notifications](#phone-notifications). Your notifications stay on the phone unless you also turn on **Show notifications on laptop**. On Xiaomi and similar phones, also allow **Autostart** and set the battery use to **No restrictions**.

### The notch

Click it to open it, and click anywhere else to close it. You can keep typing in your window, take screenshots and record the screen while it is open. To type in the notch, click its text box.

| Page | What you can do |
|---|---|
| **To-do** | Type and press Enter to add one, click it to tick it off, click × to delete it. **Super+T** opens this page, ready to type |
| **Music** | Play, pause, skip, or click the bar to jump within the song |
| **Phone** | Send files and text, read the last text from the phone, and see its notifications |
| **Stats** | See your solved problems, streak and rating. Click a card to open your profile |
| **Settings** | Choose a theme. On GNOME, open the usual calendar |

### Coding stats

Give your public username once. Fling never needs a password.

```bash
fling stats leetcode YOUR_USERNAME
```

```bash
fling stats codeforces YOUR_HANDLE
```

### Phone notifications

1. In the app's settings, turn on **Show notifications on laptop**.
2. Tap **Open settings** and allow Fling to read notifications.

On Android 13 and newer, the setting may be greyed out or called restricted, because the app does not come from a store. If so:

1. In the app, turn the switch on again and tap **App info**.
2. Tap **⋮** at the top and choose **Allow restricted settings**.
3. Go back to Fling and turn the switch on again.

The **Phone notifications** switch then appears in the notch. On Android 12 and newer, the same settings screen lets you choose which apps Fling can read.

### All commands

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

## Troubleshooting

<details>
<summary><b>The phone cannot reach the laptop</b></summary>

Both must be on the same network. Some college, office and guest networks block devices from talking to each other. Use your phone's hotspot there.

If they are on the same network, allow TCP and UDP port 47823 in the laptop’s firewall.

</details>

<details>
<summary><b>Files from the laptop do not arrive</b></summary>

Open Fling on the phone; it connects at once, and the first page says so. To get files without opening it, see [Receive at any time](#receive-at-any-time). If that helps only for a while, the phone stops apps in the background: allow **Autostart** and set the battery use to **No restrictions** (Xiaomi) or **Unrestricted**.

</details>

<details>
<summary><b>Send to phone is missing from the right-click menu</b></summary>

Run `fling install` again, and restart the file manager. In Files, look under **Scripts**. It takes files, not folders.

</details>

<details>
<summary><b>A to-do from the notch is not on the phone yet</b></summary>

The phone starts every sync. Open the to-do list on the phone to sync at once.

</details>

<details>
<summary><b>The phone says App not installed</b></summary>

In some countries, Google Play Protect blocks apps that can read notifications when they come from a browser, chat app or file manager. Install it from the laptop over USB instead: turn on USB debugging on the phone, then run `adb install -r fling.apk`. The same message appears when an older Fling was signed with another key; uninstall that one first.

</details>

<details>
<summary><b>Notifications arrive late or not at all</b></summary>

Some phones stop apps in the background. In the phone's settings, set Fling's battery use to **Unrestricted**. On GNOME, Do Not Disturb stops the pop-ups, but the list still fills.

</details>

<details>
<summary><b>A player does not show up under Music</b></summary>

It has to support MPRIS. Most do, but some need a plugin for it, such as mpv with `mpv-mpris`. Spotify and browsers work as they are.

</details>

<details>
<summary><b>The notch says Fling is not running</b></summary>

Run `fling install`.

</details>

<details>
<summary><b>Stats say "Not loaded"</b></summary>

Check the internet connection, then run `fling stats` to see the reason. LeetCode has no official API for this, so a change on their side can break it.

</details>

<details>
<summary><b>How do I remove Fling or the notch?</b></summary>

To stop Fling, run `fling uninstall`.

To remove the notch, run `gnome-extensions uninstall fling@ankur17nith.github.io` on GNOME. On other desktops, delete `~/.local/bin/fling-notch`, `~/.config/autostart/fling-notch.desktop` and the `fling-*` icons in `~/.local/share/icons/hicolor/scalable/actions`.

</details>

<details>
<summary><b>No notification on the laptop</b></summary>

With the notch, files show up there instead. Without it, install `notify-send`, usually packaged as `libnotify` or `libnotify-bin`. Files arrive without it too.

</details>

<details>
<summary><b>The app does not show all my photos</b></summary>

You may have allowed only some. Tap the line above the photos, or allow all photos and videos for Fling in the phone's settings. An album may also be hidden: look under **Hidden albums** in the app's settings. Photos that are only in Google Photos appear under **Google Photos**.

</details>

<details>
<summary><b>How do I send from WhatsApp or Instagram?</b></summary>

Open the photo there and use Share → Send to laptop.

</details>

Still stuck? [Open an issue](https://github.com/Ankur17nith/fling/issues/new).

## Contributing

Fling is open to everyone. You do not have to write code to help.

- **Found a bug?** [Open an issue](https://github.com/Ankur17nith/fling/issues/new) with your phone, Linux distribution and desktop, what you did, and what happened instead. A screenshot helps.
- **Have an idea?** New features are welcome. [Tell me about it](https://github.com/Ankur17nith/fling/issues/new) and what you would use it for. Small ideas count too.
- **Want to write code?** Pull requests are welcome. For something large, open an issue first, so we can agree on it before you spend time on it.
- **Use another phone or desktop?** Reports from KDE Plasma, Hyprland and different phones are very useful, also when everything works.

To send a pull request:

1. Fork the repository and create a branch.
2. Make your change, with a test where it makes sense.
3. Run the tests below.
4. Open the pull request and say what it changes and why.

### Build from source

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

## How it works

<details>
<summary><b>Pairing, sending and syncing</b></summary>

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

To receive, the phone connects to the laptop and asks what is waiting. It does so while Fling is open, at every background sync, and all the time if Fling may read notifications. So the phone always starts the connection, and nothing on it can be reached from the network. With several phones paired, the first one that is connected takes the files.

The phone and the laptop each keep the whole to-do list, so both work offline. The phone syncs when you open the list or change something, and about every 15 minutes in the background. If both changed the same to-do, the newer change wins, except that a deleted to-do stays deleted. Ticked to-dos disappear the next day.

The phone sends its current notifications whenever they change. Clearing one in the notch does not clear it on the phone. Silent notifications, music players and downloads are left out. With the notch's switch off, the phone still sends them, but the laptop shows nothing. The switch in the app stops the sending.

Music controls use MPRIS, the standard way to control players on Linux. When a player gives a web address for the album cover, as Spotify does, Fling downloads that picture and keeps only the latest one, in `~/.cache/fling`.

Coding stats come straight from leetcode.com and codeforces.com, every 30 minutes and when you open the notch. They use your public profile, so Fling never needs a password. Without a username, Fling contacts neither site. The streak counts days with a submission. LeetCode's day starts at midnight UTC, and "at risk" means there is no submission yet today.

If the laptop's address changes, the phone asks the local network for it and checks the certificate again.

</details>

## Security

- The phone sends only to the laptop whose certificate was in the QR code.
- The laptop accepts files, to-dos and notifications only from phones that have the secret in that code, so **keep the code private**.
- Sent files stay where they are on the laptop; Fling keeps no copy. Texts are kept in memory only, except that a text from the phone is saved as a file when there is no notch to show it.
- Received files never replace existing ones, and are never opened automatically. An interrupted transfer leaves no half file.
- Notifications can hold private messages and codes. The laptop keeps them in memory only and never writes them to disk. Anyone who can see your screen can read them, so use the switch before you present.
- The pairing secret is left out of Android backups.

## Licence

Made by [Ankur Gupta](https://github.com/Ankur17nith). Fling is free to use, change and share under the [MIT Licence](LICENSE). The headings in the app use [Bricolage Grotesque](https://github.com/ateliertriay/bricolage), under the SIL Open Font Licence.
