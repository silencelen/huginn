'use strict';
/**
 * What the buddy has with it for what it gets up to by itself, and what it leaves lying there (scenes.js), as sheets (frames.js): only the pictures
 * its clip has, and an empty one for while there is nothing. What is in a house has the light of the lamps there.
 */

const { Board } = require('./land');
const { Scene } = require('./drawn');
const { framed } = require('./things');
const FR = require('./frames');
const { NOTHING } = require('./scenes');

const code = (n) => `#${n.toString(16).padStart(6, '0')}`;
/** The light of its lamp by night, in rings: how far they go, and how much of it; and its lamp flickers. */
const LIGHT = Object.freeze([[30, 0.1], [20, 0.12], [11, 0.16]]);
const GLOW = '#ffc46b';
const FLICKER = [1, 0.84];
const FLICKERS_MS = 240;
const share = (much) => Math.round(Math.min(1, much) * 255).toString(16).padStart(2, '0');

/** Where somebody has lain the grass is darker, whatever colour it has: how far that goes from the foot of the picture, and how much. */
const PRESSED = Object.freeze({ name: 'own lay', up: 5, far: [26, 6], ink: '#16301e4a' });

/** The pictures [all] of what is called so, in that light, as large as they have to be: { size, foot, boards }. */
function picturesOf(name, all, { night = false, weather = null, dusk = false, inside = false }, room = 0) {
  const { wide, tall, foot: [fx, fy] } = new Scene(0, 0).of(name).is;
  const foot = [Math.max(fx, room), Math.max(fy, room)];
  const size = Math.max(foot[0] + Math.max(wide - fx, room), foot[1] + Math.max(tall - fy, room >> 2));
  const boards = all.map((n) => {
    const s = new Scene(size, size, { night, weather, dusk });
    s.stamp(name, ...foot, { n, inside });
    const b = new Board(size, size);
    if (name === PRESSED.name) b.oval(foot[0], foot[1] - PRESSED.up, ...PRESSED.far, PRESSED.ink);
    s.cells.forEach((c, i) => { if (c >= 0) b.cells[i] = code(c); });
    return b;
  });
  return { size, foot, boards };
}

/** Its shadow on the cloth: how large each picture of that is, whether it has its crown on there, and whether it bows. */
const SHADES = Object.freeze([{ by: 1.4 }, { by: 1.4, crown: true }, { by: 1.4, crown: true, bows: true }, { by: 1.8 }, { by: 2.2 }, { by: 2.6 }]);
const SHADE = Object.freeze({ size: 84, tall: 55, ink: '#3b2233c8' });
const CROWN = ['x..x..x', 'xx.x.xx', 'xxxxxxx', 'xxxxxxx'];
/** All of those, of somebody who looks so: as it stands there with nothing in its paws, and no higher than the cloth is. */
function shades(genome, look) {
  const { frames, clips } = FR.buddySheet(genome, { ...look, pose: 'idle', mood: 'content', acts: ['stands', 'bends'] });
  const [stands, bows] = ['stands', 'bends'].map((clip) => frames[clips[clip][0][0]]);
  return SHADES.map(({ by, crown = false, bows: down = false }) => {
    const b = new Board(SHADE.size, SHADE.size);
    const rows = down ? bows : stands;
    const top = rows.findIndex((row) => /[^.]/.test(row));
    const is = (x, y) => (rows[y] && rows[y][x] && rows[y][x] !== '.') || (crown && y < top + 2 && y >= top - 2 && x >= 12 && x < 19 && CROWN[y - top + 2][x - 12] === 'x');
    const [mid, ground] = [SHADE.size / 2, SHADE.size - 1];
    for (let y = ground - SHADE.tall + 1; y <= ground; y++) for (let x = 0; x < SHADE.size; x++) if (is(Math.floor((x - mid) / by) + 16, 31 + Math.floor((y - ground) / by))) b.cells[y * SHADE.size + x] = SHADE.ink;
    return b;
  });
}

/**
 * A thing of a scene, or something that lies there, as a sheet: { size, foot, palette, frames, clips: { now } }.
 * @param q     { name, clip, lit } as scenes.js has it
 * @param light { night, weather, dusk, inside }
 * @param who   { genome, look } of the living one, for its shadow
 */
function propSheet({ name, clip, lit = false }, light, who = null) {
  const has = [...new Set(clip.map(([n]) => n))].filter((n) => n !== NOTHING).sort((a, b) => a - b);
  const empty = clip.some(([n]) => n === NOTHING);
  if (name === null) {
    const all = shades(who.genome, who.look);
    return { size: SHADE.size, foot: [SHADE.size / 2, SHADE.size - 1], ...framed([...has.map((n) => all[n]), ...(empty ? [new Board(SHADE.size, SHADE.size)] : [])]), clips: { now: clip.map(([n, ...more]) => [n === NOTHING ? has.length : has.indexOf(n), ...more]) } };
  }
  const glows = lit && light.night;
  const { size, foot, boards } = picturesOf(`own ${name}`, has, light, glows ? LIGHT[0][0] : 0);
  if (glows) {
    const all = FLICKER.map((k) => {
      const b = new Board(size, size);
      let much = 0;
      for (const [far, by] of LIGHT) { much += by * k; b.oval(foot[0], foot[1] - 7, far, far, `${GLOW}${share(much)}`); }
      b.lay(boards[0]);
      return b;
    });
    return { size, foot, ...framed(all), clips: { now: FLICKER.map((_, n) => [n, FLICKERS_MS]) } };
  }
  return { size, foot, ...framed([...boards, ...(empty ? [new Board(size, size)] : [])]), clips: { now: clip.map(([n, ...more]) => [n === NOTHING ? has.length : has.indexOf(n), ...more]) } };
}

module.exports = { propSheet };
