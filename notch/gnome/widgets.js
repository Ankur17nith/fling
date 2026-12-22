import Clutter from 'gi://Clutter';
import Gio from 'gi://Gio';
import Pango from 'gi://Pango';
import St from 'gi://St';

export function column(params) {
    const box = new St.BoxLayout(params);
    // GNOME 48 renamed this property.
    if ('orientation' in box)
        box.orientation = Clutter.Orientation.VERTICAL;
    else
        box.vertical = true;
    return box;
}

export function label(text, style_class, params = {}) {
    const actor = new St.Label({text, style_class, y_align: Clutter.ActorAlign.CENTER, ...params});
    actor.clutter_text.ellipsize = Pango.EllipsizeMode.END;
    return actor;
}

export function wrappingLabel(text, style_class) {
    const actor = label(text, style_class, {x_expand: true});
    actor.clutter_text.ellipsize = Pango.EllipsizeMode.NONE;
    actor.clutter_text.line_wrap = true;
    actor.clutter_text.line_wrap_mode = Pango.WrapMode.WORD_CHAR;
    return actor;
}

/** The text of a page that has nothing to show yet. */
export function message(text) {
    return wrappingLabel(text, 'fling-message fling-muted');
}

export function scrolled(child, height) {
    const scroll = new St.ScrollView({
        hscrollbar_policy: St.PolicyType.NEVER,
        vscrollbar_policy: St.PolicyType.AUTOMATIC,
        overlay_scrollbars: true,
        x_expand: true,
        style: `max-height: ${height}px;`,
    });
    scroll.set_child(child);
    return scroll;
}

export function textButton(text, action) {
    const button = new St.Button({
        label: text, style_class: 'fling-button', can_focus: true, y_align: Clutter.ActorAlign.CENTER,
    });
    button.connect('clicked', action);
    return button;
}

/** One of Fling's own icons, which look the same with every icon theme. */
export function symbol(icons, name, icon_size) {
    return new St.Icon({gicon: symbolIcon(icons, name), icon_size, x_align: Clutter.ActorAlign.CENTER});
}

export function symbolIcon(icons, name) {
    return new Gio.FileIcon({file: icons.get_child(`fling-${name}-symbolic.svg`)});
}

/** @param {?string} path a picture on this laptop */
export function coverStyle(path) {
    return path
        ? `background-image: url("${Gio.File.new_for_path(path).get_uri()}"); background-size: cover;`
        : null;
}
