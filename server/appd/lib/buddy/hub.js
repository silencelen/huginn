'use strict';
/**
 * The buddy on this server: its stores, its feed, when it speaks, its treats,
 * its routes, and the small field it adds to the watch digest.
 *
 * ⚠ ASLEEP UNTIL IT HATCHES. Before the first hatch the hub samples nothing, says
 * nothing and adds nothing to the watch digest, so a server where nobody hatches
 * a buddy serves exactly what it served before (its state file holds only the
 * seed, and whether somebody has seen its egg brought). HUGINN_BUDDY=0 turns the
 * routes off as well.
 *
 * Stores, under <dataDir>/buddy/ (lib/statefile.js: in memory, saved off the loop):
 *   state.json          the state (state.js), pretty-printed for a person reading it
 *   state.backup.json   a good copy of it, at most a day old
 *   works.json          everything the family has made, which only grows
 *   works.backup.json   the same, written beside it
 *   diary.json          what was written in the diary on days that are no longer kept (days.js); it only grows, too
 *   diary.backup.json   the same, written beside it
 *
 * ⚠ A BUDDY IS NOT REPLACED BY A NEW ONE BECAUSE OF ONE FILE. All of them are read
 * before any is written over (openPair). A file that cannot be read, or that a newer
 * huginn wrote, leaves the buddy off and is left alone; what a damaged one has lost
 * comes from the copy beside it, and both are kept as they were.
 *
 * Its words go through the talker (sealed call or API lane, as its person chose);
 * nothing raw comes back from there. Calls are never awaited by the tick.
 */

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const zlib = require('node:zlib');
const { isDeepStrictEqual, promisify } = require('node:util');
const stateFile = require('../statefile');
const { readCapped } = require('../shares');
const S = require('./state');
const O = require('./observe');
const M = require('./moments');
const F = require('./feed');
const FR = require('./frames');
const { meadow, indoors } = require('./meadow');
const { garden, looksRight, shiftOf, bedFor, guestsOf, hangsAt, perchOf, snowmanSpot, sunsetSheet, sunsIn, SNOWMEN, DRESSES, LIGHTS, TO_A_TREE, MOST_ELDERS } = require('./garden');
const { inTurns } = require('./layers');
const { placeOf, overOf, hasIce, gamesOf, isGameIn, hopsIn, isThere, inLand, drawnAs, outsideSheet, foundOut } = require('./outside');
const { movingIn, movingSheet, movingFrom, byTheMill } = require('./moving');
const { ROOMS, ATTIC, WIDE: PART, partsOf, looksOut, sitsIn, drawnFrom, hasMoon: moonInRoom, room, coverOf } = require('./rooms');
const { camp, campOf, campFrom, hasMoon: moonInCamp, bedSheet, SHELTERS } = require('./camps');
const { held, tale, thinks, brought, flagSheet, cosySheet, guestSheet, awaySheet, bundle } = require('./things');
const { ballSheet, bush } = require('./toys');
const { cakeSheet, lanternSheet, STANDS: FEASTS } = require('./festive');
const { ravenSheet, clothSheet } = require('./raven');
const H = require('./huginn');
const T = require('./together');
const R = require('./rockets');
const { hangingSheet } = require('./clothes');
const { bubbleSheet } = require('./bubbles');
const { festive: HATS } = require('./art');
const { THOUGHTS } = require('./thoughts');
const MIND = require('./mind');
const N = require('./nature');
const AGAIN = require('./again');
const OUT = require('./outing');
const B = require('./builds');
const C = require('./postcards');
const D = require('./days');
const G = require('./genome');
const { moodOf, weatherOf, nothingLeft, GLAD_AFTER_MINUTES, STAYS_IN } = require('./mood');
const { HOURS, clockFacts, darkFrom, isLate, minuteOf, waitsUp } = require('./clock');
const { dayOf, isUsa, yearsOn, yearsSince, midnight } = require('./calendar');
const HV = require('./heavens');
const { soulOf } = require('./soul');
const { birthOf } = require('./birth');
const { familyId, stream } = require('./rng');
const { kept } = require('./kept');
const { BUILDING_FOR, isWhole, beginning } = require('./works');
const { bind, fileName } = require('./book');
const { woven, bookCover } = require('./cover');
const { CREDIT } = require('./town');
const SK = require('./skies');
const DO = require('./doings');
const { sceneOf, clipsOf, doesOf, leftBy, stillOf } = require('./scenes');
const { propSheet } = require('./props');
const { isTrouble, isRain, isWet, isHazy, hidesSun } = require('./sky');
const WORLD = require('./world');

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;
/** A server without a clock of its own has it set by others some time after its start. Until it has run for so long nobody relies on that for days. */
const SETTLES_MS = 60 * MINUTE;
/** The session list is looked at by the hub itself when no look came in for this long, and waited for this long. */
const LOOK_STALE_MS = 60_000;
const LOOK_MAX_MS = 20_000;
/** With no look for this long nobody knows what happened meanwhile, and the watch begins anew. */
const LOOK_GAP_MS = F.FRESH_MS['work.running'];
/** Looks of one kind of client closer together than this are one visit, which is told again this often while it lasts. */
const VISIT_EVERY_MS = 5 * MINUTE;
/** A new work is waited for on disk this long before its treat is called done. */
const SAVE_WAIT_MS = 5_000;
/** Whoever has been there for so long at night stays, and it gets up for them. */
const STAYS_MS = 5 * MINUTE;
/** It stretches for so long when it has got up, and jumps for joy when its person is back after a long time. */
const STRETCHES_MS = 2 * MINUTE;
const JOY_MS = 10 * MINUTE;
/** When they have been gone for some hours it is glad for so long, before it goes on with what it is at. */
const GREETS_MS = 3 * MINUTE;
/** Whoever is back after so long is one more thing that comes in between, and it thinks again what it does now. */
const BACK_MS = 4 * 60 * MINUTE;
/** What it does because of the weather is something it did that day once it has been at it for so long. */
const NOTED_MS = 5 * MINUTE;
/** The day it hatches it still wears the top of its shell. */
const SHELL_FOR_MS = DAY;
/** So long before the fireworks of a special day nothing else is begun in the garden in the evening. */
const FIREWORKS_SOON_MS = 10 * MINUTE;
/** Drawn sheets kept, so that several clients showing one buddy cost one drawing: its own, and a look round the garden, whose picture is about a megabyte. */
const SHEETS_KEEP = { many: 40, bytes: 8 * 1024 * 1024 };
/** What was counted of a day goes into the state this often, and no more minutes than this are counted at one tick. */
const COUNTED_EVERY_MS = 5 * MINUTE;
const TICK_MINUTES_MAX = 5;
/** By day an egg is told of something else this often. */
const TALE_EVERY_MS = 150 * MINUTE;
/** Whoever has come by the garden stays at least this long. */
const GUESTS_STAY_MS = 15 * MINUTE;
/** Whoever has asked for the garden this long ago may be looking at it still, for that is done every five minutes: it waits a little longer for them with its bundle. */
const WATCHED_MS = 6 * MINUTE;
/** The weather of the town that is set is asked for this often while somebody looks by, and again so long after nobody could say. */
const TOWN_EVERY_MS = 30 * MINUTE;
const TOWN_AGAIN_MS = 10 * MINUTE;
/** What it does in the rain without its umbrella. */
const BARE = Object.freeze(['shelters', 'splashes']);
/** What a client is told of it. */
const TOWN_TELLS = Object.freeze(['falls', 'much', 'thunder', 'fog', 'clouds', 'wind', 'lies']);
/** However many towns somebody tries one after the other, it is asked about so many in a minute at most. */
const TOWNS_PER_MINUTE = 6;
/** Whoever has looked no longer ago than that looks by. */
const LOOKS_BY_MS = 10 * MINUTE;
/** So many of the old ones come down to a party, or for a story, and so many for a cake: all of them, for some years. */
const GUESTS_OF_HONOUR = 3;
const ROUND_A_CAKE = 8;
/** The garden tells of so many days: about as many have their flower there. */
const DAYS_SHOWN = 100;
/** What is larger than this is packed for whoever can unpack it: a picture of the garden is about a megabyte of letters, and 100 to 125 KB packed. */
const PACK_FROM = 4 * 1024;
const gzip = promisify(zlib.gzip);
/** Whether the other side unpacks gzip: it names it, and not with a weight of nothing. */
const unpacks = (req) => String(req.headers['accept-encoding'] || '').split(',').some((e) => /^\s*gzip\s*$/i.test(e) || /^\s*gzip\s*;\s*q=(?:1|0\.0*[1-9])/i.test(e));
/** Before it writes in its diary it reads what it wrote on so many days before. */
const DIARY_READ = 6;
/** What it builds at home comes a step further once a day, and never sooner than so long after the last one: whatever the clock says of the day. */
const BUILDS_EVERY_MS = 8 * 60 * MINUTE;
/** It begins nothing by itself so soon after it has made something. */
const RESTS_MS = 60 * MINUTE;
/** A moment of its own life is tried this often before it is let go. */
const LIFE_TRIES = 3;
/** What [read] gives, or [other]: a picture that is missing is no reason for the daemon not to start. */
const ifThere = (read, other) => { try { return read(); } catch { return other; } };
const drawnFiles = () => ifThere(() => fs.readdirSync(path.join(__dirname, 'drawn')), []).filter((f) => f.endsWith('.json')).sort().map((f) => path.join('drawn', f));
/** Names the art this daemon draws with, so that a client's old copy of a sheet ends with the update that changed it. */
const ART_ID = ['art.js', 'sprite.js', 'frames.js', 'rng.js', 'land.js', 'heavens.js', 'sky.js', 'ramps.js', 'drawn.js', 'meadow.js', 'garden.js', 'layers.js', 'calendar.js', 'outing.js', 'builds.js', 'huginn.js', 'outside.js', 'moving.js', 'walls.js', 'rooms.js', 'camps.js', 'postcards.js', 'weather.js', 'things.js', 'toys.js', 'festive.js', 'raven.js', 'cover.js', 'clothes.js', 'thoughts.js', 'rockets.js', 'scenes.js', 'props.js', ...drawnFiles()]
  .reduce((h, f) => h.update(ifThere(() => fs.readFileSync(path.join(__dirname, f)), '')), crypto.createHash('sha1')).digest('hex').slice(0, 12);
const BODY_MAX = 16 * 1024;
const MODEL_WORD = Object.freeze({ snack: 'Haiku', meal: 'Sonnet', feast: 'Opus' });
/** The pictures there can be, and what to say when there is no such one now. */
const PICTURES = Object.freeze({
  buddy: 'no buddy has hatched yet', peek: 'there is no buddy to look over an edge', egg: 'there is no egg', meadow: 'there is no meadow',
  garden: 'there is no garden', elder: 'no elder of that generation lives in the garden', room: 'there is no such part of a room',
  thought: 'there is no such thought', thing: 'there is no such thing',
  work: 'no such work', cover: 'there is no such book', flag: 'there is no flag', tale: 'no such work', cosy: 'there is no egg', guests: 'there are no guests',
  parent: 'nobody is on the way to the tree', bundle: 'it has not come home from a journey',
  before: 'nobody has grown', old: 'nobody of that generation comes to a party',
  ball: 'there is no ball', bush: 'there is no bush', lifted: 'there is nobody to pick up just now', bed: 'nobody sleeps there just now', fire: 'there is no fire',
  cake: 'there is no cake', rockets: 'there are no rockets to light', lantern: 'there is no lantern to light', sunset: 'the sun does not go down just now', falling: 'there are no shooting stars just now',
  over: 'it has no umbrella over it just now', outside: 'it has no such thing with it now', find: 'there is no such thing to be found', moving: 'nothing like that moves out there now',
  raven: 'there is no raven on its way', cloth: 'there is no raven on its way', hanging: 'there is no such thing on its line',
  newborn: 'there is no buddy of that generation', 'newborn-parent': 'there is no buddy of that generation, or it has no parent',
  huginn: 'Huginn does not look in just now', 'huginn-far': 'Huginn does not look in just now', 'huginn-lamp': 'Huginn does not look in just now', said: 'there is no such sign',
  bubbles: 'there are no small pictures',
});
/** Where the feet of a buddy are in its own pictures. */
const FEET = Object.freeze([16, 30]);
/** What the weather over the garden is while the server is in trouble; else it is the season's, or that of the town it is in (skies.js). */
const TROUBLE = Object.freeze({ outage: 'storm', storm: 'storm', fog: 'fog' });
/** A visit from here on until it is dark is one in the evening. In minutes after midnight. */
const EVENING_FROM = 18 * 60;
const NOON = 12 * 60;
/** What a client can say of a trip, of what it brought from one, and of the story of it. */
const TRIP_POSTS = Object.freeze({ outing: ['left', 'home'], finds: ['placed'], stories: ['heard'] });
/** What each game is counted as in its days (days.js). */
const GAME_COUNTS = Object.freeze({ ball: 'balls', hide: 'finds', lift: 'lifts', kite: 'kites', roast: 'roasts', stones: 'stones', treasure: 'digs' });
/** How much wind there is out there, by what the hour is like for the garden's guests (days.js hourOf): a breeze, a fresh one, a strong one. */
const WIND = Object.freeze({ slow: 0, '': 1, busy: 2 });
/** Why a treat made nothing, for the person who gave it, where the talker's word for it is one for the log. */
const WHY_NOTHING = Object.freeze({
  busy: 'it was busy with something else',
  stopping: 'the server was stopping',
  'no api lane': 'there is no API key for it',
  'the api lane gave no answer': 'no answer came back',
  'it was not sealed': 'what came back could not be trusted',
});
const NO_USE = 'what came back was of no use';
/** What a call that never went out comes to. */
const NOT_OUT = Symbol('not out');
const whyNothing = (error) => WHY_NOTHING[error]
  || (/^(refused$|empty reply$|nothing left after cleaning$|work refused|bad prompt)/.test(error) ? NO_USE : error);
const BUILDINGS = Object.freeze([...new Set(Object.values(BUILDING_FOR))]);
/** A work's summary in the garden list; the whole work is GET /v1/garden/works/<id>. */
const SUMMARY_KEYS = ['id', 'at', 'kind', 'title', 'building', 'size', 'generation', 'maker'];

/** The files that only grow: which version they are, what they hold and what one of that is called, by what it is told from the others, and whether it is whole. */
const WORKS = Object.freeze({ v: 1, all: 'works', one: 'work', key: 'id', sound: isWhole });
const DIARY = Object.freeze({ v: 1, all: 'days', one: 'day', key: 'day', sound: D.isEntry });
const numberOf = (id) => Number(String(id).slice(1)) || 0;

/** Why such a file cannot be used at all, or null; the same answer as state.js refusal(). */
const refusalOf = ({ v, all }) => (raw) => {
  if (!raw || typeof raw !== 'object') return { why: `does not hold any ${all}`, leave: false };
  if (Number.isFinite(raw.v) && raw.v > v) return { why: 'was written by a newer huginn', leave: true };
  return Array.isArray(raw[all]) ? null : { why: `does not hold any ${all}`, leave: false };
};

/** What it holds, made whole. That is only ever added to, so one that is missing in [raw] and there in [spare], its copy, is still theirs. */
function mended({ all, one, key, sound }, raw, spare, repairs) {
  const good = raw[all].filter(sound);
  const copied = new Map((spare ? spare[all] : []).map((x) => [x[key], x]));
  const whole = new Map([...copied, ...good.map((x) => [x[key], x])]);
  const lost = raw[all].length - good.length;
  const back = whole.size - new Set(good.map((x) => x[key])).size;
  // None of them ever changes once it is there: where the two differ, one of them is damaged.
  const differ = good.filter((x) => copied.has(x[key]) && !isDeepStrictEqual(x, copied.get(x[key]))).length;
  if (lost) repairs.push(`${lost} damaged ${one}(s) left out`);
  if (back) repairs.push(`${back} ${one}(s) taken from the copy`);
  if (differ) repairs.push(`${differ} ${one}(s) are not the same in the copy`);
  return [...whole.values()];
}
const mendDiary = (raw, spare, repairs) => ({ v: DIARY.v, days: D.joined(mended(DIARY, raw, spare, repairs)) });
function mendWorks(raw, spare, repairs) {
  const works = mended(WORKS, raw, spare, repairs).sort((a, b) => numberOf(a.id) - numberOf(b.id));
  // Numbers are never used twice, whatever became of the count.
  const said = Number.isInteger(raw.seq) && raw.seq > 0 && raw.seq < 1e9 ? raw.seq : 0;
  return { v: WORKS.v, seq: works.reduce((max, w) => Math.max(max, numberOf(w.id)), Math.max(said, spare ? spare.seq : 0)), works };
}

/**
 * How the copy of [file], a store, is written. It is on the disk itself before it takes the place of the last one: a power cut leaves one
 * whole file of the two. And it waits until the file is saved: after a stop in between, a copy that is ahead looks as if the file had lost
 * something. If the file cannot be saved, the copy is written all the same: it is all there is then.
 */
const besideIt = (file) => ({
  writeFile: (f, data, o) => fs.promises.writeFile(f, data, { ...o, flush: true }),
  rename: async (from, to) => {
    await file.flush(SAVE_WAIT_MS);
    await fs.promises.rename(from, to);
  },
});

function sendJson(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Length': Buffer.byteLength(body) });
  res.end(body);
}
const sendErr = (res, code, msg) => sendJson(res, code, { error: msg });

/** How many floors a building has for its number of works: as many as there are pictures of it (art/houses.js). */
function floorsFor(n) {
  return n <= 0 ? 0 : Math.min(3, 1 + Math.floor(n / 5));
}

/**
 * The digest with the buddy's field, its news folded into the hash: who it is, a
 * new line, a treat starting or ending, an idea it asks about, the egg, popping out, or what it has [called] its person
 * for. Its pose and mood, the key of its sheet, whether it would like to wander, and whether this is a time to call are
 * carried, not hashed: they change with every turn or visit, and a parked phone is not woken for them. No field (no
 * buddy) leaves the digest exactly as it was.
 */
function withBuddy(d, field, called = []) {
  if (!field) return d;
  const key = JSON.stringify([field.name, field.generation, field.stage, field.line ? field.line.seq : 0,
    field.treat ? [field.treat.seq, field.treat.state] : null, field.idea, field.egg, field.canHatch, field.popOut, called]);
  return { ...d, buddy: field, hash: crypto.createHash('sha1').update(`${d.hash}\nbuddy ${key}`).digest('hex').slice(0, 16) };
}

/**
 * @param o.dataDir       the daemon's data folder
 * @param o.talker        lib/buddy/talker.js createTalker()
 * @param o.readPlan      () => the daemon's cached normalised plan reading, or null (no call of its own)
 * @param o.planReady     () => whether Claude Code is signed in with a plan, so that a call on it costs no money
 * @param o.planLooked    () => whether the daemon has asked for the plan reading since it started, or since a
 *                        switch of accounts, and got an answer of any kind: until then nobody knows the room left
 * @param o.apiStatus     () => the API lane's status() as it is now, or null
 * @param o.budgetsOver   () => how many projects are over their weekly budget
 * @param o.projectsDone  (sinceMs) => when each project was over that has come to its end after that, in ms
 * @param o.listSessions  async () => session rows or null, for when no look came in lately
 * @param o.readHost      async () => how the server itself is doing (host.js look()), or null
 * @param o.readWork      async (sessions, up) => what is new in the records of the sessions so called (work.js look()), or null
 * @param o.town          town.js createTown(): which towns there are, and the weather in one; without it none can be set by its name
 * @param o.enabled       false: routes answer 404, nothing runs
 * @param o.serverZone    the zone this server is in, for a person whose client gave none
 * @param o.uptime        ms that only ever go forward, for how long something lasted: a clock that is set
 *                        right after the start (a server without one of its own) is not a person coming back
 */
function createHub({
  dataDir, talker, log = () => { }, now = Date.now, uptime = now,
  readPlan = () => null, planReady = () => true, planLooked = () => true, apiStatus = () => null, budgetsOver = () => 0, projectsDone = () => null, listSessions = null, readHost = null, readWork = null, town = null, enabled = true,
  serverZone = Intl.DateTimeFormat().resolvedOptions().timeZone, lookMaxMs = LOOK_MAX_MS,
} = {}) {
  const root = path.join(dataDir, 'buddy');
  const feed = O.createBuffer({ log, uptime });
  /** By uptime: since when all of this runs. */
  const began = uptime();
  const settled = () => uptime() - began >= SETTLES_MS;
  /** By uptime: since when the sessions have been looked at without a break, and the last look. */
  let watching = null;
  let lastLook = -Infinity;
  /** By uptime: when it last hatched, was petted or poked, spoke or made something by itself, or had a call fail, as far as this run saw it. */
  const stamps = new Map();
  const stamp = (what) => stamps.set(what, uptime());
  /** That moment on the clock as it stands at [t]. What only an earlier run saw is at the time it wrote down. */
  const when = (what, t, written = 0) => (stamps.has(what) ? t - (uptime() - stamps.get(what)) : written);
  let store = null;
  let works = null;
  let diary = null;
  /** The copies beside the stores, or null where the one on disk had to be left alone. */
  let copy = null;
  let worksCopy = null;
  let diaryCopy = null;
  let copied = null;
  let off = null;
  let stopped = false;
  let sessionLook = null;
  let lookFailed = false;
  let planLook = null;
  let hostLook = null;
  let workLook = null;
  let pokes = null;
  let ticking = false;
  let asked = false;
  let field = null;
  /** The work that is being saved. Until it is, nobody hears of it. */
  let saving = null;
  /** What was counted of the day that goes on and is not in the state yet: { day, from: by uptime, counts }. */
  let tally = null;
  let lastTick = null;
  /** What the hour is like for whoever comes by the garden, and by uptime since when. */
  let bustle = { hour: '', since: -Infinity };
  /** By uptime: when each kind of client last looked, and when that was last told. */
  const seen = Object.fromEntries(S.CLIENTS.map((kind) => [kind, -Infinity]));
  /** By uptime: when its person was last there, by whatever sign of them, and since when without a break. */
  let there = -Infinity;
  let here = -Infinity;
  /** By uptime: when somebody last asked for the garden. */
  let watched = -Infinity;
  /** By uptime: when a client last asked for anything here. */
  let looked = -Infinity;
  /** The weather in a town ([of] says which) as it was told last, by uptime when that was, and when it may be asked for again. */
  let air = { of: null, next: -Infinity };
  let airLook = null;
  let airAsked = [];
  /** What it has called its person for that is not over yet. */
  let called = [];
  const told = { ...seen };
  let lateAt = -Infinity;
  /** A call of its own life waits for the disk, and has not gone out yet: nothing else begins meanwhile. */
  let goesOut = false;
  /** How often it has tried to think a day over, and which. */
  const drawn = kept(SHEETS_KEEP);
  /** What is being drawn just now, by what it is called there. */
  const drawing = new Map();
  const pending = new Set();

  const safe = (fn) => { try { return fn(); } catch { return null; } };
  const get = () => store.get();
  const set = (s) => { if (s !== get()) store.set(s); };

  /**
   * What a file of ours holds: { raw }, { none: true } when there is no file, or { why }
   * it cannot be used, with `leave` when it is not ours to touch.
   */
  function read(file, refusal) {
    let text;
    try { text = fs.readFileSync(file, 'utf8'); } catch (e) {
      return e.code === 'ENOENT' ? { none: true } : { why: `could not be read (${e.code || e.message})`, leave: true };
    }
    let raw;
    try { raw = JSON.parse(text); } catch { return { why: 'was not valid JSON', leave: false }; }
    return refusal(raw) || { raw };
  }

  /**
   * One of our files with the copy beside it. Nothing is written yet: a file to be left
   * alone throws here, and so does the copy when it is needed.
   * @param mend  (raw, spare, repairs) => the value made whole: spare is what the copy holds, or null
   * @returns {{ value, keep: () => boolean }}  keep() puts a damaged file aside as it was, before it
   *          is written over (it throws when it cannot), and says whether the copy may be renewed
   */
  function openPair(name, refusal, mend, fresh) {
    const file = path.join(root, `${name}.json`);
    const copyFile = path.join(root, `${name}.backup.json`);
    const main = read(file, refusal);
    const other = read(copyFile, refusal);
    if (main.leave) throw new Error(`${name}.json ${main.why}`);
    if (!main.raw && other.leave) throw new Error(`${name}.backup.json ${other.why}`);
    const repairs = [];
    const copyRepairs = [];
    const spare = other.raw ? mend(other.raw, null, copyRepairs) : null;
    const value = main.raw ? mend(main.raw, spare, repairs) : spare || fresh();
    const aside = (from, what) => {
      const to = `${from}.kept-${now()}`;
      fs.copyFileSync(from, to);
      log(`buddy: ${path.basename(from)} ${what}; as it was, it is ${path.basename(to)}`);
    };
    const keep = () => {
      if (main.why) aside(file, main.why);
      if (repairs.length) aside(file, `has been mended (${repairs.join('; ')})`);
      if (!main.raw && spare) log(`buddy: ${name}.json is taken from the copy beside it`);
      // What a mend chose between is kept whole, the copy too: it is written over next.
      const torn = other.why || (copyRepairs.length ? `was damaged (${copyRepairs.join('; ')})` : repairs.length && spare ? `helped to mend ${name}.json` : null);
      if (!torn) return true;
      try { aside(copyFile, torn); return true; } catch (e) {
        if (!main.raw) throw e;
        log(`buddy: ${name}.backup.json ${torn} and could not be put aside (${e.code || e.message}); it is left as it is`);
        return false;
      }
    };
    return { value, keep };
  }

  function boot() {
    // A call's folder holds the soul: what a stop left behind goes even when the buddy is off.
    if (talker && typeof talker.sweep === 'function') {
      const n = talker.sweep();
      if (n) log(`buddy: removed ${n} call folder(s) a stop left behind`);
    }
    if (!enabled) return;
    let state;
    let made;
    let written;
    let renew;
    try {
      fs.mkdirSync(root, { recursive: true, mode: 0o700 });
      made = openPair('works', refusalOf(WORKS), mendWorks, () => ({ v: WORKS.v, seq: 0, works: [] }));
      written = openPair('diary', refusalOf(DIARY), mendDiary, () => ({ v: DIARY.v, days: [] }));
      const mend = (raw, spare, repairs) => S.normalize(raw, { now: now(), spare, repairs });
      state = openPair('state', S.refusal, mend, () => S.freshState({ now: now() }));
      renew = { state: state.keep(), works: made.keep(), diary: written.keep() };
      state.value = S.endTreat(state.value, { works: made.value.works, now: now() });
      state.value = S.noteDays(state.value, serverZone);
      state.value = M.fromBefore(state.value.talk.moments, uptime()).reduce(S.forgetMoment, state.value);
    } catch (e) {
      off = 'its files could not be read; the server log says which';
      log(`buddy: ${(e && e.message) || e}. The buddy stays off, and its files are left as they are.`);
      return;
    }
    const last = state.value.treat.current;
    made.value.seq = Math.max(made.value.seq, last && last.work ? numberOf(last.work.id) : 0);
    const open = (name, value, more = {}) => {
      const s = stateFile.open({ file: path.join(root, `${name}.json`), fallback: () => value, log, label: `buddy ${name}`, ...more });
      s.set(value);
      return s;
    };
    works = open('works', made.value);
    if (renew.works) worksCopy = open('works.backup', made.value, { fsp: besideIt(works) });
    diary = open('diary', written.value);
    if (renew.diary) diaryCopy = open('diary.backup', written.value, { fsp: besideIt(diary) });
    store = open('state', state.value, { pretty: 1 });
    if (renew.state) copy = open('state.backup', state.value, { pretty: 1, fsp: besideIt(store) });
    copied = copyKey(now());
    refresh();
    const m = S.living(get());
    log(m ? `buddy: ${m.name}, generation ${m.generation}, ${m.book.stage}` : 'buddy: waiting to hatch');
  }

  /** Puts [v] into one of the files that only grow, and into the copy of it, if there is one. */
  function setBoth(file, spare, v) {
    file.set(v);
    if (spare) spare.set(v);
  }

  /**
   * What is written on days that are no longer kept goes into the diary's own file.
   *
   * ⚠ SUCH A DAY STAYS IN THE STATE UNTIL IT IS ON THE DISK THERE, and in the copy. So it is in one of the files whenever the daemon
   * stops, and a disk that takes no more costs nothing.
   */
  function turnPages() {
    const old = D.before(get().days);
    if (!old.length) return;
    const { days } = diary.get();
    const there = new Map(days.map((d) => [d.day, d]));
    const more = old.map(D.entryOf).filter((d) => !isDeepStrictEqual(d, there.get(d.day)));
    if (more.length) setBoth(diary, diaryCopy, { v: DIARY.v, days: D.joined(days, more) });
    else if (!diary.unsaved() && !(diaryCopy && diaryCopy.unsaved())) set(S.leaveDays(get()));
  }

  const copyKey = (t) => { const { family, mind } = get(); return [S.dayKey(t), family.length, mind.thought, mind.madeAt, mind.turns.at(-1)?.at].join(); };

  /** The spare copy of the state, renewed once a day, whenever the family grows, and with each call that it makes only so often. */
  function keepCopy(t) {
    if (!copy || copyKey(t) === copied) return;
    copied = copyKey(t);
    copy.set(get());
  }

  /** Whether Claude Code is signed in with a plan here. Not known counts as yes: the call itself would say. */
  const onPlan = () => safe(planReady) !== false;

  /** What the API lane says of itself now, or null when it has no key, or what it has spent cannot be read. */
  function lane() {
    const a = safe(apiStatus);
    return a && a.enabled && Number.isFinite(a.spentUsd) ? a : null;
  }

  /**
   * What the call for [task] is given. Before it makes something it also sees a little of what its family made, and what
   * became of its idea, when that is what it makes; and before it writes in its diary, more of what it wrote there.
   * @param ctx  how things are now (context)
   * @param more { day } the facts of the day it is to think over, { offers } what there is to do now, or { idea } its person has said go on to
   */
  function callFor(st, ctx, task, { day, offers, why, idea = null } = {}) {
    const m = S.living(st);
    const before = [...influences(st, m), ...(idea ? [`I asked my person: ${idea} They said go on, so I make that now.`] : [])];
    const treat = task.includes(':');
    const t = now();
    const lately = S.lastDays(st, t, S.offsetMinutes(st, t, serverZone), day && { before: day.day, many: DIARY_READ });
    // Not what it has said: Haiku says that again, word for word, when it reads it here (25 Dec 2026).
    const memory = [...m.memory.slice(-20), ...lately, ...(treat ? before : [])];
    const parent = st.family.find((x) => x.generation === m.generation - 1);
    const ways = MIND.waysOf(m, parent, MIND.habitsOf(daysBy(st, t)), MIND.whereIs(st.outing, dayAt(st, t)));
    const letter = parent && [parent.heir && `I call you ${parent.heir}.`, parent.wrote].filter(Boolean).join(' ');
    return { soul: soulOf(m.genome, { learned: m.learned, saying: m.saying, letter, ways, place: placeNow(st, t) }), memory, now: momentOf(st, ctx, t, task === 'trip:snack'), snapshot: ctx.snap, task, ...(day && { day }), ...(offers && { offers }), ...(why && { why }) };
  }
  /** Where it lives, as that is at [t] (world.js placeOf). */
  function placeNow(st, t) {
    const { patch, lookout } = st.builds;
    return WORLD.placeOf({ houses: Object.keys(housesNow()), elders: st.family.filter((m) => m.retiredAt !== null).map((m) => m.name), patch: !!patch, lookout: !!lookout && !!lookout.whole, tree: treeAge(st, t) });
  }
  /** Where it is at [t] and what it does there, as it knows it itself (world.js nowOf). [far]: on a journey while its person is away. */
  function momentOf(st, ctx, t, far = false) {
    const { clock, weather, look, over, out, busy, turn, mood } = ctx;
    const sky = skyOf(st, ctx, t);
    return WORLD.nowOf({
      season: clock.season, hour: clock.hour, dark: clock.dark, dusk: !!sky.dusk, air: isTrouble(weather) ? null : weather, dull: isTrouble(weather), white: look === 'winter', ice: SK.hasIce(over, look), moon: sky.moon, falls: !!fallingNow(st, sky, t),
      abed: clock.night || mood.pose === 'asleep', to: out && out.to, does: (out || busy || { does: goesOf(turn) }).does, packed: !!st.outing && !out, far: far || !!st.trip, pose: mood.pose, mood: mood.mood, sign: !!mood.sign, spot: spotNow(st, ctx), house: busy && busy.house, egg: !!st.egg,
      // Another one every minute, and none in a storm.
      chance: isTrouble(weather) ? null : stream(st.seed, 'beside', Math.floor(t / MINUTE)).int(1 << 30),
    });
  }
  /** Where it is while it is in no house and does nothing that has its own place: where it has thought of going, or where it likes it best. */
  const spotNow = (st, ctx) => (ctx && ctx.turn && ctx.turn.spot) || (S.living(st) || { ways: {} }).ways.spot;
  /**
   * What it has thought of doing under the oak it does beneath its branches while it rains, where it stays dry: that is no place of its own in the
   * picture otherwise (garden.js UNDER_THE_OAK). Beside its egg it stays where that is.
   */
  const isUnderTheOak = (st, ctx, sky) => !!ctx && !!ctx.turn && ctx.turn.spot === 'tree' && !ctx.busy && !ctx.out && !st.egg && isRain(sky.weather);
  /** What it does on the go because it has thought of that. */
  const goesOf = (turn) => (turn && turn.does === 'walk' ? 'walks' : null);
  /** What it is told of [day], and what it may choose from that evening. */
  function factsFor(st, day, t) {
    const days = daysBy(st, t);
    const at = days.findIndex((d) => d.day === day);
    const may = S.mayDecide(st, day, t);
    // What it makes without asking is never paid for in money.
    return MIND.factsOf({
      day: days[at], before: days.slice(0, at), member: S.living(st), houses: Object.keys(housesNow()), home: st.home, taken: st.snowman && SNOWMEN[st.snowman.spot][0], names: st.family.map((m) => m.name), seed: st.seed, today: calledDay(st, day),
      may: { ...may, make: may.make && st.settings.route === 'plan' }, trip: tripFor(st, day, t), built: [...B.didOn(st.builds, day), ...H.didOn(st.huginn, day), ...T.didOn(st.told, day, (by) => nameOf(st, by)), ...R.didOn(st.rockets, day), ...DO.didOn(st.doings, day, (at) => dayAt(st, at), (by) => nameOf(st, by)), ...AGAIN.didOn(st.mind.turns, day)],
    });
  }

  /** The day it is where its person is. */
  const dayAt = (st, t) => S.dayKey(t, S.offsetMinutes(st, t, serverZone));
  const nextDay = (day, many = 1) => new Date(Date.parse(`${day}T00:00:00Z`) + many * DAY).toISOString().slice(0, 10);
  /** In how many days from [day] on the next special one is, the first of them [from] days later. Null: there is none for as long as it matters to a trip. */
  function soonFrom(st, day, from = 1) {
    const where = { hemisphere: S.hemisphereOf(st, serverZone), usa: isUsa(zoneOf(st)) };
    for (let n = from; n <= OUT.SPECIAL_DAYS; n++) { const at = Date.parse(`${nextDay(day, n)}T00:00:00Z`); if (dayOf(at, where) || yearsOn(at, metAt(st))) return n; }
    return null;
  }
  /** From which minute of a day on it is dark in the garden, for a day near [t]. */
  const darkOn = (st, t) => (day) => darkFrom(day, { utcOffsetMinutes: S.offsetMinutes(st, t, serverZone), zone: zoneOf(st), place: townAt(st) });
  /** The day on which its person last came back after a long time, or null. One still to come is of a clock that was ahead. */
  const backOn = ({ rest: { joyAt } }, t, offset) => (joyAt && joyAt <= t ? S.dayKey(joyAt, offset) : null);
  /** Whether it may leave for a trip on the day after [day]. */
  function mayLeave(st, day, t) {
    const m = S.living(st);
    const { cake } = dressOf(st, t);
    return OUT.mayGo({
      state: st, member: m, born: S.bornOn(st, m, serverZone), day, soon: soonFrom(st, day), gone: gone(t),
      made: st.mind.madeAt ? t - st.mind.madeAt : Infinity, back: backOn(st, t, S.offsetMinutes(st, t, serverZone)), open: !!cake && !cake.had, weather: isTrouble(skyAt(st, t).weather),
    });
  }
  /** What there is to decide about its trips as it thinks [day] over (mind.js factsOf). */
  function tripFor(st, day, t) {
    const { outing, outings: { last } } = st;
    if (!OUT.isOut(outing)) return { may: mayLeave(st, day, t), last: last && { to: last.to, days: Math.max(0, MIND.apart(last.day, day)) } };
    const stays = outing.phase === 'there';
    const tomorrow = nextDay(day);
    // For money it makes nothing by itself, and waits for nothing.
    return { out: outing, season: skyAt(st, t).season, dark: darkOn(st, t)(day), may: stays && OUT.mayComeHome(outing, day, { makes: st.settings.route === 'plan' }), must: stays && OUT.mustComeHome(st, { day: tomorrow, soon: soonFrom(st, tomorrow, 0) }), takes: OUT.keepsakeOf(outing.finds, st.outings.finds) };
  }

  /** Whether the call for [task] is sure to fit under what [api], the lane, may still spend this month. */
  function fits(api, st, ctx, task, more) {
    const most = safe(() => talker.mostUsd(callFor(st, ctx, task, more)));
    return typeof most !== 'number' || api.spentUsd + most <= api.capUsd;
  }

  /** The account has nothing left: a call would fail, or be paid for by the token where its owner allows that. */
  const spent = (ctx) => !!ctx && nothingLeft(ctx.snap);

  /**
   * Whether its words can come now, on the route its person chose: the API lane has to have a key, and
   * room for a line, and the plan anything left.
   */
  function ready(st, ctx, api = lane()) {
    if (st.settings.route !== 'api') return onPlan() && !spent(ctx);
    return !!api && (!S.living(st) || ['line', 'learned'].every((task) => fits(api, st, ctx, task)));
  }

  /** Whether it may speak by itself. On the plan it waits, after a start or a switch, until it is known what room there is. */
  const maySpeak = (st, ctx) => ready(st, ctx) && (st.settings.route === 'api' || !!ctx.snap.usage.tight || safe(planLooked) !== false);

  /** What becomes of the time that has gone by since the last tick, [ctx] being how things are now. */
  function passes(ctx, t) {
    const up = uptime();
    const trouble = TROUBLE[ctx.mood.weather];
    const { late } = ctx.clock;
    // What keeps a server busy at night is no trouble: that is when backups are made. And a fog at night hides nothing of the day.
    const passesBy = late && (trouble === 'fog' || (ctx.mood.weather === 'storm' && ctx.snap.server.severity !== 'critical'));
    if (lastTick !== null) {
      const minutes = Math.min(TICK_MINUTES_MAX, (up - lastTick) / MINUTE);
      if (trouble && !passesBy) count(trouble, t, minutes);
      if (!trouble && !late && isWet(ctx.weather)) count(isRain(ctx.weather) ? 'rain' : 'snow', t, minutes);
      if (ctx.mood.pose === 'asleep' && !late) count('slept', t, minutes);
    }
    lastTick = up;
    // A day on which nothing at all happens is one, too, and the one there is goes on.
    const that = today(t);
    if (that && (up - that.from >= COUNTED_EVERY_MS || !get().days.some((d) => d.day === that.day && d.kind === null))) putDown();
    const { work, watchedMinutes } = ctx.snap;
    let hour = D.hourOf(work.turnsHour, daysBy(get(), t));
    // Unwatched, no turns is not a slow hour.
    if (hour === 'slow' && !(work.known && watchedMinutes >= 60)) hour = '';
    if (hour !== bustle.hour && up - bustle.since >= GUESTS_STAY_MS) bustle = { hour, since: up };
    if (get().egg && !OUT.isOut(get().outing) && !ctx.clock.late) tellTale(t);
  }

  /** It tells its egg of something the family has made that the egg has not heard of. */
  function tellTale(t) {
    const st = get();
    const { told } = st.egg;
    if (told.length >= S.TOLD_MAX || (told.length && S.lately(told.at(-1).at, t, TALE_EVERY_MS))) return;
    const left = made().filter((w) => !told.some(({ id }) => id === w.id));
    if (left.length) set(S.tellEgg(st, stream(st.seed, 'tale', S.living(st).generation, told.length).pick(left), t));
  }

  function ownEvents(st, t, offset, clock) {
    const out = [];
    const years = clock.met && !clock.met.ago ? clock.met.years : 0;
    if (clock.today || years) out.push({ kind: 'day.special', at: t, name: clock.today || '', years });
    const today = st.touch.day === S.dayKey(t, offset);
    if (st.touch.lastPetAt) out.push({ kind: 'buddy.petted', at: when('pet', t, st.touch.lastPetAt), count: today ? st.touch.petsToday : 0 });
    if (st.touch.lastPokeAt) out.push({ kind: 'buddy.poked', at: when('poke', t, st.touch.lastPokeAt), count: today ? st.touch.pokesToday : 0 });
    if (st.touch.lastPlayedAt) out.push({ kind: 'buddy.played', at: when('game', t, st.touch.lastPlayedAt), ...Object.fromEntries(S.PLAYED.map((g) => [g, today ? st.touch.played[g] : 0])) });
    if (st.hush && st.hush.setAt) out.push({ kind: 'buddy.hushed', at: st.hush.setAt });
    const m = S.living(st);
    if (m) out.push({ kind: 'buddy.hatched', at: when('hatch', t, m.bornAt) });
    for (const w of made()) {
      if (m && w.generation === m.generation && t - w.at <= DAY && S.TREAT_SIZES.includes(w.size) && !w.own) out.push({ kind: 'buddy.treat', at: w.at, size: w.size });
    }
    return out;
  }

  const daysBy = (st, t) => S.daysBy(st, t, S.offsetMinutes(st, t, serverZone));
  /** Ms since its person was last there. What only an earlier run saw goes by the clock. */
  const gone = (t) => (Number.isFinite(there) ? uptime() - there : S.goneFor(get(), t));
  /**
   * The times it goes by for days are right by the clock as it stands at [t]: what this run has seen it knows by how long
   * ago that was. What lies in the future was written by a clock that was ahead. That counts from now on, once it is
   * certain that this one is not behind.
   */
  function setRight(t) {
    const { rest, mind, outing } = get();
    if (settled()) {
      // What still lies ahead now may as well be of a clock that is behind, for hours: from here on it goes by the time that
      // passes, so that nothing is long ago once that has been set right.
      if (!Number.isFinite(there) && rest.seenAt > t) there = uptime();
      if (!stamps.has('made') && mind.madeAt > t) stamp('made');
    }
    set(S.setRight(get(), { seenAt: Number.isFinite(there) ? t - gone(t) : rest.seenAt, madeAt: when('made', t, mind.madeAt), askedAt: settled() ? Math.min(mind.askedAt, t) : mind.askedAt, today: settled() ? dayAt(get(), t) : null }));
    if (settled()) { keepsItsDay(outing, dayAt(get(), t)); daysRight(t); }
  }
  /**
   * Since when some day of what it has built and lit is one still to come. A clock that is behind for some hours takes nothing from that:
   * only when it is so for a whole day it was the one before that was wrong. The day it was seen on first is in the state: where the server
   * is on for some hours of each day, it never runs for a whole one.
   */
  let odd = null;
  function daysRight(t) {
    const today = dayAt(get(), t);
    const right = S.daysRight(get(), today, t);
    const { odd: since } = get();
    if (right === get()) { odd = null; if (since) set({ ...get(), odd: null }); return; }
    odd ??= uptime();
    const ago = since ? OUT.apart(since, today) : -1;
    if (uptime() - odd >= DAY || ago > 1) { odd = null; set({ ...right, odd: null }); } else if (ago < 0) set({ ...get(), odd: today });
  }
  /**
   * The day its trip began on, as it was before setRight took it for one still to come, and since when that is. When more days
   * have gone by since then than have passed, it was this clock that had been behind: that day was right.
   */
  let before = null;
  function keepsItsDay(was, today) {
    const { outing } = get();
    if (!outing || (before && before.seq !== outing.seq)) before = null;
    if (was && outing && was.day && was.day !== outing.day && !before) before = { seq: outing.seq, day: was.day, set: outing.day, at: uptime() };
    else if (before && OUT.apart(before.day, today) >= 0 && OUT.apart(before.set, today) > (uptime() - before.at) / DAY + 1) {
      set({ ...get(), outing: { ...outing, day: before.day } });
      before = null;
    }
  }

  const zoneOf = (st) => S.zoneBy(st, serverZone);
  /** Where the town is that its person has set, for the sun, or null. */
  const townAt = ({ settings: { place } }) => place && [place.north, place.east];
  /** When its family and its person met, as the clock said it there. */
  let met = { of: null, at: null };
  function metAt(st) {
    if (st.hatch.day) return Date.parse(`${st.hatch.day}T00:00:00Z`);
    const of = `${st.hatch.at} ${zoneOf(st)}`;
    if (met.of !== of) met = { of, at: st.hatch.at + S.offsetMinutes(st, st.hatch.at, serverZone) * MINUTE };
    return met.at;
  }
  /** Whether it waits up tonight. */
  const staysUp = (st, t, offset) => waitsUp(t, offset, zoneOf(st));
  /** The hour as its person has it, in their zone, whether it is in its bed, and what is special about the day. */
  const clockAt = (st, t, offset = S.offsetMinutes(st, t, serverZone)) =>
    clockFacts(t, {
      utcOffsetMinutes: offset, hemisphere: S.hemisphereOf(st, serverZone), zone: zoneOf(st), place: townAt(st),
      ...(st.hatch && { met: metAt(st), abed: S.inBed(st, t, offset, gone(t), staysUp(st, t, offset)), upAgain: S.upAgain(st, t, offset) }),
    });
  /** The minute of the day where its person is, which can be far from the garden. */
  const theirMinute = (st, t) => minuteOf(t, S.theirOffset(st, t, serverZone));
  /** The day on which the evening that goes on at that [minute] began. */
  const eveningAt = (st, t, minute) => B.eveningOf(dayAt(st, t), minute);
  /** Whether Huginn is there at [t]. Whatever else its person is to see waits until it has gone. It is gone, too, when the garden has been moved to where it is day. */
  const isVisited = (st, t) => !!st.huginn && H.isThere(st.huginn, t) && H.isEvening(clockAt(st, t).minuteOfDay);
  /** Whether it sleeps because nothing is left on its account, as context() has seen it last. */
  let spentNow = false;
  /** Whether what its person is to see in the garden can go on there now: it is not late, nobody visits, there is no storm, and it does not sleep by day either. */
  const isTime = (st, { weather }, t) => weather !== 'storm' && !spentNow && !isVisited(st, t) && !clockAt(st, t).bedtime;
  /**
   * Whether Huginn can look in on the evening of [day] (huginn.js). The buddy is at home, was there the day before already, and has no egg
   * to stay with, the day has nothing else that is special, and nothing waits for its person in the garden.
   */
  function mayVisit(st, day, weather, t) {
    const born = S.bornOn(st, S.living(st), serverZone);
    return H.comesOn(st.seed, day) && born !== day && !st.outing && !st.trip && !st.egg && !isSpecial(day) && !awaits(st, { weather }, t);
  }
  /**
   * Huginn at [t]: { day, now, on } while it is there, [now] when it only comes as soon as somebody looks, and [on] what it sits (garden.js
   * perchOf). It comes once in an evening, after dark. Null in a storm and in a fog, and while the buddy is asleep.
   */
  function huginnAt(st, t, { clock, abed, weather }) {
    const { minuteOfDay: minute, dark } = clock;
    if (abed || isTrouble(weather) || !H.isEvening(minute)) return null;
    const day = eveningAt(st, t, minute);
    if (st.huginn && st.huginn.day === day) return isVisited(st, t) ? { day, now: false, on: st.huginn.on } : null;
    return dark && H.mayCome(minute) && mayVisit(st, day, weather, t) ? { day, now: true, on: perchOf(housesNow()).on } : null;
  }
  /** What the day [day] is called, if it is one of the special ones, and how many years before it they had met. */
  function calledDay(st, day) {
    const at = Date.parse(`${day}T00:00:00Z`);
    const { name } = dayOf(at, { hemisphere: S.hemisphereOf(st, serverZone), usa: isUsa(zoneOf(st)) }) || {};
    return { name: name || '', years: st.hatch ? yearsOn(at, metAt(st)) : 0 };
  }
  /** What a client calls that: what it builds is one of builds.js, and else it is a word of its own. */
  const doing = ({ does }) => B.DOES[does] || does;
  /** It has its hours for that, and goes on with it whatever comes in between: else nothing would grow in its garden. */
  const isWork = (does) => Object.hasOwn(B.DOES, does) && does !== 'stars';
  const townOf = ({ north, east }) => `${north} ${east}`;
  /** What is known at [t] of the weather in the town that is set (skies.js known). */
  const overTown = (st, t) => SK.known(st.weather, town && st.settings.place ? townOf(st.settings.place) : null, t);
  /** What wind there is: that of the town, or by what the hour is like. */
  const windAt = (st, t) => { const is = overTown(st, t).air; return is ? is.wind : WIND[bustle.hour]; };
  const isSpecial = (day) => { const { name, years } = calledDay(get(), day); return !!(name || years); };

  const fireworksNow = ({ fireworks, dark }, t) => !!fireworks && dark && t >= fireworks[0] && t < fireworks[1];
  /** Whether those are on, or soon: then nobody tells a story, and nobody lights three small rockets. */
  const fireworksSoon = ({ fireworks }, t) => !!fireworks && t >= fireworks[0] - FIREWORKS_SOON_MS && t < fireworks[1];

  function context(t = now()) {
    const st = get();
    const offset = S.offsetMinutes(st, t, serverZone);
    const up = uptime();
    const clock = clockAt(st, t, offset);
    const snap = F.summarize([...feed.events(t), ...ownEvents(st, t, offset, clock)], t, { since: watching === null ? t : t - (up - watching), steady: up });
    const m = S.living(st);
    const { upAt, joyAt } = st.rest;
    // Nobody is shown any while something waits for them, or is wrong here.
    const joy = S.lately(joyAt, t, JOY_MS) || (fireworksNow(clock, t) && !clock.night && !snap.waiting.count && !TROUBLE[weatherOf(snap)]);
    // With nothing left on its account it lies down by day as well, once it has been glad.
    spentNow = nothingLeft(snap) && !joy;
    const over = overTown(st, t);
    const how = { snap, clock, abed: clock.night || spentNow, over, look: SK.lookOf(clock.season, over), weather: TROUBLE[weatherOf(snap)] || SK.weatherOf(over) };
    // With its bundle packed it stands there and waits.
    const out = m ? outAt(st, t, how) : null;
    const huginn = m ? huginnAt(st, t, how) : null;
    const turn = m ? turnAt(st, t, how) : null;
    // While that is on its way it begins nothing, and then it listens to it.
    const home = !m ? null : !huginn ? homeAt(st, t, how, turn) : huginn.now ? null : { to: 'home', does: 'talks', snow: how.look === 'winter', castle: null, kinds: null, stands: perchOf(housesNow(), huginn.on).stands };
    const does = out ? out.does : st.outing ? 'waits' : home ? doing(home) : goesOf(turn);
    const ways = m && { egg: !!st.egg, ...(turn ? { pastime: AGAIN.poseOf(turn) } : freeAt(st, m, t, how)), away: !!st.trip, joy, risen: S.lately(upAt, t, STRETCHES_MS), greets: S.lately(when('back', t), t, GREETS_MS), does };
    const mood = m ? moodOf(snap, m.genome, clock, ways) : null;
    // Somebody has to be told something, or something weighs on it: then it leaves its bed or its lookout alone, and all there is as it was.
    return { ...how, offset, out, huginn, turn, home, busy: home && !STAYS_IN.includes(mood.pose) ? home : null, mood };
  }
  /** What it does at [t] while it is free (moodOf): { pastime: the pose for that, or null, keen: whether it gets up from its nap to play }. After noon it lies down for a while on some days, but not in the snow. */
  function freeAt(st, itself, t, { clock: { dark, minuteOfDay: minute }, look, weather }) {
    // Without a plan it thinks no day over, and never says what it likes best: then its nature does, once it is out of its shell.
    const m = itself.ways.pastime || onPlan() || itself.book.stage === 'hatchling' ? itself : { ...itself, ways: { ...itself.ways, pastime: N.bestOf(st.seed, itself) } };
    const [wet, white] = [isWet(weather), look === 'winter'];
    if (!wet && !white && !dark && N.naps(st.seed, m, { day: dayAt(st, t), minute })) return { pastime: 'napping', keen: false };
    return { pastime: MIND.poseAt(st.seed, m, t, N.notNow({ wet, white, dark, hazy: isHazy(weather) })), keen: N.isKeen(st.seed, m, MIND.spellAt(t)) };
  }
  /** What it has decided to do since something came in between (again.js holds): while it is at home, and up, and nothing is wrong. Or null. */
  function turnAt(st, t, { clock, abed, over, look, weather }) {
    if (abed || isTrouble(weather) || !canBuild(st)) return null;
    const { generation: by, genome } = S.living(st);
    const turn = AGAIN.holds(st.mind.turns, { by, now: t, over, dark: clock.dark, pools: !!SK.seenIn(over, { now: t }).pools, ices: SK.hasIce(over, look), shy: N.isShy(genome) });
    return turn && !(turn.house && !(turn.house in housesNow())) ? turn : null;
  }

  /** The same, or null for an egg that nobody has woken yet: there is nothing to be known of it. */
  const contextOf = (st, t) => (st.hatch ? context(t) : null);

  /**
   * Where it is on its trip at [t], and what it does there, as every client sees it (outing.js doesAt): { to, does, stage, snow, ices, castle, lie,
   * wind }. Null while it is at home.
   */
  function outAt(st, t, { clock, abed, over, look, weather }) {
    const { seed, outing } = st;
    if (!OUT.isOut(outing)) return null;
    const at = { day: dayAt(st, t), minute: clock.minuteOfDay, season: look, dark: clock.dark, abed, weather, ices: SK.hasIce(over, look), darkOn: darkOn(st, t) };
    const { does, stage } = OUT.doesAt(seed, outing, at);
    // What it has found is on the shelf, and lies there no more.
    const lie = does === 'look' ? OUT.liesAbout(seed, outing, at.day, clock.season).slice(outing.foundOn === at.day ? 1 : 0) : [];
    return { to: outing.to, does, stage, snow: OUT.hasSnow(outing.to, look), ices: at.ices, castle: OUT.castleOf(seed, outing, at), lie, wind: windAt(st, t) };
  }
  const outOf = (st, ctx, t) => (ctx ? outAt(st, t, ctx) : null);
  /** Whether it can build at home at all: it is there, is no hatchling any more, and has no egg to stay with. */
  const canBuild = (st) => S.living(st).book.stage !== 'hatchling' && !st.outing && !st.trip && !st.egg;
  /**
   * What it is at just now at home, as every client sees it: what it has decided itself since something came in between ([turn]), something
   * because of the weather (skies.js isAt), with the old ones (together.js), or for what it builds there (builds.js isAt). With what outside.js
   * wants to know of that: { to: 'home', does, snow, castle, kinds, folk, spot, stage, house }, the last being the one it is in. Null while it is
   * free, or asleep, and while something waits for its person in the garden.
   */
  function homeAt(st, t, how, turn) {
    if (how.abed || !isIn(st)) return null;
    const is = canBuild(st) ? workAt(st, t, how, turn) : null;
    // What has its hours, and what others wait for, goes before what it gets up to by itself; and that goes before what it does because of the weather.
    return (is && (['plays', 'snowman'].includes(is.does) || isWork(is.does)) ? null : doingAt(st, t, how, turn)) || is;
  }
  /** It is there, and has no egg to stay with. */
  const isIn = (st) => !!st.hatch && !st.outing && !st.trip && !st.egg;
  /** What it is like there for what it gets up to by itself (doings.js envOf). */
  const envAt = (st, t, { clock, over, look, weather }) => DO.envOf({
    look, weather, dark: clock.dark, minute: clock.minuteOfDay, ices: SK.hasIce(over, look), wind: windAt(st, t), snowman: SK.isWhole(st.snowman, t, dayAt(st, t)) ? { spot: st.snowman.spot } : null, houses: Object.keys(housesNow()), dressed: isDressed(dressOf(st, t)), genome: S.living(st).genome,
  });
  /** Whether something stands on the grass beneath the oak because of what day it is. */
  const isDressed = ({ feast, cake }) => !!cake || feast in FEASTS;
  /** How many of so many sit in the last of their trees. */
  const inLast = (many) => many && ((many - 1) % TO_A_TREE) + 1;
  /** The scene of what it is at (scenes.js), which is the same one for as long as it is at that. */
  let lastScene = { key: null, scene: null };
  function sceneNow(st, dark) {
    const { doings: { now: is, seq }, seed } = st;
    const { genome, generation } = S.living(st);
    const o = { what: is.what, spot: is.spot, step: is.step, unearths: is.what === 'box' && DO.isFinding(st.doings, generation), seq, elders: inLast(eldersOf(st).length), night: dark };
    const key = JSON.stringify([o, seed, generation]);
    if (lastScene.key !== key) lastScene = { key, scene: { ...o, does: doesOf(o), ...sceneOf({ ...o, genome, seed }) } };
    return lastScene.scene;
  }
  /** What it gets up to by itself at [t] (doings.js), in the shape of all else it does at home, with its [scene]. Null while it is at nothing of that, or has thought of something else meanwhile ([turn]). */
  function doingAt(st, t, how, turn) {
    const { now: is } = st.doings;
    if (!is || turn || isTrouble(how.weather) || !DO.goesOn(st.doings, envAt(st, t, how), t, dayAt(st, t)) || awaits(st, { weather: how.weather, night: how.clock.dark }, t)) return null;
    const scene = sceneNow(st, how.clock.dark);
    const { house } = DO.DOINGS[is.what];
    return { to: 'home', does: scene.does, scene, ...(house && { house }), snow: how.look === 'winter', castle: null, kinds: null };
  }
  /** The rest of what it does at home: all but what it gets up to by itself. */
  function workAt(st, t, { clock, look, over, weather }, turn) {
    const { season, dark, minuteOfDay: minute } = clock;
    const at = { day: dayAt(st, t), minute, dark };
    const { snowman } = st;
    const because = isTrouble(weather) ? null : SK.isAt(st.seed, { ...at, genome: S.living(st).genome, over, now: t, look, window: 'library' in housesNow(), snowman });
    const folk = !isWet(weather) && !isTrouble(weather) && T.isMusic(clock) && 'music-hall' in housesNow() ? eldersOf(st).slice(-T.PLAY.length).reverse().map((m) => m.generation) : [];
    // It can skate on any other day.
    const plays = folk.length > 0 && (!because || because === 'skates');
    const builds = because ? null : B.isAt(st.seed, st.builds, { ...at, season, weather });
    // The old ones wait for it on a Sunday, a snowman it has begun does, too, and what it builds has its hours: all of that goes before what it has thought of since.
    const own = turn && !plays && because !== 'snowman' && !isWork(builds) ? AGAIN.busyOf(turn) || { does: null } : null;
    const does = own ? own.does : plays ? 'plays' : because || builds;
    if (!does || awaits(st, { weather, night: dark }, t)) return null;
    const house = own ? own.house : does === 'watches' ? 'library' : null;
    return {
      to: 'home', does, ...(house && { house }), snow: look === 'winter', castle: null, kinds: does === 'pick' ? st.builds.patch.crop.kinds : null, ...(plays && { folk }),
      ...(does === 'snowman' && { spot: snowman.spot, stage: SK.buildsSnowman(snowman, t) }),
    };
  }
  /** Those of the old ones who are down on the grass to play with it: their nests are empty meanwhile. */
  const playNow = (ctx) => (ctx && ctx.busy && ctx.busy.folk) || [];
  /** Whether its person can see it leave now, or come home: it is ready for that, and it is the time. */
  const canBeSeen = (st, sky, t) => !!st.outing && st.outing.phase !== 'there' && st.outing.at > 0 && isTime(st, sky, t) && !clockAt(st, t).night;

  /** The tally of the day that goes on. The one before it goes into the state with that. None before its hatch: then the clock is wrong. */
  function today(t) {
    if (t < get().hatch.at) return null;
    const day = S.dayKey(t, S.offsetMinutes(get(), t, serverZone));
    if (tally && tally.day !== day) putDown();
    if (!tally) tally = { day, from: uptime(), counts: {} };
    return tally;
  }
  /** [n] more of [what] (days.js COUNTS) on that day. */
  function count(what, t, n = 1) {
    const that = today(t);
    if (that) that.counts[what] = D.more(what, that.counts[what], n);
  }
  /** The day that goes on is in the state, whatever has been counted of it: something is to be written there. */
  const dated = (t) => { if (today(t)) putDown(); };
  /** What has been counted goes into the state. */
  function putDown() {
    if (!tally) return;
    const { day, counts } = tally;
    tally = null;
    set(S.countDay(get(), day, counts, (of, taken) => bedFor(of, taken, Object.keys(housesNow())), isSpecial));
  }

  const named = (what, draw) => ({ key: crypto.createHash('sha1').update(JSON.stringify([ART_ID, ...what])).digest('hex').slice(0, 16), draw });
  const scene = (genome, o, draw, ...as) => named([[Object.values(genome.parts).map((p) => p.id), !!genome.shimmer], o, ...as], () => draw(genome, o));
  /**
   * What it is like out there: dark or not, the season as it looks (skies.js lookOf), and a weather that is not the season's (sky.js); `dusk`
   * while the sky is red, and `moon`, which picture of that is to be seen (heavens.js). Behind clouds nobody sees either.
   */
  function skyOf(st, ctx, t) {
    const { dark, dusk, season } = clockAt(st, t);
    const over = overTown(st, t);
    const weather = (ctx && ctx.mood && TROUBLE[ctx.mood.weather]) || SK.weatherOf(over);
    return { night: dark, season: SK.lookOf(season, over), weather, ...(dusk && !weather && { dusk: true }), ...(dark && !hidesSun(weather) && { moon: moonNow(st, t) }) };
  }
  const moonNow = (st, t) => HV.moonSeen(t, S.hemisphereOf(st, serverZone));
  /** The sky as far as a picture depends on it. The moon goes on in the middle of a night, and only what [shows] it is another picture then. */
  const skyFor = ({ moon, ...sky }, shows = false) => (shows && moon !== undefined ? { ...sky, moon } : sky);
  /** The shooting stars there are tonight (heavens.js fallsOn), or null. In the morning it is the night of the evening before for as long as it is dark. */
  function fallsTonight(st, t) {
    const { dark, minuteOfDay } = clockAt(st, t);
    const day = dayAt(st, t);
    return HV.fallsOn(dark && minuteOfDay < NOON ? OUT.dayAfter(day, -1) : day, S.hemisphereOf(st, serverZone));
  }
  /** The same as long as they are to be seen: while it is dark, and nothing is before the stars. */
  const fallingNow = (st, { night, weather }, t) => (night && !weather ? fallsTonight(st, t) : null);
  /** How many years old its apple tree is: it was planted on the day they met. Null for an egg that nobody has woken yet. */
  const treeAge = (st, t) => (st.hatch ? yearsSince(Date.parse(`${dayAt(st, t)}T00:00:00Z`), midnight(metAt(st))) : null);
  /** The same for who knows nothing of the buddy yet. */
  const skyAt = (st, t) => skyOf(st, contextOf(st, t), t);

  /**
   * What there is out there because of what day it is (calendar.js): the feast it is dressed for, the cake there is since so
   * many years ago they met, and whether the lanterns of the longest night are lit. One that they have had is there for the
   * rest of that day.
   */
  function dressOf(st, t) {
    const offset = S.offsetMinutes(st, t, serverZone);
    const clock = clockAt(st, t, offset);
    const { cake: last, cakeAt, lanterns } = st.feasts;
    let cake = null;
    if (clock.met) {
      const { years, ago } = clock.met;
      const had = last === years;
      if (!had || !ago || S.dayKey(cakeAt, offset) === S.dayKey(t, offset)) cake = { years, had };
    }
    return { feast: clock.feast, cake, lit: clock.feast === 'longest-night' && lanterns === clock.feastDay };
  }
  /** What all of them have on their heads because of that, or null. */
  const hatOf = ({ feast, cake }) => HATS[cake ? 'met' : feast] || null;
  /** The same for the living one, but for what its person has put on it, or has taken off it, on that very day. */
  function ownHat(st, t) {
    const offset = S.offsetMinutes(st, t, serverZone);
    return S.dayKey(st.dressedAt, offset) === S.dayKey(t, offset) ? null : hatOf(dressOf(st, t));
  }

  /** How the living one looks in this [mood] at this [stage] of its life, on a day like [t], with this [hat] on. */
  function lookOf(st, { pose, mood, outfit, warns, sign, popOut, zoomies }, stage, t, hat) {
    const shell = stage === 'hatchling' && S.lately(S.living(st).bornAt, t, SHELL_FOR_MS);
    return {
      stage, pose, mood, outfit, warns, popOut, zoomies,
      dressed: st.dressed,
      // On its first day it wears its shell, whatever day that is.
      festive: shell ? null : hat,
      // Past nine its sign says "9+".
      sign: sign === null ? null : Math.min(sign, 10),
      shell,
    };
  }

  /**
   * What there is to draw now: the living buddy, or the sign at its place while it is on a
   * journey, the same one looking over an edge, an egg while one waits, and the meadow; and who
   * brings the first egg, and in what, until somebody has seen that. Each has the key that names
   * its sheet: the same key is the same pictures, on every client.
   */
  function scenes(st, ctx, t) {
    const m = S.living(st);
    const sky = skyOf(st, ctx, t);
    const out = { buddy: null, peek: null, egg: null, meadow: meadowScene(st, ctx, sky, t) };
    if (m && ctx && ctx.mood && ctx.mood.pose === 'away') out.buddy = named(['away', sky.night], () => awaySheet(sky.night));
    else if (m && ctx && ctx.mood) {
      const look = lookOf(st, ctx.mood, m.book.stage, t, ownHat(st, t));
      out.buddy = scene(m.genome, ctx.busy && ctx.busy.scene ? { ...look, acts: clipsOf(ctx.busy.scene) } : look, FR.buddySheet);
      out.peek = scene(m.genome, look, FR.peekSheet, 'peek');
    }
    if (!st.hatch) out.egg = scene(G.genomeFromSeed(st.seed), 'egg', FR.eggSheet);
    else if (st.egg && m) out.egg = scene(G.childGenome(m.genome), 'egg', FR.eggSheet);
    if (S.comes(st)) Object.assign(out, { raven: ravenScene(sky.night), cloth: clothScene(sky.night) });
    return out;
  }
  const keysOf = (all) => Object.fromEntries(Object.entries(all).map(([of, scene]) => [of, scene && scene.key]));

  /** All that has been made, but what is being saved still, and what it has with it on its journey, or on its trip. */
  function made() {
    const { trip, outing } = get();
    const all = works.get().works;
    const has = [saving, trip && trip.work, outing && outing.made].filter(Boolean);
    return has.length ? all.filter((w) => !has.includes(w.id)) : all;
  }
  const worksIn = (house) => made().filter((w) => w.building === house);
  const eldersOf = (st) => st.family.filter((m) => m.retiredAt !== null).slice(-MOST_ELDERS);

  /** The houses that stand, each with its size: it comes with its first work and grows with those that follow. */
  function housesNow() {
    const houses = {};
    for (const house of BUILDINGS) {
      const floors = floorsFor(worksIn(house).length);
      if (floors) houses[house] = floors - 1;
    }
    return houses;
  }
  /** Whether it holds what it has in its paws for what it does on a trip, or for what it builds: when it is glad, or something is to be worried about, it puts that down. */
  const holds = (ctx) => !!ctx && !!ctx.mood && ctx.mood.pose === (ctx.busy && ctx.busy.does === 'plays' ? 'humming' : 'idle');
  /**
   * All that stands in the garden, and its flowers. While it is out its place is there: until it can be seen coming home, for then
   * that is where it goes. The [small] meadow has it out there until it has come, and what it holds while it is [free] to; and at
   * home it is where it is busy there.
   */
  function landOf(st, ctx, sky, t, { small = false, free = true } = {}) {
    const { home = null, busy = null, huginn = null } = ctx || {};
    const out = outOf(st, ctx, t) || (small ? busy : null);
    const { at, lamp } = perchOf(housesNow(), huginn && huginn.on);
    const { season } = clockAt(st, t);
    const today = dayAt(st, t);
    const snows = SK.snowmanSeen(st.snowman, t, today);
    return {
      ...sky, ...SK.seenIn(overTown(st, t), { now: t, dark: sky.night, trouble: isTrouble(sky.weather) }), snowman: snows && { spot: st.snowman.spot, n: snows }, houses: housesNow(), elders: eldersOf(st).map((m) => m.generation),
      flowers: D.blooming(daysBy(st, t)).map(({ day, bed, kind }) => ({ day, bed, kind })), laid: !!st.egg,
      spot: isUnderTheOak(st, ctx, sky) ? 'oak' : spotNow(st, ctx) || undefined, home: st.home.map(({ thing, corner, placed }) => ({ thing, corner, placed })),
      party: !!S.partyNow(st, t, S.offsetMinutes(st, t, serverZone)), ...dressOf(st, t),
      // The small one shows no scene: there the oak keeps the swing it has.
      ...(!small && busy && busy.scene && busy.scene.what === 'swings' && { swings: true }),
      finds: st.outings.finds.map(({ n, find, spot, placed }) => ({ n, find, spot, placed })), 
      // What grows there goes by the season, and not by how much snow there is.
      builds: B.seenAs(st.builds, { season, at: B.shownAt(st.builds, home && home.does, { today, season }) }), tree: treeAge(st, t),
      // One that is fondest of the tree would have the last post of the line in the small one, and nothing that says what it is there for.
      clothes: small ? [] : onLine(st),
      // In the large one a client paints it itself.
      huginn: small && huginn && !huginn.now ? { at, lamp, n: H.SITS } : null,
      out: out && (small || !canBeSeen(st, sky, t)) ? (out.scene ? stillOf(out.scene) : inLand(out, { small, free })) : null,
    };
  }
  /** The garden in one picture; or [inLayers], for a client that paints what is far off behind it by itself. Both go by the same key: they show the same. */
  function landScene(st, ctx, sky, t, inLayers = false) {
    const what = landOf(st, ctx, sky, t);
    const one = named(['garden', what], () => garden(what));
    return inLayers ? { inTurns: true, key: one.key, draw: () => inTurns(what), as: `${one.key} in layers` } : one;
  }
  /** Which of its clothes have a place on the line: all it has, and none while it is a hatchling, or while nobody has seen yet that it is none any more. */
  function onLine(st) {
    const m = S.living(st);
    const small = !m || m.book.stage === 'hatchling' || (st.party && !st.party.seen && st.party.from === 'hatchling');
    return small ? [] : S.wardrobe(st);
  }
  /** What of a sky the light is that small things are in, whatever the season. */
  const lightOf = ({ night, weather, dusk }) => [night, weather, ...(dusk ? ['dusk'] : [])];
  const hangingScene = (id, n, sky) => named(['hanging', id, n, ...lightOf(sky)], () => hangingSheet(id, n, sky));
  /** What of them hangs there and where, and where it stands to put something on; or null. The one it wears is not on the line: its place is. */
  function lineView(st, sky) {
    const all = onLine(st);
    return all.length ? { at: DRESSES, pieces: all.map((id, n) => ({ id, at: hangsAt(id, sky.season), sheet: hangingScene(id, n, sky).key, worn: st.dressed === id })) } : null;
  }
  /**
   * So much of that as there is round the buddy, with whoever sits in the tree there. One that has not said goodbye yet is on the grass beside its child.
   *
   * ⚠ ITS KEY IS ANOTHER ONE WHEN SOMETHING ELSE HANGS ON THE LINE, though that is not in this picture: by this key an app knows
   * that there is something new in the garden.
   */
  function meadowScene(st, ctx, sky, t) {
    const what = { ...landOf(st, ctx, sky, t, { small: true, free: holds(ctx) }), pack: !!st.outing && st.outing.phase !== 'there' };
    const inside = ctx && insideOf(ctx.busy);
    if (inside) {
      const [its] = roomsIn(ctx.busy.house);
      const { at } = inside;
      return named(['indoors', at, its.parts.map((p) => [drawnFrom(p, sky), p.items.map(({ work }) => printOf(work))]), what, onLine(st), st.dressed], () => indoors({ at, wide: PART, parts: its.parts.map((p) => () => room(p, sky)) }, sky));
    }
    const hat = hatOf(what);
    const { bedtime } = clockAt(st, t);
    const away = playNow(ctx);
    const sheets = new Map(eldersOf(st).map((m, n) => [m.generation, elderScene(sky, m, n, hat, bedtime, away.includes(m.generation))]));
    sheets.delete(st.handover);
    const folk = away.length ? placeOf('home', 'plays', ctx.busy).things.filter((q) => q.of === 'band').map(({ id, at }) => ({ at, of: withIt(st, id, ctx.busy, sky, t) })) : [];
    const sits = (generation) => { if (!sheets.has(generation)) return null; const { palette, frames, clips } = sheets.get(generation).draw(); return { palette, rows: frames[clips.now[0][0]] }; };
    const stands = ({ at, of }) => { const { size, foot = FEET, palette, frames, clips } = of.draw(); return { at, size, foot, palette, rows: frames[clips.now[0][0]] }; };
    const over = overIt(st, ctx, sky, t);
    const right = !!over && placed(ctx).right;
    return named(['meadow', what, [...sheets.values()].map(({ key }) => key), onLine(st), st.dressed, ...(folk.length ? [folk.map(({ of }) => of.key)] : []), ...(over ? [over.of.key, over.at, right] : [])],
      () => meadow({ ...what, sits, folk: folk.map(stands), over: over && stands({ at: [right ? -over.at[0] : over.at[0], over.at[1]], of: over.of }) }));
  }
  /** Where it is while it is out on a trip, or at something at home (outside.js placeOf). */
  const placed = ({ out, busy }) => (out || busy ? standsAt(out || busy) : { right: false });
  /**
   * The same of either: what it gets up to by itself has its places in its scene. That is what a client sees of it that knows of no scenes: it stands
   * there, with what of its things looks right so. In a house it is before the door for one that knows of no houses.
   */
  function standsAt(o) {
    const { scene, house } = o;
    if (!scene) return placeOf(o.to, o.does, o);
    if (house) return { ...placeOf('home', 'reads', { house }), way: [], things: [] };
    return { stand: scene.at, right: scene.right, by: null, way: [], things: scene.things.filter((q) => q.plain).map(({ id, at, front }) => ({ id, at, front, held: false, rides: [] })) };
  }
  /**
   * The umbrella it has over it while it rains, wherever it is out on the grass: { of: its scene, at: where that goes from its feet when it looks
   * to the left }. Null while it has none: it is in a house, under the oak, or jumps into the puddles. From what it gets up to by itself in a house
   * it [comes] out to whoever would like to play, in the garden of a client that knows of that.
   */
  function overIt(st, ctx, sky, t, comes = false) {
    const m = S.living(st);
    const { busy } = ctx || {};
    const bare = !!busy && (busy.scene && busy.house ? !comes : !!busy.house || !!busy.scene || BARE.includes(busy.does));
    if (!m || !ctx || !ctx.mood || !isRain(sky.weather) || st.trip || bare || isUnderTheOak(st, ctx, sky)) return null;
    // As it comes home it is under way.
    const out = canBeSeen(st, sky, t) ? null : ctx.out;
    if (shelteredIn(out)) return null;
    const at = overOf(m.book.stage, out && out.does);
    return at && { at, of: outsideScene('umbrella', { to: 'home' }, sky) };
  }
  const ravenScene = (dark) => named(['raven', dark], () => ravenSheet(dark));
  const clothScene = (dark) => named(['cloth', dark], () => clothSheet(dark));
  const flagScene = (dark) => named(['flag', dark], () => flagSheet(dark));
  const cosyScene = (dark) => named(['cosy', dark], () => cosySheet(dark));
  const guestScene = () => named(['guests'], guestSheet);
  /** What it has over its shoulder when it comes home, until it has taken its postcard out of it, and as it leaves for a trip and comes back from that. */
  const bundleScene = (st) => ((st.outing && st.outing.phase !== 'there') || newsOf(st).some((n) => n.trip && !n.carried) ? named(['bundle'], bundle) : null);
  /** One of the things it has with it for what it gets up to by itself, or has left there: in the light of the hour, or of the lamps [inside]. Its shadow is that of somebody who looks as it does. */
  function propScene(st, { name, clip, lit = false }, sky, inside, t) {
    const [night, weather, dusk] = inside ? [false, null, false] : [sky.night, sky.weather, !!sky.dusk];
    const draw = (genome, look) => propSheet({ name, clip, lit }, { night, weather, dusk, inside }, look && { genome, look });
    if (name !== null) return named(['own', name, clip, lit, night, weather, dusk, inside], () => draw());
    const m = S.living(st);
    const { stage, dressed, festive, shell } = { stage: m.book.stage, dressed: st.dressed, festive: ownHat(st, t), shell: false };
    return scene(m.genome, { stage, dressed, festive, shell }, draw, 'shade', clip);
  }
  /** One of the things it has with it out there, in the light of the hour. */
  const outsideScene = (id, out, sky) => named(['outside', drawnAs(id, out), id, ...lightOf(sky)], () => outsideSheet(id, { ...out, ...sky }));
  /** The same, or one of the old ones who play with it, by the name it has among those things. */
  function withIt(st, id, out, sky, t) {
    const who = id.startsWith('old-') && st.family.find((m) => m.generation === Number(id.slice(4)));
    if (who) return scene(who.genome, { stage: 'elder', festive: hatOf(dressOf(st, t)), pose: 'humming', mood: 'glad' }, FR.buddySheet, 'parent');
    return out.scene ? propScene(st, out.scene.things.find((q) => q.id === id), sky, !!out.house, t) : outsideScene(id, out, sky);
  }
  function movingScene(id, sky, t) {
    const [st, { air: is }] = [get(), overTown(get(), t)];
    const o = { ...sky, houses: housesNow(), beside: byTheMill(st.home), wind: windAt(st, t), blows: is && is.wind };
    return named(['moving', ...movingFrom(id, o)], () => movingSheet(id, o));
  }
  /** What moves in the land by itself just now, each at its place there and with its sheet. The chimney of the cabin smokes while it lives there, and one sees the wind while it flies its kite. */
  function movingView(st, ctx, sky, t) {
    const [out, off] = [canBeSeen(st, sky, t) ? null : outOf(st, ctx, t), shiftOf(eldersOf(st).length)];
    const { pools } = SK.seenIn(overTown(st, t), { now: t });
    return movingIn({ ...sky, pools, smokes: !!out && out.to === 'mountains', flies: out && out.does === 'kite' ? out : null }).map(({ id, clip, at: [x, y] }) => ({ id, clip, at: [off + x, y], sheet: movingScene(id, sky, t).key }));
  }
  const findScene = (find, dark) => named(['find', find, dark], () => foundOut(find, dark));
  /** The land one of its shelters is in, and the part [part] of the inside of that, with what it has found there so far on the shelf, and without what it has with it, [out] there. */
  const landWith = (shelter) => Object.keys(OUT.LANDS).find((to) => OUT.LANDS[to].shelter === shelter);
  function campScene(st, shelter, part, sky, out) {
    const p = { shelter, part, finds: st.outings.shelves[landWith(shelter)], does: out && out.does };
    const over = skyFor(sky, moonInCamp(p));
    return named(['camp', campFrom(p), over], () => camp(p, over));
  }
  /** The shelter it is in now, asleep in its bed or while a storm goes over, or null. */
  const shelteredIn = (out) => (out && (out.does === 'sleep' || out.does === 'inside') ? OUT.LANDS[out.to].shelter : null);
  /** It in its bed there, with on what it wears, or null. */
  function bedScene(st, ctx, out, sky, t) {
    if (!out || out.does !== 'sleep') return null;
    const m = S.living(st);
    const { stage, outfit, dressed, festive, shell } = lookOf(st, ctx.mood, m.book.stage, t, ownHat(st, t));
    return scene(m.genome, { stage, outfit, dressed, festive, shell, night: sky.night }, (genome, o) => bedSheet(genome, shelteredIn(out), o), 'bed', shelteredIn(out));
  }
  /** What burns under the chimney of the cabin. */
  const fireScene = (dark) => named(['hearth', dark], () => outsideSheet('fire', { to: 'mountains', night: dark }));
  const thoughtScene = (id) => named(['thought', id], () => thinks(id));
  const thingScene = (thing, dark) => named(['thing', thing, dark], () => brought(thing, dark));
  const taleScene = (work) => named(['tale', printOf(work)], () => tale(work, coverOf(work)));
  /** One of the old ones down on the grass, with this [hat] on, [asleep] or not, or as it [reads] out of its diary. */
  const downScene = (m, asleep, hat, reads = false) => scene(m.genome, { stage: 'elder', festive: hat, ...(asleep ? { pose: 'asleep', mood: 'sleeping' } : { pose: reads ? 'reading' : 'idle', mood: 'glad' }) }, FR.buddySheet, 'parent');
  /** Whoever has handed over to its child and is still down there with it, or nobody. */
  function parentScene(st, t) {
    const m = st.family.find((x) => x.generation === st.handover);
    return m ? downScene(m, clockAt(st, t).bedtime, hatOf(dressOf(st, t))) : null;
  }
  /**
   * The party there is to be in the garden, because it has grown and its person has not seen that yet: the old ones who
   * come down for it, the youngest first, and whether it can be had now. That is when it is not late, there is no storm, and
   * whoever is on the way to the tree is up there. Or null.
   */
  function partyFor(st, sky, t) {
    if (!st.party || st.party.seen || st.trip) return null;
    const { from, to } = st.party;
    return { from, to, old: eldersOf(st).slice(-GUESTS_OF_HONOUR).reverse().map((m) => m.generation), now: !OUT.isOut(st.outing) && st.handover === null && isTime(st, sky, t) };
  }
  /**
   * The cake they have not had yet, because it is so many years since they met: who comes down for it, the youngest first,
   * and whether they can have it now. That is as with a party, and after that. Or null.
   */
  function cakeFor(st, sky, t) {
    const { cake } = dressOf(st, t);
    if (!cake || cake.had || st.trip) return null;
    const grown = partyFor(st, sky, t);
    return { years: cake.years, old: eldersOf(st).slice(-ROUND_A_CAKE).reverse().map((m) => m.generation), now: !grown && !OUT.isOut(st.outing) && st.handover === null && isTime(st, sky, t) };
  }
  /** Whether it has lanterns to light: on the longest night, while there is no storm. Not when it sleeps, nor on its journey. */
  function lightsNow(st, sky, t) {
    const { feast, lit } = dressOf(st, t);
    return !!st.hatch && !st.trip && !OUT.isOut(st.outing) && feast === 'longest-night' && !lit && sky.night && sky.weather !== 'storm' && !spentNow && !clockAt(st, t).night;
  }
  /**
   * The story of its last trip, which its person has not heard yet: who comes down to listen, the youngest first, what is in the
   * cloud over its head as it tells it, and whether it can now. That is as with a party, and after that and the cake. Or null.
   */
  function storyFor(st, sky, t) {
    const { story } = st.outings;
    if (!story) return null;
    const { seq, to, text } = story;
    const busy = (partyFor(st, sky, t) || {}).now || (cakeFor(st, sky, t) || {}).now;
    return {
      seq, to, text, clouds: OUT.LANDS[to].clouds.slice(), old: eldersOf(st).slice(-GUESTS_OF_HONOUR).reverse().map((m) => m.generation),
      now: !busy && !st.trip && !OUT.isOut(st.outing) && st.handover === null && isTime(st, sky, t) && !clockAt(st, t).night,
    };
  }
  /** What was chosen for an evening, and by what: all of that is gone through once. */
  let chosen = null;
  /**
   * What an old one has to tell this evening out of its diary (together.js), and who comes down for that: it first, and then those who listen,
   * the youngest first. That can begin once it is dark, on some evenings, while the buddy is at home and has no egg to stay with, and nothing falls.
   * Or null. One that has [begun] goes on when a storm comes up, or rain, or it is their bedtime, or time for the fireworks of the day.
   */
  function tellingFor(st, sky, t, { begun = false } = {}) {
    const clock = clockAt(st, t);
    if (!clock.dark || !T.isEvening(clock.minuteOfDay) || !st.hatch || st.egg || st.trip || st.outing || st.handover !== null || !(begun || (isTime(st, sky, t) && !isWet(sky.weather) && !fireworksSoon(clock, t)))) return null;
    const day = dayAt(st, t);
    if (!T.tellsOn(st.seed, day) || (st.told && st.told.day === day)) return null;
    const elders = eldersOf(st);
    if (!elders.length) return null;
    const of = [day, st.days, st.family, st.told, diary.get()];
    if (!chosen || !of.every((v, i) => v === chosen.of[i])) {
      const diaries = diariesOf(st, t);
      chosen = { of, tale: T.taleOf(st.seed, day, elders.map((m) => [m.generation, diaries.get(m.generation)]), st.told ? st.told.of : []) };
    }
    const { tale } = chosen;
    return tale && { day, ...tale, name: nameOf(st, tale.by), old: [tale.by, ...elders.map((m) => m.generation).filter((n) => n !== tale.by).slice(1 - GUESTS_OF_HONOUR).reverse()] };
  }
  /**
   * The rockets it has to light for what was done lately (rockets.js): { day, why, now }, and whether it can light them now. That is once it
   * is dark of an evening, while it is at home and up, not while the server is in trouble, and not while the sky is full of others. Or null.
   */
  function rocketsFor(st, sky, t) {
    if (!st.hatch || !S.living(st)) return null;
    const due = R.dueOn(daysBy(st, t), dayAt(st, t), st.rockets);
    const clock = clockAt(st, t);
    return due && { ...due, now: clock.dark && clock.minuteOfDay >= NOON && !st.trip && !OUT.isOut(st.outing) && st.handover === null && isTime(st, sky, t) && !isTrouble(sky.weather) && !fireworksSoon(clock, t) };
  }
  /** The old ones who are down on the grass, or are to come down there now, for a party, for a cake or for a story. */
  const guestsOfHonour = (...all) => all.flatMap((p) => (p && p.now ? p.old : []));
  /**
   * What there is to be seen in the garden and waits for its person: an old one that says goodbye, the buddy as it comes home from
   * a trip, its party, the cake, the story it has to tell, the buddy as it leaves, the lanterns, its rockets, or an old one that tells
   * something. Only the lanterns do when it is late. Or null.
   */
  const waitsIn = (st, t) => awaits(st, skyAt(st, t), t);
  /** The same under this [sky]. */
  function awaits(st, sky, t) {
    if (st.handover !== null && isTime(st, { weather: null }, t)) return 'goodbye';
    const goes = canBeSeen(st, sky, t);
    if (goes && st.outing.phase === 'back') return 'coming';
    if ((partyFor(st, sky, t) || {}).now) return 'party';
    if ((cakeFor(st, sky, t) || {}).now) return 'cake';
    if ((storyFor(st, sky, t) || {}).now) return 'story';
    if (goes) return 'leaving';
    if (lightsNow(st, sky, t)) return 'lanterns';
    if (!clockAt(st, t).dark) return null;
    return (rocketsFor(st, sky, t) || {}).now ? 'rockets' : tellingFor(st, sky, t) ? 'telling' : null;
  }
  /**
   * The living one as it is now, only that it has not grown yet: it is so in the garden until its person has seen that.
   * It looks forward to its party, unless it has a prompt to hold up. Or null.
   */
  function beforeScene(st, t) {
    const ctx = st.party && context(t);
    const party = ctx && partyFor(st, skyOf(st, ctx, t), t);
    if (!party) return null;
    const { from, now: on } = party;
    const look = lookOf(st, ctx.mood, from, st.party.at, ownHat(st, t));
    return scene(S.living(st).genome, on && look.sign === null && look.pose !== 'asleep' ? { ...look, pose: 'glad', mood: 'glad' } : look, FR.buddySheet, 'before');
  }
  /** What it is played with, and how it looks when somebody has picked it up: not while it sleeps, nor while it is away. Its ball lies there at home all the same. */
  const ballScene = (dark) => named(['ball', dark], () => ballSheet(dark));
  const bushScene = (st, sky) => (OUT.isOut(st.outing) ? null : named(['bush', skyFor(sky)], () => bush(sky)));
  function liftedScene(st, t) {
    const m = S.living(st);
    if (OUT.isOut(st.outing)) return null;
    const { mood } = m ? context(t) : {};
    if (!mood || ['asleep', 'away'].includes(mood.pose)) return null;
    return scene(m.genome, { ...lookOf(st, { ...mood, sign: null, popOut: false }, m.book.stage, t, ownHat(st, t)), pose: 'stretching', mood: 'glad' }, FR.buddySheet, 'lifted');
  }
  /** Who goes about the garden now. At night, and in a storm, they are at home, and rain is for snails. */
  function guestsNow(st, sky, t) {
    if (sky.night || sky.weather === 'storm') return [];
    const day = S.dayKey(t, S.offsetMinutes(st, t, serverZone));
    return guestsOf({ hour: bustle.hour, season: sky.weather === 'snow' ? 'winter' : sky.season, rains: isRain(sky.weather), day, houses: Object.keys(housesNow()), elders: eldersOf(st).length });
  }
  const cakeScene = (st, sky, t) => { const { cake } = dressOf(st, t); return cake && !cake.had ? named(['cake', cake.years, skyFor(sky)], () => cakeSheet({ years: cake.years, ...sky })) : null; };
  const lanternScene = () => named(['lantern'], lanternSheet);
  const sunsetScene = () => named(['sunset'], sunsetSheet);
  const fallingScene = () => named(['falling'], HV.fallingSheet);
  /** The [n]th of the elders in its nest, with this [hat] on, [asleep] or not. */
  const elderScene = ({ night, weather, dusk = false }, m, n, hat, asleep, gone = false) => scene(m.genome, { night, weather, dusk, asleep, right: looksRight(n), festive: hat, ...(gone && { gone }) }, FR.elderSheet, 'elder');
  const rocketsScene = (dark) => named(['rockets', dark], () => R.rocketsSheet(dark));
  /** How the rooms behind a house's door are shared out, its attic too once there is one: none where there is no work. */
  function roomsIn(house) {
    const its = Object.hasOwn(ROOMS, house) ? worksIn(house) : [];
    return its.length ? partsOf(house, its) : [];
  }
  const roomCalled = (name) => roomsIn(name.endsWith(ATTIC) ? name.slice(0, -ATTIC.length) : name).find((r) => r.name === name);
  /** What names a work in a key is all there is of it: its number is given again after an older copy of the files was put back. */
  const prints = new WeakMap();
  function printOf(work) {
    if (!prints.has(work)) prints.set(work, crypto.createHash('sha1').update(JSON.stringify(work)).digest('hex').slice(0, 16));
    return prints.get(work);
  }
  /** One part of a room of this family's: through its windows one sees what it is like outside, and by night there is lamplight in it. */
  function partScene(family, p, sky) {
    const over = skyFor(sky, moonInRoom(p));
    return named(['room', family, drawnFrom(p, over), over, p.items.map(({ work }) => printOf(work))], () => room(p, over));
  }

  /** A scene's sheet as it travels, drawn once and kept a while; under another name than its key where there are two of that. */
  const sheetOf = ({ key, draw, as = key }) => drawn(as, () => parcel({ key, ...draw() }));
  /** The same of what is not drawn in one go. Whoever asks for it meanwhile waits for that one. */
  async function sheetInTurns({ key, draw, as = key }) {
    if (drawn.has(as)) return drawn(as);
    if (!drawing.has(as)) drawing.set(as, draw().finally(() => drawing.delete(as)));
    const it = await drawing.get(as);
    return drawn(as, () => parcel({ key, ...it }));
  }
  /** An answer that may be large: { body, packed }, packed once somebody has asked for that. */
  const parcel = (what) => ({ body: Buffer.from(JSON.stringify(what)), packed: null });
  async function sendParcel(req, res, it) {
    const packs = it.body.length >= PACK_FROM && unpacks(req);
    if (packs && !it.packed) it.packed = gzip(it.body).catch((e) => { it.packed = null; throw e; });
    const body = packs ? await it.packed : it.body;
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', Vary: 'Accept-Encoding', ...(packs && { 'Content-Encoding': 'gzip' }), 'Content-Length': body.length });
    res.end(body);
  }

  /**
   * What it would call its person for, on a phone they are not looking at: its egg can hatch, it has made something by
   * itself that they have not seen, it has an idea to ask them about. `quiet`: not now. It is asleep, it is late in the garden or
   * where they are, it was told to be, or they are here. Null while there is nothing.
   */
  function callsNow(st, ctx, t) {
    const m = S.living(st);
    const news = new Set(st.news.filter((n) => !n.trip).map((n) => n.id));
    const own = news.size ? made().findLast((w) => w.own && w.generation === m.generation && news.has(w.id)) : null;
    const { idea } = st.mind;
    const calls = {
      egg: S.hatches(st, t), made: own ? { id: own.id, kind: own.kind, title: own.title } : null,
      idea: idea && idea.asked ? { seq: idea.seq, text: idea.text } : null,
    };
    if (!calls.egg && !calls.made && !calls.idea) return null;
    return { ...calls, quiet: ctx.clock.late || isLate(theirMinute(st, t)) || S.hushed(st, t) || gone(t) < VISIT_EVERY_MS };
  }

  function fieldOf(st, ctx, t) {
    const m = S.living(st);
    if (!st.hatch || !m || !ctx.mood) return null;
    const last = S.linesOf(st).pop() || null;
    const treat = S.treatView(st);
    return {
      calls: callsNow(st, ctx, t),
      name: m.name, generation: m.generation, stage: m.book.stage,
      pose: ctx.mood.pose, mood: ctx.mood.mood, popOut: ctx.mood.popOut, wander: ctx.mood.wander,
      sheet: scenes(st, ctx, t).buddy.key,
      line: last && S.lineView(last, (l) => M.isOver(st, l, ctx.snap)),
      treat: treat ? { seq: treat.seq, state: treat.state } : null,
      idea: st.mind.idea && st.mind.idea.asked ? st.mind.idea.seq : null,
      egg: !!st.egg, canHatch: S.hatches(st, t),
    };
  }

  /**
   * What the watch is told of it from now on.
   *
   * ⚠ WHAT IT HAS CALLED FOR IS NEWS, AND WHETHER IT IS QUIET IS NOT. Told with each coming and going of its person, the
   * phones that wait for something new were woken twice for each: some hundred times a day for an idea that nobody answered.
   */
  function show(st, ctx, t) {
    field = st.hatch ? fieldOf(st, ctx || context(t), t) : null;
    const { egg, made, idea, quiet } = (field && field.calls) || {};
    const all = [egg && 'egg', made && `made ${made.id}`, idea && `idea ${idea.seq}`].filter(Boolean);
    called = quiet ? called.filter((c) => all.includes(c)) : all;
  }
  const refresh = (t = now()) => show(get(), null, t);

  /** Track a call the hub started, so a test (or the stop) can wait for it; a throw is logged. */
  function track(p) {
    const q = p.catch((e) => { log(`buddy: a call failed: ${(e && e.message) || e}`); }).finally(() => pending.delete(q));
    pending.add(q);
    return q;
  }

  /** Asks for the weather in the town that is set, for whoever looks by: never before there is one, and never while nobody looks. */
  function lookAtTown() {
    const { place } = get().settings;
    if (!town || stopped || airLook || !place || uptime() - looked > LOOKS_BY_MS) return;
    const of = townOf(place);
    if (air.of !== of) air = { of, next: -Infinity };
    airAsked = airAsked.filter((at) => uptime() - at < MINUTE);
    if (uptime() < air.next || airAsked.length >= TOWNS_PER_MINUTE) return;
    airAsked.push(uptime());
    airLook = town.weather(place).then((is) => {
      // It may have been taken away meanwhile, or be another one: then nobody has heard of either.
      const { place: still } = get().settings;
      const isIt = !stopped && !!still && townOf(still) === of;
      air = isIt ? { of, next: uptime() + (is ? TOWN_EVERY_MS : TOWN_AGAIN_MS) } : { of: null, next: -Infinity };
      if (!isIt || !is) return;
      set(S.hearsWeather(get(), SK.heard(get().weather, { of, now: now(), is })));
      refresh();
    }).finally(() => {
      airLook = null;
      // Another town may have been set meanwhile.
      lookAtTown();
    });
    track(airLook);
  }
  /** The town that is set, for a client: the weather there, null while nobody knows it, and who says so. Null without one. */
  function townNow(st, t) {
    if (!town || !st.settings.place) return null;
    const { air: is } = overTown(st, t);
    return { weather: is && Object.fromEntries(TOWN_TELLS.map((k) => [k, is[k]])), credit: CREDIT.town };
  }

  /** It has spoken about these moments, each as [name, key]. */
  const marked = (st, those) => those.reduce((x, [name, key]) => S.markMoment(x, name, key), st);
  /** One line (or learned line) for a moment, or a poke's answer when prompted. */
  async function speak(mom, ctx, { prompted = false } = {}) {
    const m = S.living(get());
    if (!m) return null;
    const mark = (s) => marked(s, [[mom.name, mom.key], ...(mom.also || [])]);
    // A moment of its own life is marked once it has been spoken, not before: one failed
    // call, or a stop, does not take its first words away. How often it was tried is on the disk before the call goes out.
    const life = !prompted && M.LIFE.has(mom.name);
    if (!prompted && !life) set(mark(get()));
    // They are greeted with this: that they are back is nothing to think again about any more (thinkAgain).
    if (mom.name === 'back' && news && news.why === 'back') news = null;
    const tries = life ? S.triesOf(get(), mom.name, mom.key) : 0;
    if (tries >= LIFE_TRIES) { set(mark(get())); return null; }
    const call = { ...callFor(get(), ctx, mom.task, { why: mom.why }), route: get().settings.route };
    if (life) {
      set(S.tried(get(), mom.name, mom.key, tries + 1));
      goesOut = true;
      let saved = false;
      try { saved = await store.savedThrough(store.generation(), SAVE_WAIT_MS); } finally { goesOut = false; }
      if (!saved) stamp('unsaved');
      // Its egg hatched meanwhile, it was hushed, or something else is to pay for it now: nothing goes out.
      const st = get();
      const changed = S.living(st).generation !== m.generation || S.hushed(st, now()) || st.settings.route !== call.route;
      if (!saved || changed) { set(S.tried(st, mom.name, mom.key, tries)); return { ok: false, error: saved ? 'it has changed' : 'not saved' }; }
    }
    const r = await talker.say(call);
    const t = now();
    if (!r.ok) {
      if (r.error === 'busy' || r.error === 'stopping') { if (life) set(S.tried(get(), mom.name, mom.key, tries)); return r; }
      stamp('fail');
      log(`buddy: ${mom.why}: no line (${r.error})`);
      if (life && tries + 1 >= LIFE_TRIES) set(mark(get()));
      return r;
    }
    let st = S.lived(get(), r.usage, t, m.generation).state;
    const alive = S.living(st);
    // Its egg hatched while it was finding the words, or it was hushed: they are not said.
    if (alive && alive.generation === m.generation && (prompted || !S.hushed(st, t))) {
      if (mom.task === 'learned') st = S.learn(st, r.text);
      // The same once more is not worth saying.
      if (life || !S.saidAlready(st, r.text)) st = S.addLine(st, { text: r.text, why: mom.why, prompted, now: t, utcOffsetMinutes: ctx.offset });
      if (!prompted) stamp('line');
      if (life) st = mark(st);
    }
    set(st);
    refresh(t);
    return r;
  }

  /** It puts its idea to its person. The words for that it has had since the evening before. */
  function ask(mom, ctx, t) {
    const st = S.addLine(S.askedIdea(S.markMoment(get(), mom.name, mom.key), t), { text: mom.said, why: mom.why, now: t, utcOffsetMinutes: ctx.offset });
    set(st);
    stamp('line');
    refresh(t);
  }

  /**
   * The day it is to think over now, or null: once a day, when it is known that there is room on the plan, and not while its
   * person is away for long. Nobody may have read the plan for hours at bedtime: then it does so in the morning.
   */
  function toThink(st, ctx, t) {
    const days = daysBy(st, t);
    const { tight, low } = ctx.snap.usage;
    if (!onPlan() || spent(ctx) || low || !tight || S.lately(when('fail', t), t, M.FAIL_HOLD_MS) || gone(t) >= S.AWAY_MS) return null;
    const { night, minuteOfDay } = clockAt(st, t);
    return MIND.dueDay(days, { today: S.dayKey(t, ctx.offset), night, minuteOfDay, thought: st.mind.thought, back: backOn(st, t, ctx.offset) });
  }

  /**
   * It thinks [day] over.
   *
   * ⚠ ONE CALL A DAY, ON THE PLAN, IS WHAT ITS PERSON WAS TOLD, whatever pays for its words. So it is on the disk that this
   * day has had its call before that goes out: whatever comes of it, and however often the daemon starts and stops meanwhile,
   * there is no other.
   */
  async function think(day, ctx) {
    const st0 = get();
    const { generation } = S.living(st0);
    const call = { ...callFor(st0, ctx, 'day', { day: factsFor(st0, day, now()) }), route: 'plan' };
    set(S.think(st0, day, null, now()));
    keepCopy(now());
    const saved = await store.savedThrough(store.generation(), SAVE_WAIT_MS);
    // Its egg has hatched meanwhile: that day is over for both of them.
    if (saved && S.living(get()).generation !== generation) return;
    const r = saved ? await talker.say(call) : { ok: false, error: 'not saved' };
    const t = now();
    if (!r.ok) {
      // Nothing went out.
      if (['busy', 'stopping', 'not saved'].includes(r.error)) { set(S.unthink(get(), day)); return; }
      stamp('fail');
      log(`buddy: its day: no thoughts (${r.error})`);
      return;
    }
    const st = S.lived(get(), r.usage, t, generation).state;
    // Its egg hatched while it thought: those are not its child's thoughts.
    const own = S.living(st).generation === generation;
    set(S.think(st, day, own ? { ...r.thoughts, ...stillSo(st, st0.outing, day, r.thoughts, t) } : null, t));
    refresh(t);
  }

  /** How things stood at the last tick, how many large things have been finished since the start, and what has come in between last (again.js): { why, at } by the host's clock, or null. */
  let stood = null;
  let finished = 0;
  let news = null;
  function comesBetween({ over, weather, snap }) {
    const is = AGAIN.standOf({ over, trouble: isTrouble(weather) ? weather : null, spent: spentNow, done: finished, holds: snap.work.mended });
    const why = AGAIN.betweenOf(stood, is);
    stood = is;
    if (why) news = { why, at: uptime() };
    else if (news && uptime() - news.at >= AGAIN.NEWS_MS) news = null;
  }
  /**
   * Because of what it thinks again now what it does (again.js), or null: it is at home, up and free to do so, something has come in between just
   * now, and there is room on the plan. Not as long as what it has said last is hardly over: this brings a line, too. Nor when nobody has been
   * there for some hours: whoever comes back then is a reason of its own.
   */
  function toTurn(st, ctx, t) {
    const { clock, weather, huginn, busy, mood, snap: { usage: { tight, low } } } = ctx;
    if (!news || !settled() || !onPlan() || spent(ctx) || low || !tight || S.hushed(st, t) || gone(t) >= BACK_MS) return null;
    if (S.lately(when('fail', t), t, M.FAIL_HOLD_MS) || S.lately(when('line', t, st.talk.lastUnpromptedAt), t, M.GAP_MS) || S.lately(when('turn', t), t, AGAIN.EVERY_MS)) return null;
    if (ctx.abed || clock.late || clock.night || isTrouble(weather) || huginn || !canBuild(st) || S.lately(st.rest.joyAt, t, JOY_MS)) return null;
    if (mood.pose === 'asleep' || STAYS_IN.includes(mood.pose) || (busy && (['plays', 'snowman'].includes(busy.does) || isWork(busy.does))) || awaits(st, { weather, night: clock.dark }, t)) return null;
    return AGAIN.isStill(news.why, stood) && AGAIN.mayTurn(st.mind.turns, { why: news.why, day: dayAt(st, t), now: t }) ? news.why : null;
  }
  /**
   * It thinks again because of [why], and says a line to that. When its person is back that is its greeting, and the one there would be else has
   * been said with it (moments.js saidWith). Where no line comes of it that one still comes.
   *
   * ⚠ THREE TIMES A DAY AT MOST, ON THE PLAN, IS WHAT ITS PERSON WAS TOLD: as with the one call a day (think), it is on the disk before that goes out.
   */
  async function thinkAgain(why, ctx) {
    const st0 = get();
    const { generation, genome } = S.living(st0);
    const at = now();
    const { clock, over, look, weather } = ctx;
    const offers = AGAIN.offersOf({
      why, houses: Object.keys(housesNow()), rains: isRain(weather), snows: weather === 'snow', hazy: isHazy(weather), white: look === 'winter', dark: clock.dark,
      pools: !!SK.seenIn(over, { now: at }).pools, ices: SK.hasIce(over, look), shy: N.isShy(genome),
    });
    const call = { ...callFor(st0, ctx, 'again', { offers }), route: 'plan' };
    news = null;
    const last = stamps.get('turn');
    stamp('turn');
    set(S.turns(st0, { at, day: dayAt(st0, at), why }));
    keepCopy(at);
    // Until its call is out nobody else speaks.
    goesOut = true;
    let saved = false;
    try { saved = await store.savedThrough(store.generation(), SAVE_WAIT_MS); } finally { goesOut = false; }
    // Its egg has hatched meanwhile: there are other things to think of.
    const r = !saved ? { ok: false, error: 'not saved' } : S.living(get()).generation !== generation ? { ok: false, error: 'it has changed' } : await talker.say(call);
    const t = now();
    if (!r.ok) {
      // Nothing went out.
      if (['busy', 'stopping', 'not saved', 'it has changed'].includes(r.error)) { if (last === undefined) stamps.delete('turn'); else stamps.set('turn', last); set(S.unturned(get(), at)); return; }
      stamp('fail');
      log(`buddy: it did not think again (${r.error})`);
      return;
    }
    let st = S.turned(S.lived(get(), r.usage, t, generation).state, at, r.turn);
    const { says } = r.turn;
    const today = st.talk.day === S.dayKey(t, ctx.offset) ? st.talk.today : 0;
    if (says && S.living(st).generation === generation && !S.hushed(st, t) && today < M.DAILY_MAX && !S.saidAlready(st, says)) {
      st = marked(S.addLine(st, { text: says, why: why === 'back' ? 'person-back' : 'again', now: t, utcOffsetMinutes: ctx.offset }), M.saidWith(why, { snap: ctx.snap, clock, now: at, offset: ctx.offset }));
      stamp('line');
    }
    set(st);
    refresh(t);
  }

  /** What it has decided about its trips, as far as there is nothing against that now: an egg may have been laid while it thought, or the trip [on] which it did so is over. */
  function stillSo(st, on, day, { go = null, goesHome = false, story = null }, t) {
    const { outing } = st;
    const home = goesHome && !!on && !!outing && outing.seq === on.seq && outing.phase === 'there';
    return { go: go && mayLeave(st, day, t) ? go : null, goesHome: home, story: home ? story : null };
  }
  /** What it tells when it has thought of nothing, or was not asked, and comes home at [t]. */
  const plainStory = (st, t) => OUT.plainStory(st.seed, st.outing, OUT.daysOf(st.outing, dayAt(st, t)), skyAt(st, t).season, darkOn(st, t));

  /**
   * What comes of its trip as time goes by: with its bundle packed it is ready as soon as it is day, and leaves by itself when for
   * a day nobody has come to see that; it finds something now and then; it sets out for home when it has to, and comes there in the
   * same way as it left. While it sleeps, and in a storm, nothing does.
   */
  function tripGoesOn(ctx, t) {
    const st = get();
    if (!st.outing) return;
    const { phase } = st.outing;
    const today = dayAt(st, t);
    const soon = soonFrom(st, today, 0);
    if (phase === 'packed' && OUT.isOff(st, { soon })) { stamps.delete('ready'); set(S.unpacks(st)); return; }
    // On an account that has nothing left it sleeps by day as well.
    if (ctx.clock.late || ctx.mood.pose === 'asleep') { stamps.delete('ready'); set(S.readySince(st, 0)); return; }
    if (TROUBLE[ctx.mood.weather] === 'storm') return;
    if (phase === 'there') {
      if (!settled() || !OUT.mustComeHome(st, { day: today, soon })) {
        if (ctx.out.does === 'look' && ctx.out.stage >= OUT.FOUND) set(S.findsThere(st, today, OUT.findOf(st.seed, st.outing, today, ctx.clock.season)));
        return;
      }
      set(S.turnsBack(st));
    }
    const { seq, at, ready } = get().outing;
    if (!at) { stamp('ready'); set(S.readySince(get(), t, today)); return; }
    if (ready === today && !OUT.isNeeded(get(), { soon })) return;
    const since = when('ready', t, at);
    if (S.lately(since, t, OUT.WAITS_MS) || (uptime() - watched < WATCHED_MS && S.lately(since, t, OUT.WAITS_MOST_MS))) return;
    if (phase === 'packed') leaves(seq, t); else comesHome(seq, t);
  }
  /**
   * What it builds at home as time goes by. What grows there does so by the day, whether it is there or not. What there is to be done on
   * a day is done once it has been at it for a spell, or in the evening: as [ctx] has it, and not while it sleeps, nor in a storm.
   */
  function buildsGoOn({ clock, mood, busy }, t) {
    if (!settled()) return;
    const day = dayAt(get(), t);
    const { season, minuteOfDay: minute } = clock;
    set(S.grows(get(), day));
    if (busy && busy.does === 'stars') { set(S.looksUp(get(), B.eveningOf(day, minute), fallsTonight(get(), t) ? 'falls' : 'stars')); return; }
    if (!canBuild(get()) || clock.night || mood.pose === 'asleep' || TROUBLE[mood.weather] === 'storm') return;
    if (stamps.has('built') && uptime() - stamps.get('built') < BUILDS_EVERY_MS) return;
    const due = B.dueOn(get().builds, { today: day, season });
    if (!due) return;
    if (busy && busy.does === due) set(S.begins(get(), day));
    if (!B.isOver(get().seed, get().builds, { day, minute })) return;
    stamp('built');
    set(S.builds(get(), due, day, season));
  }
  /** What it is at because of the weather, and since when, by the host's clock. */
  let atIt = { does: null, since: 0 };
  /**
   * What comes of the weather as time goes by: it remembers what it did because of that, and where snow lies it builds a snowman, by day and when
   * nothing else goes on. It waits for its person with that, and in the afternoon it begins without them. Once the snow is gone that melts.
   */
  function weatherGoesOn({ clock, mood, busy, turn, out, huginn, over, look, weather }, t) {
    if (!settled()) return;
    const st = get();
    const { minuteOfDay: minute } = clock;
    // Of what it has decided itself it says that in its own way (again.js didOn). Its snowman goes before that.
    const does = busy && SK.DOES.includes(busy.does) && (!turn || busy.does === 'snowman') ? busy.does : null;
    if (does !== atIt.does) atIt = { does, since: uptime() };
    if (does && uptime() - atIt.since >= NOTED_MS) set(S.did(st, B.eveningOf(dayAt(st, t), minute), does));
    // Nobody has said yet whether there is any.
    if (st.settings.place && town && !over.told) return;
    const day = dayAt(st, t);
    if (st.snowman) { set(look === 'winter' ? S.keepsSnowman(get(), !!busy && busy.does === 'snowman', t) : S.snowGoes(get(), day, t)); return; }
    const free = canBuild(st) && !out && !huginn && !busy && mood.pose !== 'asleep' && !STAYS_IN.includes(mood.pose) && !isTrouble(weather) && !awaits(st, { weather }, t);
    if (look === 'winter' && free && !clock.dark && SK.isTimeForSnowman(minute, uptime() - watched < WATCHED_MS)) set(S.buildsSnowman(get(), day, snowmanSpot(st.home), t));
  }
  /** So long it stays with whoever has woken it. */
  const FIRST_MS = 3_600_000;
  /**
   * What it gets up to by itself, as time goes by (doings.js): nobody can start any of that. It begins with something when it is free and has
   * rested, goes on with it until that is over or cannot be done any more, and what has been lying there for long is gone.
   */
  function getsUpTo(ctx, t) {
    if (!settled()) return;
    const st = get();
    if (!st.hatch) return;
    const { clock, mood, home, busy, turn, out, huginn, weather } = ctx;
    const { generation, genome, bornAt, book } = S.living(st);
    const [env, today] = [envAt(st, t, ctx), dayAt(st, t)];
    // In trouble nobody knows what the weather is like there.
    let is = isTrouble(weather) ? st.doings : DO.clears(st.doings, env, today);
    if (is.now) { if (!(home && home.scene) || mood.pose === 'asleep') is = DO.ends(is, { now: t, today, generation }); } else {
      const free = isIn(st) && t - bornAt >= FIRST_MS && !out && !huginn && !turn && !isTrouble(weather) && !clock.bedtime && !['asleep', 'napping'].includes(mood.pose) && !STAYS_IN.includes(mood.pose)
        && !busy && !awaits(st, { weather, night: clock.dark }, t);
      const what = free ? DO.deals(st.seed, is, env, { genome, generation, stage: book.stage, days: Math.max(0, OUT.apart(dayAt(st, bornAt), today)) }, { now: t, today }) : null;
      if (what) is = DO.begins(st.seed, is, what, env, { now: t });
    }
    set(S.getsUpTo(get(), is));
  }
  /** Its trip number [seq] begins, or is over: seen by its person or not. */
  function leaves(seq, t) {
    const st = get();
    set(S.leaves(st, seq, dayAt(st, t), minuteOf(t, S.offsetMinutes(st, t, serverZone)), t));
    if (get() !== st) { stamps.delete('ready'); refresh(t); }
  }
  function comesHome(seq, t) {
    const st = get();
    const work = st.outing && works.get().works.find((w) => w.id === st.outing.made);
    set(S.comesHome(st, seq, dayAt(st, t), work, OUT.isOut(st.outing) ? plainStory(st, t) : null));
    if (get() === st) return;
    stamps.delete('ready');
    if (work) count('works', t);
    refresh(t);
  }
  /** Its person has heard the story of that trip: that is in the day that goes on, whatever else has been counted of it. */
  function hears(seq, t) {
    dated(t);
    set(S.heardStory(get(), seq, dayAt(get(), t)));
    refresh(t);
  }

  /** Whether something small could be made now without anybody's asking: on a plan with room, and not so soon after the last thing. */
  function hasRoom(st, ctx, t) {
    const { current } = st.treat;
    return st.settings.route === 'plan' && maySpeak(st, ctx) && !!ctx.snap.usage.tight && !ctx.snap.usage.low && !S.hushed(st, t)
      && !S.lately(when('fail', t), t, M.FAIL_HOLD_MS) && !(current && (current.state === 'cooking' || S.lately(current.at, t, RESTS_MS)));
  }
  /** Whether it makes the small thing it wants to make now: in a quiet moment by day. */
  const mayMake = (st, ctx, t) => S.wantsToMake(st, t) && !OUT.isOut(st.outing) && ctx.mood.stroll && hasRoom(st, ctx, t);
  /** The same on a trip: what it makes there is that small thing of the week, whether it had planned one or not. */
  const mayMakeThere = (st, ctx, t) => S.mayMakeThere(st, dayAt(st, t), t) && ctx.mood.stroll && !ctx.clock.bedtime && hasRoom(st, ctx, t);
  /** Whether it sets out on a journey now: its person has been away for days, the sun is up, and there is no storm. */
  const mayTravel = (st, ctx, t) => settled() && gone(t) >= S.JOURNEY_MS && S.mayTravel(st, t) && !ctx.clock.dark && TROUBLE[ctx.mood.weather] !== 'storm' && hasRoom(st, ctx, t);

  /**
   * It makes something small by itself, here, on a journey ([trip]): it sets out once it has something to bring back, or on the
   * trip it is on, in the land [out].
   *
   * ⚠ ONCE A WEEK AT MOST IS WHAT ITS PERSON WAS TOLD: as with the one call a day (think), it is on the disk before that goes out.
   */
  async function makeOwn(ctx, t, { trip = false, out = null } = {}) {
    const before = get();
    const { state, treat, error } = S.startTreat(before, 'snack', t, { own: true, trip, out });
    if (error) return;
    set(state);
    const last = stamps.get('made');
    stamp('made');
    keepCopy(t);
    refresh(t);
    const saved = await store.savedThrough(store.generation(), SAVE_WAIT_MS);
    // Not when its egg has hatched meanwhile, or it is no longer where it was to make that.
    const there = !out || (get().outing && get().outing.to === out && OUT.isOut(get().outing));
    if (saved && there && S.living(get()).generation === treat.generation && await cook(treat, ctx) !== NOT_OUT) return;
    if (last === undefined) stamps.delete('made'); else stamps.set('made', last);
    set(S.unstart(get(), treat, before));
    refresh();
  }

  /** A few titles from its family's works and its own: what it sees before it makes something. */
  function influences(st, m) {
    const all = made();
    const older = all.filter((w) => w.generation < m.generation);
    // Rather what it was told of in its egg, and not the same every time.
    const heard = older.filter((w) => m.heard.includes(w.id));
    const by = stream(st.seed, 'influences', all.length);
    const elders = heard.length ? heard.map((w) => [by.next(), w]).sort(([a], [b]) => a - b).slice(0, 3).map(([, w]) => w) : older.slice(-3);
    const own = all.filter((w) => w.generation === m.generation).slice(-2);
    return [...elders, ...own].map((w) => `${w.generation === m.generation ? 'I' : `${w.maker}, who was here before me,`} made a ${w.kind} called ${w.title}.`);
  }

  /** A treat, start to end. Whatever happens it ends, so that the next one can be given: unless no call went out for one that it makes by itself (NOT_OUT). */
  async function cook(treat, ctx) {
    try { return await make(treat, ctx); } catch (e) {
      log(`buddy: the ${treat.size} could not be made: ${(e && e.message) || e}`);
      set(S.finishTreat(get(), treat.seq, { error: 'it could not be made' }, now()));
      refresh();
    }
  }

  /** @returns the work that came of it, or null, or NOT_OUT */
  async function make(treat, ctx) {
    const st0 = get();
    const m = S.living(st0);
    // What nobody has asked for is never paid for in money, also when its person has just chosen that for its words.
    const route = treat.own ? 'plan' : st0.settings.route;
    const r = await talker.say({ ...callFor(st0, ctx, `${treat.out || (treat.trip ? 'trip' : treat.own ? 'own' : 'treat')}:${treat.size}`, treat), route });
    const t = now();
    if (!r.ok) {
      // By itself it can do it a little later.
      if (treat.own && (r.error === 'busy' || r.error === 'stopping')) return NOT_OUT;
      set(S.finishTreat(get(), treat.seq, { error: whyNothing(r.error) }, t));
      if (r.error !== 'busy' && r.error !== 'stopping') stamp('fail');
      log(`buddy: the ${treat.size} made nothing (${r.error})`);
      refresh(t);
      return null;
    }
    const w = works.get();
    const rec = { id: `w${w.seq + 1}`, at: t, startedAt: treat.at, generation: m.generation, maker: m.name, ...(treat.own && { own: true }), ...r.work };
    saving = rec.id;
    try {
      setBoth(works, worksCopy, { ...w, seq: w.seq + 1, works: [...w.works, rec] });
      // On disk before its treat is called done: after a stop in between, the next start finds
      // the work and ends the treat with it (state.js endTreat), and nobody is told it failed.
      await works.savedThrough(works.generation(), SAVE_WAIT_MS);
    } finally { saving = null; }
    // All of it is its maker's, also when the egg has hatched since: the child made nothing.
    const end = now();
    const st = S.lived(get(), r.usage, end, m.generation).state;
    set(S.finishTreat(st, treat.seq, { work: rec, generation: m.generation, gone: gone(end) }, end));
    // What it has with it on its journey, or on its trip, is of the day it comes home.
    if (!get().trip && !(get().outing && get().outing.made === rec.id)) count('works', end);
    if (treat.size === 'feast') count('feasts', end);
    log(`buddy: the ${treat.size} became a ${rec.kind} (${rec.id})`);
    refresh(end);
    return rec;
  }

  /** What a person is told before giving a treat of each size, or null for one that needs no asking. */
  function warningsFor(st, ctx, api) {
    const out = {};
    const { tight, low } = ctx.snap.usage;
    const room = tight && ` (${tight.percent}% of its ${tight.window === 'seven_day' ? 'week' : 'five-hour room'} is left)`;
    const dollars = (n) => `$${Number(n || 0).toFixed(2)}`;
    for (const size of S.TREAT_SIZES) {
      if (st.settings.route === 'api') {
        const used = api && `${dollars(api.spentUsd)} of ${dollars(api.capUsd)} used this month`;
        out[size] = used && `This ${size} ${fits(api, st, ctx, `treat:${size}`) ? 'is paid from the API lane' : 'could cost more than the API lane has left'}: ${used}.`;
        continue;
      }
      out[size] = size === 'snack' && !low ? null : `This ${size} uses ${MODEL_WORD[size]} time from the account you are signed in with${room || ''}.`;
    }
    return out;
  }

  /** What it hums: the last tune it wrote, and until it has written one the last of its parent's. Null: neither has. */
  function hums(st) {
    const by = (n) => made().findLast((w) => w.kind === 'tune' && w.generation === n);
    const { generation } = S.living(st) || {};
    const tune = generation && (by(generation) || by(generation - 1));
    return tune ? beginning(tune) : null;
  }

  /** What it plays on its guitar: the last tune it wrote, and until it has written one the last of its family's. Its number, or null. */
  function playsOn(st) {
    const tunes = made().filter((w) => w.kind === 'tune');
    const { generation } = S.living(st) || {};
    return (tunes.findLast((w) => w.generation === generation) || tunes.at(-1) || { id: null }).id;
  }

  /** The trip it is on, in short: where to, how far it has come with that, what it does there now, whether it looks to the right for it, and what there is to play with it. */
  function outingNow(st, ctx, t) {
    const { seq, to, phase } = st.outing;
    const { out } = ctx;
    return { seq, to, phase, does: out && out.does, right: !!out && placeOf(to, out.does).right, plays: gamesNow(st, out, skyOf(st, ctx, t), t).map(({ id }) => id) };
  }
  /** What there is to play with it out there now (outside.js gamesOf): nothing while it is on its way there, or home. */
  const gamesNow = (st, out, sky, t) => (out && !canBeSeen(st, sky, t) ? gamesOf({ ...out, ...sky }) : []);

  function viewNow(t = now()) {
    const st = get();
    const ctx = contextOf(st, t);
    const api = lane();
    return {
      ...S.view(st, { now: t, serverZone, mood: ctx && ctx.mood, over: ctx && ((l) => M.isOver(st, l, ctx.snap)), hums: hums(st), planEnabled: onPlan(), apiEnabled: !!api, warnings: ctx ? warningsFor(st, ctx, api) : null }),
      sheets: keysOf(scenes(st, ctx, t)),
      town: townNow(st, t),
      waits: waitsIn(st, t),
      outing: st.outing && outingNow(st, ctx, t),
      busy: ctx && ctx.busy ? { does: doing(ctx.busy), right: standsAt(ctx.busy).right, inside: ctx.busy.house || null } : null,
      speaking: !!(talker && talker.busy()),
      ready: ready(st, ctx, api),
    };
  }

  /**
   * Its person is there at [t], by whatever sign of them: it gets up for them, and comes home. For whoever is often up
   * late it gets up at once.
   */
  function theyAreThere(t) {
    const st = get();
    if (!st.hatch) return;
    const up = uptime();
    const before = gone(t);
    if (before >= VISIT_EVERY_MS || !Number.isFinite(here)) here = up;
    there = up;
    if (before >= GLAD_AFTER_MINUTES * MINUTE) {
      feed.push({ kind: 'person.back', at: t, awayMinutes: Math.round(before / MINUTE) }, t);
      stamp('back');
      if (before >= BACK_MS) news = { why: 'back', at: up };
    }
    const offset = S.offsetMinutes(st, t, serverZone);
    const late = isLate(minuteOf(t, offset)) && MIND.habitsOf(daysBy(st, t)).late;
    const card = st.trip && works.get().works.find((w) => w.id === st.trip.work);
    set(S.comesBy(st, t, offset, { stay: late || up - here >= STAYS_MS, gone: before, card, up: staysUp(st, t, offset) }));
    if (card) count('works', t);
    if (get() !== st) refresh(t);
  }

  /** Its person is looking, on a client of this [kind]: a visit begins, or goes on. */
  function visit(kind, t) {
    const st = get();
    if (!st.hatch || !S.CLIENTS.includes(kind)) return;
    theyAreThere(t);
    const up = uptime();
    const begins = up - seen[kind] >= VISIT_EVERY_MS;
    // Whoever has the app open and types something in a terminal beside it has come by once.
    const comes = up - Math.max(...Object.values(seen)) >= VISIT_EVERY_MS;
    seen[kind] = up;
    if (!begins && up - told[kind] < VISIT_EVERY_MS) return;
    told[kind] = up;
    feed.push({ kind: 'client.opened', at: t, client: kind }, t);
    // When they come by goes by their own clock, and the day it belongs to by the garden's.
    const minute = theirMinute(st, t);
    // However many clients are open, it is there once.
    if (isLate(minute) && up - lateAt >= VISIT_EVERY_MS) { lateAt = up; count('late', t); }
    if (comes) {
      count('visits', t);
      if (minute >= HOURS.morning && minute < HOURS.up) count('early', t);
      if (minute >= EVENING_FROM && minute < HOURS.dark) count('evening', t);
      const r = S.play(get(), 'visit', t, S.offsetMinutes(st, t, serverZone));
      if (r.state) set(r.state);
    }
    refresh(t);
  }

  /** What is new and still there: the house each of it belongs in, whether it is there already, and whether it comes from a journey. */
  function newsOf(st) {
    const all = new Map(made().map((w) => [w.id, w]));
    return st.news.filter((n) => all.has(n.id)).map(({ id, carried, trip }) => ({ id, building: all.get(id).building, carried, ...(trip && { trip }) }));
  }

  /**
   * Where it is and what is with it while it is [out] on a trip, or busy at home (outside.js placeOf), for a client: each thing with
   * its sheet, in the order they are painted, and the way it goes. All of it is [off] columns further on, as [here] has it for a place.
   */
  function placeView(st, ctx, out, sky) {
    const off = shiftOf(eldersOf(st).length);
    const here = ([x, y]) => [off + x, y];
    const sheet = (id) => withIt(st, id, out, sky, now()).key;
    const { stand, right, by, way, things } = standsAt(out);
    const free = holds(ctx);
    return {
      off, here, sheet, at: here(stand), right, by: by && here(by),
      // What goes along with it is told from its feet, and not from the land.
      things: things.filter((q) => free || !q.front || q.held || q.rides.length).map(({ id, at, front, held, rides }) => ({ id, at: rides.length ? at : here(at), front, held, rides, sheet: sheet(id) })),
      way: way.map((p) => ({ ...p, at: here(p.at) })),
    };
  }
  /** What is in the cloud over its head as it looks out into the rain. */
  const LONGS_FOR = 'sun';
  /** What it does at a window. */
  const AT_WINDOW = ['watches', 'looks'];
  /** Where it is in one of its houses, for a client, as long as what it is [busy] with is there: in which room, how far from the left end of that, and the cloud over its head, or null. Null: it is in none. */
  function insideOf(busy) {
    if (!busy || !busy.house) return null;
    const { room: name, at } = (AT_WINDOW.includes(busy.does) ? looksOut : sitsIn)(roomsIn(busy.house));
    return { room: name, at, thinks: busy.does === 'watches' ? LONGS_FOR : null };
  }
  /** What it is at just now at home, in the shape of the trip below; and [by] which place on the grass it comes there, where that is up a ladder. Or null. */
  function busyView(st, ctx, sky) {
    if (!ctx || !ctx.busy) return null;
    const { at, right, by, things, way } = placeView(st, ctx, ctx.busy, sky);
    const inside = insideOf(ctx.busy);
    return { does: doing(ctx.busy), at, right, by, things, way, ...(ctx.busy.does === 'plays' && { tune: playsOn(st) }), ...(inside && { inside }), ...(ctx.busy.scene && { scene: sceneView(st, ctx.busy, sky) }) };
  }
  /** Where a place of a scene is: in the garden, or in the room of [house] it is in, whose places are told from where it sits there. */
  function placesIn(st, house) {
    if (!house) { const off = shiftOf(eldersOf(st).length); return { room: null, to: ([x, y]) => [off + x, y] }; }
    const { room: name, at: [x0, y0] } = sitsIn(roomsIn(house));
    return { room: name, to: ([x, y]) => [x0 - PART / 2 + x, y0 + y] };
  }
  /** How that goes (scenes.js sceneOf), for a client: the way it goes, over and over, each thing with its sheet, and what it does when somebody comes upon it, once for each [seq]. */
  function sceneView(st, { scene: { seq, still, way, things, found }, house }, sky) {
    const { room: name, to } = placesIn(st, house);
    const legs = (all) => all.map((leg) => ({ ...leg, at: to(leg.at) }));
    return {
      seq, still, ...(name && { room: name }), way: legs(way),
      things: things.map((q) => ({ id: q.id, at: q.goes ? q.at : to(q.at), front: q.front, ...(q.only && { only: true }), ...(q.goes && { goes: true }), sheet: propScene(st, q, sky, !!house, now()).key })),
      found: { ...found, way: legs(found.way) },
    };
  }
  /** What lies there of what it has done by itself, or stands there from one day to the next. */
  const leftNow = (st) => (st.hatch ? leftBy({ left: DO.lying(st.doings), standing: DO.standing(st.doings) }, (generation) => nameOf(st, generation)).filter(({ house }) => !house || house in housesNow()) : []);
  const leftScene = (st, { name, n, house }, sky, t) => propScene(st, { name, clip: [[n, 1_000]] }, sky, !!house, t);
  function leftView(st, sky, t) {
    return leftNow(st).map((x) => { const { room: name, to } = placesIn(st, x.house); return { id: x.id, at: to(x.at), room: name, says: x.says, sheet: leftScene(st, x, sky, t).key }; });
  }
  const huginnScene = (of, dark) => named([of, dark], () => ({ huginn: H.huginnSheet, 'huginn-far': H.farSheet, 'huginn-lamp': H.lampSheet })[of](dark));
  const saidScene = (id) => named(['said', id], () => H.said(id));
  /**
   * Huginn, who looks in this evening: which evening that is, whether it comes only `now`, where its feet and its lantern are, whose turn
   * it is to say what, two sentences about that, and the sheets for it. Or null.
   */
  function huginnView(st, ctx, sky, t) {
    if (!ctx || !ctx.huginn) return null;
    const { day, now: comes, on } = ctx.huginn;
    const off = shiftOf(eldersOf(st).length);
    const { at, lamp } = perchOf(housesNow(), on);
    const days = daysBy(st, t);
    const is = days.findIndex((d) => d.day === day);
    const told = H.toldOf(days[is] || {}, {
      name: S.living(st).name, days: is < 0 ? days : days.slice(0, is), season: clockAt(st, t).season,
      made: made().filter((w) => dayAt(st, w.at) === day).map((w) => w.building), built: st.builds.did.filter((x) => x.day === day).map(({ what }) => what),
    });
    const sheet = (of) => huginnScene(of, sky.night).key;
    return { day, now: comes, at: [off + at[0], at[1]], lamp: { at: [off + lamp[0], lamp[1]], sheet: sheet('huginn-lamp') }, ...told, sheet: sheet('huginn'), far: sheet('huginn-far') };
  }

  /**
   * The trip it is on: where to, how far it has come with that, why it goes, which day of it this is (0 before the first), and `now`,
   * whether it can be seen leaving or coming home at this moment. While it is out there also what it does, where and which way it looks,
   * how much wind there is, which tune it plays, what there is with it, each thing with its sheet, in the order they are painted, the way it
   * goes for what it does (outside.js), and what there is to play with it, with the sheets for that. Or null.
   */
  function outingView(st, ctx, sky, t) {
    const { outing } = st;
    if (!outing) return null;
    const { seq, to, phase, why } = outing;
    const out = outOf(st, ctx, t);
    const now = canBeSeen(st, sky, t);
    const is = { seq, to, shelter: OUT.LANDS[to].shelter, phase, why, day: out ? OUT.daysOf(outing, dayAt(st, t)) + 1 : 0, now, does: null, inside: false, at: null, right: false, wind: 0, tune: null, things: [], way: [], games: [] };
    if (!out || now) return is;
    const { off, here, sheet, at, right, things, way } = placeView(st, ctx, out, sky);
    return {
      ...is, does: out.does, inside: shelteredIn(out) !== null, at, right, wind: out.wind, tune: out.does === 'guitar' ? playsOn(st) : null, things, way,
      games: gamesNow(st, out, sky, t).map((g) => ({
        ...g, ...(g.at && { at: here(g.at) }), ...(g.roam && { roam: g.roam.map((x) => off + x) }), ...(g.hops && { hops: g.hops.map(here) }), ...(g.area && { area: g.area.map(here) }),
        ...(g.things && { things: g.things.map(({ id, at }) => ({ id, at: here(at), sheet: sheet(id) })) }), sheets: Object.fromEntries(g.sheets.map((id) => [id, sheet(id)])),
      })),
    };
  }
  const nameOf = (st, generation) => (st.family.find((m) => m.generation === generation) || {}).name || null;
  /** What it brought from its trips and is at home now, the eldest first. */
  const findsNow = (st) => st.outings.finds.map(({ spot, generation, ...x }) => ({ ...x, name: OUT.FINDS[x.find], generation, by: nameOf(st, generation) }));

  /** The garden: the family, what it has made, and the keys of all there is to draw of it. */
  function gardenView(t) {
    const st = get();
    const ctx = contextOf(st, t);
    const all = made();
    const by = new Map();
    for (const { generation } of all) by.set(generation, (by.get(generation) || 0) + 1);
    const sky = skyOf(st, ctx, t);
    const dark = sky.night;
    const family = familyId(st.seed);
    const buildings = {};
    const rooms = {};
    for (const house of BUILDINGS) {
      const n = worksIn(house).length;
      buildings[house] = { works: n, floors: floorsFor(n) };
      for (const { name, from, newest, end, parts } of roomsIn(house)) rooms[name] = { wide: PART, from, newest, end, parts: parts.map((p) => partScene(family, p, sky).key) };
    }
    const out = outOf(st, ctx, t);
    const bed = bedScene(st, ctx, out, sky, t);
    for (const shelter of Object.keys(SHELTERS)) {
      const { parts, ...is } = campOf(shelter, { asleep: !!bed && shelteredIn(out) === shelter });
      rooms[shelter] = { ...is, from: 0, parts: Array.from({ length: parts }, (_, part) => campScene(st, shelter, part, sky, out).key) };
    }
    const summary = (w) => Object.fromEntries(SUMMARY_KEYS.filter((k) => k in w).map((k) => [k, w[k]]));
    const who = { living: (S.living(st) || {}).generation, nameOf: (generation) => nameOf(st, generation) };
    const over = overIt(st, ctx, sky, t, true);
    const guests = guestsNow(st, sky, t);
    const parent = parentScene(st, t);
    const party = partyFor(st, sky, t);
    const cake = cakeFor(st, sky, t);
    const story = storyFor(st, sky, t);
    const waits = awaits(st, sky, t);
    const telling = waits === 'telling' ? tellingFor(st, sky, t) : null;
    const rockets = rocketsFor(st, sky, t);
    const off = shiftOf(eldersOf(st).length);
    const there = ([x, y]) => [off + x, y];
    const down = guestsOfHonour(party, cake, story, telling && { now: true, old: telling.old });
    const hat = hatOf(dressOf(st, t));
    const lights = lightsNow(st, sky, t);
    const falls = fallingNow(st, sky, t);
    const { today, met: since, fireworks, bedtime, dusk, minuteOfDay } = clockAt(st, t);
    const sinceMidnight = minuteOfDay * MINUTE + (t % MINUTE);
    const special = ({ name, years }) => ({ ...(name && { name }), ...(years && { years }) });
    const parentOf = (generation) => st.family.find((m) => m.generation === generation && m !== S.living(st));
    const diaries = diariesOf(st, t);
    return {
      family: S.familyView(st).map((m) => ({ ...m, works: by.get(m.generation) || 0, diary: diaries.get(m.generation).length })),
      buildings, works: all.slice(-200).reverse().map(summary), news: newsOf(st),
      days: daysBy(st, t).slice(-DAYS_SHOWN).map(({ bed, line, by, rain, snow, ...d }) => ({ ...d, ...(townNow(st, t) && { rain, snow }), ...special(calledDay(st, d.day)), ...(line && { line }), ...(line && parentOf(by) && { by: parentOf(by).name }) })),
      home: st.home.map(({ corner, ...h }) => ({ ...h, name: MIND.THINGS[h.thing], by: nameOf(st, h.generation) })),
      outing: outingView(st, ctx, sky, t), busy: busyView(st, ctx, sky), left: leftView(st, sky, t), huginn: huginnView(st, ctx, sky, t), builds: [...B.buildsView(st.builds, { ...who, tonight: hidesSun(sky.weather) ? null : HV.tonight(moonNow(st, t), fallsTonight(st, t)) }), st.hatch && B.treeView(new Date(metAt(st)).toISOString().slice(0, 10), treeAge(st, t), sky.season), SK.snowmanView(st.snowman, { ...who, now: t, today: dayAt(st, t) })].filter(Boolean), over: over && { sheet: over.of.key, at: over.at }, finds: findsNow(st), story, telling, moving: movingView(st, ctx, sky, t),
      thoughts: S.living(st) ? MIND.thoughtsOf(S.living(st)) : [],
      egg: st.egg && { ...S.eggView(st, t), told: st.egg.told.map(({ id }) => id).filter((id) => all.some((w) => w.id === id)) },
      handover: parent && st.handover, party, cake, lights, guests, clothes: lineView(st, sky),
      rockets: rockets && { day: rockets.day, why: rockets.why, now: waits === 'rockets', at: there(LIGHTS.at), from: there(LIGHTS.from), stand: there(LIGHTS.stand), opens: R.OPENS.map(({ into, at: [x, y], after, colours }) => ({ into, at: there([LIGHTS.at[0] + x, LIGHTS.at[1] + y]), after, colours })) },
      today: { name: today, years: since && !since.ago ? since.years : 0 },
      // How long until they begin, and until they are over.
      fireworks: fireworks && !isTrouble(sky.weather) ? fireworks.map((at) => at - t) : null,
      // What falls tonight, and how often one does.
      falling: falls && { ...falls, sheet: fallingScene().key },
      // How long ago the sky has turned red, as less than nothing, and until it is dark; and where the sun goes down meanwhile.
      sunset: sky.dusk ? { from: dusk[0] * MINUTE - sinceMidnight, to: dusk[1] * MINUTE - sinceMidnight, suns: sunsIn(eldersOf(st).length), sheet: sunsetScene().key } : null,
      sheets: {
        garden: landScene(st, ctx, sky, t).key, flag: flagScene(dark).key, elders: Object.fromEntries(eldersOf(st).map((m, n) => [m.generation, elderScene(sky, m, n, hat, bedtime, playNow(ctx).includes(m.generation)).key])),
        cosy: st.egg || !st.hatch ? cosyScene(dark).key : null, guests: guests.length ? guestScene().key : null, parent: parent && parent.key,
        bundle: (bundleScene(st) || { key: null }).key, before: party && beforeScene(st, t).key,
        old: Object.fromEntries(eldersOf(st).filter((m) => down.includes(m.generation)).map((m) => [m.generation, downScene(m, bedtime, hat, !!telling && telling.by === m.generation).key])),
        cake: cake && cakeScene(st, sky, t).key, lantern: lights ? lanternScene().key : null, rockets: rockets && rockets.now ? rocketsScene(dark).key : null,
        ball: ballScene(dark).key, bush: (bushScene(st, sky) || { key: null }).key, lifted: (liftedScene(st, t) || { key: null }).key,
        bed: bed && bed.key, fire: fireScene(dark).key,
      },
      rooms,
    };
  }

  /** One work whole, which of its house come before and after it, and the room it is in, with the number of its part. */
  function workView(id) {
    const all = made();
    const work = all.find((w) => w.id === id);
    if (!work) return null;
    const its = worksIn(work.building);
    const at = its.indexOf(work);
    const holds = (p) => p.items.some((i) => i.work === work);
    const inside = roomsIn(work.building).find((r) => r.parts.some(holds));
    // The picture of a postcard is drawn here, from its words.
    const shown = work.kind === 'postcard' ? { ...work, picture: { wide: C.WIDE, tall: C.TALL, ...C.picture(work) } } : work;
    return {
      work: shown, before: at > 0 ? its[at - 1].id : null, after: at < its.length - 1 ? its[at + 1].id : null,
      room: inside ? inside.name : null, part: inside ? inside.from + inside.parts.findIndex(holds) : null,
    };
  }

  /** The one of that [generation], as a client writes it, or nothing; and what it has made so far. */
  const ofGeneration = (st, generation) => st.family.find((m) => String(m.generation) === generation);
  const worksBy = (m) => made().filter((w) => w.generation === m.generation);
  /** Whose child that one is, if that is still known. */
  const parentOf = (st, m) => ofGeneration(st, String(m.generation - 1)) || null;
  /**
   * The two pictures of a birth certificate: somebody as it was on the day it hatched, out of its shell and with nothing on, and
   * its parent beside it on that day, which had grown old by then.
   */
  const newbornScene = (m) => scene(m.genome, { stage: 'hatchling', pose: 'idle', mood: 'content' }, FR.buddySheet, 'newborn');
  const besideScene = (m) => scene(m.genome, { stage: 'elder', pose: 'idle', mood: 'content' }, FR.buddySheet, 'newborn');
  /** How that one looks in its book: while it lives with what its person has put on it, and after that as in the tree. */
  const inBook = (st, m) => (m.retiredAt === null ? { stage: m.book.stage, dressed: st.dressed } : { stage: 'elder' });
  /** The cover of it, without the words. */
  const coverScene = (st, m) => scene(m.genome, inBook(st, m), (look, wears) => { const b = bookCover(look, wears); return { wide: b.wide, tall: b.tall, ...b.pack() }; }, 'cover');
  /** All days on which something is written (days.js), the first first: those long ago, and the last ones. */
  const writtenDays = (st, t) => D.upTo(D.joined(diary.get().days, st.days.filter(D.isWritten)), dayAt(st, t));
  /**
   * The diaries of the family, by generation: of each the days it has written about itself, and those on which it told the story of a trip or
   * made up its mind to go on one, the first first. That it does in the evening, with its line. The days are gone through once for all of them.
   *
   * One hatches as its parent retires, and goes nowhere for some days: a story of that day is its parent's, and so is one of the day after.
   * For whoever lives further west by now it was a day earlier when it hatched.
   */
  function diariesOf(st, t) {
    const all = new Map(st.family.map((m) => [m.generation, []]));
    if (!all.size) return all;
    const last = st.family.map((m) => (m.retiredAt === null ? null : dayAt(st, m.retiredAt + DAY)));
    let n = 0;
    for (const { day, kind, line, by, goes, story } of writtenDays(st, t)) {
      while (last[n] && day > last[n]) n++;
      const then = st.family[n].generation;
      for (const who of new Set([then, by])) {
        const d = { day, kind, line: who === by ? line : null, goes: who === (by || then) ? goes : null, story: who === then ? story : null };
        if (all.has(who) && D.isWritten(d)) all.get(who).push(d);
      }
    }
    return all;
  }
  /** The book of all that one of them has made so far, and of its diary (book.js). What it makes while that is bound is not in it, and nothing is bound for whoever has gone meanwhile. */
  async function sendBook(res, generation, t) {
    const st = get();
    const m = ofGeneration(st, generation);
    if (!m) return sendErr(res, 404, 'there is no buddy of that generation');
    const [works, pages] = [worksBy(m), diariesOf(st, t).get(m.generation)];
    if (!works.length && !pages.length) return sendErr(res, 409, 'it has made nothing yet');
    const day = (at) => dayAt(st, at);
    const who = { name: m.name, look: m.genome, wears: inBook(st, m), from: S.bornOn(st, m, serverZone), until: m.retiredAt === null ? null : day(m.retiredAt) };
    const book = await bind({ who, works, diary: pages, called: (d) => calledDay(st, d), day, today: day(t), log }, { gone: () => res.destroyed });
    if (!book) return undefined;
    res.writeHead(200, {
      'Content-Type': 'application/pdf', 'Content-Disposition': `attachment; filename="${fileName(m.name)}"`, 'X-Content-Type-Options': 'nosniff', 'Cache-Control': 'no-store', 'Content-Length': book.length,
    });
    return res.end(book);
  }

  /** What [of] names, with the rest of the question: an elder by its generation, a room by its house and the number of a part. Or nothing. */
  function pictureOf(of, query, t) {
    const st = get();
    if (of === 'garden') { const ctx = contextOf(st, t); return landScene(st, ctx, skyOf(st, ctx, t), t, query.get('layers') === '1'); }
    if (of === 'flag') return flagScene(skyAt(st, t).night);
    if (of === 'elder') {
      const elders = eldersOf(st);
      const n = elders.findIndex((m) => String(m.generation) === query.get('generation'));
      if (n < 0) return null;
      const ctx = contextOf(st, t);
      return elderScene(skyOf(st, ctx, t), elders[n], n, hatOf(dressOf(st, t)), clockAt(st, t).bedtime, playNow(ctx).includes(elders[n].generation));
    }
    if (of === 'cover') { const m = ofGeneration(st, query.get('generation')); return m && (worksBy(m).length || diariesOf(st, t).get(m.generation).length) ? coverScene(st, m) : null; }
    if (of.startsWith('newborn')) {
      const m = ofGeneration(st, query.get('generation'));
      const parent = m && parentOf(st, m);
      return of === 'newborn' ? m && newbornScene(m) : parent && besideScene(parent);
    }
    if (of === 'cosy') return st.egg || !st.hatch ? cosyScene(skyAt(st, t).night) : null;
    if (of === 'guests') return guestScene();
    if (of === 'parent') return parentScene(st, t);
    if (of === 'bundle') return bundleScene(st);
    if (of === 'before') return beforeScene(st, t);
    if (of === 'ball') return ballScene(skyAt(st, t).night);
    if (of === 'bush') return bushScene(st, skyAt(st, t));
    if (of === 'lifted') return liftedScene(st, t);
    if (of === 'old') {
      const sky = skyAt(st, t);
      const telling = awaits(st, sky, t) === 'telling' ? tellingFor(st, sky, t) : null;
      const down = guestsOfHonour(partyFor(st, sky, t), cakeFor(st, sky, t), storyFor(st, sky, t), telling && { now: true, old: telling.old });
      const m = eldersOf(st).find((x) => String(x.generation) === query.get('generation') && down.includes(x.generation));
      return m ? downScene(m, clockAt(st, t).bedtime, hatOf(dressOf(st, t)), !!telling && telling.by === m.generation) : null;
    }
    if (of === 'cake') return cakeScene(st, skyAt(st, t), t);
    if (of === 'sunset') return skyAt(st, t).dusk ? sunsetScene() : null;
    if (of === 'falling') return fallingNow(st, skyAt(st, t), t) ? fallingScene() : null;
    if (of === 'rockets') { const sky = skyAt(st, t); return (rocketsFor(st, sky, t) || {}).now ? rocketsScene(sky.night) : null; }
    if (of === 'lantern') return lightsNow(st, skyAt(st, t), t) ? lanternScene() : null;
    if (of === 'work' || of === 'tale') {
      const work = made().find((w) => w.id === query.get('id'));
      if (!work) return null;
      return of === 'tale' ? taleScene(work) : named(['held', printOf(work)], () => held(work, coverOf(work)));
    }
    if (of === 'bubbles') { const { key, pictures } = bubbleSheet(); return { key, draw: () => ({ pictures }) }; }
    if (of === 'thought') return Object.hasOwn(THOUGHTS, query.get('id') || '') ? thoughtScene(query.get('id')) : null;
    if (of === 'said') return Object.hasOwn(H.SIGNS, query.get('id') || '') ? saidScene(query.get('id')) : null;
    if (of.startsWith('huginn')) { const ctx = contextOf(st, t); return ctx && ctx.huginn ? huginnScene(of, skyOf(st, ctx, t).night) : null; }
    if (of === 'over') { const ctx = contextOf(st, t); const over = overIt(st, ctx, skyOf(st, ctx, t), t, true); return over && over.of; }
    if (of === 'outside') {
      const ctx = contextOf(st, t);
      const sky = skyOf(st, ctx, t);
      const out = outOf(st, ctx, t) || (ctx && ctx.busy);
      const id = query.get('id');
      const lies = leftNow(st).find((x) => x.id === id);
      if (lies) return leftScene(st, lies, sky, t);
      return out && (out.scene ? out.scene.things.some((q) => q.id === id) : isThere(id, { ...out, ...sky })) ? withIt(st, id, out, sky, t) : null;
    }
    if (of === 'moving') {
      const ctx = contextOf(st, t);
      const sky = skyOf(st, ctx, t);
      const id = query.get('id');
      return movingView(st, ctx, sky, t).some((m) => m.id === id) ? movingScene(id, sky, t) : null;
    }
    if (of === 'find') return OUT.isFind(query.get('id')) ? findScene(query.get('id'), skyAt(st, t).night) : null;
    if (of === 'bed') { const ctx = contextOf(st, t); return bedScene(st, ctx, outOf(st, ctx, t), skyOf(st, ctx, t), t); }
    if (of === 'fire') return fireScene(skyAt(st, t).night);
    if (of === 'hanging') { const n = onLine(st).indexOf(query.get('id')); return n < 0 ? null : hangingScene(query.get('id'), n, skyAt(st, t)); }
    if (of === 'thing') return Object.hasOwn(MIND.THINGS, query.get('id') || '') ? thingScene(query.get('id'), skyAt(st, t).night) : null;
    if (of === 'room') {
      const house = query.get('house') || '';
      const part = query.get('part') || '0';
      if (Object.hasOwn(SHELTERS, house)) {
        const ctx = contextOf(st, t);
        return /^\d$/.test(part) && Number(part) < campOf(house).parts ? campScene(st, house, Number(part), skyOf(st, ctx, t), outOf(st, ctx, t)) : null;
      }
      const its = roomCalled(house);
      const p = its && /^\d{1,4}$/.test(part) && its.parts[Number(part) - its.from];
      return p ? partScene(familyId(st.seed), p, skyAt(st, t)) : null;
    }
    return scenes(st, contextOf(st, t), t)[of];
  }

  async function readJson(req, res) {
    let raw;
    try { raw = await readCapped(req, BODY_MAX, { totalMs: 10_000 }); } catch (e) {
      if (e && e.tooLarge) { req.resume(); sendErr(res, 413, 'body too large'); } else sendErr(res, 400, 'the body did not arrive');
      return undefined;
    }
    if (!raw.length) return {};
    let body;
    try { body = JSON.parse(raw.toString('utf8')); } catch { sendErr(res, 400, 'body must be JSON'); return undefined; }
    if (!body || typeof body !== 'object' || Array.isArray(body)) { sendErr(res, 400, 'body must be a JSON object'); return undefined; }
    return body;
  }

  /** Every route under /v1/buddy and /v1/garden (auth is the router's, as for every route). */
  async function route(req, res, p) {
    try { return await answer(req, res, p); } catch (e) {
      log(`buddy: ${req.method} ${p} failed: ${(e && e.stack) || e}`);
      return res.headersSent ? res.destroy() : sendErr(res, 500, 'the buddy could not answer');
    }
  }

  async function answer(req, res, p) {
    if (off) return sendErr(res, 503, `the buddy is off: ${off}`);
    if (!enabled || !store) return sendErr(res, 404, 'the buddy is off on this server');
    looked = uptime();
    lookAtTown();
    let t = now();
    if (p === '/v1/garden') {
      if (req.method !== 'GET') return sendErr(res, 405, 'method not allowed');
      watched = uptime();
      return sendParcel(req, res, parcel(gardenView(t)));
    }
    const em = /^\/v1\/garden\/elders\/([0-9]{1,6})\/home$/.exec(p);
    if (em) {
      if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
      const generation = Number(em[1]);
      if (!eldersOf(get()).some((m) => m.generation === generation)) return sendErr(res, 404, PICTURES.elder);
      set(S.climbed(get(), generation));
      return sendJson(res, 200, { handover: get().handover });
    }
    const pm = /^\/v1\/garden\/party\/([a-z]{1,20})\/seen$/.exec(p);
    if (pm) {
      if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
      set(S.partied(get(), pm[1], t));
      return sendJson(res, 200, { party: partyFor(get(), skyAt(get(), t), t) });
    }
    if (p === '/v1/garden/cake/had' || p === '/v1/garden/lanterns/lit') {
      if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
      const st = get();
      const sky = skyAt(st, t);
      if (p === '/v1/garden/cake/had') {
        // Whoever says so has just been there: it can have got dark over it, or a storm has come up.
        const cake = cakeFor(st, sky, t);
        if (cake) set(S.hadCake(st, cake.years, t));
        refresh(t);
        return sendJson(res, 200, { cake: cakeFor(get(), sky, t) });
      }
      const { feast, lit } = dressOf(st, t);
      if (st.hatch && !st.trip && !OUT.isOut(st.outing) && feast === 'longest-night' && !lit && sky.night && !clockAt(st, t).night) set(S.litLanterns(st, clockAt(st, t).feastDay));
      refresh(t);
      return sendJson(res, 200, { lights: lightsNow(get(), sky, t) });
    }
    if (p === '/v1/garden/huginn') {
      if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
      const body = await readJson(req, res);
      if (body === undefined) return undefined;
      t = now();
      // Whoever says so has just seen it. It can be over by now, and somebody else can have seen it before them.
      const { huginn } = contextOf(get(), t) || {};
      if (huginn && huginn.now && body.day === huginn.day) set(S.huginnCame(get(), huginn, t));
      refresh(t);
      const ctx = contextOf(get(), t);
      return sendJson(res, 200, { huginn: huginnView(get(), ctx, skyOf(get(), ctx, t), t) });
    }
    if (p === '/v1/garden/telling' || p === '/v1/garden/rockets') {
      if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
      const body = await readJson(req, res);
      if (body === undefined) return undefined;
      t = now();
      const st = get();
      const sky = skyAt(st, t);
      if (p === '/v1/garden/telling') {
        // Whoever says so has just heard it: by now a storm can have come up, or they have gone to bed.
        const telling = tellingFor(st, sky, t, { begun: true });
        if (telling && body.day === telling.day) set(S.heardTale(st, telling.day, telling));
      } else {
        const due = rocketsFor(st, sky, t);
        if (due && body.day === due.day && sky.night) set(S.litRockets(st, due, dayAt(st, t)));
      }
      refresh(t);
      const { telling, rockets } = gardenView(t);
      return sendJson(res, 200, p === '/v1/garden/telling' ? { telling } : { rockets });
    }
    const tm = /^\/v1\/garden\/things\/([a-z]{1,20})\/placed$/.exec(p);
    if (tm) {
      if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
      if (!get().home.some((h) => h.thing === tm[1])) return sendErr(res, 404, PICTURES.thing);
      set(S.placed(get(), tm[1]));
      return sendJson(res, 200, { thing: tm[1], placed: true });
    }
    const om = /^\/v1\/garden\/(outing|finds|stories)\/([0-9]{1,9})\/([a-z]{1,10})$/.exec(p);
    if (om && TRIP_POSTS[om[1]].includes(om[3])) {
      if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
      const [, what, n, is] = om;
      const number = Number(n);
      const st = get();
      if (what === 'finds') {
        if (!st.outings.finds.some((x) => x.n === number)) return sendErr(res, 404, PICTURES.find);
        set(S.stands(st, number));
        return sendJson(res, 200, { n: number, placed: true });
      }
      if (number < 1 || number > st.outings.seq) return sendErr(res, 404, 'there is no such trip');
      ({ left: leaves, home: comesHome, heard: hears })[is](number, t);
      const ctx = context(t);
      const sky = skyOf(get(), ctx, t);
      return sendJson(res, 200, {
        ...(what === 'outing' && { outing: outingView(get(), ctx, sky, t) }), ...(is === 'home' && { news: newsOf(get()), finds: findsNow(get()) }), ...(is !== 'left' && { story: storyFor(get(), sky, t) }),
      });
    }
    const wm = /^\/v1\/garden\/works\/(w[0-9]{1,9})(?:\/(carried|seen))?$/.exec(p);
    if (wm) {
      const [, id, what] = wm;
      if (req.method !== (what ? 'POST' : 'GET')) return sendErr(res, 405, 'method not allowed');
      const work = made().find((w) => w.id === id);
      if (!work) return sendErr(res, 404, 'no such work');
      if (!what) return sendJson(res, 200, workView(id));
      set(S.noteNews(get(), work, what));
      refresh(t);
      return sendJson(res, 200, { news: newsOf(get()) });
    }
    if (p === '/v1/garden/book') {
      if (req.method !== 'GET') return sendErr(res, 405, 'method not allowed');
      return sendBook(res, new URL(req.url, 'http://x').searchParams.get('generation'), t);
    }
    if (p === '/v1/garden/birth') {
      if (req.method !== 'GET') return sendErr(res, 405, 'method not allowed');
      const st = get();
      const asked = new URL(req.url, 'http://x').searchParams.get('generation');
      // Only the family is asked: whoever has not hatched is not in it.
      const m = asked === null ? S.living(st) : ofGeneration(st, asked);
      return m ? sendJson(res, 200, birthOf(m, { family: st.family, day: S.bornOn(st, m, serverZone) })) : sendErr(res, 404, 'there is no buddy of that generation');
    }
    if (p === '/v1/buddy/places') {
      if (req.method !== 'GET') return sendErr(res, 405, 'method not allowed');
      if (!town) return sendErr(res, 404, 'this server cannot look for towns');
      const { places, status, error } = await town.search(new URL(req.url, 'http://x').searchParams.get('name'));
      return error ? sendErr(res, status, error) : sendJson(res, 200, { places, credit: CREDIT.places });
    }
    const m = /^\/v1\/buddy(?:\/(sheet|came|hatch|pet|poke|play|hush|treat|idea|dress|settings))?$/.exec(p);
    if (!m) return sendErr(res, 404, 'not found');
    const verb = m[1];
    if (!verb || verb === 'sheet') {
      if (req.method !== 'GET') return sendErr(res, 405, 'method not allowed');
      let query = new URLSearchParams();
      try { query = new URL(req.url, 'http://x').searchParams; } catch { /* none */ }
      if (verb === 'sheet') {
        const of = query.get('of') || 'buddy';
        if (!Object.hasOwn(PICTURES, of)) return sendErr(res, 400, `of is one of ${Object.keys(PICTURES).join(', ')}`);
        const what = pictureOf(of, query, t);
        if (what && of === 'cover') await woven();
        if (!what) return sendErr(res, 404, PICTURES[of]);
        return sendParcel(req, res, what.inTurns ? await sheetInTurns(what) : sheetOf(what));
      }
      const client = query.get('client');
      if (client) visit(client, t);
      return sendJson(res, 200, viewNow(t));
    }
    if (req.method !== 'POST') return sendErr(res, 405, 'method not allowed');
    const body = await readJson(req, res);
    if (body === undefined) return undefined;
    // What happened while the body was on its way happened before this.
    t = now();
    // Whoever does something with it is there, whatever its last look at the clients said.
    if (['pet', 'poke', 'play', 'treat', 'idea', 'dress'].includes(verb)) theyAreThere(t);
    let st = get();
    const notHatched = () => sendErr(res, 409, 'no buddy has hatched yet');

    if (verb === 'came') {
      if (st.hatch) return sendErr(res, 409, 'the first egg has hatched');
      set(S.came(st));
      return sendJson(res, 200, viewNow(t));
    }
    if (verb === 'hatch') {
      const told = st.egg ? st.egg.told.flatMap(({ id }) => made().filter((w) => w.id === id)) : [];
      const out = OUT.isOut(st.outing);
      if (out) { dated(t); st = get(); }
      const brought = out && works.get().works.find((w) => w.id === st.outing.made);
      const r = S.hatch(st, { client: body.client, tz: body.tz, now: t, told, brought, story: out ? plainStory(st, t) : null, serverZone });
      if (r.error) return sendErr(res, S.HATCHES_IN.includes(body.client) ? 409 : 400, r.error);
      set(r.state);
      stamp('hatch');
      count('births', t);
      if (brought) count('works', t);
      putDown();
      const nm = S.living(r.state);
      log(`buddy: ${nm.name} hatched (generation ${nm.generation}) on ${body.client}`);
      keepCopy(t);
      visit(body.client, t);
      refresh(t);
      return sendJson(res, 200, viewNow(t));
    }
    if (!S.living(st)) return notHatched();

    if (verb === 'pet' || verb === 'poke') {
      const r = S.play(st, verb, t, S.offsetMinutes(st, t, serverZone));
      if (r.error) return sendErr(res, 400, r.error);
      set(r.state);
      stamp(verb);
      if (verb === 'pet') count('pets', t);
      let speaking = false;
      if (verb === 'poke') {
        const ctx = context(t);
        if (!stopped && !talker.busy() && M.answersPoke({ state: get(), pokes, now: t, offset: ctx.offset, ready: ready(get(), ctx) })) {
          const day = S.dayKey(t, ctx.offset);
          pokes = { day, count: (pokes && pokes.day === day ? pokes.count : 0) + 1, lastAt: t };
          track(speak({ name: 'poke', key: String(t), task: 'line', why: 'poked' }, ctx, { prompted: true }));
          speaking = true;
        }
      }
      refresh(t);
      return sendJson(res, 200, { ...viewNow(t), speaking });
    }
    if (verb === 'play') {
      const { game } = body;
      const to = OUT.isOut(st.outing) ? st.outing.to : null;
      // No stone hops more often than there are places for that.
      const went = to && game === 'stones' && Number.isInteger(body.went) && body.went > hopsIn(to) ? null : body.went;
      const r = S.play(st, 'game', t, S.offsetMinutes(st, t, serverZone), { game, went });
      if (r.error) return sendErr(res, 400, r.error);
      // A garden that has been open for a while may not know yet that it has gone to sleep, or on a trip, or home from one: there was no game.
      const { mood, out } = context(t);
      if (mood.pose === 'asleep' || !(to ? isGameIn(to, game, hasIce(to, out)) : S.AT_HOME.includes(game))) return sendJson(res, 200, viewNow(t));
      set(r.state);
      stamp('game');
      count(GAME_COUNTS[game], t);
      for (const [what, n] of Object.entries(S.wentOf(game, went))) count(what, t, n);
      refresh(t);
      return sendJson(res, 200, viewNow(t));
    }
    if (verb === 'hush') {
      const r = S.setHush(st, body, t);
      if (r.error) return sendErr(res, 400, r.error);
      set(r.state);
      refresh(t);
      return sendJson(res, 200, viewNow(t));
    }
    if (verb === 'dress') {
      // Taking everything off is said, never guessed from a field that is not there.
      if (!('outfit' in body)) return sendErr(res, 400, 'outfit is one of its clothes, or none');
      const outfit = body.outfit === 'none' ? null : body.outfit;
      const r = S.dress(st, outfit, t);
      if (r.error) return sendErr(res, 400, r.error);
      st = r.state;
      const pl = S.play(st, 'dress', t, S.offsetMinutes(st, t, serverZone));
      set(pl.state || st);
      refresh(t);
      return sendJson(res, 200, viewNow(t));
    }
    if (verb === 'settings') {
      const r = S.patchSettings(st, body);
      if (r.error) return sendErr(res, 400, r.error);
      // Nothing is kept of a town that is gone: should it come back, it is asked for at once.
      if (st.weather && !r.state.weather) air = { of: null, next: -Infinity };
      set(r.state);
      lookAtTown();
      refresh(t);
      return sendJson(res, 200, viewNow(t));
    }
    if (verb === 'idea') {
      const { idea } = st.mind;
      if (!Number.isInteger(body.seq) || typeof body.go !== 'boolean') return sendErr(res, 400, 'an idea is answered by its seq, and go: true or false');
      if (!idea || !idea.asked || idea.seq !== body.seq) return sendErr(res, 409, 'that idea is over');
      if (body.go) return serve(res, S.endIdea(st, true, t), idea.size, { confirm: body.confirm, idea: idea.text }, t);
      set(S.endIdea(st, false, t));
      refresh(t);
      return sendJson(res, 200, viewNow(t));
    }
    if (!S.TREAT_SIZES.includes(body.size)) return sendErr(res, 400, 'size is snack, meal or feast');
    return serve(res, st, body.size, { confirm: body.confirm }, t);
  }

  /** A treat of [size] is given, on [st]: asked for first where it costs something, unless its person said they know that. */
  function serve(res, st, size, { confirm, idea = null }, t) {
    if (stopped) return sendErr(res, 503, 'the server is stopping');
    // First of all: what is out now is booked at the most it can cost, so the month looks fuller than it is.
    if (talker.busy()) return sendErr(res, 409, 'it is busy just now; try again in a moment');
    const api = st.settings.route === 'api' ? lane() : null;
    if (st.settings.route === 'api' ? !api : !onPlan()) return sendErr(res, 409, st.settings.route === 'api' ? 'the API lane is not ready on this server' : 'this server is not signed in with a Claude plan');
    const ctx = context(t);
    if (!api && spent(ctx)) return sendErr(res, 409, `the account you are signed in with has nothing left of its ${ctx.snap.usage.tight.window === 'seven_day' ? 'week' : 'five hours'}`);
    const warning = warningsFor(st, ctx, api)[size];
    if (api && !fits(api, st, ctx, `treat:${size}`)) return sendErr(res, 409, warning);
    if (warning && confirm !== true) return sendJson(res, 200, { needsConfirm: true, warning });
    const r = S.startTreat(st, size, t, { idea });
    if (r.error) return sendErr(res, 409, r.error);
    set(r.state);
    count('fed', t);
    track(cook(r.treat, ctx));
    refresh(t);
    return sendJson(res, 202, { treat: S.treatView(r.state) });
  }

  /** One look at the session list, from the daemon's own ticks. */
  function observeSessions(rows, t = now()) {
    if (!store || !get().hatch) return;
    const up = uptime();
    const first = up - lastLook > LOOK_GAP_MS;
    if (first) watching = up;
    const r = O.sessionEvents(first ? null : sessionLook, rows, t, up);
    sessionLook = r.look;
    lastLook = up;
    for (const e of r.events) {
      feed.push(e, t);
      if (e.kind === 'turn.finished') count('turns', t, e.count);
      if (e.kind === 'session.started') count('sessions', t);
    }
    // After a restart the watch says at once again what it said before it.
    if (first) refresh(t);
  }

  /** The session list, or null. One that takes too long is not waited for, nor asked for again meanwhile. */
  async function askSessions() {
    if (asked) return null;
    asked = true;
    let timer;
    const rows = Promise.resolve().then(listSessions).finally(() => { asked = false; });
    const late = new Promise((ok) => { timer = setTimeout(ok, lookMaxMs, null); });
    try {
      const seen = await Promise.race([rows, late]);
      lookFailed = false;
      return seen;
    } catch (e) {
      // Said once, not at every tick; what else it does it goes on doing.
      if (!lookFailed) log(`buddy: could not look at the sessions: ${(e && e.message) || e}`);
      lookFailed = true;
      return null;
    } finally { clearTimeout(timer); }
  }

  /** An event from elsewhere in the daemon (a message sent, say); checked by the feed schema. */
  function noteEvent(kind, fields = {}) {
    if (!store || !get().hatch) return false;
    const t = now();
    return feed.push({ ...fields, kind, at: t }, t);
  }

  /** What the plan says now. */
  function lookAtPlan() {
    const t = now();
    const plan = safe(readPlan);
    const pl = O.planEvents(planLook, plan, t, uptime());
    planLook = pl.look;
    // The room left is what this reading says, and nothing when it says nothing: never the last account's.
    // With no reading at all, just after a switch, that goes for its reset too.
    feed.forget('usage.room');
    if (!plan) feed.forget('usage.reset');
    for (const e of pl.events) {
      if (e.kind === 'account.switched') feed.forget('usage.reset');
      feed.push(e, t);
    }
  }

  /** How the server itself is doing: read beside everything else, since a disk in trouble can take long to say so. */
  function lookAtHost() {
    if (!readHost || hostLook) return;
    hostLook = Promise.resolve().then(readHost).then((h) => { const t = now(); for (const ev of O.hostEvents(h, t)) feed.push(ev, t); })
      .catch((e) => { log(`buddy: could not look at the server: ${(e && e.message) || e}`); }).finally(() => { hostLook = null; });
  }

  /** Projects that have come to their end since the last look: how many, and no more than that. */
  function lookAtProjects(t) {
    const { asked, heard } = get().rockets;
    const over = safe(() => projectsDone(asked || get().hatch.at)) || [];
    if (!over.length) return;
    const done = over.filter((at) => !heard.includes(at)).length;
    if (done) count('projects', t, done);
    finished += done;
    // Both are in the state, or neither.
    if (done) dated(t);
    set(S.heardOfProjects(get(), over));
  }

  /** What was done in the sessions, and how their tests went. The records of many sessions are long: read beside everything else too. */
  function lookAtWork() {
    if (!readWork || workLook || !sessionLook) return;
    workLook = Promise.resolve().then(() => readWork(Object.keys(sessionLook.rows), uptime())).then((w) => {
      const t = now();
      for (const ev of O.workEvents(w, t)) feed.push(ev, t);
      count('reds', t, w.tests.red);
      count('mends', t, w.tests.mended);
      if (!stopped) refresh(t);
    }).catch((e) => { log(`buddy: could not look at the work: ${(e && e.message) || e}`); }).finally(() => { workLook = null; });
  }

  async function tick() {
    if (!enabled || !store || stopped) return;
    const st = get();
    lookAtTown();
    if (!st.hatch) { refresh(); return; }
    lookAtHost();
    lookAtWork();
    // Another look is still out and waits for the sessions. The plan needs no waiting: just after a switch its
    // person would find it awake on the new account's empty one.
    if (ticking) { lookAtPlan(); return; }
    ticking = true;
    try {
      keepCopy(now());
      // Before anything that waits: just after a start its person would find it awake on a spent account.
      lookAtPlan();
      if (listSessions && uptime() - lastLook >= LOOK_STALE_MS) {
        const rows = await askSessions();
        // Another look may have come in meanwhile, and this one is the older of the two.
        if (rows && uptime() - lastLook >= LOOK_STALE_MS) observeSessions(rows);
        // ⚠ ONCE MORE, AND FROM HERE ON NOTHING WAITS. Whoever wants a look while this one is out, as another
        // account is live now, is turned away above and counts on this one for all that follows from it.
        lookAtPlan();
      }
      const t = now();
      setRight(t);
      feed.push(O.budgetEvent(safe(budgetsOver), t), t);
      lookAtProjects(t);
      const offset = S.offsetMinutes(get(), t, serverZone);
      set(S.nightGoesOn(get(), t, offset, gone(t), staysUp(get(), t, offset)));
      let ctx = context(t);
      if (fireworksNow(ctx.clock, t) && get().hatch && !ctx.clock.night && !TROUBLE[ctx.mood.weather] && gone(t) < VISIT_EVERY_MS) set(S.sawFireworks(get(), S.dayKey(t, offset)));
      passes(ctx, t);
      comesBetween(ctx);
      turnPages();
      const { outing, builds, snowman, doings } = get();
      tripGoesOn(ctx, t);
      buildsGoOn(ctx, t);
      weatherGoesOn(ctx, t);
      getsUpTo(ctx, t);
      if (get().outing !== outing || get().builds !== builds || get().snowman !== snowman || get().doings !== doings) ctx = context(t);
      set(S.letGo(M.over(ctx.snap).reduce(S.forgetMoment, get()), t));
      show(get(), ctx, t);
      if (talker.busy() || goesOut || stopped) return;
      const mom = M.nextMoment({
        state: get(), snap: ctx.snap, mood: ctx.mood, clock: ctx.clock, now: t, offset: ctx.offset, ready: maySpeak(get(), ctx), life: !S.lately(when('unsaved', t), t, M.FAIL_HOLD_MS),
        failedAt: when('fail', t), lineAt: when('line', t, get().talk.lastUnpromptedAt),
      });
      if (mom && mom.said) return ask(mom, ctx, t);
      const why = !(mom && M.LIFE.has(mom.name)) && toTurn(get(), ctx, t);
      if (why) { track(thinkAgain(why, ctx)); return; }
      if (mom) { track(speak(mom, ctx)); return; }
      const day = toThink(get(), ctx, t);
      if (day) { track(think(day, ctx)); return; }
      if (mayMakeThere(get(), ctx, t)) track(makeOwn(ctx, t, { out: get().outing.to }));
      else if (mayMake(get(), ctx, t)) track(makeOwn(ctx, t));
      else if (mayTravel(get(), ctx, t)) track(makeOwn(ctx, t, { trip: true }));
    } catch (e) {
      log(`buddy: tick failed: ${(e && e.message) || e}`);
    } finally {
      ticking = false;
    }
  }

  /** The daemon is stopping: no new call. One that is out ends with the jobs the daemon stops. */
  function stop() {
    stopped = true;
    if (town) town.stop();
    putDown();
    if (talker && typeof talker.stop === 'function') talker.stop();
  }

  return {
    boot, stop, tick, route, observeSessions, noteEvent,
    watchField: () => field,
    /** The digest with the buddy in it. The session list it was made from ([rows]) is the buddy's first look after a start, if no other came sooner. */
    withBuddy(d, rows = null) {
      if (rows && uptime() - lastLook >= LOOK_STALE_MS) observeSessions(rows);
      return withBuddy(d, field, called);
    },
    /** Resolves when every call the hub started has ended (tests, and the stop). */
    settle: async () => { while (pending.size) await Promise.allSettled([...pending]); },
    state: () => (store ? get() : null),
    works: () => (works ? works.get() : null),
    flush: async (ms = 2000) => {
      putDown();
      return (await Promise.all([store, works, diary, copy, worksCopy, diaryCopy].map((f) => f && f.flush(ms)))).every((x) => x !== false);
    },
    root,
  };
}

module.exports = { createHub, withBuddy, floorsFor, LOOK_STALE_MS, VISIT_EVERY_MS, STAYS_MS, STRETCHES_MS, JOY_MS, SHELL_FOR_MS };
