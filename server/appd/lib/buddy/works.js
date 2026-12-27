'use strict';
// The things a buddy makes with a treat, and the shapes they must have.
//
// A treat is model time the buddy spends on itself. It decides, from its own
// soul, what to make: a text (a poem, a story, a journal page), a painting, a
// tune, on the instrument it likes for it, or a postcard from an imagined
// journey. Each kind has a home in the garden: texts in the library, paintings
// in the art museum, tunes in the music hall, postcards on the map in the travel
// museum. The size of the treat sets how big the work may be.
//
// The model's reply is untrusted: this takes the first JSON object in it that
// names a kind, and accepts only the exact shape of that kind, with every string
// cleaned and every size capped. Anything else is refused and nothing is kept.

const { cleanLine, cleanBlock, INPUT_MAX } = require('./text');
const { stream } = require('./rng');

const KINDS = ['text', 'painting', 'tune', 'postcard'];
const BUILDING_FOR = { text: 'library', painting: 'art-museum', tune: 'music-hall', postcard: 'travel-museum' };

/** What a tune is played on, and what the picture on a postcard shows. */
const INSTRUMENTS = ['music box', 'console', 'flute'];
const SCENES = ['sea', 'island', 'river', 'meadow', 'forest', 'mountains', 'desert', 'snow', 'city', 'moon'];
/** What was said, word by word, and it is the same whether there is one of something or many: 'the music box'. */
const spoken = (v) => (typeof v === 'string' ? v.toLowerCase().replace(/[^a-z]+/g, ' ').trim().replace(/s\b/g, '') : '');
/**
 * Which of [all], { id: words }, was meant by what was [said], or null: the first it names. Its own words count before
 * the beginnings of others, so that "the season of snow" is not the sea, and "snowy hills" are still snow.
 */
function named(all, said) {
  const it = ` ${spoken(said)} `;
  const first = (as) => Object.entries(all).map(([id, words]) => [it.indexOf(as(spoken(words))), id]).filter(([at]) => at >= 0).sort(([a], [b]) => a - b)[0];
  const [, id = null] = first((w) => ` ${w} `) || first((w) => ` ${w}`) || first((w) => ` ${w.replace(/ /g, '')}`) || [];
  return id;
}
/** The same of a list. Where that is none of them, it is the one this [work] draws: nobody loses a treat over a word. */
const meant = (all, said, work) => named(Object.fromEntries(all.map((one) => [one, one])), said) || stream('meant', work).pick(all);

const LIMITS = Object.freeze({
  snack: { textChars: 400, textLines: 24, paintingSize: 8, tuneNotes: 16, taleChars: 300 },
  meal: { textChars: 1200, textLines: 60, paintingSize: 16, tuneNotes: 32, taleChars: 800 },
  feast: { textChars: 3000, textLines: 120, paintingSize: 24, tuneNotes: 64, taleChars: 2000 },
});

const TITLE_MAX = 60;
const PALETTE_MAX = 8;
const PITCH_RE = /^[A-G](?:#|b)?[3-6]$/;
const DURATIONS = [1, 2, 3, 4, 6, 8]; // in sixteenth notes
const HEX_RE = /^#[0-9a-fA-F]{6}$/;

/** The end of the {...} that opens at [at], strings read as strings, or -1. */
function closing(text, at) {
  let depth = 0;
  let inString = false;
  for (let i = at; i < text.length; i++) {
    const c = text[i];
    if (inString && c === '\\') i++;
    else if (c === '"') inString = !inString;
    else if (inString) continue;
    else if (c === '{') depth++;
    else if (c === '}' && --depth === 0) return i;
  }
  return -1;
}

/** Line breaks and tabs left bare inside strings, which JSON refuses and models write. */
function escapeBare(text) {
  let out = '';
  let inString = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (inString && c === '\\') { out += text.slice(i, i + 2); i++; continue; }
    if (c === '"') inString = !inString;
    if (inString && c < ' ') out += c === '\n' ? '\\n' : ' ';
    else out += c;
  }
  return out;
}

function parseObject(text) {
  for (const read of [(t) => t, escapeBare]) {
    try {
      const v = JSON.parse(read(text));
      if (v && typeof v === 'object' && !Array.isArray(v)) return v;
    } catch { /* the next reading */ }
  }
  return null;
}

/**
 * The JSON objects in a reply, in order: whatever talk or braces stand around them.
 * Only the first few openings are tried, so a reply of nothing but braces is cheap.
 */
function jsonObjects(reply) {
  const out = [];
  if (typeof reply !== 'string') return out;
  const text = reply.slice(0, INPUT_MAX);
  let at = text.indexOf('{');
  for (let tries = 0; at >= 0 && tries < 40; tries++) {
    const end = closing(text, at);
    const v = end < 0 ? null : parseObject(text.slice(at, end + 1));
    if (v) out.push(v);
    at = text.indexOf('{', v ? end + 1 : at + 1);
  }
  return out;
}

const fail = (why) => ({ ok: false, why });

function onlyKeys(obj, keys) {
  return Object.keys(obj).every((k) => keys.includes(k));
}

function checkPainting(o, lim) {
  if (!onlyKeys(o, ['kind', 'title', 'palette', 'rows'])) return fail('painting has unknown fields');
  if (!Array.isArray(o.palette) || o.palette.length < 1 || o.palette.length > PALETTE_MAX) return fail('palette size');
  if (!o.palette.every((c) => typeof c === 'string' && HEX_RE.test(c))) return fail('palette colour');
  if (!Array.isArray(o.rows) || o.rows.length < 1 || o.rows.length > lim.paintingSize) return fail('painting rows');
  const width = typeof o.rows[0] === 'string' ? o.rows[0].length : 0;
  if (width < 1 || width > lim.paintingSize) return fail('painting width');
  const cell = new RegExp(`^[.0-${o.palette.length - 1}]+$`);
  for (const row of o.rows) {
    if (typeof row !== 'string' || row.length !== width || !cell.test(row)) return fail('painting row');
  }
  if (o.rows.every((r) => /^\.+$/.test(r))) return fail('empty painting');
  return { ok: true, work: { kind: 'painting', palette: o.palette.map((c) => c.toLowerCase()), rows: o.rows.slice() } };
}

function checkTune(o, lim) {
  if (!onlyKeys(o, ['kind', 'title', 'instrument', 'notes'])) return fail('tune has unknown fields');
  if (!Array.isArray(o.notes) || o.notes.length < 1 || o.notes.length > lim.tuneNotes) return fail('tune length');
  const notes = [];
  for (const n of o.notes) {
    if (!Array.isArray(n) || n.length !== 2) return fail('note shape');
    const [pitch, dur] = n;
    if (pitch !== 'rest' && !(typeof pitch === 'string' && PITCH_RE.test(pitch))) return fail('note pitch');
    if (!DURATIONS.includes(dur)) return fail('note duration');
    notes.push([pitch, dur]);
  }
  if (notes.every(([p]) => p === 'rest')) return fail('silent tune');
  return { ok: true, work: { kind: 'tune', instrument: meant(INSTRUMENTS, o.instrument, notes.join()), notes } };
}

function checkText(o, lim) {
  if (!onlyKeys(o, ['kind', 'title', 'body'])) return fail('text has unknown fields');
  const body = cleanBlock(o.body, { maxChars: lim.textChars, maxLines: lim.textLines });
  if (!body) return fail('empty text');
  return { ok: true, work: { kind: 'text', body } };
}

function checkPostcard(o, lim) {
  if (!onlyKeys(o, ['kind', 'title', 'scene', 'tale'])) return fail('postcard has unknown fields');
  const tale = cleanBlock(o.tale, { maxChars: lim.taleChars, maxLines: lim.textLines });
  if (!tale) return fail('empty postcard');
  return { ok: true, work: { kind: 'postcard', scene: meant(SCENES, o.scene, tale), tale } };
}

/**
 * Parse and check a treat's reply.
 * @param reply  the model's whole reply text
 * @param size   'snack' | 'meal' | 'feast'
 * @param kinds  what it may be, as it was asked for
 * @returns {{ ok: true, work } | { ok: false, why }} work has kind, title, building and its body
 */
function parseWork(reply, size, kinds = KINDS) {
  const lim = LIMITS[size];
  if (!lim) return fail('unknown treat size');
  const found = jsonObjects(reply);
  if (!found.length) return fail('no JSON object');
  const o = found.find((x) => kinds.includes(x.kind));
  if (!o) return fail('unknown kind');
  const title = cleanLine(o.title, TITLE_MAX);
  if (!title) return fail('no title');
  const checked = { text: checkText, painting: checkPainting, tune: checkTune, postcard: checkPostcard }[o.kind](o, lim);
  if (!checked.ok) return checked;
  return { ok: true, work: { ...checked.work, title, building: BUILDING_FOR[o.kind], size } };
}

const isText = (v) => typeof v === 'string' && v !== '';
const isNote = (n) => Array.isArray(n) && n.length === 2 && (n[0] === 'rest' || (isText(n[0]) && PITCH_RE.test(n[0]))) && DURATIONS.includes(n[1]);
/** What each kind has to have to be shown, whatever the size it was made for. */
const SHAPES = {
  text: (w) => isText(w.body),
  painting: (w) => Array.isArray(w.palette) && w.palette.every((c) => typeof c === 'string' && HEX_RE.test(c))
    && Array.isArray(w.rows) && w.rows.length > 0 && w.rows.length <= LIMITS.feast.paintingSize && isText(w.rows[0]) && w.rows[0].length <= LIMITS.feast.paintingSize
    && w.rows.every((r) => isText(r) && r.length === w.rows[0].length && /^[.0-9]+$/.test(r)),
  tune: (w) => INSTRUMENTS.includes(w.instrument) && Array.isArray(w.notes) && w.notes.every(isNote) && w.notes.some(([p]) => p !== 'rest'),
  postcard: (w) => SCENES.includes(w.scene) && isText(w.tale),
};

/** Whether a work read back from disk is whole: who made it and when, its place, and the shape of its kind. */
function isWhole(w) {
  return !!w && typeof w === 'object' && /^w[0-9]{1,9}$/.test(w.id) && Number.isFinite(w.at) && Number.isInteger(w.generation)
    && isText(w.title) && isText(w.maker) && Object.hasOwn(SHAPES, w.kind) && w.building === BUILDING_FOR[w.kind] && SHAPES[w.kind](w);
}

/** So much of a tune is its beginning, at the most: this many notes, and sixteenths. */
const BEGINS_NOTES = 10;
const BEGINS_LONG = 22;

/** The beginning of [tune], as somebody hums it: from the first note of it that sounds to one that does. */
function beginning(tune) {
  const out = [];
  let long = 0;
  for (const [pitch, n] of tune.notes.slice(tune.notes.findIndex(([p]) => p !== 'rest'))) {
    if (out.length === BEGINS_NOTES || (out.length && long + n > BEGINS_LONG)) break;
    out.push([pitch, n]);
    long += n;
  }
  while (out.at(-1)[0] === 'rest') out.pop();
  return out;
}

module.exports = { KINDS, BUILDING_FOR, INSTRUMENTS, SCENES, LIMITS, parseWork, jsonObjects, named, isWhole, beginning };
