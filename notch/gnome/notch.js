import Clutter from 'gi://Clutter';
import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import GnomeDesktop from 'gi://GnomeDesktop';
import St from 'gi://St';

import * as Main from 'resource:///org/gnome/shell/ui/main.js';

import {Backdrop} from './backdrop.js';
import {MusicPage, SoundBars} from './music.js';
import {asLink, SharePage, shorten} from './share.js';
import {coverStyle, column, label, message, scrolled, symbol, textButton, wrappingLabel} from './widgets.js';

const OPEN_WIDTH = 400;
const PADDING = 18;
const LIST_HEIGHT = 300;
const SHOULDER = 12;
const CLOSED_SHOULDER = 8;
// The closed notch ends this far above the lower edge of the top bar, so it
// never covers a window. The styles keep its text level with the bar's.
const GAP = 4;
// On a solid bar of its own colour, it hangs this far below instead.
const DROP = 6;
const MORPH_MS = 320;
// Clicks this close to the closed notch still count, in pixels.
const REACH = 16;
// A second click at the same place, within this time, is part of a double click.
const DOUBLE_MS = 500;
const DOUBLE_REACH = 8;
const CARD_MS = 6000;
// How often the open notch looks for a click elsewhere.
const WATCH_MS = 30;
// How far the knob of the switch moves from the middle.
const KNOB_TRAVEL = 9;
const THEMES = {
    glass: {name: 'Glass', glass: {dim: 0.55, shine: 0.2}},
    frost: {name: 'Frost', glass: {dim: 0, shine: 0.35}},
    ink: {name: 'Ink'},
    paper: {name: 'Paper'},
    dusk: {name: 'Dusk'},
};
const TABS = {todo: 'To-do', music: 'Music', phone: 'Phone', stats: 'Stats', settings: 'Settings'};
// A number and what it counts, like "60 easy".
const NUMBER = /^(\d+) (.+)$/;
const PICTURE = /\.(jpe?g|png|webp|gif)$/i;

/** Whether the main button, or a finger, just went down. */
function isPress(event) {
    const type = event.type();
    return type === Clutter.EventType.TOUCH_BEGIN ||
        (type === Clutter.EventType.BUTTON_PRESS && event.get_button() === Clutter.BUTTON_PRIMARY);
}

/**
 * The notch hangs from the top edge of the screen, like the one of a phone.
 * Closed, it is glass or black, depending on the theme, and shows the clock. It
 * grows into a card for files or a notification that just arrived, or into a
 * panel that shows one page at a time.
 */
export class Notch {
    /**
     * @param {Gio.File} icons the folder with Fling's own icons
     * @param {object} actions what to call when the user does something
     */
    constructor(icons, actions) {
        this._icons = icons;
        this._actions = actions;
        this._theme = 'ink';
        this._tab = 'todo';
        this._todos = null;
        this._files = [];
        this._text = '';
        this._noteKeys = [];
        this._shape = null;
        this._banners = new Gio.Settings({schema_id: 'org.gnome.desktop.notifications'});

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
        this._buildText();
        this._buildPanel();

        // The clock moves into the notch. The original keeps its place, so the
        // calendar still opens where it should.
        this._dateMenu = Main.panel.statusArea.dateMenu;
        this._dateMenu.opacity = 0;

        Main.layoutManager.addTopChrome(this._shell);
        this._shoulders = [this._buildShoulder(false), this._buildShoulder(true)];
        this._buildTarget();
        global.focus_manager.add_group(this._shell);
        this._shell.connect('key-press-event', (_, event) => {
            if (event.get_key_symbol() !== Clutter.KEY_Escape || this._shape !== this._panel)
                return Clutter.EVENT_PROPAGATE;
            this.close();
            return Clutter.EVENT_STOP;
        });
        this._monitorsId = Main.layoutManager.connect('monitors-changed', () => this._morph(this._shape, false));
        this._panelId = Main.layoutManager.panelBox.connect('notify::height', () => this._morph(this._shape, false));
        // The bar may turn solid or see-through, for example with other extensions.
        this._barStyleId = Main.panel.connect('style-changed', () => {
            if (this._shape === this._pill)
                this._morph(this._pill, false);
        });
        this._fullscreenId = global.display.connect('in-fullscreen-changed', () => this._updateVisible());

        this._clock = new GnomeDesktop.WallClock();
        this._clockId = this._clock.connect('notify::clock', () => this._updatePill());
        this._shape = this._pill;
        this.setTodos(null);
        this._selectTab('todo');
        this._updatePill();
        this._morph(this._pill, false);
    }

    /** The curve between the notch and the screen edge, on one side. */
    _buildShoulder(right) {
        const shoulder = new St.DrawingArea({style_class: 'fling-shoulder'});
        shoulder.connect('repaint', area => {
            const cr = area.get_context();
            const [size] = area.get_surface_size();
            const {red, green, blue, alpha} = area.get_theme_node().get_foreground_color();
            cr.setSourceRGBA(red / 255, green / 255, blue / 255, alpha / 255);
            if (right) {
                cr.moveTo(0, 0);
                cr.lineTo(0, size);
                cr.arc(size, size, size, Math.PI, 1.5 * Math.PI);
            } else {
                cr.moveTo(size, 0);
                cr.lineTo(size, size);
                cr.arcNegative(0, size, size, 0, -Math.PI / 2);
            }
            cr.closePath();
            cr.fill();
            cr.$dispose();
        });
        Main.layoutManager.addTopChrome(shoulder);
        this._shell.bind_property('visible', shoulder, 'visible', 0);
        return shoulder;
    }

    /**
     * An invisible area over the closed notch, a little larger than it, so
     * that a click does not have to be exact.
     */
    _buildTarget() {
        this._target = new St.Widget({reactive: true, track_hover: true});
        this._openOnPress(this._target);
        this._target.connect('notify::hover', () =>
            this._pill[this._target.hover ? 'add_style_pseudo_class' : 'remove_style_pseudo_class']('hover'));
        Main.layoutManager.addTopChrome(this._target);
        this._clockPlaceId = this._dateMenu.container.connect('notify::allocation', () => this._placeTarget());

        // The second half of a double click would land on a tab.
        this._shell.connect('captured-event', (_, event) =>
            isPress(event) && this._isDoubleClick(event) ? Clutter.EVENT_STOP : Clutter.EVENT_PROPAGATE);
    }

    /** Opens the notch as soon as the button goes down on this actor. */
    _openOnPress(actor, tab) {
        actor.connect('event', (_, event) => {
            // Leave presses on something inside it, like a button, alone.
            if (!isPress(event) || global.stage.get_event_actor(event) !== actor)
                return Clutter.EVENT_PROPAGATE;
            this._openedAt = {time: GLib.get_monotonic_time(), place: event.get_coords()};
            this.open(tab);
            return Clutter.EVENT_STOP;
        });
    }

    _isDoubleClick(event) {
        if (!this._openedAt || GLib.get_monotonic_time() - this._openedAt.time > DOUBLE_MS * 1000)
            return false;
        const [x, y] = event.get_coords();
        const [openedX, openedY] = this._openedAt.place;
        return Math.hypot(x - openedX, y - openedY) <= DOUBLE_REACH * this._scale;
    }

    _placeTarget() {
        const {x, y, width, height} = this._shell;
        let left = x - REACH * this._scale;
        let right = x + width + REACH * this._scale;
        // Cover the hidden clock, which would open the calendar instead.
        const clock = this._dateMenu.container;
        const [clockX] = clock.get_transformed_position();
        if (clock.mapped && clockX < right && clockX + clock.width > left) {
            left = Math.min(left, clockX);
            right = Math.max(right, clockX + clock.width);
        }
        this._target.set({
            x: Math.floor(left), y, width: Math.ceil(right - left),
            height: Math.max(height, Main.layoutManager.panelBox.height),
        });
    }

    /** Against a solid bar, the closed notch curves out of the bar instead. */
    get _growsFromBar() {
        return this._shape === this._pill && !THEMES[this._theme].glass && Main.panel.get_theme_node().get_background_color().alpha > 200;
    }

    _placeShoulders() {
        const {x, y, width} = this._shell;
        const [left, right] = this._shoulders;
        const solid = this._growsFromBar;
        const size = (solid ? DROP : this._shape === this._pill ? CLOSED_SHOULDER : SHOULDER) * this._scale;
        const top = y + (solid ? Main.layoutManager.panelBox.height : 0);
        left.set({x: x - size, y: top, width: size, height: size});
        right.set({x: x + width, y: top, width: size, height: size});
        this._placeTarget();
    }

    _buildPill() {
        this._pill = new St.Button({
            style_class: 'fling-pill', can_focus: true, x_expand: true, y_expand: true, accessible_name: 'Fling',
        });
        const row = new St.BoxLayout({style_class: 'fling-pill-row', y_align: Clutter.ActorAlign.CENTER});
        this._pillCover = new St.Widget({style_class: 'fling-pill-cover', y_align: Clutter.ActorAlign.CENTER, visible: false});
        this._time = label('', 'fling-strong');
        this._bars = new SoundBars();
        this._count = new St.BoxLayout({style_class: 'fling-count', visible: false});
        this._count.add_child(new St.Widget({style_class: 'fling-dot', y_align: Clutter.ActorAlign.CENTER}));
        this._countText = label('', 'fling-strong');
        this._count.add_child(this._countText);
        for (const child of [this._pillCover, this._time, this._count, this._bars.actor])
            row.add_child(child);
        this._pill.set_child(row);
        // For the keyboard; the pointer uses the larger area of _buildTarget.
        this._pill.connect('clicked', () => this.open());
        this._shell.add_child(this._pill);
    }

    _buildFiles() {
        this._filesCard = new St.BoxLayout({style_class: 'fling-files', x_expand: true});
        this._openOnPress(this._filesCard);
        this._preview = new St.Icon({style_class: 'fling-preview', icon_size: 44});
        const text = column({y_align: Clutter.ActorAlign.CENTER, x_expand: true});
        this._filesTitle = label('', 'fling-title');
        this._filesName = label('', 'fling-muted');
        text.add_child(this._filesTitle);
        text.add_child(this._filesName);
        const openButton = textButton('Open', () => this._openFiles(false));
        const folderButton = textButton('Folder', () => this._openFiles(true));
        for (const child of [this._preview, text, openButton, folderButton])
            this._filesCard.add_child(child);
        this._shell.add_child(this._filesCard);
    }

    _buildNote() {
        this._noteCard = new St.Button({style_class: 'fling-note-card', x_expand: true, x_align: Clutter.ActorAlign.FILL});
        this._noteCard.connect('clicked', () => this.open('phone'));
        this._openOnPress(this._noteCard, 'phone');
        this._shell.add_child(this._noteCard);
    }

    /** Shows a text from the phone, or how sending went. */
    _buildText() {
        this._textCard = column({style_class: 'fling-text-card', x_expand: true});
        this._openOnPress(this._textCard, 'phone');
        this._textTitle = label('', 'fling-title', {x_expand: true});
        this._textBody = wrappingLabel('', 'fling-text');
        this._textOpen = textButton('Open', () => this._openLink(asLink(this._text)));
        this._textCopy = textButton('Copy', () => this._copy(this._text));
        const top = new St.BoxLayout({style_class: 'fling-page-header'});
        for (const child of [this._textTitle, this._textOpen, this._textCopy])
            top.add_child(child);
        this._textCard.add_child(top);
        this._textCard.add_child(this._textBody);
        this._shell.add_child(this._textCard);
    }

    /** The app, who it is from, and the text of one notification. */
    _noteText({app, title, text, time}) {
        const box = column({x_expand: true, y_align: Clutter.ActorAlign.CENTER});
        const when = time ? `${app}  ${GLib.DateTime.new_from_unix_local(time / 1000).format('%H:%M')}` : app;
        box.add_child(label(when, 'fling-muted fling-small'));
        if (title)
            box.add_child(label(title, 'fling-strong'));
        if (text)
            box.add_child(wrappingLabel(text, 'fling-text'));
        return box;
    }

    // The panel: a row of tabs, and the page of the chosen one.

    _buildPanel() {
        this._panel = column({style_class: 'fling-panel', can_focus: true, x_expand: true});
        const row = new St.BoxLayout({style_class: 'fling-tabs', x_expand: true});
        row.layout_manager.homogeneous = true;
        this._tabs = {};
        for (const [id, name] of Object.entries(TABS)) {
            const box = column({x_align: Clutter.ActorAlign.CENTER});
            const text = label(name, 'fling-tab-name', {x_align: Clutter.ActorAlign.CENTER});
            box.add_child(symbol(this._icons, id, 18));
            box.add_child(text);
            const button = new St.Button({
                style_class: 'fling-tab', child: box, can_focus: true, x_expand: true, accessible_name: name,
            });
            button.connect('clicked', (_, mouseButton) => this._selectTab(id, !mouseButton));
            this._tabs[id] = {button, text};
            row.add_child(button);
        }
        this._panel.add_child(row);

        this._music = new MusicPage(this._icons, (OPEN_WIDTH - 2 * PADDING) * this._scale, this._actions);
        this._pages = {
            todo: this._buildTodoPage(),
            music: this._music.actor,
            phone: this._buildPhonePage(),
            stats: this._buildStatsPage(),
            settings: this._buildSettingsPage(),
        };
        this._offline = message('Fling is not running. Start it with: fling install');
        for (const page of [this._offline, ...Object.values(this._pages)])
            this._panel.add_child(page);
        this._shell.add_child(this._panel);
    }

    _buildTodoPage() {
        const page = column({style_class: 'fling-page'});
        this._entry = new St.Entry({
            style_class: 'fling-entry', hint_text: 'Add a to-do', can_focus: true, x_expand: true,
        });
        this._entry.clutter_text.set_max_length(500);
        this._entry.clutter_text.connect('activate', () => this._submit());
        this._list = column({style_class: 'fling-list', x_expand: true});
        this._scroll = scrolled(this._list, LIST_HEIGHT);
        this._nothing = message('Nothing to do. Type above, or add one on your phone.');
        for (const child of [this._entry, this._nothing, this._scroll])
            page.add_child(child);
        return page;
    }

    _buildPhonePage() {
        const page = column({style_class: 'fling-page'});
        this._share = new SharePage({
            text: text => this._actions.onText(text),
            files: () => {
                // Leave the screen to the file window.
                this.close();
                this._actions.onFiles();
            },
            cancel: () => this._actions.onCancel(),
            copy: text => this._copy(text),
            open: link => this._openLink(link),
            clear: () => this._actions.onClearText(),
            resize: () => this._refit(),
        });
        this._phoneHeader = new St.BoxLayout({style_class: 'fling-page-header'});
        this._phoneHeader.add_child(label('Phone notifications', 'fling-title', {x_expand: true}));
        this._clear = textButton('Clear', () => this._actions.onClearNotes(this._noteKeys));
        this._switch = new St.Button({
            style_class: 'fling-switch', can_focus: true, toggle_mode: true,
            child: new St.Widget({style_class: 'fling-knob'}),
            accessible_name: 'Phone notifications', y_align: Clutter.ActorAlign.CENTER,
        });
        this._switch.connect('clicked', () => this._actions.onShowNotes(this._switch.checked));
        this._phoneHeader.add_child(this._clear);
        this._phoneHeader.add_child(this._switch);
        this._phoneMessage = message('');
        this._noteList = column({style_class: 'fling-list', x_expand: true});
        this._noteScroll = scrolled(this._noteList, LIST_HEIGHT);
        for (const child of [this._share.actor, this._phoneHeader, this._phoneMessage, this._noteScroll])
            page.add_child(child);
        this.setNotes({setUp: false, on: false, notes: []});
        return page;
    }

    _buildStatsPage() {
        const page = column({style_class: 'fling-page'});
        this._stats = column({style_class: 'fling-stats', x_expand: true});
        this._noStats = message('See your LeetCode and Codeforces stats here. In a terminal, run:\n' +
            'fling stats leetcode YOUR_USERNAME\nfling stats codeforces YOUR_HANDLE');
        page.add_child(this._stats);
        page.add_child(this._noStats);
        return page;
    }

    _buildSettingsPage() {
        const page = column({style_class: 'fling-page'});
        page.add_child(label('Theme', 'fling-title'));
        const row = new St.BoxLayout({x_expand: true});
        row.layout_manager.homogeneous = true;
        this._swatches = {};
        for (const [id, {name}] of Object.entries(THEMES)) {
            const box = column({style_class: 'fling-theme-box', x_align: Clutter.ActorAlign.CENTER});
            box.add_child(new St.Widget({
                style_class: `fling-swatch fling-swatch-${id}`, x_align: Clutter.ActorAlign.CENTER,
            }));
            box.add_child(label(name, 'fling-tab-name', {x_align: Clutter.ActorAlign.CENTER}));
            const button = new St.Button({
                style_class: 'fling-tab', child: box, can_focus: true, x_expand: true, accessible_name: `${name} theme`,
            });
            button.connect('clicked', () => this._actions.onTheme(id));
            this._swatches[id] = button;
            row.add_child(button);
        }
        page.add_child(row);
        this._calendar = textButton('Open calendar', () => {
            this.close();
            Main.panel.toggleCalendar();
        });
        this._calendar.x_align = Clutter.ActorAlign.START;
        page.add_child(this._calendar);
        return page;
    }

    /** @param {boolean} byKey keeps the keyboard focus on the tab */
    _selectTab(id, byKey = false) {
        this._tab = id;
        for (const [other, {button}] of Object.entries(this._tabs))
            button[other === id ? 'add_style_pseudo_class' : 'remove_style_pseudo_class']('selected');
        this._updatePage();
        // Someone may be typing in another window, so leave the keyboard there.
        if (this._shape === this._panel && this._hasKeyboard)
            (byKey ? this._tabs[id].button : this._focusTarget()).grab_key_focus();
    }

    _updatePage() {
        const offline = this._todos === null && this._tab !== 'settings';
        this._offline.visible = offline;
        for (const [id, page] of Object.entries(this._pages))
            page.visible = id === this._tab && !offline;
        this._music.setShown(this._shape === this._panel && this._pages.music.visible);
        this._refit();
    }

    _focusTarget() {
        if (!this._todos)
            return this._panel;
        return {todo: this._entry, phone: this._share.entry}[this._tab] ?? this._panel;
    }

    /** Follows the size of the open page. */
    _refit() {
        if (this._shape === this._panel)
            this._morph(this._panel, true);
    }

    setTheme(theme) {
        const widgets = [this._shell, ...this._shoulders];
        widgets.forEach(widget => widget.remove_style_class_name(`fling-${this._theme}`));
        this._theme = theme in THEMES ? theme : 'ink';
        widgets.forEach(widget => widget.add_style_class_name(`fling-${this._theme}`));
        for (const [id, swatch] of Object.entries(this._swatches))
            swatch[id === this._theme ? 'add_style_pseudo_class' : 'remove_style_pseudo_class']('selected');
        this._morph(this._shape, false);
    }

    /** @param {?object[]} todos the list, or null while Fling is not running */
    setTodos(todos) {
        this._todos = todos;
        // The focused row is about to go, and the keyboard with it.
        const focus = global.stage.key_focus;
        const focused = !!focus && this._list.contains(focus);
        this._list.destroy_all_children();
        for (const todo of todos ?? [])
            this._list.add_child(this._row(todo));
        this._scroll.visible = !!todos?.length;
        this._nothing.visible = !todos?.length;
        const open = todos?.filter(todo => !todo.done).length ?? 0;
        this._tabs.todo.text.text = open ? `To-do (${open})` : 'To-do';
        this._countText.text = `${open}`;
        this._open = open;
        this._updatePill();
        this._updatePage();
        if (focused && this._shape === this._panel)
            this._focusTarget().grab_key_focus();
    }

    /** @param {?object} song what plays now, or null */
    setMusic(song) {
        this._playing = !!song?.playing;
        this._pillCover.style = coverStyle(song?.cover);
        this._pillCover.visible = this._playing && !!song.cover;
        this._music.setSong(song);
        this._updatePill();
        this._refit();
    }

    _updatePill() {
        this._time.text = this._clock.clock;
        // Music takes the place of the number of to-dos, so the notch stays small.
        this._count.visible = !this._playing && this._open > 0;
        this._bars.setPlaying(this._playing && this._shape === this._pill);
        this._pill.accessible_name = `Fling, ${this._clock.clock}, ${this._open} to do`;
        if (this._shape === this._pill)
            this._morph(this._pill, true);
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
        row.connect('clicked', () => this._actions.onDone(todo.id, !todo.done));
        const remove = new St.Button({
            style_class: 'fling-control fling-clear fling-muted', can_focus: true, y_align: Clutter.ActorAlign.CENTER,
            child: new St.Icon({icon_name: 'window-close-symbolic', icon_size: 12}),
            accessible_name: `Delete ${todo.text}`,
        });
        remove.connect('clicked', () => this._actions.onDelete(todo.id));
        const line = new St.BoxLayout({style_class: 'fling-todo', x_expand: true});
        line.add_child(row);
        line.add_child(remove);
        return line;
    }

    async _submit() {
        const text = this._entry.text.trim();
        if (!text)
            return;
        // Keep what was typed until it is safely stored.
        if (await this._actions.onAdd(text) && this._shell)
            this._entry.text = '';
    }

    /** @param {object} state the switch, and what is on the phone now */
    setNotes({setUp, on, notes}) {
        this._phoneHeader.visible = setUp;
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
            clear.connect('clicked', () => this._actions.onClearNotes([note.key]));
            row.add_child(clear);
            this._noteList.add_child(row);
        }
        this._clear.visible = this._noteScroll.visible = notes.length > 0;
        this._phoneMessage.visible = !notes.length;
        if (!setUp)
            this._phoneMessage.text = 'To see your phone’s notifications here, turn on “Show notifications on laptop” in the Fling app.';
        else
            this._phoneMessage.text = on ? 'Nothing new on your phone.' : 'Notifications are off.';
        this._tabs.phone.text.text = notes.length ? `Phone (${notes.length})` : 'Phone';
        // Read or cleared on the phone, or switched off: stop showing it.
        if (!notes.length && this._shape && this._shape === this._noteCard)
            this._showPill();
        this._refit();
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
    setOutbox(connected, names) {
        this._share.setOutbox(connected, names);
    }

    /** @param {boolean} isNew whether it just arrived */
    setText(text, isNew) {
        this._text = text;
        this._share.setText(text);
        if (isNew)
            this._showText('From your phone', text, true);
    }

    /** Says how sending to the phone went. */
    showMessage(title, text) {
        this._share.setMessage(`${title}: ${text}`);
        this._showText(title, text, false);
    }

    _showText(title, text, canCopy) {
        if (this._shape === this._panel)
            return;
        this._textTitle.text = title;
        this._textBody.text = shorten(text);
        this._textCopy.visible = canCopy;
        this._textOpen.visible = canCopy && !!asLink(text);
        this._showCard(this._textCard);
    }

    _copy(text) {
        St.Clipboard.get_default().set_text(St.ClipboardType.CLIPBOARD, text);
        this._closeAny();
    }

    _openLink(link) {
        this._launch(link, 'Fling could not open the link');
        this._closeAny();
    }

    _closeAny() {
        if (this._shape === this._panel)
            this.close();
        else
            this._showPill();
    }

    setStats(cards) {
        this._stats.destroy_all_children();
        for (const card of cards)
            this._stats.add_child(this._statsCard(card));
        this._stats.visible = cards.length > 0;
        this._noStats.visible = !cards.length;
        this._refit();
    }

    /** The site and its main number, with the smaller numbers in a row below. */
    _statsCard({site, headline, lines, url}) {
        const button = new St.Button({
            style_class: 'fling-card', can_focus: true, x_expand: true, x_align: Clutter.ActorAlign.FILL,
            accessible_name: [site, headline, ...lines].join(', '),
        });
        const box = column({style_class: 'fling-card-box', x_expand: true});
        const top = new St.BoxLayout({x_expand: true});
        const name = column({x_expand: true, y_align: Clutter.ActorAlign.CENTER});
        name.add_child(label(site, 'fling-title'));
        const numbers = new St.BoxLayout({x_expand: true});
        numbers.layout_manager.homogeneous = true;
        for (const line of lines) {
            const [, value, meaning] = NUMBER.exec(line) ?? [];
            if (value)
                numbers.add_child(this._number(value, meaning, 'fling-number'));
            else
                name.add_child(wrappingLabel(line, 'fling-muted fling-small'));
        }
        const [, value, meaning] = NUMBER.exec(headline) ?? [];
        top.add_child(name);
        top.add_child(value ? this._number(value, meaning, 'fling-big-number', Clutter.ActorAlign.END) : label(headline, 'fling-strong'));
        box.add_child(top);
        if (numbers.get_n_children())
            box.add_child(numbers);
        else
            numbers.destroy();
        button.set_child(box);
        button.connect('clicked', () => {
            this.close();
            this._launch(url, `Fling could not open ${site}`);
        });
        return button;
    }

    _number(value, meaning, style_class, x_align = Clutter.ActorAlign.START) {
        const box = column({x_expand: x_align === Clutter.ActorAlign.START});
        box.add_child(label(value, style_class, {x_align}));
        box.add_child(label(meaning, 'fling-muted fling-small', {x_align}));
        return box;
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
        return this._isInside(...global.get_pointer());
    }

    _isInside(x, y) {
        const [left, top] = this._shell.get_transformed_position();
        return x >= left && x < left + this._shell.width && y >= top && y < top + this._shell.height;
    }

    /** Opens the to-do page, or closes the notch. */
    toggle() {
        if (this._shape === this._panel)
            this.close();
        else
            this.open('todo', true);
    }

    /**
     * The rest of the screen stays usable: other windows keep the keyboard, and
     * screenshots work, which they would not during a modal grab.
     * @param {string} tab the page to show; the last one by default
     * @param {boolean} byKey whether to start typing in the notch at once
     */
    open(tab = this._tab, byKey = false) {
        if (this._shape === this._panel)
            return;
        this._clearTimer();
        this._share.setMessage('');
        this._selectTab(tab);
        this._morph(this._panel, true);
        if (byKey)
            this._focusTarget().grab_key_focus();
        this._watchClicks();
        this._updatePage();
        this._actions.onOpen();
    }

    close() {
        if (this._shape !== this._panel)
            return;
        this._stopWatching();
        const hadKeyboard = this._hasKeyboard;
        this._morph(this._pill, true);
        // Gives the keyboard back to the window that had it.
        if (hadKeyboard)
            global.stage.set_key_focus(null);
    }

    get _hasKeyboard() {
        const focus = global.stage.key_focus;
        return !!focus && this._shell.contains(focus);
    }

    /**
     * Closes the panel on a click anywhere else, which still reaches what was
     * clicked. Clicks on windows never pass through GNOME Shell's own events,
     * so this looks at the button itself.
     */
    _watchClicks() {
        const isDown = () => (global.get_pointer()[2] & Clutter.ModifierType.BUTTON1_MASK) !== 0;
        let wasDown = isDown();
        this._watchId = GLib.timeout_add(GLib.PRIORITY_DEFAULT, WATCH_MS, () => {
            const down = isDown();
            const pressed = down && !wasDown;
            wasDown = down;
            if (!pressed || this._pointerInside() || this._isForTool())
                return GLib.SOURCE_CONTINUE;
            this._watchId = 0;
            this.close();
            return GLib.SOURCE_REMOVE;
        });
        this._pressId = global.stage.connect('captured-event', (_, event) => {
            if (event.type() === Clutter.EventType.TOUCH_BEGIN && !this._isInside(...event.get_coords()) && !this._isForTool())
                this.close();
            return Clutter.EVENT_PROPAGATE;
        });
    }

    _stopWatching() {
        if (this._watchId)
            GLib.source_remove(this._watchId);
        if (this._pressId)
            global.stage.disconnect(this._pressId);
        this._watchId = this._pressId = 0;
    }

    /** Whether clicks belong to the screenshot tool or the on-screen keyboard. */
    _isForTool() {
        return Main.screenshotUI?.visible || Main.layoutManager.keyboardBox.contains(
            global.stage.get_actor_at_pos(Clutter.PickMode.REACTIVE, ...global.get_pointer().slice(0, 2)));
    }

    get _scale() {
        return St.ThemeContext.get_for_stage(global.stage).scale_factor;
    }

    /** Leaves full-screen videos and games alone, except when asked for. */
    _updateVisible() {
        const monitor = Main.layoutManager.primaryMonitor;
        this._shell.visible = !!monitor && (this._shape === this._panel || !monitor.inFullscreen);
        this._target.visible = this._shell.visible && this._shape === this._pill;
    }

    /** Shows one shape, and grows or shrinks the notch to fit it. */
    _morph(shape, animate) {
        if (!shape)
            return;
        const changed = shape !== this._shape;
        this._shape = shape;
        for (const child of [this._pill, this._filesCard, this._noteCard, this._textCard, this._panel]) {
            child.visible = child === shape;
            child.reactive = child === shape;
        }
        this._bars.setPlaying(this._playing && shape === this._pill);
        if (shape !== this._panel)
            this._music.setShown(false);
        this._updateVisible();
        const monitor = Main.layoutManager.primaryMonitor;
        if (!monitor)
            return;
        const wide = shape !== this._pill;
        const width = wide
            ? Math.min(OPEN_WIDTH * this._scale, monitor.width)
            : shape.get_preferred_width(-1)[1];
        const height = wide
            ? shape.get_preferred_height(width)[1]
            : Main.layoutManager.panelBox.height + (this._growsFromBar ? DROP : -GAP) * this._scale;
        const {glass} = THEMES[this._theme];
        if (glass) {
            this._backdrop ??= new Backdrop(this._shell);
            this._backdrop.setLook(glass, wide ? 28 : 14, wide ? SHOULDER : CLOSED_SHOULDER);
        }
        this._shell[this._growsFromBar ? 'add_style_class_name' : 'remove_style_class_name']('fling-on-bar');
        for (const widget of [this._shell, ...this._shoulders])
            widget[wide ? 'add_style_class_name' : 'remove_style_class_name']('fling-open');

        const target = {
            x: monitor.x + Math.round((monitor.width - width) / 2),
            y: monitor.y,
            width: Math.ceil(width),
            height: Math.ceil(height),
        };
        this._shell.remove_all_transitions();
        this._allocationId ??= this._shell.connect('notify::allocation', () => this._placeShoulders());
        if (!animate) {
            this._shell.set(target);
            shape.opacity = 255;
            this._placeShoulders();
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
        if (THEMES[this._theme].glass)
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
        this._share.destroy();
        this._bars.setPlaying(false);
        this._music.setShown(false);
        this._stopWatching();
        if (this._hasKeyboard)
            global.stage.set_key_focus(null);
        this._clock.disconnect(this._clockId);
        Main.layoutManager.disconnect(this._monitorsId);
        Main.layoutManager.panelBox.disconnect(this._panelId);
        Main.panel.disconnect(this._barStyleId);
        global.display.disconnect(this._fullscreenId);
        global.focus_manager.remove_group(this._shell);
        this._dateMenu.opacity = 255;
        this._shell.remove_all_transitions();
        this._shell.disconnect(this._allocationId);
        this._backdrop?.destroy();
        this._backdrop = null;
        this._dateMenu.container.disconnect(this._clockPlaceId);
        this._target.destroy();
        this._shoulders.forEach(shoulder => shoulder.destroy());
        this._shell.destroy();
        this._shell = null;
        this._shape = null;
    }
}
