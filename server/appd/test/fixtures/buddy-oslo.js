'use strict';
// A garden in Oslo for the tests of the hub: a grown one lives there, and what the weather is like in the town is in the test's hands.

const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const S = require('../../lib/buddy/state');
const B = require('../../lib/buddy/builds');
const { MIN, DAY, GROWN, USAGE, scratch, file, fakeTalker, timed, plan } = require('./buddy-rig');
const { works } = require('./buddy-works');

const SEED = '14'.repeat(32);
const OSLO = { name: 'Oslo', area: 'Oslo', country: 'Norway', north: 59.91, east: 10.75, tz: 'Europe/Oslo' };
/** Ten in the morning there, of a day in January. It is light from nine on, and dark before half past four. */
const TEN = Date.UTC(2027, 0, 20, 9);
/** What the town says (town.js weatherFrom) of a dry day with some sun and no snow, but for this. */
const says = (more = {}) => ({ falls: null, much: 0, thunder: false, fog: false, clouds: 1, wind: 0, lies: false, sun: true, ices: false, rained: null, ...more });
const RAINS = says({ falls: 'rain', much: 1, clouds: 3, sun: false, rained: 0 });
const WHITE = says({ lies: true, ices: true });
const DAY_1 = '2027-01-20';

/**
 * A grown one whose garden is in Oslo, from [start] on: [town].says is what it is like there by now, and is told every half hour while
 * somebody looks. With fewer [tokens] it is younger, and a [fresh] one has just hatched. It has these [houses], this [nature] where it is not to be the one it was born with, and has done what there is to be built on
 * the first day.
 */
async function inOslo({ start = TEN, tokens = GROWN, fresh = false, is = says(), houses = [], place = OSLO, nature = {}, ways = {}, more = {}, builds = B.newBuilds(), ...rig } = {}) {
  const born = start - (fresh ? 5 * MIN : 40 * DAY);
  const { state } = S.hatch(S.freshState({ now: born, seed: SEED }), { client: 'desktop', now: born, tz: 'UTC', serverZone: 'UTC' });
  const own = S.lived(state, { inputTokens: fresh ? 0 : tokens, outputTokens: 0 }, born).state;
  const [m] = own.family;
  Object.assign(m.genome.personality, nature);
  Object.assign(m.ways, ways);
  const dir = scratch();
  fs.mkdirSync(path.join(dir, 'buddy'));
  fs.writeFileSync(file(dir, 'state.json'), JSON.stringify({ ...own, settings: { ...own.settings, place }, party: null, rest: { ...own.rest, seenAt: start }, mind: { ...own.mind, madeAt: start - DAY }, builds: { ...builds, day: DAY_1 }, ...more }));
  const all = houses.flatMap((house) => works(house, 3));
  for (const f of ['works.json', 'works.backup.json']) fs.writeFileSync(file(dir, f), JSON.stringify({ v: 1, seq: 40, works: all }));
  const town = {
    is, asked: 0, dry: -Infinity, async search() { return { places: [OSLO] }; }, stop() { },
    async weather() { this.asked++; const ago = Math.floor((w.now() - this.dry) / MIN); return { ...this.is, rained: this.is.falls === 'rain' ? 0 : ago < 60 ? ago - (ago % 15) : null }; },
  };
  const talker = fakeTalker();
  const { say } = talker;
  // Nothing comes of a second thought, unless [turn] says what: { does, spot, house, says }.
  talker.turn = null;
  talker.say = async function (input) { this.next.length = 0; if (input.task === 'again') this.next.push(this.turn ? { ok: true, usage: USAGE, turn: this.turn } : { ok: false, error: 'it did not say what it does' }); if (input.task === 'day') this.next.push({ ok: true, usage: USAGE, thoughts: { diary: 'A day.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null } }); return say.call(this, input); };
  // The daemon has been up for an hour, and nobody has looked by in that.
  const w = await timed({ start: start - 61 * MIN, talker, dataDir: dir, town, readPlan: () => plan(30, 40), ...rig });
  const body = async (p) => (await w.call('GET', p)).body;
  Object.assign(w, {
    town, garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy?client=desktop'), st: () => w.hub.state(), sheet: (q) => w.call('GET', `/v1/buddy/sheet?of=${q}`),
    /** So much later, with its person there all the way. */
    later: async (minutes) => { for (let left = minutes; left > 0; left -= 5) { w.go(Math.min(5, left)); await w.buddy(); await w.garden(); await w.tick(); } },
    /** From now on it is like that in the town, and that has been told. */
    turns: async (now) => { if (town.is.falls === 'rain') town.dry = w.now(); town.is = says(now); const asked = town.asked; for (let i = 0; i < 10 && town.asked === asked; i++) await w.later(5); await w.hub.settle(); assert.ok(town.asked > asked); },
  });
  w.go(61);
  await w.buddy(); await w.hub.settle(); await w.garden(); await w.tick();
  return w;
}
const run = (o, body) => async () => { const w = await inOslo(o); try { await body(w); } finally { await w.close(); } };

module.exports = { SEED, OSLO, TEN, DAY_1, says, RAINS, WHITE, inOslo, run };
