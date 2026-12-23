import Clutter from 'gi://Clutter';
import St from 'gi://St';

import {column, label, textButton, wrappingLabel} from './widgets.js';

const LONGEST_SHOWN = 280;
const MOST_LINES = 6;

/** The start of a text, short enough for the notch. */
export function shorten(text) {
    const lines = text.trim().split('\n');
    const start = [...lines.slice(0, MOST_LINES).join('\n')];
    const cut = lines.length > MOST_LINES || start.length > LONGEST_SHOWN;
    return cut ? `${start.slice(0, LONGEST_SHOWN).join('').trimEnd()}…` : start.join('');
}

/** The text as a web address, or null when it is anything else. */
export function asLink(text) {
    return /^https?:\/\/[^\s/]\S*$/i.test(text.trim()) ? text.trim() : null;
}

/** The top of the phone page: sends text and files, and shows the last text from the phone. */
export class SharePage {
    /**
     * @param {object} on what to call
     * @param {(text: string) => Promise<boolean>} on.text tells whether the text is on its way
     * @param {() => void} on.files lets the user choose files
     * @param {() => void} on.cancel stops what is waiting
     * @param {(text: string) => void} on.copy
     * @param {(link: string) => void} on.open
     * @param {() => void} on.clear forgets the text from the phone
     * @param {() => void} on.resize gets called when the height changes
     */
    constructor(on) {
        this._on = on;
        this._names = [];
        this._message = '';
        this._text = '';
        this.actor = column({style_class: 'fling-page', x_expand: true});

        this.entry = new St.Entry({
            style_class: 'fling-entry', hint_text: 'Send text to your phone', can_focus: true, x_expand: true,
        });
        this.entry.clutter_text.connect('activate', () => this._submit());
        const send = new St.BoxLayout({style_class: 'fling-page-header'});
        send.add_child(this.entry);
        send.add_child(textButton('Send files', on.files));

        this._status = new St.BoxLayout({style_class: 'fling-page-header'});
        this._statusText = label('', 'fling-muted fling-status', {x_expand: true});
        this._cancel = textButton('Cancel', on.cancel);
        this._status.add_child(this._statusText);
        this._status.add_child(this._cancel);

        this._received = column({style_class: 'fling-received', x_expand: true});
        const header = new St.BoxLayout({style_class: 'fling-page-header'});
        header.add_child(label('From your phone', 'fling-title', {x_expand: true}));
        this._open = textButton('Open', () => on.open(asLink(this._text)));
        const clear = new St.Button({
            style_class: 'fling-button fling-clear', can_focus: true, y_align: Clutter.ActorAlign.CENTER,
            child: new St.Icon({icon_name: 'window-close-symbolic', icon_size: 12}),
            accessible_name: 'Clear the text from your phone',
        });
        clear.connect('clicked', on.clear);
        for (const child of [this._open, textButton('Copy', () => on.copy(this._text)), clear])
            header.add_child(child);
        this._receivedText = wrappingLabel('', 'fling-text');
        this._received.add_child(header);
        this._received.add_child(this._receivedText);

        for (const child of [send, this._status, this._received])
            this.actor.add_child(child);
        this._update();
    }

    async _submit() {
        const text = this.entry.text;
        // Keep what was typed until it is on its way.
        if (text.trim() && await this._on.text(text) && this.actor)
            this.entry.text = '';
    }

    /**
     * @param {boolean} connected whether a phone is there to take them
     * @param {string[]} names what waits for the phone
     */
    setOutbox(connected, names) {
        this._connected = connected;
        this._names = names;
        if (names.length)
            this._message = '';
        this._update();
    }

    /** Says how sending went. */
    setMessage(message) {
        this._message = message;
        this._update();
    }

    setText(text) {
        this._text = text;
        this._update();
    }

    _update() {
        const {length} = this._names;
        const what = length === 1 ? this._names[0] : `${length} files`;
        this._statusText.text = !length ? this._message
            : this._connected ? `Sending ${what}` : `Open Fling on your phone to get ${what}`;
        this._cancel.visible = length > 0;
        this._status.visible = !!this._statusText.text;
        this._received.visible = !!this._text;
        this._receivedText.text = shorten(this._text);
        this._open.visible = !!asLink(this._text);
        this._on.resize();
    }

    destroy() {
        this.actor = null;
    }
}
