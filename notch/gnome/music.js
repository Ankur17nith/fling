import Clutter from 'gi://Clutter';
import GLib from 'gi://GLib';
import St from 'gi://St';

import {coverStyle, column, label, message, symbol, symbolIcon} from './widgets.js';

const BAR_HEIGHTS = [[5, 12, 8], [11, 6, 13], [7, 13, 5], [13, 9, 11]];
const BAR_MS = 450;

function clock(milliseconds) {
    const seconds = Math.floor(milliseconds / 1000);
    const minutes = Math.floor(seconds / 60);
    const rest = `${seconds % 60}`.padStart(2, '0');
    return minutes < 60
        ? `${minutes}:${rest}`
        : `${Math.floor(minutes / 60)}:${`${minutes % 60}`.padStart(2, '0')}:${rest}`;
}

/** Three small bars that move while music plays. */
export class SoundBars {
    constructor() {
        this.actor = new St.BoxLayout({
            style_class: 'fling-bars', y_align: Clutter.ActorAlign.CENTER, visible: false,
        });
        for (const height of BAR_HEIGHTS[0])
            this.actor.add_child(new St.Widget({style_class: 'fling-bar', height, y_align: Clutter.ActorAlign.CENTER, y_expand: true}));
        this.actor.connect('destroy', () => this._stop());
        this._step = 0;
    }

    setPlaying(playing) {
        this.actor.visible = playing;
        if (!playing || !St.Settings.get().enable_animations) {
            this._stop();
        } else if (!this._timer) {
            this._timer = GLib.timeout_add(GLib.PRIORITY_LOW, BAR_MS, () => {
                this._move();
                return GLib.SOURCE_CONTINUE;
            });
        }
    }

    _move() {
        const scale = St.ThemeContext.get_for_stage(global.stage).scale_factor;
        const heights = BAR_HEIGHTS[++this._step % BAR_HEIGHTS.length];
        this.actor.get_children().forEach((bar, i) => bar.ease({
            height: heights[i] * scale, duration: BAR_MS - 50, mode: Clutter.AnimationMode.EASE_IN_OUT_QUAD,
        }));
    }

    _stop() {
        if (this._timer)
            GLib.source_remove(this._timer);
        this._timer = 0;
    }
}

/** The song that plays now, with its controls. */
export class MusicPage {
    constructor(icons, width, {onControl, onSeek}) {
        this._icons = icons;
        this._width = width;
        this._song = null;
        this.actor = column({style_class: 'fling-page'});
        this.actor.connect('destroy', () => this.setShown(false));
        this._nothing = message('Nothing is playing. Start a song in Spotify, YouTube or any other player.');
        this._player = column({style_class: 'fling-page'});

        const top = new St.BoxLayout({style_class: 'fling-song'});
        this._cover = new St.Bin({
            style_class: 'fling-cover', child: symbol(icons, 'music', 32), y_align: Clutter.ActorAlign.CENTER,
        });
        const text = column({x_expand: true, y_align: Clutter.ActorAlign.CENTER});
        this._app = label('', 'fling-muted fling-small');
        this._title = label('', 'fling-song-title');
        this._artist = label('', 'fling-muted');
        for (const child of [this._app, this._title, this._artist])
            text.add_child(child);
        top.add_child(this._cover);
        top.add_child(text);

        this._progress = column({style_class: 'fling-progress-box'});
        this._fill = new St.Widget({style_class: 'fling-progress-fill'});
        const track = new St.Widget({
            style_class: 'fling-progress', x_expand: true, x_align: Clutter.ActorAlign.FILL, y_align: Clutter.ActorAlign.CENTER,
        });
        track.add_child(this._fill);
        this._seek = new St.Button({
            style_class: 'fling-seek', child: track, x_expand: true, x_align: Clutter.ActorAlign.FILL,
            accessible_name: 'Jump within the song',
        });
        this._seek.connect('clicked', () => {
            const [x] = global.get_pointer();
            const [left] = this._seek.get_transformed_position();
            const part = Math.min(Math.max((x - left) / this._seek.width, 0), 1);
            onSeek(Math.round(part * this._song.length));
        });
        const times = new St.BoxLayout();
        this._now = label('', 'fling-muted fling-small', {x_expand: true});
        this._length = label('', 'fling-muted fling-small');
        times.add_child(this._now);
        times.add_child(this._length);
        this._progress.add_child(this._seek);
        this._progress.add_child(times);

        const controls = new St.BoxLayout({style_class: 'fling-controls', x_align: Clutter.ActorAlign.CENTER});
        this._buttons = {};
        for (const [action, icon, size, name] of [
            ['previous', 'previous', 18, 'Previous song'],
            ['play-pause', 'play', 22, 'Play'],
            ['next', 'next', 18, 'Next song'],
        ]) {
            const button = new St.Button({
                style_class: action === 'play-pause' ? 'fling-control fling-play' : 'fling-control',
                child: symbol(icons, icon, size), can_focus: true, accessible_name: name,
                y_align: Clutter.ActorAlign.CENTER,
            });
            button.connect('clicked', () => onControl(action));
            this._buttons[action] = button;
            controls.add_child(button);
        }
        for (const child of [top, this._progress, controls])
            this._player.add_child(child);
        this.actor.add_child(this._nothing);
        this.actor.add_child(this._player);
        this.setSong(null);
    }

    setSong(song) {
        this._song = song;
        this._at = GLib.get_monotonic_time();
        this._nothing.visible = !song;
        this._player.visible = !!song;
        if (song) {
            this._app.text = song.app;
            this._title.text = song.title;
            this._artist.text = song.artist;
            this._artist.visible = !!song.artist;
            this._cover.style = coverStyle(song.cover);
            this._cover.child.visible = !song.cover;
            const play = this._buttons['play-pause'];
            play.child.gicon = symbolIcon(this._icons, song.playing ? 'pause' : 'play');
            play.accessible_name = song.playing ? 'Pause' : 'Play';
            for (const [action, can] of [['previous', song.canPrevious], ['next', song.canNext]]) {
                this._buttons[action].reactive = this._buttons[action].can_focus = can;
                this._buttons[action].opacity = can ? 255 : 90;
            }
            this._progress.visible = song.length > 0;
            this._seek.reactive = song.canSeek;
            this._length.text = clock(song.length);
        }
        this._update();
        this.setShown(this._shown);
    }

    /** Players do not report every second, so count while someone looks. */
    setShown(shown) {
        this._shown = shown;
        const run = shown && !!this._song?.playing;
        if (run && !this._timer) {
            this._timer = GLib.timeout_add_seconds(GLib.PRIORITY_DEFAULT, 1, () => {
                this._update();
                return GLib.SOURCE_CONTINUE;
            });
        } else if (!run && this._timer) {
            GLib.source_remove(this._timer);
            this._timer = 0;
        }
        if (shown)
            this._update();
    }

    _update() {
        if (!this._song?.length)
            return;
        const {position, length, playing} = this._song;
        const passed = playing ? (GLib.get_monotonic_time() - this._at) / 1000 : 0;
        const now = Math.min(position + passed, length);
        this._now.text = clock(now);
        this._fill.width = Math.round(this._width * now / length);
    }
}
