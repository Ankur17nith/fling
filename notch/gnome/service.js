import Gio from 'gi://Gio';

const NAME = 'io.github.ankur17nith.Fling';
const PATH = '/io/github/ankur17nith/Fling';

const Proxy = Gio.DBusProxy.makeProxyWrapper(`<node>
  <interface name="${NAME}">
    <method name="GetTodos"><arg type="a(ssb)" direction="out"/></method>
    <method name="AddTodo"><arg type="s" direction="in"/></method>
    <method name="SetDone"><arg type="s" direction="in"/><arg type="b" direction="in"/></method>
    <method name="DeleteTodo"><arg type="s" direction="in"/></method>
    <method name="GetStats"><arg type="a(ssass)" direction="out"/></method>
    <method name="RefreshStats"/>
    <signal name="TodosChanged"/>
    <method name="GetNotifications">
      <arg type="b" direction="out"/><arg type="b" direction="out"/><arg type="a(ssssx)" direction="out"/>
    </method>
    <method name="ShowNotifications"><arg type="b" direction="in"/></method>
    <method name="ClearNotifications"><arg type="as" direction="in"/></method>
    <method name="GetMusic"><arg type="(ssssbbbbxx)" direction="out"/></method>
    <method name="ControlMusic"><arg type="s" direction="in"/></method>
    <method name="SeekMusic"><arg type="x" direction="in"/></method>
    <method name="ChooseFiles"/>
    <method name="CancelFiles"/>
    <method name="GetOutbox"><arg type="b" direction="out"/><arg type="as" direction="out"/></method>
    <method name="SendText"><arg type="s" direction="in"/></method>
    <method name="GetText"><arg type="s" direction="out"/></method>
    <method name="ClearText"/>
    <signal name="OutboxChanged"/>
    <signal name="TextReceived"><arg type="s"/></signal>
    <signal name="Message"><arg type="s"/><arg type="s"/></signal>
    <signal name="StatsChanged"/>
    <signal name="MusicChanged"/>
    <signal name="NotificationsChanged"/>
    <signal name="NotificationArrived"><arg type="s"/><arg type="s"/><arg type="s"/></signal>
    <signal name="FilesReceived"><arg type="as"/></signal>
  </interface>
</node>`);

/** The link to the Fling program that runs in the background. */
export class Service {
    /**
     * @param {object} on what to call when something changes
     * @param {(todos: ?object[]) => void} on.todos gets null while Fling is not running
     * @param {(paths: string[]) => void} on.files gets files that just arrived
     * @param {(cards: object[]) => void} on.stats gets one card for each coding site
     * @param {(state: object) => void} on.notes gets the phone's notifications and the switch
     * @param {(song: ?object) => void} on.music gets the current song, or null
     * @param {(note: object) => void} on.arrived gets a notification that just arrived
     * @param {(connected: boolean, names: string[]) => void} on.outbox gets what waits for the phone
     * @param {(text: string, isNew: boolean) => void} on.text gets the last text from the phone
     * @param {(title: string, text: string) => void} on.message says how sending went
     */
    constructor(on) {
        this._on = on;
        this._cancellable = new Gio.Cancellable();
        // Owning this name tells Fling to leave file notifications to us.
        this._nameId = Gio.bus_own_name(Gio.BusType.SESSION, `${NAME}.Notch`,
            Gio.BusNameOwnerFlags.NONE, null, null, null);
        this._proxy = new Proxy(Gio.DBus.session, NAME, PATH, (proxy, error) => {
            if (this._cancellable.is_cancelled())
                return;
            if (error) {
                console.error(`Fling: ${error.message}`);
                return;
            }
            this._start();
        }, this._cancellable, Gio.DBusProxyFlags.DO_NOT_AUTO_START);
        this._ownerId = this._proxy.connect('notify::g-name-owner', () => this._start());
        this._signalIds = [
            this._proxy.connectSignal('TodosChanged', () => this._refresh()),
            this._proxy.connectSignal('StatsChanged', () => this._loadStats()),
            this._proxy.connectSignal('FilesReceived', (_p, _s, [paths]) => on.files(paths)),
            this._proxy.connectSignal('MusicChanged', () => this.loadMusic()),
            this._proxy.connectSignal('NotificationsChanged', () => this._loadNotes()),
            this._proxy.connectSignal('NotificationArrived',
                (_p, _s, [app, title, text]) => on.arrived({app, title, text})),
            this._proxy.connectSignal('OutboxChanged', () => this._loadOutbox()),
            this._proxy.connectSignal('TextReceived', (_p, _s, [text]) => on.text(text, true)),
            this._proxy.connectSignal('Message', (_p, _s, [title, text]) => on.message(title, text)),
        ];
    }

    _start() {
        this._refresh();
        if (this._proxy.g_name_owner) {
            this._loadStats();
            this._loadNotes();
            this.loadMusic();
            this._loadOutbox();
            this._loadText();
        }
    }

    async _refresh() {
        if (!this._proxy.g_name_owner) {
            this._on.todos(null);
            this._on.stats([]);
            this._on.music(null);
            this._on.notes({setUp: false, on: false, notes: []});
            this._on.outbox(false, []);
            this._on.text('', false);
            return;
        }
        try {
            const [rows] = await this._proxy.GetTodosAsync(this._cancellable);
            this._on.todos(rows.map(([id, text, done]) => ({id, text, done})));
        } catch (e) {
            this._report(e);
        }
    }

    async _loadStats() {
        try {
            const [rows] = await this._proxy.GetStatsAsync(this._cancellable);
            this._on.stats(rows.map(([site, headline, lines, url]) => ({site, headline, lines, url})));
        } catch (e) {
            this._report(e);
        }
    }

    async loadMusic() {
        if (!this._proxy.g_name_owner)
            return;
        try {
            const [[app, title, artist, cover, playing, canPrevious, canNext, canSeek, position, length]] =
                await this._proxy.GetMusicAsync(this._cancellable);
            this._on.music(title
                ? {app, title, artist, cover, playing, canPrevious, canNext, canSeek, position, length} : null);
        } catch (e) {
            this._report(e);
        }
    }

    /** @param {string} action play-pause, next or previous */
    controlMusic(action) {
        this._send('ControlMusic', action);
    }

    seekMusic(milliseconds) {
        this._send('SeekMusic', milliseconds);
    }

    async _loadNotes() {
        try {
            const [setUp, on, rows] = await this._proxy.GetNotificationsAsync(this._cancellable);
            const notes = rows.map(([key, app, title, text, time]) => ({key, app, title, text, time}));
            this._on.notes({setUp, on, notes});
        } catch (e) {
            this._report(e);
        }
    }

    async _loadOutbox() {
        try {
            const [connected, names] = await this._proxy.GetOutboxAsync(this._cancellable);
            this._on.outbox(connected, names);
        } catch (e) {
            this._report(e);
        }
    }

    async _loadText() {
        try {
            const [text] = await this._proxy.GetTextAsync(this._cancellable);
            this._on.text(text, false);
        } catch (e) {
            this._report(e);
        }
    }

    /** Resolves to whether the text is on its way to the phone. */
    sendText(text) {
        return this._send('SendText', text);
    }

    /** Opens the file window of the desktop. */
    chooseFiles() {
        this._send('ChooseFiles');
    }

    cancelFiles() {
        this._send('CancelFiles');
    }

    clearText() {
        this._on.text('', false);
        this._send('ClearText');
    }

    /** Asks for newer stats. They arrive later, if they changed. */
    refreshStats() {
        if (this._proxy.g_name_owner)
            this._send('RefreshStats');
    }

    showNotifications(on) {
        this._send('ShowNotifications', on);
    }

    clearNotifications(keys) {
        this._send('ClearNotifications', keys);
    }

    /** Resolves to whether the to-do was saved. */
    add(text) {
        return this._send('AddTodo', text);
    }

    setDone(id, done) {
        this._send('SetDone', id, done);
    }

    deleteTodo(id) {
        this._send('DeleteTodo', id);
    }

    /** Resolves to whether it worked. */
    async _send(method, ...args) {
        try {
            await this._proxy[`${method}Async`](...args, this._cancellable);
            return true;
        } catch (e) {
            this._report(e);
            return false;
        }
    }

    _report(e) {
        if (!e.matches?.(Gio.IOErrorEnum, Gio.IOErrorEnum.CANCELLED))
            console.error(`Fling: ${e.message}`);
    }

    destroy() {
        this._cancellable.cancel();
        this._proxy.disconnect(this._ownerId);
        this._signalIds.forEach(id => this._proxy.disconnectSignal(id));
        Gio.bus_unown_name(this._nameId);
    }
}
