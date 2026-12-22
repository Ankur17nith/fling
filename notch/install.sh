#!/bin/sh
# Installs the notch for the current user: an extension on GNOME, and a small
# program on every other desktop. Root is not needed.
set -eu

here=$(cd "$(dirname "$0")" && pwd)
data=${XDG_DATA_HOME:-$HOME/.local/share}
config=${XDG_CONFIG_HOME:-$HOME/.config}

install_gnome() {
    version=$(gnome-shell --version | sed 's/[^0-9]*\([0-9]*\).*/\1/')
    if [ "$version" -lt 46 ]; then
        echo "The notch needs GNOME 46 or newer. This is GNOME $version." >&2
        exit 1
    fi
    uuid=fling@ankur17nith.github.io
    target=$data/gnome-shell/extensions/$uuid
    rm -rf "$target"
    mkdir -p "$target"
    cp -r "$here/gnome/." "$target"
    glib-compile-schemas "$target/schemas"

    # GNOME finds new extensions at login, so switch it on for then.
    enabled=$(gsettings get org.gnome.shell enabled-extensions)
    case $enabled in
        *"'$uuid'"*) ;;
        *"[]") gsettings set org.gnome.shell enabled-extensions "['$uuid']" ;;
        *) gsettings set org.gnome.shell enabled-extensions "${enabled%]}, '$uuid']" ;;
    esac
    gsettings set org.gnome.shell disable-user-extensions false
    echo "Installed. Log out and back in, then press Super+T."
}

install_desktop() {
    if ! python3 -c '
import cairo, gi
gi.require_foreign("cairo")
gi.require_version("Gtk", "3.0")
from gi.repository import Gtk
' 2>/dev/null; then
        cat >&2 <<'END'
The notch needs GTK 3 for Python. Install it, then run this again:
  Fedora         sudo dnf install python3-gobject python3-cairo gtk3 gtk-layer-shell gobject-introspection
  Debian/Ubuntu  sudo apt install python3-gi python3-gi-cairo gir1.2-gtk-3.0 gir1.2-gtklayershell-0.1
  Arch           sudo pacman -S python-gobject python-cairo gtk3 gtk-layer-shell
  openSUSE       sudo zypper install python3-gobject python3-gobject-Gdk python3-cairo typelib-1_0-Gtk-3_0 typelib-1_0-GtkLayerShell-0_1
END
        exit 1
    fi
    program=$HOME/.local/bin/fling-notch
    mkdir -p "$HOME/.local/bin" "$config/autostart"
    install -m755 "$here/desktop/fling-notch" "$program"
    icons=${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor/scalable/actions
    mkdir -p "$icons"
    cp "$here/gnome/icons/"*.svg "$icons"
    cat > "$config/autostart/fling-notch.desktop" <<END
[Desktop Entry]
Type=Application
Name=Fling notch
Exec="$program"
NotShowIn=GNOME;
END
    cat <<END
Installed. It starts at your next login. To start it now:
  $program &
Bind this command to a shortcut such as Super+T:
  $program --toggle
Sway and Hyprland skip autostart entries, so add the first command to their config.
END
}

case ${XDG_CURRENT_DESKTOP:-} in
    *GNOME*) install_gnome ;;
    *) install_desktop ;;
esac
