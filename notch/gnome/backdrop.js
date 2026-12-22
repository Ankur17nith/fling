import Clutter from 'gi://Clutter';
import Cogl from 'gi://Cogl';
import GObject from 'gi://GObject';
import Shell from 'gi://Shell';
import St from 'gi://St';

import {PACKAGE_VERSION} from 'resource:///org/gnome/shell/misc/config.js';

const BLUR = 30;
const RADIUS = 28;

const DECLARATIONS = `
uniform vec2 size;
uniform float radius;
`;
const CODE = `
vec2 place = cogl_tex_coord_in[0].xy * size;
// Only the bottom corners are round; the top hangs from the screen edge.
vec2 corner = vec2(abs(place.x - size.x * 0.5) - size.x * 0.5, place.y - size.y) + radius;
float edge = length(max(corner, 0.0)) - radius;
cogl_color_out *= 1.0 - smoothstep(-0.5, 0.5, edge);
`;

// GNOME 51 replaced Shell.GLSLEffect with snippets on Clutter.ShaderEffect.
const RoundedMask = Shell.GLSLEffect
    ? GObject.registerClass(
    class FlingRoundedMask extends Shell.GLSLEffect {
        vfunc_build_pipeline() {
            // GNOME 48 moved this enum.
            const hook = Cogl.SnippetHook ?? Shell.SnippetHook;
            this.add_glsl_snippet(hook.FRAGMENT, DECLARATIONS, CODE, false);
        }

        setUniform(name, values) {
            this.set_uniform_float(this.get_uniform_location(name), values.length, values);
        }
    })
    : GObject.registerClass(
    class FlingRoundedMask extends Clutter.ShaderEffect {
        vfunc_get_static_snippet() {
            return Cogl.Snippet.new(Cogl.SnippetHook.FRAGMENT, DECLARATIONS, CODE);
        }

        setUniform(name, values) {
            this.set_uniform_float(name, values.length, values);
        }
    });

/**
 * Frosted glass behind the notch. GNOME's own background blur cannot have
 * round corners, so this blurs a copy of the windows and masks the result.
 */
export class Backdrop {
    /** @param {St.Widget} shell the notch to put glass behind */
    constructor(shell) {
        this._shell = shell;
        const scale = St.ThemeContext.get_for_stage(global.stage).scale_factor;
        this._mask = new RoundedMask();
        this._actor = new St.Widget({
            layout_manager: new Clutter.BinLayout(),
            clip_to_allocation: true, x_expand: true, y_expand: true,
        });
        this._actor.add_effect(this._mask);
        const blurred = new St.Widget({clip_to_allocation: true, x_expand: true, y_expand: true});
        this._blur = new Shell.BlurEffect({mode: Shell.BlurMode.ACTOR, radius: BLUR * scale});
        blurred.add_effect(this._blur);
        // Before GNOME 49, copies of something without a size stay empty.
        this._sized = parseInt(PACKAGE_VERSION) < 49;
        if (this._sized)
            global.window_group.set_size(global.stage.width, global.stage.height);
        this._clone = new Clutter.Clone({source: global.window_group});
        blurred.add_child(this._clone);
        this._actor.add_child(blurred);
        shell.insert_child_at_index(this._actor, 0);

        this._id = shell.connect('notify::allocation', () => this._follow(scale));
        this._follow(scale);
    }

    /** @param {number} brightness 1 keeps the colours, less darkens them */
    setBrightness(brightness) {
        this._blur.brightness = brightness;
    }

    _follow(scale) {
        const {x, y, width, height} = this._shell;
        this._clone.translation_x = -x;
        this._clone.translation_y = -y;
        this._mask.setUniform('size', [width, height]);
        this._mask.setUniform('radius', [Math.min(RADIUS * scale, height / 2)]);
        this._mask.queue_repaint();
    }

    destroy() {
        this._shell.disconnect(this._id);
        this._actor.destroy();
        if (this._sized)
            global.window_group.set_size(-1, -1);
    }
}
