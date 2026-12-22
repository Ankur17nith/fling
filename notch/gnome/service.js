import Gio from 'gi://Gio';

const NAME = 'io.github.ankur17nith.Fling';
const PATH = '/io/github/ankur17nith/Fling';

const Proxy = Gio.DBusProxy.makeProxyWrapper(`<node>
  <interface name="${NAME}">
    <method name="GetTodos"><arg type="a(ssb)" direction="out"/></method>
    <method name="AddTodo"><arg type="s" direction="in"/></method>
    <method name="SetDone"><arg type="s" direction="in"/><arg type="b" direction="in"/></method>
    <signal name="TodosChanged"/>
    <signal name="FilesReceived"><arg type="as"/></signal>
  </interface>
</node>`);

/** The link to the Fling program that runs in the background. */
export class Service {
    /**
     * @param {(todos: ?object[]) => void} onTodos gets null while Fling is not running
     * @param {(paths: string[]) => void} onFiles gets files that just arrived
     */
    constructor(onTodos, onFiles) {
        this._onTodos = onTodos;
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
            this._refresh();
        }, this._cancellable, Gio.DBusProxyFlags.DO_NOT_AUTO_START);
        this._ownerId = this._proxy.connect('notify::g-name-owner', () => this._refresh());
        this._signalIds = [
            this._proxy.connectSignal('TodosChanged', () => this._refresh()),
            this._proxy.connectSignal('FilesReceived', (_p, _s, [paths]) => onFiles(paths)),
        ];
    }

    async _refresh() {
        if (!this._proxy.g_name_owner) {
            this._onTodos(null);
            return;
        }
        try {
            const [rows] = await this._proxy.GetTodosAsync(this._cancellable);
            this._onTodos(rows.map(([id, text, done]) => ({id, text, done})));
        } catch (e) {
            this._report(e);
        }
    }

    /** Resolves to whether the to-do was saved. */
    async add(text) {
        try {
            await this._proxy.AddTodoAsync(text, this._cancellable);
            return true;
        } catch (e) {
            this._report(e);
            return false;
        }
    }

    async setDone(id, done) {
        try {
            await this._proxy.SetDoneAsync(id, done, this._cancellable);
        } catch (e) {
            this._report(e);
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
        this._onTodos = () => {};
    }
}
