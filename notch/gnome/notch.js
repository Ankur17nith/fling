import Clutter from 'gi://Clutter';
import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import GnomeDesktop from 'gi://GnomeDesktop';
import Pango from 'gi://Pango';
import St from 'gi://St';

import {GrabHelper} from 'resource:///org/gnome/shell/ui/grabHelper.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';

import {Backdrop} from './backdrop.js';

const OPEN_WIDTH = 380;
const LIST_HEIGHT = 220;
const NOTES_HEIGHT = 170;
const PILL_TEXT_WIDTH = 220;
const MORPH_MS = 320;
// How far the knob of the switch moves from the middle.
const KNOB_TRAVEL = 9;
const CARD_MS = 6000;
const THEMES = {
    // Floating themes keep a gap to the screen edge; the others hang from it.
    glass: {name: 'Glass', floating: true, blur: 0.62},
    frost: {name: 'Frost', floating: true, blur: 1},
    ink: {name: 'Ink'},
    paper: {name: 'Paper', floating: true},
    dusk: {name: 'Dusk'},
};
const GAP = 5;
const PICTURE = /\.(jpe?g|png|webp|gif)$/i;

function column(params) {
    const box = new St.BoxLayout(params);
    // GNOME 48 renamed this property.
    if ('orientation' in box)
        box.orientation = Clutter.Orientation.VERTICAL;
    else
        box.vertical = true;
    return box;
}

function label(text, style_class, params = {}) {
    const actor = new St.Label({text, style_class, y_align: Clutter.ActorAlign.CENTER, ...params});
    actor.clutter_text.ellipsize = Pango.EllipsizeMode.END;
    return actor;
}

function wrappingLabel(text, style_class) {
    const actor = label(text, style_class, {x_expand: true});
    actor.clutter_text.ellipsize = Pango.EllipsizeMode.NONE;
    actor.clutter_text.line_wrap = true;
    actor.clutter_text.line_wrap_mode = Pango.WrapMode.WORD_CHAR;
    return actor;
}

/**
 * The notch has these shapes: a pill with the clock and the next to-do, a card
 * for files or a notification that just arrived, and an open panel with
 * everything. One shape morphs between them.
 */
export class Notch {
    constructor({onAdd, onDone, onOpen, onTheme, onShowNotes, onClearNotes}) {
        this._onAdd = onAdd;
        this._onDone = onDone;
        this._onOpen = onOpen;
        this._onTheme = onTheme;
        this._onShowNotes = onShowNotes;
        this._onClearNotes = onClearNotes;
        this._banners = new Gio.Settings({schema_id: 'org.gnome.desktop.notifications'});
        this._theme = 'ink';
        this._todos = null;
        this._files = [];
        this._shape = null;

        this._shell = new St.Widget({
            style_class: 'fling-notch',
            clip_to_allocation: true,
            reactive: true,
            layout_manager: new Clutter.BinLayout(),
        });
        this._skin = new St.Widget({style_class: 'fling-skin', x_expand: true, y_expand: true});
        this._shell.add_child(this._skin);
        this._buildPill();
        this._buildFiles();
        this._buildNote();
        this._buildPanel();

        // The clock moves into the notch. The original keeps its place, so the
        // calendar still opens where it should.
        this._dateMenu = Main.panel.statusArea.dateMenu;
        this._dateMenu.opacity = 0;

        Main.layoutManager.addTopChrome(this._shell);
        this._grab = new GrabHelper(this._shell);
        this._monitorsId = Main.layoutManager.connect('monitors-changed', () => this._morph(this._shape, false));
        this._panelId = Main.layoutManager.panelBox.connect('notify::height', () => this._morph(this._shape, false));

        this._clock = new GnomeDesktop.WallClock();
        this._clockId = this._clock.connect('notify::clock', () => this._updatePill());
        this._updatePill();
        this._updateList();
        this._morph(this._pill, false);
    }

    _buildPill() {
        this._pill = new St.Button({style_class: 'fling-pill', can_focus: true, accessible_name: 'Fling'});
        const row = new St.BoxLayout({y_align: Clutter.ActorAlign.CENTER});
        this._time = label('', 'fling-time');
        this._dot = new St.Widget({style_class: 'fling-dot', y_align: Clutter.ActorAlign.CENTER});
        this._next = label('', 'fling-next');
        row.add_child(this._time);
        row.add_child(this._dot);
        row.add_child(this._next);
        this._pill.set_child(row);
        this._pill.connect('clicked', () => this.open());
        this._shell.add_child(this._pill);
    }

    _buildFiles() {
        this._filesCard = new St.BoxLayout({style_class: 'fling-files'});
        this._preview = new St.Icon({style_class: 'fling-preview', icon_size: 44});
        const text = column({y_align: Clutter.ActorAlign.CENTER, x_expand: true});
        this._filesTitle = label('', 'fling-title');
        this._filesName = label('', 'fling-muted');
        text.add_child(this._filesTitle);
        text.add_child(this._filesName);
        const openButton = this._textButton('Open', () => this._openFiles(false));
        const folderButton = this._textButton('Folder', () => this._openFiles(true));
        for (const child of [this._preview, text, openButton, folderButton])
            this._filesCard.add_child(child);
        this._shell.add_child(this._filesCard);
    }

    _buildNote() {
        this._noteCard = new St.Button({style_class: 'fling-note-card', x_align: Clutter.ActorAlign.FILL});
        this._noteCard.connect('clicked', () => this.open());
        this._shell.add_child(this._noteCard);
    }

    /** The app, who it is from, and the text of one notification. */
    _noteText({app, title, text, time}) {
        const box = column({x_expand: true, y_align: Clutter.ActorAlign.CENTER});
        const when = time ? `${app}  ${GLib.DateTime.new_from_unix_local(time / 1000).format('%H:%M')}` : app;
        box.add_child(label(when, 'fling-muted fling-small'));
        if (title)
            box.add_child(label(title, 'fling-time'));
        if (text)
            box.add_child(wrappingLabel(text, 'fling-text'));
        return box;
    }

    _buildPanel() {
        this._panel = column({style_class: 'fling-panel'});
        const header = new St.BoxLayout();
        this._bigTime = label('', 'fling-title', {x_expand: true});
        header.add_child(this._bigTime);
        this._swatches = {};
        for (const [id, {name}] of Object.entries(THEMES)) {
            const swatch = new St.Button({
                style_class: `fling-swatch fling-swatch-${id}`,
                accessible_name: `${name} theme`,
                can_focus: true, y_align: Clutter.ActorAlign.CENTER,
            });
            swatch.connect('clicked', () => this._onTheme(id));
            this._swatches[id] = swatch;
            header.add_child(swatch);
        }
        header.add_child(this._textButton('Calendar', () => {
            this.close();
            Main.panel.toggleCalendar();
        }));
        this._entry = new St.Entry({
            style_class: 'fling-entry',
            hint_text: 'Add a to-do',
            can_focus: true,
            x_expand: true,
        });
        this._entry.clutter_text.set_max_length(500);
        this._entry.clutter_text.connect('activate', () => this._submit());
        this._list = column({style_class: 'fling-list', x_expand: true});
        this._scroll = this._scrolled(this._list, LIST_HEIGHT);
        this._message = wrappingLabel('', 'fling-muted');
        this._stats = new St.BoxLayout({style_class: 'fling-stats', x_expand: true, visible: false});
        this._stats.layout_manager.homogeneous = true;
        for (const child of [header, this._entry, this._message, this._scroll, this._buildNotes(), this._stats])
            this._panel.add_child(child);
        this._shell.add_child(this._panel);
    }

    _scrolled(child, height) {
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

    _buildNotes() {
        this._notes = column({style_class: 'fling-notes', x_expand: true, visible: false});
        const header = new St.BoxLayout({style_class: 'fling-notes-header'});
        header.add_child(label('Phone notifications', 'fling-time', {x_expand: true}));
        this._clear = this._textButton('Clear', () => this._onClearNotes(this._noteKeys));
        const knob = new St.Widget({style_class: 'fling-knob'});
        this._switch = new St.Button({
            style_class: 'fling-switch', can_focus: true, toggle_mode: true, child: knob,
            accessible_name: 'Phone notifications', y_align: Clutter.ActorAlign.CENTER,
        });
        this._switch.connect('clicked', () => this._onShowNotes(this._switch.checked));
        header.add_child(this._clear);
        header.add_child(this._switch);
        this._noteList = column({style_class: 'fling-list', x_expand: true});
        this._noteScroll = this._scrolled(this._noteList, NOTES_HEIGHT);
        this._notes.add_child(header);
        this._notes.add_child(this._noteScroll);
        return this._notes;
    }

    _textButton(text, action) {
        const button = new St.Button({
            label: text, style_class: 'fling-button', can_focus: true,
            y_align: Clutter.ActorAlign.CENTER,
        });
        button.connect('clicked', action);
        return button;
    }

    setTheme(theme) {
        this._shell.remove_style_class_name(`fling-${this._theme}`);
        this._theme = theme in THEMES ? theme : 'ink';
        this._shell.add_style_class_name(`fling-${this._theme}`);
        for (const [id, swatch] of Object.entries(this._swatches)) {
            swatch.checked = id === this._theme;
            swatch[id === this._theme ? 'add_style_pseudo_class' : 'remove_style_pseudo_class']('selected');
        }
        this._updatePill();
        this._morph(this._shape, false);
    }

    /** @param {?object[]} todos the list, or null while Fling is not running */
    setTodos(todos) {
        this._todos = todos;
        this._updatePill();
        this._updateList();
        this._morph(this._shape, true);
    }

    /** The section stays hidden until a phone has sent notifications once. */
    setNotes({setUp, on, notes}) {
        this._notes.visible = setUp;
        this._switch.checked = on;
        this._switch.child.ease({
            translation_x: (on ? KNOB_TRAVEL : -KNOB_TRAVEL) * this._scale,
            duration: 150, mode: Clutter.AnimationMode.EASE_OUT_QUAD,
        });
        this._noteKeys = notes.map(note => note.key);
        this._noteList.destroy_all_children();
        for (const note of notes) {
            const row = new St.BoxLayout({style_class: 'fling-note', x_expand: true});
            row.add_child(this._noteText(note));
            const clear = new St.Button({
                style_class: 'fling-button fling-clear', can_focus: true, y_align: Clutter.ActorAlign.CENTER,
                child: new St.Icon({icon_name: 'window-close-symbolic', icon_size: 12}),
                accessible_name: `Clear ${note.app}, ${note.title}`,
            });
            clear.connect('clicked', () => this._onClearNotes([note.key]));
            row.add_child(clear);
            this._noteList.add_child(row);
        }
        this._clear.visible = this._noteScroll.visible = notes.length > 0;
        // Read or cleared on the phone, or switched off: stop showing it.
        if (!notes.length && this._shape === this._noteCard)
            this._showPill();
        if (this._shape === this._panel)
            this._morph(this._panel, true);
    }

    /** Shows a notification that just arrived, unless Do Not Disturb is on. */
    showNote(note) {
        if (this._shape === this._panel || !this._banners.get_boolean('show-banners'))
            return;
        this._noteCard.child?.destroy();
        this._noteCard.set_child(this._noteText(note));
        this._noteCard.accessible_name = [note.app, note.title, note.text].join(', ');
        this._showCard(this._noteCard);
    }

    /** @param {object[]} cards one for each coding site, ready to display */
    setStats(cards) {
        this._stats.destroy_all_children();
        for (const card of cards)
            this._stats.add_child(this._statsCard(card));
        this._stats.visible = cards.length > 0;
        if (this._shape === this._panel)
            this._morph(this._panel, true);
    }

    _statsCard({site, headline, lines, url}) {
        const button = new St.Button({
            style_class: 'fling-card', can_focus: true, x_expand: true, x_align: Clutter.ActorAlign.FILL,
            accessible_name: [site, headline, ...lines].join(', '),
        });
        const box = column({x_expand: true});
        box.add_child(label(site, 'fling-muted fling-small'));
        box.add_child(label(headline, 'fling-title'));
        for (const line of lines)
            box.add_child(label(line, 'fling-muted fling-small'));
        button.set_child(box);
        button.connect('clicked', () => {
            this.close();
            this._launch(url, `Fling could not open ${site}`);
        });
        return button;
    }

    _updatePill() {
        this._time.text = this._clock.clock;
        this._bigTime.text = this._clock.clock;
        const next = this._todos?.find(t => !t.done);
        this._dot.visible = this._next.visible = !!next;
        this._next.text = next?.text ?? '';
        // Long to-dos are shortened, so the notch stays a notch.
        this._next.style = null;
        const [, natural] = this._next.get_preferred_width(-1);
        const limit = PILL_TEXT_WIDTH * this._scale;
        this._next.style = natural > limit ? `width: ${PILL_TEXT_WIDTH}px;` : null;
        if (this._shape === this._pill)
            this._morph(this._pill, true);
    }

    _updateList() {
        this._list.destroy_all_children();
        for (const todo of this._todos ?? [])
            this._list.add_child(this._row(todo));
        this._scroll.visible = !!this._todos?.length;
        this._entry.visible = this._todos !== null;
        this._message.visible = !this._todos?.length;
        this._message.text = this._todos
            ? 'Nothing to do. Type above, or add one on your phone.'
            : 'Fling is not running. Start it with: fling install';
    }

    _row(todo) {
        const row = new St.Button({
            style_class: todo.done ? 'fling-row fling-done' : 'fling-row',
            can_focus: true, x_expand: true, x_align: Clutter.ActorAlign.FILL,
            toggle_mode: true, checked: todo.done,
            accessible_name: todo.text,
        });
        const box = new St.BoxLayout({x_expand: true});
        const ring = new St.Bin({style_class: 'fling-ring', y_align: Clutter.ActorAlign.CENTER});
        if (todo.done)
            ring.set_child(new St.Icon({icon_name: 'object-select-symbolic', icon_size: 12}));
        const text = wrappingLabel(todo.text, 'fling-text');
        if (todo.done)
            text.clutter_text.set_markup(`<s>${GLib.markup_escape_text(todo.text, -1)}</s>`);
        box.add_child(ring);
        box.add_child(text);
        row.set_child(box);
        row.connect('clicked', () => this._onDone(todo.id, !todo.done));
        return row;
    }

    async _submit() {
        const text = this._entry.text.trim();
        if (!text)
            return;
        // Keep what was typed until it is safely stored.
        if (await this._onAdd(text) && this._shell)
            this._entry.text = '';
    }

    /** @param {string[]} paths files that just arrived from the phone */
    showFiles(paths) {
        if (!paths.length)
            return;
        this._files = paths;
        const file = Gio.File.new_for_path(paths[0]);
        this._filesTitle.text = paths.length === 1 ? 'From your phone' : `${paths.length} files from your phone`;
        this._filesName.text = paths.length === 1 ? file.get_basename() : file.get_parent().get_basename();
        this._preview.gicon = PICTURE.test(paths[0])
            ? new Gio.FileIcon({file})
            : new Gio.ThemedIcon({name: 'folder-download-symbolic'});
        if (this._shape !== this._panel)
            this._showCard(this._filesCard);
    }

    _showPill() {
        this._clearTimer();
        this._morph(this._pill, true);
    }

    /** Shows a card for a few seconds. */
    _showCard(card) {
        this._morph(card, true);
        this._clearTimer();
        this._timer = GLib.timeout_add(GLib.PRIORITY_DEFAULT, CARD_MS, () => {
            // Wait while the pointer is on it.
            if (this._pointerInside())
                return GLib.SOURCE_CONTINUE;
            this._timer = 0;
            this._morph(this._pill, true);
            return GLib.SOURCE_REMOVE;
        });
    }

    _pointerInside() {
        const [x, y] = global.get_pointer();
        const [left, top] = this._shell.get_transformed_position();
        return x >= left && x < left + this._shell.width && y >= top && y < top + this._shell.height;
    }

    _openFiles(folder) {
        const file = Gio.File.new_for_path(this._files[0]);
        const target = folder || this._files.length > 1 ? file.get_parent() : file;
        this._launch(target.get_uri(), 'Fling could not open the file');
        this._showPill();
    }

    _launch(uri, failure) {
        Gio.AppInfo.launch_default_for_uri_async(uri,
            global.create_app_launch_context(0, -1), null, (_source, result) => {
                try {
                    Gio.AppInfo.launch_default_for_uri_finish(result);
                } catch (e) {
                    Main.notifyError(failure, e.message);
                }
            });
    }

    toggle() {
        if (this._shape === this._panel)
            this.close();
        else
            this.open();
    }

    open() {
        if (this._shape === this._panel)
            return;
        this._clearTimer();
        this._morph(this._panel, true);
        const grabbed = this._grab.grab({
            actor: this._shell,
            focus: this._entry.visible ? this._entry : this._panel,
            onUngrab: () => this._morph(this._pill, true),
        });
        if (grabbed)
            this._onOpen();
        else
            this._morph(this._pill, true);
    }

    close() {
        this._grab.ungrab({actor: this._shell});
    }

    get _scale() {
        return St.ThemeContext.get_for_stage(global.stage).scale_factor;
    }

    /** Shows one shape, and grows or shrinks the notch to fit it. */
    _morph(shape, animate) {
        if (!shape)
            return;
        const changed = shape !== this._shape;
        this._shape = shape;
        for (const child of [this._pill, this._filesCard, this._noteCard, this._panel]) {
            child.visible = child === shape;
            child.reactive = child === shape;
        }
        const monitor = Main.layoutManager.primaryMonitor;
        if (!monitor)
            return;
        this._shell.visible = true;
        const wide = shape !== this._pill;
        const width = wide
            ? Math.min(OPEN_WIDTH * this._scale, monitor.width)
            : shape.get_preferred_width(-1)[1];
        const {floating, blur} = THEMES[this._theme];
        const gap = floating ? GAP * this._scale : 0;
        const height = wide
            ? shape.get_preferred_height(width)[1]
            : Main.layoutManager.panelBox.height - 2 * gap;
        // The top bar is already behind the pill, so only open shapes need blur.
        if (wide && blur)
            this._backdrop ??= new Backdrop(this._shell);
        this._backdrop?.setBrightness(blur ?? 1);
        this._shell[wide ? 'add_style_class_name' : 'remove_style_class_name']('fling-open');

        const target = {
            x: monitor.x + Math.round((monitor.width - width) / 2),
            y: monitor.y + gap,
            width: Math.ceil(width),
            height: Math.ceil(height),
        };
        this._shell.remove_all_transitions();
        if (!animate) {
            this._shell.set(target);
            shape.opacity = 255;
            this._dropBackdrop();
            return;
        }
        this._shell.ease({
            ...target,
            duration: MORPH_MS,
            onComplete: () => this._dropBackdrop(),
            // A slight overshoot when it opens; a calm return when it closes.
            mode: wide && changed ? Clutter.AnimationMode.EASE_OUT_BACK : Clutter.AnimationMode.EASE_OUT_CUBIC,
        });
        if (changed) {
            shape.opacity = 0;
            shape.ease({opacity: 255, duration: MORPH_MS, mode: Clutter.AnimationMode.EASE_OUT_QUAD});
        }
    }

    _dropBackdrop() {
        if (this._shape !== this._pill && THEMES[this._theme].blur)
            return;
        this._backdrop?.destroy();
        this._backdrop = null;
    }

    _clearTimer() {
        if (this._timer)
            GLib.source_remove(this._timer);
        this._timer = 0;
    }

    destroy() {
        this._clearTimer();
        if (this._grab.grabbed)
            this._grab.ungrab({actor: this._shell});
        this._clock.disconnect(this._clockId);
        Main.layoutManager.disconnect(this._monitorsId);
        Main.layoutManager.panelBox.disconnect(this._panelId);
        this._dateMenu.opacity = 255;
        this._shell.remove_all_transitions();
        this._backdrop?.destroy();
        this._backdrop = null;
        this._shell.destroy();
        this._shell = null;
        this._shape = null;
    }
}
