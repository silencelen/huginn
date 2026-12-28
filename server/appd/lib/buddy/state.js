'use strict';
/**
 * The buddy's own state on this server: one plain object, saved as JSON by the hub
 * (lib/statefile.js), changed only by the pure functions here.
 *
 *   seed       this server's root seed, made once; every generation follows from it
 *   came       whether somebody has seen the raven bring the very first egg. Once that has hatched it says nothing any more
 *   hatch      when and on which kind of client the first buddy hatched
 *   family     every generation, oldest first; the last one is the living buddy
 *   egg        laid when the living buddy's life book is full. It rests for most of a day, in
 *              which its parent tells it of what the family has made; then it can hatch, the
 *              child takes over and the parent retires to the garden
 *   handover   the generation that has retired and not been seen climbing its tree yet, or null
 *   touch      pets, pokes, and what its person has played with it; hush (quiet until a time); dressed (what it wears)
 *   rest       when its person was last there, and by that its nights: since when it is in bed (0: it is up), when it
 *              last got up, and when it last jumped for joy as they were back after a long time
 *   trip       the journey it is on while they are away for long: since when, and the postcard it brings them; or null
 *   outing     the trip it is on by itself, to the woods, the mountains or the sea (outing.js): its number, where to, how far it
 *              has come with that ([at]: since when, 0 while it waits for the day), the day it got there and at what hour of it, why it
 *              goes, what it has found there and when it last did, what it has made there, and the story it is going to tell; or null
 *   outings    what is left of those: how many there have been, where it was last and when it came home, what is on the shelf of each shelter,
 *              the eldest first, what it brought that stands at home, and the story its person has not heard yet
 *   builds     what the family has built at home: its vegetable patch with what grows there, and its lookout (builds.js)
 *   huginn     the last evening on which Huginn looked in, and when it came (huginn.js); or null
 *   told       the last evening on which an old one told something, out of whose diary, and the days that was about so far (together.js); or null
 *   rockets    what the family has lit its small fireworks for, and up to when projects that are over have been heard of (rockets.js)
 *   odd        the first day on which something of what it has built and lit was one of a day still to come; or null (hub.js daysRight)
 *   party      it has grown, from which look to which and when, and when its person has seen that in its garden (0: not
 *              yet); or null
 *   settings   the route its words go by (plan or api), the zone its person is in, and its half of the
 *              world while a person has set that: by itself it is the zone's
 *   talk       what it said lately, and which moments it has already spoken about
 *   treat      the treat being made now, or the last one
 *   news       what has been made and its person has not looked at yet, the oldest first; what it brings from a
 *              journey (trip) it comes home with
 *   days       what each of the last days of its life was like, and what it wrote in its diary about it (days.js)
 *   home       what the family has found and brought home, each in its corner of the garden, the first one first; it is
 *              placed once somebody has seen it put there
 *   mind       what the living one is about to do by itself: its idea, which it asks its person about, and something
 *              small it makes without asking (mind.js); the last day that was thought over; and the last times it thought
 *              again, because something had come in between, with what came of each (again.js)
 *
 * Its works are kept apart (the hub's works store), since they only grow.
 *
 * ⚠ THE SOUL STAYS HIDDEN. view() is the only shape of it that leaves for a client, and it
 * carries looks, mood and words; never personality, voice, likes or the soul. What it is like
 * is on its birth certificate (birth.js), for those who ask for that, and only once it has hatched.
 */

const { isDeepStrictEqual } = require('util');
const { newSeed, childSeed, familyId, isSeed } = require('./rng');
const G = require('./genome');
const L = require('./lifebook');
const D = require('./days');
const MIND = require('./mind');
const AGAIN = require('./again');
const OUT = require('./outing');
const B = require('./builds');
const T = require('./together');
const R = require('./rockets');
const SK = require('./skies');
const DO = require('./doings');
const { THOUGHTS } = require('./thoughts');
const { KINDS } = require('./works');
const { LEARNED_MAX, appendLearned, familySaying } = require('./soul');
const { cleanLine } = require('./text');
const { PERSON, ROOMS } = require('./world');
const { HOURS, minuteOf, halfOf } = require('./clock');
const { townOf } = require('./zones');

/**
 * To be raised with whatever an older build would lose by writing the file back as it knows it: that one leaves a newer
 * file alone. An older one is read as it is, and what it does not have yet starts empty.
 */
const STATE_VERSION = 1;
/** What its person can look in from. An egg is hatched in the apps. */
const CLIENTS = ['desktop', 'android', 'terminal'];
const HATCHES_IN = ['desktop', 'android'];
const ROUTES = ['plan', 'api'];
const TREAT_SIZES = ['snack', 'meal', 'feast'];
const TREAT_STATES = ['cooking', 'done', 'failed'];
/** What the hub keeps of its own words and notes. */
const LINES_KEEP = 30;
/** Of its last so many it says none in nearly the same words again. */
const NEAR_KEEP = 8;
const MEMORY_KEEP = 40;
const NEWS_KEEP = 40;
/** Play counts toward its life at most this often per kind (a held-down pet is one pet). */
const PLAY_EVERY_MS = 60_000;
/** Whether [at] is less than [ms] ago. Never (0), or a time still to come after the clock was put back, is not. */
const lately = (at, now, ms) => at > 0 && now >= at && now - at < ms;
/** The same for what was promised not to happen more often: there a time still to come counts, too, however far off it is (setRight sees to those). */
const near = (at, now, ms) => at > 0 && now - at < ms;
/** It goes to bed when its person has been gone for so long. No night is longer than this. */
const TO_BED_MS = 60 * 60_000;
const NIGHT_MS = (24 * 60 - HOURS.evening + HOURS.up) * 60_000;
/** They are away for long: from here on it sleeps by day as well, and after so long it goes on a journey. */
const AWAY_MS = 3 * 24 * 3600_000;
const JOURNEY_MS = 5 * 24 * 3600_000;
/** That they are there is written down this often while they stay. */
const SEEN_EVERY_MS = 5 * 60_000;
/** An egg rests this long before it can hatch: whoever looks in at the same hour the next day finds it ready. */
const EGG_RESTS_MS = 20 * 3600_000;
/** So many works it is told of at most. */
const TOLD_MAX = 12;

/** The longest hush a person can set, and the shortest. */
const HUSH_MAX_MS = 24 * 3600_000;
const HUSH_MIN_MS = 60_000;

/** Clothes, unlocked as the family grows up. */
const WARDROBE = Object.freeze([
  { id: 'bow', unlock: { stage: 'fledgling' } },
  { id: 'scarf', unlock: { stage: 'fledgling' } },
  { id: 'hat', unlock: { stage: 'grown' } },
  { id: 'cap', unlock: { stage: 'grown' } },
  { id: 'spectacles', unlock: { stage: 'elder' } },
  { id: 'cloak', unlock: { stage: 'elder' } },
  { id: 'heirloom', unlock: { generation: 2 } },
  { id: 'circlet', unlock: { generation: 3 } },
]);

const STAGE_ORDER = L.STAGES.map((s) => s.id);

function freshState({ seed = newSeed(), now = Date.now() } = {}) {
  return {
    v: STATE_VERSION,
    seed,
    createdAt: now,
    came: false,
    hatch: null,
    family: [],
    egg: null,
    handover: null,
    touch: { pets: 0, pokes: 0, day: null, petsToday: 0, pokesToday: 0, played: newPlayed(), lastPetAt: 0, lastPokeAt: 0, lastPlayedAt: 0, lastPlay: {} },
    hush: null,
    dressed: null,
    dressedAt: 0,
    rest: { seenAt: 0, abedAt: 0, upAt: 0, joyAt: 0, ahead: 0 },
    trip: null,
    outing: null,
    outings: OUT.newOutings(),
    builds: B.newBuilds(),
    huginn: null,
    told: null,
    rockets: R.newRockets(),
    odd: null,
    weather: null,
    snowman: null,
    doings: DO.none(),
    party: null,
    feasts: newFeasts(),
    settings: { route: 'plan', tz: null, place: null },
    talk: { seq: 0, lines: [], day: null, today: 0, lastAt: 0, lastUnpromptedAt: 0, moments: {} },
    treat: { seq: 0, current: null },
    news: [],
    days: [],
    home: [],
    mind: newMind(),
  };
}

/**
 * What there has been already of what belongs to a special day (calendar.js): how many years were over since they met when
 * they last had a cake for that, and when that was; the longest night on which it last lit the lanterns; and the day of the
 * last fireworks its person watched with it.
 */
const newFeasts = () => ({ cake: 0, cakeAt: 0, lanterns: null, fireworks: null });
/**
 * What its person can play with it at home: throw it the ball, look for it at hide and seek, and pick it up and put it down
 * somewhere. And while it is out on a trip: fly its kite, hold something sweet over the fire, skip stones, and point at where it
 * is to dig for treasure.
 */
const AT_HOME = Object.freeze(['ball', 'hide', 'lift']);
const OUT_THERE = Object.freeze(['kite', 'roast', 'stones', 'treasure']);
const GAMES = Object.freeze([...AT_HOME, ...OUT_THERE]);
/** How often they have done each of these today; how often the best of the stones hopped, and how many of the sweets were golden, and burnt. */
const PLAYED = Object.freeze([...GAMES, 'hops', 'golden', 'burnt']);
const newPlayed = () => Object.fromEntries(PLAYED.map((g) => [g, 0]));
/** What there is to keep of how a [game] went, as a client says it (went): { hops }, { golden: 1 }, { burnt: 1 } or {}. */
const HOPS_MOST = 9;
function wentOf(game, went) {
  if (game === 'stones') return Number.isInteger(went) && went >= 1 && went <= HOPS_MOST ? { hops: went } : {};
  return game === 'roast' && ['golden', 'burnt'].includes(went) ? { [went]: 1 } : {};
}
/**
 * Nothing planned. [askedAt] is when its last idea was answered or let go, [madeAt] when it last made something by itself, and
 * [thought] the last day it thought over. [ahead], here as in its rest: a time a clock took for one still to come (setRight).
 */
const newMind = () => ({ seq: 0, idea: null, askedAt: 0, make: null, madeAt: 0, thought: null, ahead: 0, turns: [] });
/** The ways of one that has none yet: where it likes it best, and what it likes to do best, each since the day it chose that itself. */
const newWays = () => ({ spot: null, pastime: null, since: { spot: null, pastime: null } });

const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
/** No time lies further off than this, so that there is still a date for it, in any zone; and nothing here is counted that far. */
const FURTHEST = 8e15;
const num = (v, d = 0) => (Number.isFinite(v) && Math.abs(v) <= FURTHEST ? v : d);
const count = (v) => Number.isFinite(v) && v >= 0 && v <= FURTHEST;
const words = (v) => typeof v === 'string' && v !== '';
/** Nothing it says or remembers is longer than this, and no name is. */
const LINE_MOST = 200;
const NAME_MAX = 24;
/** Words of at most so many letters. What is longer nobody has written here, and with it in its soul no call could be made any more. */
const upTo = (most) => (v) => words(v) && v.length <= most;
const isWorkId = (v) => typeof v === 'string' && /^w\d{1,9}$/.test(v);
const orNull = (sound) => (v) => v === null || sound(v);

const oneOf = (all) => (v) => typeof v === 'string' && Object.hasOwn(all, v);
const { isDay } = D;
const soundWays = (v) => isObj(v) && orNull(oneOf(MIND.SPOTS))(v.spot) && orNull(oneOf(MIND.PASTIMES))(v.pastime) && isObj(v.since) && ['spot', 'pastime'].every((k) => orNull(isDay)(v.since[k]));
/** What it calls its person, and since which day: null while that is what its parent called them. */
const soundCalls = (v) => isObj(v) && upTo(MIND.CALL_MAX)(v.name) && orNull(isDay)(v.since);
const soundWish = (v) => isObj(v) && KINDS.includes(v.kind) && upTo(MIND.ABOUT_MAX)(v.about);
const soundIdea = (v) => isObj(v) && count(v.seq) && count(v.at) && upTo(MIND.ASKS_MAX)(v.text) && TREAT_SIZES.includes(v.size) && Number.isInteger(v.generation) && count(v.asked);
const soundThing = (v) => isObj(v) && oneOf(MIND.THINGS)(v.thing) && oneOf(MIND.CORNERS)(v.corner) && isDay(v.day) && Number.isInteger(v.generation) && typeof v.placed === 'boolean';
/** An evening on which Huginn came. */
const soundVisit = (v) => isObj(v) && isDay(v.day) && count(v.at) && words(v.on);
/** An evening on which an old one told something, and the days it was about. */
/** What is known of its snowman (skies.js), which stands in one of so many places (garden.js SNOWMEN). */
const SNOWMEN_MANY = 3;
const soundSnowman = (v) => isObj(v) && Number.isInteger(v.by) && isDay(v.on) && count(v.at) && Number.isInteger(v.spot) && v.spot >= 0 && v.spot < SNOWMEN_MANY && orNull(isDay)(v.melts);
const soundTale = (v) => isObj(v) && isDay(v.day) && Number.isInteger(v.by) && Array.isArray(v.of) && v.of.length > 0 && v.of.length <= T.TOLD_MOST && v.of.every(isDay);
const only = (keys, v) => v && Object.fromEntries(keys.map((k) => [k, v[k]]));

/** Whether a part that is not sound has been lost: [there] is something of it, or its copy had something. If not it is only new. */
const isLost = (there, copied, empty) => there !== undefined || (copied !== undefined && !isDeepStrictEqual(copied, empty));

/**
 * A record read part by part, so that one damaged part takes no other with it. A part that
 * is not sound, or not there, is taken from [from], the same record in the copy, if it is
 * sound there; if not it starts empty. One that was lost is told to [lost] by name.
 * @param shape  { part: [sound, empty] }
 */
function readParts(raw, from, shape, lost, label = '') {
  const v = isObj(raw) ? raw : {};
  const other = isObj(from) ? from : {};
  const out = {};
  for (const [k, [sound, empty]] of Object.entries(shape)) {
    if (sound(v[k])) { out[k] = v[k]; continue; }
    const copied = sound(other[k]) ? other[k] : undefined;
    if (isLost(isObj(raw) ? v[k] : raw, copied, empty)) lost.push(label + k);
    out[k] = structuredClone(copied === undefined ? empty : copied);
  }
  return out;
}

/**
 * A list read line by line: when some are damaged, or all of it is, those the copy still has are put back. A line that
 * is sound here stays as it is here: the copy has it as it was a day ago.
 */
function readList(name, v, older, sound, lost, key = (x) => x) {
  const good = Array.isArray(v) ? v.filter(sound) : [];
  if (Array.isArray(v) && good.length === v.length) return good;
  if (isLost(v, older || undefined, [])) lost.push(name);
  const here = new Map(good.map((x) => [key(x), x]));
  const back = structuredClone(older || []).map((x) => { const own = here.get(key(x)); here.delete(key(x)); return own || x; });
  return [...back, ...here.values()];
}

const newStats = () => ({ lines: 0, treats: { snack: 0, meal: 0, feast: 0 }, tokensIn: 0, tokensOut: 0 });
const from0 = (names) => Object.fromEntries(names.map((k) => [k, [count, 0]]));

/**
 * One generation read back from disk. No generation is ever dropped: what is damaged is
 * taken from [from], the same one in the copy beside the file. Without that its genes are
 * grown again from the seed, as they were the first time, and the rest starts empty.
 * @param o.grown  its genes as they grew     o.born  when it hatched, as its parent's record says
 * @param o.full   its book was full, whatever is left of it: its egg waits, or has hatched
 */
function normalMember(raw, generation, { grown, born, full, from, repairs }) {
  const m = isObj(raw) ? raw : {};
  // Its line is its own family's, whatever the copy says of it.
  const { genome, mended } = G.mend(m.genome, from ? { ...from.genome, seed: grown.seed, generation, parentSeed: grown.parentSeed } : grown);
  // It is told its name with every call, so one as long as a book would keep it from saying anything.
  if (!upTo(NAME_MAX)(genome.name)) { genome.name = grown.name; mended.push('its name'); }
  if (mended.length) repairs.push(`generation ${generation}: ${mended.length > 5 ? 'its genes were' : `${mended.join(', ')} ${mended.length > 1 ? 'were' : 'was'}`} grown again`);
  const lost = [];
  const { name, bornAt, bornOn, retiredAt, saying, wrote, heir, calls, book, ways, wish, mind } = readParts(m, full && from ? { ...from, book: null } : from, {
    name: [upTo(NAME_MAX), genome.name], bornAt: [count, born], bornOn: [orNull(isDay), null], retiredAt: [orNull(count), null], saying: [orNull(upTo(LINE_MOST)), null], wrote: [orNull(upTo(MIND.LETTER_MAX)), null],
    heir: [orNull(upTo(NAME_MAX)), null], calls: [orNull(soundCalls), null],
    ways: [soundWays, newWays()], wish: [orNull(soundWish), null], mind: [(v) => Array.isArray(v) && v.every(oneOf(THOUGHTS)), []],
    book: [(b) => isObj(b) && count(b.pages) && b.pages <= L.BOOK_PAGES, { pages: full ? L.BOOK_PAGES : 0 }],
  }, lost);
  const { lines, tokensIn, tokensOut } = readParts(m.stats, from && from.stats, from0(['lines', 'tokensIn', 'tokensOut']), lost, 'stats.');
  const treats = readParts(isObj(m.stats) ? m.stats.treats : null, from && from.stats.treats, from0(TREAT_SIZES), lost, 'treats.');
  const out = {
    generation,
    genome,
    name,
    bornAt,
    bornOn,
    retiredAt,
    book: { pages: book.pages, stage: L.stageAt(book.pages), full: book.pages >= L.BOOK_PAGES },
    learned: readList('learned', m.learned, from && from.learned, upTo(LINE_MOST), lost).slice(-LEARNED_MAX),
    saying,
    wrote,
    heir,
    calls: only(['name', 'since'], calls),
    heard: readList('heard', m.heard, from && from.heard, isWorkId, lost).slice(0, TOLD_MAX),
    memory: readList('memory', m.memory, from && from.memory, upTo(LINE_MOST), lost).slice(-MEMORY_KEEP),
    ways: { spot: ways.spot, pastime: ways.pastime, since: only(['spot', 'pastime'], ways.since) },
    wish: only(['kind', 'about'], wish),
    mind: mind.slice(0, MIND.MIND_MAX),
    stats: { lines, treats, tokensIn, tokensOut },
  };
  if (lost.length) repairs.push(`generation ${generation}: ${lost.join(', ')} ${from ? 'taken from the copy' : 'lost'}`);
  return out;
}

/** Generations that may be missing from both files: more than this is a number that is damaged itself. */
const MISSING_MAX = 8;

/**
 * The records of a family by the generation each one is: never by its place alone, since one
 * that is missing would give every later one its elder's place. The seed in its genes tells
 * (a child's follows from its parent's), then the number it carries, then the one before it.
 */
function byGeneration(family, seed, most, repairs) {
  const seeds = [seed];
  while (seeds.length < most) seeds.push(childSeed(seeds[seeds.length - 1], seeds.length + 1));
  const out = new Map();
  let last = 0;
  for (const m of family) {
    const r = isObj(m) ? m : {};
    const grown = isObj(r.genome) ? seeds.indexOf(r.genome.seed) + 1 : 0;
    if (grown && grown <= last) { repairs.push(`generation ${grown} was there twice`); continue; }
    const said = Number.isInteger(r.generation) && r.generation > last && r.generation <= most ? r.generation : 0;
    last = grown || said || last + 1;
    out.set(last, m);
  }
  return out;
}

/**
 * The seed the family grew from: the state's own, the copy's ([spare]), or the one the genes of its first two
 * generations carry. Which generation a record is, its genes say, and else its place: an earlier one may be missing.
 */
function seedOf(raw, spare = null) {
  const genes = (Array.isArray(raw.family) ? raw.family : []).map((m) => (isObj(m) && isObj(m.genome) ? m.genome : {}));
  const of = (generation, name) => genes.filter((g, i) => (Number.isInteger(g.generation) ? g.generation : i + 1) === generation).map((g) => g[name]);
  // With no one of the first two left, the eldest there is: a family that begins later is better than none.
  return [raw.seed, spare && spare.seed, ...of(1, 'seed'), ...of(2, 'parentSeed'), ...genes.map((g) => g.seed)].find(isSeed) || null;
}

/**
 * Why a state read back from disk cannot be used at all, or null when it can.
 * `leave`: it is not damaged, only not ours to touch, so the file must stay as it is.
 * @returns {null | { why: string, leave: boolean }}
 */
function refusal(raw) {
  if (!isObj(raw)) return { why: 'does not hold a buddy', leave: false };
  if (Number.isFinite(raw.v) && raw.v > STATE_VERSION) return { why: 'was written by a newer huginn', leave: true };
  if (!Number.isInteger(raw.v) || raw.v < 1) return { why: 'is of no version this huginn knows', leave: false };
  if (!seedOf(raw)) return { why: 'has lost its seed', leave: false };
  // No family is only right before the first hatch, and then the state says both.
  const generations = Array.isArray(raw.family) ? raw.family.length : null;
  if (!generations && !(generations === 0 && raw.hatch === null)) return { why: 'has lost its family', leave: false };
  return null;
}

/**
 * A state read back from disk, made whole. Never throws, and never loses a
 * generation. A state that refusal() names starts over, so the hub asks that first.
 * A treat that was being made is left as it is, for endTreat().
 * @param o.repairs  a list that is told, in words, what had to be mended
 * @param o.spare    an earlier state of the same family, for what this one has lost
 */
function normalize(raw, { now = Date.now(), seed, repairs = [], spare = null } = {}) {
  if (refusal(raw)) return freshState({ seed: seed || newSeed(), now });
  const s = freshState({ seed: seedOf(raw, spare), now });
  if (raw.seed !== s.seed) repairs.push(`its seed was taken from ${spare && spare.seed === s.seed ? 'the copy' : 'its genes'}`);
  const from = spare && spare.seed === s.seed ? spare : null;
  s.createdAt = num(raw.createdAt, from ? from.createdAt : now);
  const lost = [];
  // To a file that does not say so it is still to come.
  s.came = readParts(raw, from, { came: [(v) => typeof v === 'boolean', false] }, lost).came;
  // A family only grows, so whoever is missing here is still one of it.
  const kept = from ? from.family.length : 0;
  const records = byGeneration(raw.family, s.seed, Math.max(raw.family.length + MISSING_MAX, kept), repairs);
  const newest = Math.max(0, ...records.keys());
  const last = Math.max(newest, kept);
  for (let g = 1; g <= last; g++) {
    const there = (from && from.family[g - 1]) || null;
    const before = s.family[g - 2];
    const grown = before ? childOf(before) : G.genomeFromSeed(s.seed);
    // A child hatches as its parent retires.
    const said = before ? before.retiredAt : isObj(raw.hatch) && raw.hatch.at;
    // Whoever has a child laid its egg, and only a full book lays one.
    const how = { grown, born: count(said) ? said : now, full: g < last || (g === newest && isObj(raw.egg)), from: there, repairs };
    if (records.has(g)) s.family.push(normalMember(records.get(g), g, how));
    else {
      s.family.push(there ? structuredClone(there) : normalMember(null, g, { ...how, repairs: [] }));
      repairs.push(`generation ${g} was missing, and is ${there ? 'taken from the copy' : 'grown again'}`);
    }
  }
  s.family.forEach((m, i) => {
    const next = s.family[i + 1];
    if (!next) m.retiredAt = null;
    else if (m.retiredAt === null) m.retiredAt = next.bornAt;
  });
  const alive = s.family[s.family.length - 1];
  // The egg, the touches and the clothes are the living one's, so they come from the file that has it: a
  // stop just after a hatch can leave this one a generation behind its copy, still with the egg it hatched from.
  const own = !alive || records.has(alive.generation) ? raw : from;
  if (alive) {
    if (isObj(raw.hatch) && HATCHES_IN.includes(raw.hatch.client)) {
      const day = [raw.hatch.day, from && from.hatch && from.hatch.day].find(isDay);
      s.hatch = { at: num(raw.hatch.at, s.family[0].bornAt), client: raw.hatch.client, ...(day && { day }) };
    } else { s.hatch = (from && from.hatch) || { at: s.family[0].bornAt, client: 'desktop' }; repairs.push('where it hatched was not known'); }
    // Only a full book lays one. When that was is not known of one that was lost: it has rested long enough.
    const egg = isObj(own.egg) ? own.egg : {};
    if (alive.book.full) s.egg = { laidAt: num(egg.laidAt, now - EGG_RESTS_MS), told: (Array.isArray(egg.told) ? egg.told : []).filter(soundTold).map(({ id, at }) => ({ id, at })).slice(0, TOLD_MAX) };
    if (alive.book.full !== isObj(own.egg)) repairs.push(alive.book.full ? 'its egg was missing' : 'it had an egg before its time');
    // Nobody hands over twice: what is not known of it has been seen.
    if (own.handover === alive.generation - 1 && alive.generation > 1) s.handover = own.handover;
  }
  s.touch = readParts(own.touch, from && from.touch, {
    pets: [count, 0], pokes: [count, 0], day: [orNull(words), null], petsToday: [count, 0], pokesToday: [count, 0], lastPetAt: [count, 0], lastPokeAt: [count, 0], lastPlayedAt: [count, 0],
    // A file from before there were as many of them has none of the others.
    played: [(v) => isObj(v) && AT_HOME.every((g) => count(v[g])) && PLAYED.every((g) => v[g] === undefined || count(v[g])), newPlayed()],
    lastPlay: [(v) => isObj(v) && Object.entries(v).every(([k, at]) => k in L.PLAY_PAGES && count(at)), {}],
  }, lost, 'touch.');
  s.touch.played = Object.fromEntries(PLAYED.map((g) => [g, s.touch.played[g] || 0]));
  s.dressed = readParts(own, from, { dressed: [orNull((v) => WARDROBE.some((w) => w.id === v)), null] }, lost).dressed;
  s.dressedAt = readParts(own, from, from0(['dressedAt']), lost).dressedAt;
  s.feasts = readParts(raw.feasts, from && from.feasts, { cake: [count, 0], cakeAt: [count, 0], lanterns: [orNull(isDay), null], fireworks: [orNull(isDay), null] }, lost, 'feasts.');
  s.hush = readParts(raw, from, { hush: [orNull((v) => isObj(v) && count(v.until) && count(v.setAt)), null] }, lost).hush;
  s.rest = readParts(raw.rest, from && from.rest, from0(['seenAt', 'abedAt', 'upAt', 'joyAt', 'ahead']), lost, 'rest.');
  // The clock was behind in the last run, and is not any more: this is when they were there.
  if (s.rest.ahead && s.rest.ahead <= now) { s.rest.seenAt = Math.max(s.rest.seenAt, s.rest.ahead); s.rest.ahead = 0; }
  // Not known is not long ago: it would sleep all day for that, set out on a journey, and tell its person that they had been away.
  if (s.hatch && !s.rest.seenAt) s.rest.seenAt = now;
  if (alive) s.trip = only(['at', 'work'], readParts(own, from, { trip: [orNull(soundTrip), null] }, lost).trip);
  if (alive) s.outing = only(OUTING_KEYS, readParts(own, from, { outing: [orNull(soundOuting), null] }, lost).outing);
  // An older file does not say whether it has stood there with its bundle for a day.
  if (s.outing) s.outing.ready ??= null;
  s.outings = normalOutings(raw.outings, from && from.outings, lost);
  if (s.outing) s.outings.seq = Math.max(s.outings.seq, s.outing.seq);
  s.builds = normalBuilds(raw.builds, from && from.builds, lost);
  s.huginn = only(['day', 'at', 'on'], readParts(raw, from, { huginn: [orNull(soundVisit), null] }, lost).huginn);
  s.told = only(['day', 'by', 'of'], readParts(raw, from, { told: [orNull(soundTale), null] }, lost).told);
  s.odd = readParts(raw, from, { odd: [orNull(isDay), null] }, lost).odd;
  s.weather = only(['of', 'at', 'is', 'ices', 'since', 'rained', 'dry'], readParts(raw, from, { weather: [orNull(SK.isKept), null] }, lost).weather);
  const { snowman } = readParts(raw, from, { snowman: [orNull(soundSnowman), null] }, lost);
  s.snowman = snowman && { ...only(['by', 'on', 'at', 'spot', 'melts'], snowman), rests: count(snowman.rests) ? snowman.rests : null };
  s.doings = normalDoings(raw.doings, from && from.doings, lost);
  s.rockets = readParts(raw.rockets, from && from.rockets, { day: [orNull(isDay), null], long: [orNull(isDay), null], lit: [orNull(isDay), null], why: [orNull((v) => ['project', 'day'].includes(v)), null], many: [count, 0], asked: [count, 0], heard: [(v) => Array.isArray(v) && v.length <= R.HEARD && v.every(count), []] }, lost, 'rockets.');
  if (alive) s.party = only(['from', 'to', 'at', 'seen'], readParts(own, from, { party: [orNull(soundParty), null] }, lost).party);
  for (const k of ['route', 'tz', 'place']) {
    const said = isObj(raw.settings) ? raw.settings[k] : raw.settings;
    let patched = patchSettings(s, { [k]: said });
    if (patched.error) {
      if (isLost(said, from ? from.settings[k] : undefined, s.settings[k])) lost.push(k);
      patched = from ? patchSettings(s, { [k]: from.settings[k] }) : {};
    }
    if (patched.state) s.settings = patched.state.settings;
  }
  const talk = readParts(raw.talk, from && from.talk, {
    seq: [count, 0], day: [orNull(words), null], today: [count, 0], lastAt: [count, 0], lastUnpromptedAt: [count, 0],
    moments: [(v) => isObj(v) && Object.values(v).every((x) => typeof x === 'string'), {}],
  }, lost, 'talk.');
  const lines = readList('talk.lines', isObj(raw.talk) ? raw.talk.lines : null, from && from.talk.lines, (l) => isObj(l) && upTo(LINE_MOST)(l.text) && Number.isInteger(l.seq) && Number.isInteger(l.generation), lost, (l) => l.seq)
    .map((l) => ({ seq: l.seq, at: num(l.at), text: l.text, why: words(l.why) ? l.why : 'said', generation: l.generation }))
    .slice(-LINES_KEEP);
  // Never lower than a line that is there: a client knows a new line by its number.
  s.talk = { seq: Math.max(talk.seq, ...lines.map((l) => l.seq)), lines, day: talk.day, today: talk.today, lastAt: talk.lastAt, lastUnpromptedAt: talk.lastUnpromptedAt, moments: talk.moments };
  let treat = readParts(raw.treat, from && from.treat, {
    seq: [count, 0], current: [orNull(soundTreat), null],
  }, lost, 'treat.');
  // What it makes by itself is in the copy before it is begun: a power cut can take the last save back, and what came of that is there.
  if (from && from.treat.current && from.treat.current.own && from.treat.seq > treat.seq) treat = from.treat;
  const c = treat.current && normalTreat(treat.current);
  s.treat = { seq: Math.max(treat.seq, c ? c.seq : 0), current: c };
  // What is not known of any more is not news: the copy has much there that has been seen since.
  const told = Array.isArray(raw.news) ? raw.news : [];
  const news = told.filter((n) => isObj(n) && isWorkId(n.id) && typeof n.carried === 'boolean');
  if (raw.news !== undefined && (raw.news !== told || news.length !== told.length)) repairs.push('some of its news is left out');
  s.news = news.map(({ id, carried, trip }) => ({ id, carried, ...(trip === true && { trip }) })).slice(-NEWS_KEEP);
  s.days = D.kept(readList('days', raw.days, from && from.days, D.sound, lost, (d) => d.day)
    .map(D.clean).sort((a, b) => (a.day < b.day ? -1 : 1)).filter((d, i, all) => !i || d.day !== all[i - 1].day));
  s.home = readList('home', raw.home, from && from.home, soundThing, lost, (h) => h.thing).map((h) => only(['thing', 'corner', 'day', 'generation', 'placed'], h))
    .filter((h, i, all) => all.findIndex((x) => x.thing === h.thing || x.corner === h.corner) === i);
  const mind = readParts(own.mind, from && from.mind, {
    seq: [count, 0], idea: [orNull(soundIdea), null], askedAt: [count, 0], make: [orNull(count), null], madeAt: [count, 0], thought: [orNull(isDay), null], ahead: [count, 0],
  }, lost, 'mind.');
  s.mind = { ...mind, seq: Math.max(mind.seq, mind.idea ? mind.idea.seq : 0), idea: only(['seq', 'at', 'text', 'size', 'generation', 'asked'], mind.idea) };
  // A call that it makes only so often was made when either file knows of it: a power cut can take the last save back.
  if (from) {
    s.mind.madeAt = Math.max(mind.madeAt, from.mind.madeAt);
    s.mind.ahead = Math.max(mind.ahead, from.mind.ahead);
    if (from.mind.thought && !(mind.thought >= from.mind.thought)) s.mind.thought = from.mind.thought;
  }
  // The same for those of a day: whatever either of them knows of.
  const turns = [own.mind, from && from.mind].flatMap((m) => (isObj(m) && Array.isArray(m.turns) ? m.turns.filter(soundTurn) : []));
  s.mind.turns = AGAIN.lastOf(turns.filter((x, i) => turns.findIndex((y) => y.at === x.at) === i), now).map((x) => only(['at', 'day', 'by', 'why', 'does', 'spot', 'house'], x));
  if (s.mind.ahead && s.mind.ahead <= now) { s.mind.madeAt = Math.max(s.mind.madeAt, s.mind.ahead); s.mind.ahead = 0; }
  if (!alive || (s.mind.idea && s.mind.idea.generation !== alive.generation)) s.mind.idea = null;
  if (lost.length) repairs.push(`${lost.join(', ')} ${from ? 'taken from the copy' : 'lost'}`);
  return s;
}

const soundTurn = (v) => isObj(v) && count(v.at) && isDay(v.day) && isNumber(v.by) && AGAIN.isReason(v.why) && orNull(AGAIN.isDoing)(v.does) && orNull(oneOf(MIND.SPOTS))(v.spot) && orNull(oneOf(ROOMS))(v.house);
const soundTrip = (v) => isObj(v) && count(v.at) && isWorkId(v.work);
const isNumber = (v) => Number.isInteger(v) && v > 0 && count(v);
const isFinds = (v) => Array.isArray(v) && v.every(OUT.isFind);
const OUTING_KEYS = ['seq', 'to', 'phase', 'at', 'ready', 'day', 'from', 'why', 'finds', 'foundOn', 'made', 'story'];
const soundOuting = (v) => isObj(v) && isNumber(v.seq) && OUT.isLand(v.to) && OUT.PHASES.includes(v.phase) && count(v.at) && (isDay(v.day) || (v.day === null && v.phase === 'packed')) && Number.isInteger(v.from) && v.from >= 0 && v.from < 24 * 60
  && (v.ready === undefined || orNull(isDay)(v.ready)) && orNull(upTo(OUT.WHY_MAX))(v.why) && isFinds(v.finds) && orNull(isDay)(v.foundOn) && orNull(isWorkId)(v.made) && orNull(upTo(OUT.STORY_MAX))(v.story);
const soundKeepsake = (v) => isObj(v) && isNumber(v.n) && OUT.isFind(v.find) && OUT.isLand(v.to) && isDay(v.day) && Number.isInteger(v.spot) && v.spot >= 0 && v.spot < OUT.SHOWN_MOST && Number.isInteger(v.generation) && typeof v.placed === 'boolean';
const soundStory = (v) => isObj(v) && isNumber(v.seq) && OUT.isLand(v.to) && isDay(v.day) && Number.isInteger(v.generation) && upTo(OUT.STORY_MAX)(v.text);
/** What is left of its trips, each part and each shelf by itself. */
function normalOutings(raw, from, lost) {
  const { seq, last, story } = readParts(raw, from, { seq: [count, 0], last: [orNull((v) => isObj(v) && OUT.isLand(v.to) && isDay(v.day)), null], story: [orNull(soundStory), null] }, lost, 'outings.');
  const shelves = readParts(isObj(raw) ? raw.shelves : undefined, from && from.shelves, Object.fromEntries(Object.keys(OUT.LANDS).map((to) => [to, [isFinds, []]])), lost, 'outings.shelves.');
  // Two in one place, or with one number, cannot be: the later of them is.
  const finds = readList('outings.finds', isObj(raw) ? raw.finds : undefined, from && from.finds, soundKeepsake, lost, (x) => x.n).map((x) => only(['n', 'find', 'to', 'day', 'spot', 'generation', 'placed'], x))
    .filter((x, i, all) => all.findLastIndex((y) => y.n === x.n || y.spot === x.spot) === i);
  return {
    seq: Math.max(seq, story ? story.seq : 0, ...finds.map((x) => x.n)), last: only(['to', 'day'], last), shelves: Object.fromEntries(Object.entries(shelves).map(([to, all]) => [to, all.slice(-OUT.SHELF_MOST)])),
    finds, story: only(['seq', 'to', 'day', 'generation', 'text'], story),
  };
}
/** What it gets up to by itself, each of what takes days by itself, and each line of what it has done and of what lies there. */
function normalDoings(raw, from, lost) {
  const is = isObj(raw) ? raw : {};
  const lines = (v) => (isObj(v) ? Object.entries(v) : v === undefined ? v : null);
  const tally = (k) => Object.fromEntries(readList(`doings.${k}`, lines(is[k]), from && lines(from[k]), DO.isCounted, lost, ([what]) => what));
  return {
    ...readParts(raw, from, DO.PARTS, lost, 'doings.'), big: readParts(is.big, from && from.big, DO.LARGE, lost, 'doings.big.'), last: tally('last'), often: tally('often'),
    left: readList('doings.left', is.left, from && from.left, DO.isLeft, lost, ({ what }) => what).slice(-DO.LEFT_MOST),
  };
}
const soundBuild = (steps) => (v) => isObj(v) && isNumber(v.by) && isDay(v.on) && isNumber(v.step) && v.step <= steps;
const soundCrop = (v) => isObj(v) && isDay(v.day) && B.isKinds(v.kinds) && oneOf(B.CROPS)(v.season) && Number.isInteger(v.grown) && v.grown >= 0 && v.grown <= B.RIPE;
const soundBasket = (v) => isObj(v) && B.isKinds(v.kinds) && isDay(v.until);
const soundDid = (v) => isObj(v) && isDay(v.day) && orNull(B.isKinds)(v.kinds) && B.isDid(v.what, v.kinds);
/** What it has built at home, each part by itself: whatever has become of what grew there, the bed is still a bed. */
function normalBuilds(raw, from, lost) {
  const { patch, lookout, day, begun } = readParts(raw, from, {
    patch: [orNull(soundBuild(2)), null], lookout: [orNull(soundBuild(B.STEPS.length)), null], day: [orNull(isDay), null], begun: [orNull(isDay), null],
  }, lost, 'builds.');
  // A file from before it was kept who has done the last step of it says nothing of that: then it was whoever began it.
  const whole = ({ whole: w, by, step }, steps) => (step < steps ? null : isNumber(w) ? w : by);
  const { crop, basket } = patch ? readParts(patch, from && from.patch, { crop: [orNull(soundCrop), null], basket: [orNull(soundBasket), null] }, lost, 'builds.patch.') : {};
  return {
    // Nothing grows where there are no boards yet, and what is in the basket is not in the ground.
    patch: patch && { ...only(['by', 'on', 'step'], patch), whole: whole(patch, 2), crop: patch.step < 2 ? null : only(['day', 'kinds', 'season', 'grown'], crop), basket: patch.step < 2 || crop ? null : only(['kinds', 'until'], basket) },
    lookout: lookout && { ...only(['by', 'on', 'step'], lookout), whole: whole(lookout, B.STEPS.length) }, day, begun,
    did: readList('builds.did', isObj(raw) ? raw.did : undefined, from && from.did, soundDid, lost, (x) => `${x.day} ${x.what}`).map((x) => only(['day', 'what', 'kinds'], x)).slice(-B.DID_MOST),
  };
}
const soundParty = (v) => isObj(v) && ['from', 'to'].every((k) => STAGE_ORDER.includes(v[k])) && count(v.at) && count(v.seen);
const soundTold = (v) => isObj(v) && isWorkId(v.id) && count(v.at);

/**
 * The end of a treat that was being made when the daemon stopped: done if its work had been saved, and not coming
 * back if not. Once, on the state that goes on: a copy that had it too would count it a second time.
 * @param o.works  what the family has made
 */
function endTreat(s, { works = [], now = Date.now() } = {}) {
  const c = s.treat.current;
  if (!c || c.state !== 'cooking') return countedBy(works, s);
  const work = works.find((w) => w.startedAt === c.at);
  return countedBy(works, finishTreat(s, c.seq, work ? { work, generation: work.generation } : { error: 'the server restarted' }, now));
}

/** Nobody has had fewer treats than the garden has works of theirs: a stop can lose the state that counted the last one. */
function countedBy(works, s) {
  for (const { stats: { treats }, generation } of s.family) {
    for (const size of TREAT_SIZES) treats[size] = Math.max(treats[size], works.filter((w) => w.generation === generation && w.size === size && !w.own).length);
  }
  return s;
}

function soundTreat(c) {
  return isObj(c) && count(c.seq) && count(c.at) && Number.isInteger(c.generation) && TREAT_SIZES.includes(c.size) && TREAT_STATES.includes(c.state)
    && (c.state !== 'done' || (isObj(c.work) && ['id', 'kind', 'title', 'building'].every((k) => words(c.work[k]))));
}

/** The treat it is having, or had last: only the fields this file writes. */
function normalTreat(c) {
  const out = { seq: c.seq, size: c.size, state: c.state, at: c.at, generation: c.generation };
  if (count(c.doneAt)) out.doneAt = c.doneAt;
  if (typeof c.error === 'string') out.error = c.error;
  if (c.own === true) out.own = true;
  if (c.trip === true) out.trip = true;
  if (OUT.isLand(c.out)) out.out = c.out;
  if (words(c.idea)) out.idea = c.idea;
  if (isObj(c.work)) out.work = Object.fromEntries(['id', 'kind', 'title', 'building'].filter((k) => typeof c.work[k] === 'string').map((k) => [k, c.work[k]]));
  return out;
}

/** The genes of [parent]'s child, with the name that one gives it, if it has. */
function childOf(parent) {
  const genome = G.childGenome(parent.genome);
  return parent.heir ? { ...genome, name: parent.heir } : genome;
}

/** The living buddy, or null before the first hatch. */
function living(state) {
  const m = state.family[state.family.length - 1];
  return m && m.retiredAt === null ? m : null;
}

function newMember(genome, { now, day, saying = null }) {
  return {
    generation: genome.generation,
    genome,
    name: genome.name,
    bornAt: now,
    bornOn: day,
    retiredAt: null,
    book: L.newBook(),
    learned: [],
    saying,
    wrote: null,
    heir: null,
    calls: null,
    heard: [],
    memory: [],
    ways: newWays(),
    wish: null,
    mind: [],
    stats: newStats(),
  };
}

/** The day on which [m] hatched, one of the family of [state]: what was noted there and then, whatever clock they live by now. */
const bornOn = (state, m, serverZone = null) => m.bornOn || dayKey(m.bornAt, offsetMinutes(state, m.bornAt, serverZone));

/**
 * That day noted for whoever hatched before it was, by the clock they live by now: from then on it stays. The first one hatched on the day
 * its family and its person met.
 */
function noteDays(state, serverZone = null) {
  if (!state.hatch || (state.hatch.day && state.family.every((m, i) => (i ? m.bornOn : m.bornOn === state.hatch.day)))) return state;
  const s = structuredClone(state);
  const [first] = s.family;
  s.hatch.day ||= dayKey(s.hatch.at, offsetMinutes(s, s.hatch.at, serverZone));
  first.bornOn = s.hatch.day;
  for (const m of s.family) m.bornOn = bornOn(s, m, serverZone);
  return s;
}

/**
 * The first hatch, or the waiting egg hatching.
 * @param o.tz    the zone of the client it hatches on, for a server whose own is nowhere; kept if there is none yet
 * @param o.told  the works its egg has been told of, in that order
 * @param o.brought  what its parent has made on the trip it is on, if it is on one, and [story] what it has to tell of that when it has thought of nothing
 * @returns {{ state, events: string[] } | { error: string }}
 */
function hatch(state, { client, now = Date.now(), tz, told = [], brought = null, story = null, serverZone = null } = {}) {
  if (!HATCHES_IN.includes(client)) return { error: 'client must be desktop or android' };
  if (state.hatch && !state.egg) return { error: 'already hatched' };
  if (state.hatch && !hatches(state, now)) return { error: 'the egg is still resting' };
  const s = structuredClone(state);
  if (!s.settings.tz) s.settings.tz = zoneOf(tz);
  // It is at home for that, with all it has with it, and so it is its parent's trip still.
  if (OUT.isOut(s.outing)) arrive(s, dayKey(now, offsetMinutes(s, now, serverZone)), brought, story);
  s.outing = null;
  // Its child knows nothing of that: the story is in its diary.
  if (s.outings.story) { writeDown(s, s.outings.story, s.outings.story.day); s.outings.story = null; }
  // Whatever the hour is: somebody is there with it.
  s.rest = { seenAt: now, abedAt: 0, upAt: 0, joyAt: 0, ahead: 0 };
  s.trip = null;
  s.party = null;
  // The day it is for them there and then, wherever they are in the years after that.
  const day = dayKey(now, offsetMinutes(s, now, serverZone));
  if (!s.hatch) {
    const m = newMember(G.genomeFromSeed(s.seed), { now, day });
    m.memory.push(PERSON.hatched);
    s.family = [m];
    s.hatch = { at: now, client, day };
    s.egg = null;
    return { state: s, events: ['hatched'] };
  }
  const parent = s.family[s.family.length - 1];
  const genome = childOf(parent);
  const saying = familySaying(parent.learned, genome.seed);
  parent.retiredAt = now;
  const child = newMember(genome, { now, day, saying });
  child.heard = told.map((w) => w.id);
  // As far back as it can remember.
  for (const w of told) child.memory.push(cleanLine(`In my egg ${parent.name} told me of ${w.title}, a ${w.kind} by ${w.maker}.`, 160));
  child.memory.push(`I hatched from ${parent.name}'s egg. ${parent.name} sits up in the oak now.`);
  if (saying) child.memory.push(`${parent.name} used to say: ${saying}`);
  if (parent.wrote) child.memory.push(`A letter from ${parent.name} lay beside me in the egg. I know it by heart.`);
  if (parent.heir) child.memory.push(`${parent.name} gave me my name.`);
  // It has seen that every day, and does the same until it knows what it likes itself.
  const { spot, pastime } = parent.ways;
  Object.assign(child.ways, { spot, pastime });
  if (spot || pastime) child.memory.push(`${parent.name} was always ${[spot && MIND.SPOTS[spot], pastime && MIND.PASTIMES[pastime]].filter(Boolean).join(', ')}. I do the same.`);
  if (parent.calls) {
    child.calls = { name: parent.calls.name, since: null };
    child.memory.push(`${parent.name} called my person ${parent.calls.name}. I call them that, too.`);
  }
  s.family.push(child);
  s.egg = null;
  // How often it was thought today counts for both of them.
  s.mind = { ...newMind(), seq: s.mind.seq, madeAt: s.mind.madeAt, thought: s.mind.thought, turns: s.mind.turns };
  s.handover = parent.generation;
  s.dressed = null;
  s.dressedAt = 0;
  // The pets its parent had today were its parent's.
  Object.assign(s.touch, { petsToday: 0, pokesToday: 0, played: newPlayed(), lastPetAt: 0, lastPokeAt: 0, lastPlayedAt: 0, lastPlay: {} });
  return { state: s, events: ['hatched', `generation:${genome.generation}`] };
}

/**
 * Write raw pages into the living buddy's life book (lifebook.write); a book that
 * fills lays the egg.
 * @returns {{ state, events: string[] }}
 */
function writeLife(state, rawPages, now = Date.now()) {
  const m = living(state);
  if (!m || !(rawPages > 0)) return { state, events: [] };
  const r = L.write(m.book, rawPages);
  if (!r.events.length && r.book.pages === m.book.pages) return { state, events: [] };
  const s = structuredClone(state);
  const lm = living(s);
  lm.book = r.book;
  const events = r.events.slice();
  if (r.events.includes('full') && !s.egg) { s.egg = { laidAt: now, told: [] }; events.push('egg'); }
  // Whoever has not seen it grow the last time sees all of it at once.
  if (lm.book.stage !== m.book.stage) s.party = { from: s.party && !s.party.seen ? s.party.from : m.book.stage, to: lm.book.stage, at: now, seen: 0 };
  return { state: s, events };
}

/** The party there is because it has grown: until its person has seen that, and then for the rest of that day. Or null. */
function partyNow({ party }, now = Date.now(), offset = 0) {
  return party && (!party.seen || dayKey(party.seen, offset) === dayKey(now, offset)) ? party : null;
}

/** Its person has been at the party for its growing [to] that. Said again, or of one before the last, that changes nothing. */
function partied(state, to, now = Date.now()) {
  if (!state.party || state.party.seen || state.party.to !== to) return state;
  return note({ ...structuredClone(state), party: { ...state.party, seen: now } }, 'I have grown, and there was a party for that in the garden. My person was there.');
}

const ofYears = (n) => `${n} year${n === 1 ? '' : 's'}`;
/** They have had the cake there was because it is so many [years] since they met. Said again that changes nothing. */
function hadCake(state, years, now = Date.now()) {
  if (state.feasts.cake === years) return state;
  return note({ ...state, feasts: { ...state.feasts, cake: years, cakeAt: now } }, `It is ${ofYears(years)} since my family and my person met. There was a cake in the garden for that, and my person was there.`);
}
/** It has lit the lanterns on the longest night, the one that began on [day]. */
function litLanterns(state, day) {
  if (state.feasts.lanterns === day) return state;
  return note({ ...state, feasts: { ...state.feasts, lanterns: day } }, 'It was the longest night of the year. I lit the lanterns in the garden, one after the other, and my person watched.');
}
/** Its person has watched the fireworks of [day] with it. */
function sawFireworks(state, day) {
  if (state.feasts.fireworks === day) return state;
  return note({ ...state, feasts: { ...state.feasts, fireworks: day } }, 'There were fireworks over the garden. My person and I watched them.');
}

/** Whether there is an egg that can hatch now. The first one of all has rested long enough. */
const hatches = (state, now = Date.now()) => !state.hatch || (!!state.egg && !lately(state.egg.laidAt, now, EGG_RESTS_MS));
/** The egg that lies there as a client is told of it: since when, and from when on it can hatch. */
const eggView = ({ egg: { laidAt } }) => ({ laidAt, hatchesAt: laidAt + EGG_RESTS_MS });

/** Whether the raven is still to bring the very first egg, as far as anybody has seen. Nobody brings the later ones. */
const comes = (state) => !state.hatch && !state.came;
/** Its person has seen it come. */
const came = (state) => (comes(state) ? { ...state, came: true } : state);

/** The living one has told its egg of [work], and both of them remember it. */
function tellEgg(state, work, now = Date.now()) {
  if (!state.egg || state.egg.told.length >= TOLD_MAX || state.egg.told.some((x) => x.id === work.id)) return state;
  const s = structuredClone(state);
  s.egg.told.push({ id: work.id, at: now });
  return note(s, `I told my egg of ${work.title}, a ${work.kind}${work.generation === living(s).generation ? ' I made' : ` by ${work.maker}`}.`);
}

/** The elder [generation] has been seen climbing the tree and is at home there. Said again, that changes nothing. */
function climbed(state, generation) {
  if (state.handover !== generation) return state;
  const s = { ...structuredClone(state), handover: null };
  const { name } = s.family.find((m) => m.generation === generation);
  return note(s, `${name} took me to the foot of the family's tree, hugged me, and climbed up to its nest. I danced it goodbye.`);
}

/** What it says to itself of a day of which it has written nothing. Of those that are like most it says nothing either. */
const DAY_WORDS = Object.freeze({ special: 'was a day to remember. A purple flower grew for it.', stormy: 'was a stormy day. A red flower grew for it.', busy: 'was a busy day. A yellow flower grew for it.' });
const WEEKDAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];

/** So many of its last days it has in mind. */
const DAYS_TOLD = 3;

/**
 * [counts] (days.js COUNTS) of the day [day]. Those before it are over with that.
 * @param bed  (day, taken) => where the flower of a day stands, or null when there is no place left
 */
function countDay(state, day, counts, bed, special = () => false) {
  const days = D.put(state.days, day, counts, { bed: (taken) => bed(day, taken), special });
  return days === state.days ? state : { ...state, days };
}

/** The days there have been by [now], as many as are kept: what a clock that was wrong has left for later is not told of. */
const daysBy = (state, now, offset = 0) => D.upTo(state.days.slice(-D.KEEP), dayKey(now, offset));
/** What is written on the days before them is in a file of its own: they go. */
const leaveDays = (state) => ({ ...state, days: state.days.slice(-D.KEEP) });

/**
 * What it wrote in its diary on the last days of the living one, or what they were like, for its memory. What its parent
 * wrote on the day it hatched is not its own.
 *
 * ⚠ NEVER NOTED THERE. There is one every day, and after some weeks its memory would be nothing but those.
 * @param o.before  no later ones than the day before this     o.many  so many of them
 */
function lastDays(state, now, offset, { before = null, many = DAYS_TOLD } = {}) {
  const m = living(state);
  const born = m.bornOn || dayKey(m.bornAt, offset);
  return daysBy(state, now, offset).filter((d) => d.kind !== null && d.day >= born && (!before || d.day < before)).slice(-many).flatMap((d) => {
    const on = WEEKDAYS[new Date(`${d.day}T00:00:00Z`).getUTCDay()];
    return d.line && d.by === m.generation ? [`On ${on} I wrote in my diary: ${d.line}`] : DAY_WORDS[d.kind] ? [`${on} ${DAY_WORDS[d.kind]}`] : [];
  });
}

/** The generation a call was made for: the living one, unless its egg hatched while the call was out. */
const memberOf = (s, generation) => (generation === null ? living(s) : s.family.find((m) => m.generation === generation) || null);

/**
 * A finished model call of its own: its tokens age it (not its thinking). A call that
 * outlived its buddy is counted as that one's, and ages nobody.
 */
function lived(state, usage, now = Date.now(), generation = null) {
  if (!usage) return { state, events: [] };
  const mine = memberOf(state, generation) === living(state);
  const out = mine ? writeLife(state, L.turnPages(usage), now) : { state, events: [] };
  const s = out.state === state ? structuredClone(state) : out.state;
  const m = memberOf(s, generation);
  if (m) {
    m.stats.tokensIn += num(usage.inputTokens);
    m.stats.tokensOut += num(usage.outputTokens);
  }
  return { state: s, events: out.events };
}

/**
 * Pet, poke, a game, a visit or dressing up: a little life, at most once a minute per kind.
 * @param o.game  which of the GAMES      o.went  how that went, as the client says it (wentOf)
 * @returns {{ state, events: string[] } | { error: string }}
 */
function play(state, kind, now = Date.now(), utcOffsetMinutes = 0, { game = null, went = null } = {}) {
  if (!(kind in L.PLAY_PAGES)) return { error: 'unknown play' };
  if (kind === 'game' && !GAMES.includes(game)) return { error: `game is one of ${GAMES.join(', ')}` };
  if (!living(state)) return { error: 'not hatched' };
  const s = structuredClone(state);
  const day = dayKey(now, utcOffsetMinutes);
  if (s.touch.day !== day) Object.assign(s.touch, { day, petsToday: 0, pokesToday: 0, played: newPlayed() });
  if (kind === 'pet') { s.touch.pets++; s.touch.petsToday++; s.touch.lastPetAt = now; }
  if (kind === 'poke') { s.touch.pokes++; s.touch.pokesToday++; s.touch.lastPokeAt = now; }
  if (kind === 'game') {
    const { played } = s.touch;
    const { hops = 0, golden = 0, burnt = 0 } = wentOf(game, went);
    Object.assign(played, { [game]: played[game] + 1, hops: Math.max(played.hops, hops), golden: played.golden + golden, burnt: played.burnt + burnt });
    s.touch.lastPlayedAt = now;
  }
  if (lately(s.touch.lastPlay[kind], now, PLAY_EVERY_MS)) return { state: s, events: [] };
  s.touch.lastPlay[kind] = now;
  return writeLife(s, L.PLAY_PAGES[kind], now);
}

/** A local calendar day for the daily counts, from the hub's clock offset. */
function dayKey(now, utcOffsetMinutes = 0) {
  return new Date(now + utcOffsetMinutes * 60_000).toISOString().slice(0, 10);
}

/**
 * Something it said. `prompted` lines (answers to a poke) count neither toward the
 * gap between the lines it starts itself nor toward how many of those it has in a day.
 *
 * Its memory is of what it has lived. What it has said stands in the talk alone (linesOf): on a day of many pokes there
 * would be nothing else left in there.
 */
function addLine(state, { text, why = 'said', prompted = false, now = Date.now(), utcOffsetMinutes = 0 }) {
  const clean = cleanLine(text, 160);
  if (!clean || !living(state)) return state;
  const s = structuredClone(state);
  const day = dayKey(now, utcOffsetMinutes);
  if (s.talk.day !== day) { s.talk.day = day; s.talk.today = 0; }
  s.talk.seq++;
  s.talk.lastAt = now;
  if (!prompted) { s.talk.today++; s.talk.lastUnpromptedAt = now; }
  const m = living(s);
  s.talk.lines.push({ seq: s.talk.seq, at: now, text: clean, why, generation: m.generation });
  s.talk.lines = s.talk.lines.slice(-LINES_KEEP);
  m.stats.lines++;
  return s;
}

/** A note in its own memory that it did not say aloud (what it made, say). */
function note(state, text, generation = null) {
  const clean = cleanLine(text, 160);
  if (!clean || !memberOf(state, generation)) return state;
  const s = structuredClone(state);
  const m = memberOf(s, generation);
  m.memory.push(clean);
  m.memory = m.memory.slice(-MEMORY_KEEP);
  return s;
}

/** A moment it has spoken about: the same key is never spoken about twice. */
function markMoment(state, name, key) {
  const s = structuredClone(state);
  s.talk.moments[name] = String(key);
  delete s.talk.moments[triesAt(name)];
  return s;
}

/** Where it says how often a moment has been tried for, beside those that have been spoken about: "<key> <times>". */
const triesAt = (name) => `${name}?`;
/** How often it has tried to find words for the moment [name] of this [key]. */
function triesOf(state, name, key) {
  const said = state.talk.moments[triesAt(name)];
  const cut = typeof said === 'string' ? said.lastIndexOf(' ') : -1;
  return cut > 0 && said.slice(0, cut) === String(key) ? Number(said.slice(cut + 1)) || 0 : 0;
}
/** It has tried so [many] times. */
function tried(state, name, key, many) {
  const s = structuredClone(state);
  if (many > 0) s.talk.moments[triesAt(name)] = `${key} ${many}`; else delete s.talk.moments[triesAt(name)];
  return s;
}

/** A moment that lasted is over: the next one of its kind is news again. */
function forgetMoment(state, name) {
  if (!(name in state.talk.moments)) return state;
  const s = structuredClone(state);
  delete s.talk.moments[name];
  return s;
}

/** What is open to it when it thinks [day] over (mind.js factsOf): each of these now and then, and one thing at a time. */
function mayDecide(state, day, now = Date.now()) {
  const { idea, askedAt, make, madeAt } = state.mind;
  const last = state.home.at(-1);
  // On a trip it makes that by itself, and what it finds has a place there.
  const here = !state.outing;
  return {
    home: here && (!last || (last.placed && MIND.gone(last.day, day, MIND.HOME_DAYS))),
    ask: !idea && make === null && !near(askedAt, now, MIND.ASKS_DAYS * 24 * 3600_000),
    make: here && !idea && make === null && !near(madeAt, now, MIND.MAKES_EVERY_MS),
    letter: living(state).book.stage === 'elder' && !living(state).wrote,
    name: living(state).book.stage === 'elder' && !living(state).heir,
  };
}

/**
 * It has thought [day] over, and these [thoughts] (mind.js readThoughts) came of that. Null: none so far, and it is not
 * asked for that day again.
 */
function think(state, day, thoughts, now = Date.now()) {
  const at = state.days.findIndex((d) => d.day === day);
  if (at < 0 || !living(state)) return state;
  const s = structuredClone(state);
  s.mind.thought = day;
  s.days[at].line = (thoughts && thoughts.diary) || '';
  if (!thoughts) return s;
  const m = living(s);
  if (thoughts.diary) s.days[at].by = m.generation;
  const { mind, wish, home, idea, make, calls = null, letter, name = null, go = null, goesHome = false, story = null } = thoughts;
  m.mind = mind;
  if (wish) m.wish = wish;
  for (const what of ['spot', 'pastime']) if (thoughts[what]) { m.ways[what] = thoughts[what]; m.ways.since[what] = day; }
  if (idea) s.mind.idea = { seq: ++s.mind.seq, at: now, ...idea, generation: m.generation, asked: 0 };
  if (make) s.mind.make = now;
  const lines = [];
  if (calls) {
    if (!m.calls || m.calls.name !== calls) lines.push(`I have found a name for my person: ${calls}. That is what I call them now.`);
    m.calls = { name: calls, since: day };
  }
  if (letter && !m.wrote) { m.wrote = letter; lines.push('I wrote a letter to the child that comes after me. It is for that one alone, until it has hatched.'); }
  if (name && !m.heir) { m.heir = name; lines.push(`I have a name for that child: ${name}.`); }
  if (home) {
    s.home.push({ ...home, day, generation: m.generation, placed: false });
    lines.push(`I found ${MIND.THINGS[home.thing]} and brought it home. Its place is ${MIND.CORNERS[home.corner]}.`);
  }
  if (go && !s.outing) s.days[at].goes = { to: go.to, why: go.why };
  const on = go ? packs(s, go) : goesHome ? turnsBack(s, story) : s;
  return lines.reduce((st, line) => note(st, line), on);
}

/** It could not be asked for [day] after all: that is still to be done. */
function unthink(state, day) {
  if (state.mind.thought !== day) return state;
  const days = state.days.map((d) => { if (d.day !== day || d.line !== '') return d; const { line, ...open } = d; return open; });
  return { ...state, days, mind: { ...state.mind, thought: null } };
}

/** It thinks again at [at], on [day], because of [why] (again.js): that counts from now on, whatever comes of it. */
function turns(state, { at, day, why }) {
  const m = living(state);
  return m ? { ...state, mind: { ...state.mind, turns: [...state.mind.turns, { at, day, by: m.generation, why, does: null, spot: null, house: null }].slice(-AGAIN.KEPT) } } : state;
}
/** That is what has come of it: { does, spot, house }. */
const turned = (state, at, { does, spot, house }) => ({ ...state, mind: { ...state.mind, turns: state.mind.turns.map((x) => (x.at === at ? { ...x, does, spot, house } : x)) } });
/** Nothing went out after all: it can think again when something comes in between. */
const unturned = (state, at) => ({ ...state, mind: { ...state.mind, turns: state.mind.turns.filter((x) => x.at !== at) } });

/** Its idea has been put to its person. */
function askedIdea(state, now = Date.now()) {
  return state.mind.idea ? { ...state, mind: { ...state.mind, idea: { ...state.mind.idea, asked: now } } } : state;
}

/** That is over: its person has said [go] or not now (false), or nothing for a long while (null). */
function endIdea(state, go, now = Date.now()) {
  const { idea } = state.mind;
  if (!idea) return state;
  const s = { ...state, mind: { ...state.mind, idea: null, askedAt: now } };
  return note(s, `I asked my person: ${idea.text} ${go ? 'They said go on.' : go === false ? 'They said not now.' : 'They did not say.'}`);
}

/** What it planned and did not come to for days is let go. A clock that is behind for a while takes nothing from it. */
function letGo(state, now = Date.now()) {
  const { idea, make } = state.mind;
  let s = state;
  if (idea && now - (idea.asked || idea.at) >= MIND.IDEA_LASTS_MS) s = idea.asked ? endIdea(s, null, now) : { ...s, mind: { ...s.mind, idea: null } };
  if (make !== null && now - make >= MIND.IDEA_LASTS_MS) s = { ...s, mind: { ...s.mind, make: null } };
  return s;
}

/** What it has brought home has been seen put in its place. Said again, that changes nothing. */
function placed(state, thing) {
  const at = state.home.findIndex((h) => h.thing === thing);
  return at < 0 || state.home[at].placed ? state : { ...state, home: state.home.with(at, { ...state.home[at], placed: true }) };
}

// ---- what it builds at home (builds.js) ----------------------------------------------------------------------------------

/** The same state with those [builds], or this one when nothing about them is another. */
const withBuilds = (state, builds) => (builds === state.builds ? state : { ...state, builds });
/** What grows in its bed has come as far as the day [today] says. */
const grows = (state, today) => withBuilds(state, B.growsOn(state.builds, today));
/** It is at what there is to be done on that day. */
const begins = (state, today) => withBuilds(state, B.beginsOn(state.builds, today));
/** That has been done: [what] it was, in this [season]. */
const builds = (state, what, today, season) => withBuilds(state, B.doneOn(state.builds, what, { today, season, seed: state.seed, by: living(state).generation }));
/** It has looked at the stars from up there in the evening of [day], or at what falls from between them (builds.js DID). */
const looksUp = (state, day, what = 'stars') => withBuilds(state, B.remembers(state.builds, day, { what }));
/** Somebody has seen Huginn come in the evening of [day], and sit down [on] something (garden.js perchOf). There it stays. */
const huginnCame = (state, { day, on }, now = Date.now()) => (state.huginn && state.huginn.day === day ? state : { ...state, huginn: { day, at: now, on } });
/** Its person has heard what an old one had to tell on the evening of [day]: [tale] is from together.js taleOf. */
const heardTale = (state, day, tale) => ({ ...state, told: T.toldOn(state.told, day, tale) });
/** It has done that on [day], because of the weather, and remembers it. */
const did = (state, day, what) => withBuilds(state, B.remembers(state.builds, day, { what }));
/** What is kept of the weather in its town (skies.js heard). */
const hearsWeather = (state, weather) => ({ ...state, weather });
/** It begins with a snowman at [now], on [today] and in the place [spot]. */
const buildsSnowman = (state, today, spot, now = Date.now()) => ({ ...state, snowman: { by: living(state).generation, on: today, at: now, spot, melts: null, rests: null } });
/** Snow lies, and its snowman stands. It goes on with one that is not done yet only while it [isAtIt]. */
function keepsSnowman(state, isAtIt, now = Date.now()) {
  const snowman = SK.keepsSnowman(state.snowman, isAtIt, now);
  return snowman === state.snowman ? state : { ...state, snowman };
}
/** No snow lies any more on [today], or nothing is left of its snowman. */
function snowGoes(state, today, now = Date.now()) {
  const { snowman } = state;
  if (!snowman) return state;
  // A day still to come is of a clock that was ahead.
  if (snowman.melts === null || OUT.apart(today, snowman.melts) > 0) return { ...state, snowman: { ...snowman, melts: today } };
  return SK.isGone(snowman, today, now) ? { ...state, snowman: null } : state;
}
/** It has lit its rockets on the evening of [today], for what was [due] (rockets.js dueOn). */
const litRockets = (state, due, today) => ({ ...state, rockets: R.litOn(state.rockets, due, today) });
/** The projects that were over at these [times] have been counted. */
const heardOfProjects = (state, times) => ({ ...state, rockets: R.heardOf(state.rockets, times) });
/** What it gets up to by itself, and what lies there of that (doings.js). */
const getsUpTo = (state, doings) => (doings === state.doings ? state : { ...state, doings });
/** No day of all that, of its rockets, of its snowman, of what it gets up to and of what it has thought of since is one still to come on [today], where that is certain. */
function daysRight(state, today, now = Date.now()) {
  const right = { builds: B.rightOn(state.builds, today), rockets: R.rightOn(state.rockets, today, now), snowman: SK.rightOn(state.snowman, today, now), doings: DO.rightOn(state.doings, today, now), mind: { ...state.mind, turns: AGAIN.rightOn(state.mind.turns, today, now) } };
  return Object.keys(right).every((k) => isDeepStrictEqual(right[k], state[k])) ? state : { ...state, ...right };
}

// ---- its trips (outing.js) -----------------------------------------------------------------------------------------------

/** It goes [to] one of the lands as soon as it is day, and [why]: its bundle is packed. What it wanted to make at home it makes there. */
function packs(state, { to, why = null }) {
  if (state.outing || !OUT.isLand(to)) return state;
  const seq = state.outings.seq + 1;
  return { ...state, mind: { ...state.mind, make: null }, outing: { seq, to, phase: 'packed', at: 0, ready: null, day: null, from: 0, why, finds: [], foundOn: null, made: null, story: null }, outings: { ...state.outings, seq } };
}
/** It stays at home after all. */
const unpacks = (state) => (state.outing && !OUT.isOut(state.outing) ? { ...state, outing: null } : state);
/** It stands there with its bundle since [at], on the day [day], ready to go or to come home, for somebody to see that. 0: it is dark, or it sleeps, and it waits for the day. The first of those days is kept. */
const readySince = (state, at, day = null) => (state.outing && state.outing.phase !== 'there' && state.outing.at !== at ? { ...state, outing: { ...state.outing, at, ready: state.outing.ready || day } } : state);

/**
 * It has gone, on the day [day], [minute] minutes after midnight. Said again, or of another trip than the one it has packed for, that changes nothing, and nor
 * does it before it was ready. What it had still to do at home is done with that: whoever is by the sea carries nothing to a house.
 */
function leaves(state, seq, day, minute, now = Date.now()) {
  const { outing } = state;
  if (!outing || outing.seq !== seq || outing.phase !== 'packed' || !outing.at) return state;
  const s = structuredClone(state);
  Object.assign(s.outing, { phase: 'there', at: now, ready: null, day, from: minute });
  for (const n of s.news) { n.carried = true; delete n.trip; }
  for (const h of [...s.home, ...s.outings.finds]) h.placed = true;
  return note(s, `I packed my bundle and went to ${OUT.LANDS[outing.to].to}, on foot.`);
}

/** It has found this on the day [day]: that goes on the shelf there, and once a day is enough. */
function findsThere(state, day, find) {
  const { outing } = state;
  if (!outing || outing.phase !== 'there' || outing.foundOn === day || !OUT.isFind(find)) return state;
  const s = structuredClone(state);
  Object.assign(s.outing, { finds: [...outing.finds, find].slice(-OUT.SHELF_MOST), foundOn: day });
  const { shelves } = s.outings;
  shelves[outing.to] = [...shelves[outing.to], find].slice(-OUT.SHELF_MOST);
  return s;
}

/** It goes home as soon as it is day, with this [story] to tell there, if it has one. */
const turnsBack = (state, story = null) => (state.outing && state.outing.phase === 'there' ? { ...state, outing: { ...state.outing, phase: 'back', at: 0, ready: null, story } } : state);

/** What its person has not heard, or has heard now, is in its diary from then on: with the day [day], or the last one before that. */
function writeDown(s, { text }, day) {
  const at = s.days.findLastIndex((d) => d.day <= day);
  if (at >= 0) s.days[at] = { ...s.days[at], story: text };
}

/** It is home on the day [day], with what it brings: [s] is changed. [work] is what it has made there, if that is there still, and [plain] what it tells when it has thought of nothing itself. */
function arrive(s, day, work = null, plain = null) {
  const { seq, to, finds, made, story } = s.outing;
  const { there, shelter } = OUT.LANDS[to];
  const m = living(s);
  const { outings } = s;
  const days = OUT.daysOf(s.outing, day);
  const find = OUT.keepsakeOf(finds, outings.finds);
  if (find) {
    const { left, spot } = OUT.placeFor(outings.finds);
    outings.finds = [...left, { n: seq, find, to, day, spot, generation: m.generation, placed: false }];
    const shelf = outings.shelves[to];
    outings.shelves[to] = shelf.filter((_, i) => i !== shelf.lastIndexOf(find));
  }
  if (outings.story) writeDown(s, outings.story, outings.story.day);
  outings.story = { seq, to, day, generation: m.generation, text: story || plain || OUT.plainStory(s.seed, s.outing, days) };
  outings.last = { to, day };
  if (work) s.news = [...s.news.filter((n) => n.id !== made), { id: made, carried: false }].slice(-NEWS_KEEP);
  const brings = [find && OUT.FINDS[find], work && `a ${work.kind} called ${work.title}`].filter(Boolean).join(' and ');
  m.memory.push(cleanLine(`I was ${there} for ${OUT.howLong(days)}${days ? `, and slept in my ${shelter}` : ''}. I walked home${brings ? ` with ${brings}` : ''}.`, 160));
  m.memory = m.memory.slice(-MEMORY_KEEP);
  s.outing = null;
  return s;
}
/** The same for a trip that is over: of another one, or while it stays there still, that changes nothing. */
function comesHome(state, seq, day, work = null, plain = null) {
  const { outing } = state;
  return outing && outing.seq === seq && outing.phase === 'back' && outing.at ? arrive(structuredClone(state), day, work, plain) : state;
}

/** What it brought from its trip number [n] has been seen put in its place. Said again, that changes nothing. */
function stands(state, n) {
  const { finds } = state.outings;
  const at = finds.findIndex((x) => x.n === n);
  return at < 0 || finds[at].placed ? state : { ...state, outings: { ...state.outings, finds: finds.with(at, { ...finds[at], placed: true }) } };
}

/** Its person has heard the story of its trip number [seq], on the day [day]. Said again, or of one before the last, that changes nothing. */
function heardStory(state, seq, day) {
  const { story } = state.outings;
  if (!story || story.seq !== seq) return state;
  const s = structuredClone(state);
  writeDown(s, story, day);
  s.outings.story = null;
  return note(s, `I told ${s.family.length > 1 ? 'the old ones under the tree' : 'my person'} how it was ${OUT.LANDS[story.to].there}${s.family.length > 1 ? ', and my person listened' : ''}.`);
}

/** Something it learned about its life, kept in the soul's Learned part. */
function learn(state, line) {
  const m = living(state);
  if (!m) return state;
  const s = structuredClone(state);
  const lm = living(s);
  lm.learned = appendLearned(lm.learned, line);
  return s;
}

/**
 * @param o { minutes } quiet for that long, { until } quiet until then, or { off: true }
 * @returns {{ state } | { error }}
 */
function setHush(state, o = {}, now = Date.now()) {
  const s = structuredClone(state);
  if (o.off === true) { s.hush = null; return { state: s }; }
  let until = null;
  if (Number.isFinite(o.minutes)) until = Math.round(now + o.minutes * 60_000);
  else if (Number.isFinite(o.until)) until = Math.round(o.until);
  if (until === null) return { error: 'hush takes minutes, until, or off' };
  if (until - now < HUSH_MIN_MS || until - now > HUSH_MAX_MS) return { error: 'a hush lasts between a minute and a day' };
  s.hush = { until, setAt: now };
  return { state: s };
}

function hushed(state, now = Date.now()) {
  // No hush is longer than a day, so one that ends hours after that is from before the clock was put back.
  return !!(state.hush && state.hush.until > now && state.hush.until - now <= HUSH_MAX_MS + 3600_000);
}

/** The clothes the family has unlocked so far. */
function wardrobe(state) {
  let furthest = -1;
  for (const m of state.family) furthest = Math.max(furthest, STAGE_ORDER.indexOf(m.book.stage));
  const generation = state.family.length;
  return WARDROBE.filter((w) => (w.unlock.stage ? STAGE_ORDER.indexOf(w.unlock.stage) <= furthest : true)
    && (w.unlock.generation ? generation >= w.unlock.generation : true)).map((w) => w.id);
}

function dress(state, outfit, now = Date.now()) {
  if (!living(state)) return { error: 'not hatched' };
  if (outfit !== null && !wardrobe(state).includes(outfit)) return { error: 'not unlocked' };
  const s = structuredClone(state);
  s.dressed = outfit;
  s.dressedAt = now;
  return { state: s };
}

function zoneOf(tz) {
  if (typeof tz !== 'string' || !tz || tz.length > 64) return null;
  try { return new Intl.DateTimeFormat('en-US', { timeZone: tz }).resolvedOptions().timeZone; } catch { return null; }
}

/** How long the name of a place can be, and of what that is in. */
const PLACE_CHARS = 80;
const plain = (v) => (typeof v === 'string' ? v.normalize('NFC').replace(/[\p{Cc}\p{Cf}\s]+/gu, ' ').trim() : '');
const named = (v) => typeof v === 'string' && v.length <= PLACE_CHARS && plain(v) !== '';
/** A place somebody can set for the garden: its name, the area and the country that is in, or null, where it is, in degrees, and its zone. Null if it is none. */
function placeFrom(v) {
  if (!isObj(v) || !named(v.name) || ![v.area ?? null, v.country ?? null].every((x) => x === null || named(x))) return null;
  const { name, area = null, country = null, north, east } = v;
  const tz = zoneOf(v.tz);
  if (!tz || !Number.isFinite(north) || Math.abs(north) > 90 || !Number.isFinite(east) || Math.abs(east) > 180) return null;
  // To a hundredth of a degree: that is a part of a town, and no house in it.
  const [n, e] = [north, east].map((x) => Math.round(x * 100) / 100 + 0);
  return { name: plain(name), area: area && plain(area), country: country && plain(country), north: n, east: e, tz };
}

/**
 * @param patch { route, tz, place } (any of them). `place`: as placeFrom has it, or null for where the server is
 * @returns {{ state } | { error }}
 */
function patchSettings(state, patch) {
  if (!isObj(patch)) return { error: 'settings must be an object' };
  const next = { ...state.settings };
  if ('route' in patch) {
    if (!ROUTES.includes(patch.route)) return { error: 'route is plan or api' };
    next.route = patch.route;
  }
  if ('tz' in patch) {
    next.tz = zoneOf(patch.tz);
    if (patch.tz !== null && !next.tz) return { error: 'tz is a time zone name, such as Europe/London' };
  }
  if ('place' in patch) {
    next.place = placeFrom(patch.place);
    if (patch.place !== null && !next.place) return { error: 'place is {name, area, country, north, east, tz}, as the list of places has it, or null' };
  }
  const s = structuredClone(state);
  s.settings = next;
  // What is kept of the weather is of where the town is: it goes with that, and not with another name for it.
  const where = (place) => place && [place.north, place.east];
  if (!isDeepStrictEqual(where(next.place), where(state.settings.place))) s.weather = null;
  return { state: s };
}

/** How long its person has been gone at [now]. Somebody was there when it hatched. */
const goneFor = (state, now = Date.now()) => (state.hatch ? Math.max(0, now - Math.max(state.rest.seenAt, state.hatch.at)) : 0);

/** The times it goes by for days are only written anew when they are wrong by so much. */
const WRONG_FROM_MS = 10 * 60_000;

/**
 * When its person was last there, and when it last made something by itself or was answered to an idea, as it is known
 * now: a clock that was wrong for a while has written something else. [today], once that is certain: no trip began after that, and
 * none is over since then, but for the one day it can be later where its person has just come from.
 */
function setRight(state, { seenAt, madeAt, askedAt, today = null }) {
  const { rest, mind } = state;
  const wrong = (was, is) => Math.abs(was - is) >= WRONG_FROM_MS;
  // What is taken for a time still to come may be right, and this clock behind: that is known at the next start (normalize).
  const ahead = (was, is, kept) => (was > is ? Math.max(was, kept) : kept);
  let s = state;
  if (wrong(rest.seenAt, seenAt)) s = { ...s, rest: { ...rest, seenAt, ahead: ahead(rest.seenAt, seenAt, rest.ahead) } };
  if (wrong(mind.madeAt, madeAt) || wrong(mind.askedAt, askedAt)) s = { ...s, mind: { ...mind, madeAt, askedAt, ahead: wrong(mind.madeAt, madeAt) ? ahead(mind.madeAt, madeAt, mind.ahead) : mind.ahead } };
  const toCome = (it) => !!today && !!it && !!it.day && OUT.apart(today, it.day) > 1;
  if (toCome(s.outing)) s = { ...s, outing: { ...s.outing, day: today } };
  if (toCome(s.outings.last)) s = { ...s, outings: { ...s.outings, last: { ...s.outings.last, day: today } } };
  return s;
}

/**
 * Whether it is in its bed at [now]. It goes there an hour after its person has gone, in the evening at the earliest and
 * however late it is, and not again once it has got up in the morning. There it sleeps until they come (comesBy), or
 * until so late in the morning that it gets up by itself. While they are away for long it sleeps on.
 * @param gone  ms since they were last there
 * @param up    it waits up for fireworks (clock.js waitsUp)
 */
function inBed(state, now, offset, gone = goneFor(state, now), up = false) {
  if (gone >= AWAY_MS) return true;
  if (up) return false;
  const { abedAt, upAt } = state.rest;
  const minute = minuteOf(now, offset);
  if (minute >= HOURS.up && minute < HOURS.evening) return false;
  if (lately(abedAt, now, NIGHT_MS)) return true;
  if (minute >= HOURS.morning && minute < HOURS.up && lately(upAt, now, (minute - HOURS.morning + 1) * 60_000)) return false;
  return gone >= TO_BED_MS;
}

/**
 * Its person is there at [now]. In its bed it sleeps on for whoever only looks in at night: it gets up for them in the
 * morning, and once they [stay]. When they are back after a long time it gets up whatever the hour is, and is home from
 * its journey.
 * @param o.gone  ms since they were last there before that
 * @param o.card  the postcard it brings, if it is on one (state.trip) and that is there still
 * @param o.up    it waits up for fireworks
 */
function comesBy(state, now, offset, { stay = false, gone = goneFor(state, now), card = null, up = false } = {}) {
  const { rest, trip } = state;
  const abed = inBed(state, now, offset, gone, up);
  const minute = minuteOf(now, offset);
  const back = gone >= AWAY_MS;
  const rises = abed && (back || stay || (minute >= HOURS.morning && minute < HOURS.up));
  const abedAt = !abed || rises ? 0 : lately(rest.abedAt, now, NIGHT_MS) ? rest.abedAt : now;
  if (abedAt === rest.abedAt && !rises && !trip && lately(rest.seenAt, now, SEEN_EVERY_MS)) return state;
  const s = { ...state, rest: { ...rest, seenAt: now, abedAt, upAt: rises ? now : rest.upAt, joyAt: back ? now : rest.joyAt }, trip: null };
  if (trip && card) {
    s.news = [...s.news.filter((n) => n.id !== card.id), { id: card.id, carried: false, trip: true }].slice(-NEWS_KEEP);
    return note(s, `My person was away for so long that I went on a journey. I came home when they were back, with a postcard called ${card.title}.`);
  }
  return back ? note(s, `My person was away for ${Math.floor(gone / (24 * 3600_000))} days, and I slept. When they were back I jumped for joy.`) : s;
}

/** Whether it was in its bed this evening and has got up again: out there it is night all the same. */
function upAgain(state, now, offset) {
  const minute = minuteOf(now, offset);
  return minute >= HOURS.evening && lately(state.rest.upAt, now, (minute - HOURS.evening + 1) * 60_000);
}

/** Its night, with nobody there: it goes to bed, and gets up by itself. */
function nightGoesOn(state, now, offset, gone = goneFor(state, now), up = false) {
  const { rest } = state;
  const abed = inBed(state, now, offset, gone, up);
  if (abed === lately(rest.abedAt, now, NIGHT_MS) && (abed || !rest.abedAt)) return state;
  return { ...state, rest: abed ? { ...rest, abedAt: now } : { ...rest, abedAt: 0, upAt: now } };
}

/** Whether it makes its small thing of the week on its trip now: it has been there for a night, and has made nothing by itself for a week. */
const mayMakeThere = (state, day, now = Date.now()) => !!state.outing && state.outing.phase === 'there' && !state.outing.made && OUT.daysOf(state.outing, day) >= 1 && !near(state.mind.madeAt, now, MIND.MAKES_EVERY_MS);

/** Whether it could go on a journey: it is no hatchling, is not out by itself already, has no egg to stay with, and has made nothing by itself for a week. */
const mayTravel = (state, now = Date.now()) => !state.trip && !state.outing && !state.egg && living(state).book.stage !== 'hatchling' && !near(state.mind.madeAt, now, MIND.MAKES_EVERY_MS);

/** The zone its garden is in: that of the place its person has set, else the server's own. Where that is nowhere, as with UTC, the one a client gave. */
function zoneBy({ settings: { place, tz } }, serverZone = null) {
  if (place) return place.tz;
  return (townOf(serverZone) ? serverZone : tz) || serverZone;
}
/** The half of the world that is in. */
const hemisphereOf = (state, serverZone = null) => (state.settings.place ? (state.settings.place.north < 0 ? 'south' : 'north') : halfOf(zoneBy(state, serverZone)));

/** The offset from UTC now, in minutes, where its garden is (or 0). */
const offsetMinutes = (state, now = Date.now(), serverZone = null) => offsetIn(zoneBy(state, serverZone), now);
/**
 * The same where its person is, as a client has said it: that can be far from the garden, and at night there no phone rings. Where
 * nobody has said it, or that is nowhere, as with UTC, it is as in the garden.
 */
const theirOffset = (state, now = Date.now(), serverZone = null) => (townOf(state.settings.tz) ? offsetIn(state.settings.tz, now) : offsetMinutes(state, now, serverZone));

function offsetIn(tz, now) {
  if (!tz) return 0;
  const key = `${tz} ${Math.floor(now / QUARTER)}`;
  if (!offsets.has(key)) {
    if (offsets.size >= OFFSETS_KEEP) offsets.clear();
    offsets.set(key, offsetOf(tz, now));
  }
  return offsets.get(key);
}

/** Clocks are only ever set on a quarter of an hour, and to look that up takes a while: a garden asks for it a dozen times. */
const QUARTER = 15 * 60_000;
const OFFSETS_KEEP = 200;
const offsets = new Map();
function offsetOf(tz, now) {
  try {
    const parts = new Intl.DateTimeFormat('en-US', {
      timeZone: tz, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: 'numeric', second: 'numeric',
    }).formatToParts(new Date(now));
    const get = (t) => Number(parts.find((p) => p.type === t).value);
    const asUtc = Date.UTC(get('year'), get('month') - 1, get('day'), get('hour'), get('minute'), get('second'));
    return Math.round((asUtc - Math.floor(now / 1000) * 1000) / 60_000);
  } catch { return 0; }
}

/**
 * A treat begins.
 * @param o.own   nobody has given it: it makes something small by itself
 * @param o.idea  its person has said go on to this idea of its own
 * @param o.trip  it goes on a journey for that, while its person is away for long
 * @param o.out   the land it is in on a trip of its own, and makes that there
 * @returns {{ state, treat } | { error }}
 */
function startTreat(state, size, now = Date.now(), { own = false, idea = null, trip = false, out = null } = {}) {
  if (!TREAT_SIZES.includes(size)) return { error: 'size is snack, meal or feast' };
  if (!living(state)) return { error: 'not hatched' };
  if (state.treat.current && state.treat.current.state === 'cooking') return { error: 'a treat is already being made' };
  const s = structuredClone(state);
  s.treat.seq++;
  s.treat.current = { seq: s.treat.seq, size, state: 'cooking', at: now, generation: living(s).generation, ...(own && { own }), ...(idea && { idea }), ...(trip && { trip }), ...(out && { out }) };
  if (own) Object.assign(s.mind, { make: null, madeAt: now });
  return { state: s, treat: s.treat.current };
}

/** Whether there is something small it wants to make by itself, and it is time for that: once a week at most. */
const wantsToMake = (state, now = Date.now()) => state.mind.make !== null && !near(state.mind.madeAt, now, MIND.MAKES_EVERY_MS);

/** What it was about to make by itself, [treat], was not begun after all: that is as it was [before], and it still wants to. Its child has not planned that. */
function unstart(state, treat, before) {
  if (!state.treat.current || state.treat.current.seq !== treat.seq) return state;
  const { make, madeAt } = before.mind;
  return { ...state, treat: { ...state.treat, current: before.treat.current }, mind: { ...state.mind, make: living(state).generation === treat.generation ? make : null, madeAt } };
}

/** The treat the living buddy is having, or had last. What its parent made is in the garden, under its parent's name. */
function treatOf(state) {
  const m = living(state);
  const c = state.treat.current;
  return m && c && c.generation === m.generation ? c : null;
}

/** What a client is told of that. Of what it makes on a journey, or on a trip, nothing before it is home with it, or when nothing came of it. */
function treatView(state) {
  const { generation, idea, out, ...c } = treatOf(state) || {};
  const away = (c.trip && state.trip) || (out && OUT.isOut(state.outing));
  return c.seq && !away && !((c.trip || out) && c.state !== 'done') ? c : null;
}

/**
 * The treat [seq] ended: done with its work's summary, or failed with a short reason. It counts as its maker's, who
 * remembers it. What it has made on a journey nobody sees before it is home with that (comesBy).
 * @param o.gone  ms since its person was last there, where that is known by more than the clock
 */
function finishTreat(state, seq, { work = null, error = null, generation = null, gone = null } = {}, now = Date.now()) {
  const c = state.treat.current;
  if (!c || c.seq !== seq || c.state !== 'cooking') return state;
  const s = structuredClone(state);
  s.treat.current = work
    ? { ...c, state: 'done', doneAt: now, work: { id: work.id, kind: work.kind, title: work.title, building: work.building } }
    : { ...c, state: 'failed', doneAt: now, error: cleanLine(error || 'it could not make anything', 80) };
  // They may be back meanwhile, and it does not leave an egg alone.
  if (work && c.trip && !s.egg && (gone ?? goneFor(state, now)) >= AWAY_MS) { s.trip = { at: now, work: work.id }; return s; }
  const away = OUT.isOut(s.outing);
  if (work && c.out && away && !s.outing.made) {
    s.outing.made = work.id;
    return note(s, `I made a ${work.kind} called ${work.title} ${OUT.LANDS[s.outing.to].there}. I bring it home with me.`);
  }
  // Who is not at home sends what somebody has asked for: a flag is up for it at once.
  if (work) s.news = [...s.news.filter((n) => n.id !== work.id), { id: work.id, carried: away }].slice(-NEWS_KEEP);
  const m = work ? memberOf(s, generation) : null;
  if (!m) return s;
  if (!c.own) m.stats.treats[c.size]++;
  // That was what it wanted to make, or something else came of it.
  if (m.wish && (c.idea || m.wish.kind === work.kind)) m.wish = null;
  return note(s, `I made a ${work.kind} called ${work.title}${c.own ? ', without being asked' : ''}. It is in the ${String(work.building).replace('-', ' ')}.`, m.generation);
}

/**
 * What became of the new [work]: it has been 'carried' to its house, where a flag is up for it from then on, or its
 * person has 'seen' it there, which it remembers, and it is no news any more. Said once more, and of what is no news,
 * that changes nothing.
 */
function noteNews(state, { id, title, kind, generation }, what) {
  const it = state.news.find((n) => n.id === id);
  if (!it || (what === 'carried' && it.carried)) return state;
  const s = structuredClone(state);
  if (what === 'carried') { s.news.find((n) => n.id === id).carried = true; return s; }
  s.news = s.news.filter((n) => n.id !== id);
  return note(s, `My person came to look at ${title}, the ${kind} I made.`, generation);
}

/** The looks a client draws from: never the soul. */
function looksOf(m) {
  const parts = {};
  for (const slot of G.SLOTS) {
    const p = m.genome.parts[slot];
    if (p) parts[slot] = { id: p.id, tier: p.tier };
  }
  return { parts, rarity: G.rarityOf(m.genome), shimmer: !!m.genome.shimmer };
}

/** What the living buddy itself has said: its parent's words are its parent's. */
function linesOf(state) {
  const m = living(state);
  return m ? state.talk.lines.filter((l) => l.generation === m.generation) : [];
}

/** What is left of a line that is said in another way: its letters. A short one, "Hm?", may come as often as it likes. */
const lettersOf = (text) => text.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
const wordsOf = (text) => new Set(text.toLowerCase().replace(/['’]/g, '').match(/[\p{L}\p{N}]+/gu) || []);
/** Two lines are the same to whoever hears them if more than two thirds of all their words are in both. */
function nearly(a, b) {
  const [x, y] = [wordsOf(a), wordsOf(b)];
  const both = [...x].filter((w) => y.has(w)).length;
  return both * 3 > (x.size + y.size - both) * 2;
}
const saidAlready = (state, text) => lettersOf(text).length > 12
  && linesOf(state).some((l, n, all) => lettersOf(l.text) === lettersOf(text) || n >= all.length - NEAR_KEEP && nearly(l.text, text));

/**
 * A line as a client is shown it. One that is [over] (moments.js isOver) has no words any more: clients show the last one for some minutes, and none
 * without words. It is there all the same, as a client knows a new one by its number.
 */
const lineView = (l, over) => ({ seq: l.seq, at: l.at, text: over && over(l) ? '' : l.text });

/**
 * What a client is shown.
 * @param ctx { mood (mood.moodOf), now, over (a line => whether that is over), hums (works.beginning), planEnabled, apiEnabled, warnings, serverZone }
 */
function view(state, ctx = {}) {
  const now = ctx.now || Date.now();
  const m = living(state);
  const out = {
    family: familyId(state.seed),
    hatched: !!state.hatch,
    canHatch: hatches(state, now),
    comes: comes(state) ? { seq: 1 } : null,
    egg: state.egg && eggView(state),
    buddy: null,
    hush: hushed(state, now) ? { until: state.hush.until } : null,
    lines: linesOf(state).slice(-5).map((l) => lineView(l, ctx.over)),
    treat: treatView(state),
    // An idea is told once it has been asked.
    idea: state.mind.idea && state.mind.idea.asked ? { seq: state.mind.idea.seq, at: state.mind.idea.asked, text: state.mind.idea.text, size: state.mind.idea.size } : null,
    // `zone`: the one its garden is in, whichever of them that is by.
    settings: { ...state.settings, zone: zoneBy(state, ctx.serverZone), hemisphere: hemisphereOf(state, ctx.serverZone) },
    routes: { plan: ctx.planEnabled !== false, api: !!ctx.apiEnabled },
    warnings: ctx.warnings || null,
    catalogueVersion: G.CATALOGUE.version,
  };
  if (m) {
    const mood = ctx.mood || null;
    out.buddy = {
      name: m.name,
      generation: m.generation,
      stage: m.book.stage,
      life: L.percent(m.book),
      bornAt: m.bornAt,
      calls: m.calls && m.calls.name,
      hums: ctx.hums || null,
      ...looksOf(m),
      mood: mood ? {
        pose: mood.pose, mood: mood.mood, energy: mood.energy, weather: mood.weather, outfit: mood.outfit,
        zoomies: mood.zoomies, sign: mood.sign, popOut: mood.popOut, wander: mood.wander, stroll: mood.stroll, settled: mood.settled, keen: mood.keen, intensity: mood.intensity, why: mood.why,
      } : null,
      dressed: state.dressed,
      wardrobe: wardrobe(state),
      stats: { lines: m.stats.lines, treats: { ...m.stats.treats } },
    };
  }
  return out;
}

/** The family for the garden: every generation's looks and dates, and the letter it wrote to its child, with the name it gave it; never a soul. */
function familyView(state) {
  return state.family.map((m) => ({
    generation: m.generation,
    name: m.name,
    stage: m.book.stage,
    life: L.percent(m.book),
    bornAt: m.bornAt,
    retiredAt: m.retiredAt,
    living: m.retiredAt === null,
    ...looksOf(m),
    letter: m.retiredAt === null ? null : m.wrote,
    heir: m.retiredAt === null ? null : m.heir,
    stats: { lines: m.stats.lines, treats: { ...m.stats.treats } },
  }));
}

module.exports = {
  STATE_VERSION, CLIENTS, HATCHES_IN, ROUTES, TREAT_SIZES, GAMES, AT_HOME, OUT_THERE, PLAYED, newPlayed, wentOf, LINES_KEEP, MEMORY_KEEP, PLAY_EVERY_MS, WARDROBE, EGG_RESTS_MS, TO_BED_MS, AWAY_MS, JOURNEY_MS, TOLD_MAX,
  triesOf, tried, lately, freshState, refusal, normalize, endTreat, living, linesOf, lineView, saidAlready, childOf, bornOn, noteDays, hatch, hatches, comes, came, eggView, tellEgg, climbed, countDay, daysBy, leaveDays, lastDays, writeLife, partyNow, partied, hadCake, litLanterns, sawFireworks, lived, play, addLine, note, markMoment, forgetMoment, learn,
  mayDecide, think, unthink, turns, turned, unturned, askedIdea, endIdea, letGo, placed, packs, unpacks, readySince, leaves, findsThere, turnsBack, comesHome, stands, heardStory, mayMakeThere, setHush, hushed, wardrobe, dress, patchSettings, placeFrom, goneFor, setRight, inBed, comesBy, upAgain, nightGoesOn, mayTravel, hemisphereOf, zoneBy, offsetMinutes, theirOffset, dayKey, startTreat, wantsToMake, unstart, treatOf, treatView, finishTreat, noteNews,
  view, familyView,
  grows, begins, builds, looksUp, daysRight, huginnCame, heardTale, litRockets, heardOfProjects, did, hearsWeather, buildsSnowman, keepsSnowman, snowGoes, getsUpTo, SNOWMEN_MANY,
};
