import Meta from 'gi://Meta';
import Shell from 'gi://Shell';

import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';

import {Notch} from './notch.js';
import {Service} from './service.js';

export default class FlingExtension extends Extension {
    enable() {
        this._settings = this.getSettings();
        this._notch = new Notch(this.dir.get_child('icons'), {
            onAdd: text => this._service.add(text),
            onDone: (id, done) => this._service.setDone(id, done),
            onDelete: id => this._service.deleteTodo(id),
            onShowNotes: on => this._service.showNotifications(on),
            onClearNotes: keys => this._service.clearNotifications(keys),
            onControl: action => this._service.controlMusic(action),
            onSeek: position => this._service.seekMusic(position),
            onText: text => this._service.sendText(text),
            onFiles: () => this._service.chooseFiles(),
            onCancel: () => this._service.cancelFiles(),
            onClearText: () => this._service.clearText(),
            onOpen: () => {
                this._service.refreshStats();
                this._service.loadMusic();
            },
            onTheme: theme => this._settings.set_string('theme', theme),
        });
        this._themeId = this._settings.connect('changed::theme', () => this._applyTheme());
        this._applyTheme();
        this._service = new Service({
            todos: todos => this._notch?.setTodos(todos),
            files: paths => this._notch?.showFiles(paths),
            stats: cards => this._notch?.setStats(cards),
            notes: state => this._notch?.setNotes(state),
            music: song => this._notch?.setMusic(song),
            arrived: note => this._notch?.showNote(note),
            outbox: (connected, names) => this._notch?.setOutbox(connected, names),
            text: (text, isNew) => this._notch?.setText(text, isNew),
            message: (title, text) => this._notch?.showMessage(title, text),
        });
        Main.wm.addKeybinding('open-notch', this._settings,
            Meta.KeyBindingFlags.IGNORE_AUTOREPEAT,
            Shell.ActionMode.NORMAL | Shell.ActionMode.OVERVIEW,
            () => this._notch.toggle());
    }

    _applyTheme() {
        this._notch.setTheme(this._settings.get_string('theme'));
    }

    disable() {
        this._settings.disconnect(this._themeId);
        Main.wm.removeKeybinding('open-notch');
        this._service.destroy();
        this._service = null;
        this._notch.destroy();
        this._notch = null;
        this._settings = null;
    }
}
