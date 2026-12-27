'use strict';
/**
 * When the buddy speaks up by itself: at notable moments only, each one once.
 *
 * Never while hushed, asleep, at night, or while its account is low (its words spend
 * the same room it shows as energy; the moment of running low is the one exception).
 * Lines it starts itself are at most DAILY_MAX a day and GAP_MS apart. Moments of
 * its own life (first words, a new stage, the egg) skip the cap and the gap, but
 * wait out the rest; they are not lost, since their key stays unspoken.
 *
 * A moment is marked spoken when the call is made, whatever its outcome, so a
 * failing call is never retried every tick; a moment of its own life is marked once
 * it has been spoken (the hub tries it a few times). The hub also holds all talk back
 * for a while after a failure (FAIL_HOLD_MS).
 *
 * An idea of its own (mind.js) it has the words for already, from the evening before: that moment brings them along,
 * and needs no call.
 *
 * Each moment's key says which one it is. Most are a fact that stays the same. Some are
 * a time, and `within` says how far apart two times still mean the same thing: never a
 * slot of the clock, since one event can lie across two of those. And one lasts (a low
 * account): spoken of once, and news again only when that has been over in between
 * (over(), which the hub asks at every tick).
 *
 * Failing tests it worries about (mood.js), and has no words for: on a day of many short
 * runs they would be most of what it says, and each line is a call.
 */

const S = require('./state');
const { GLAD_AFTER_MINUTES } = require('./mood');

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAILY_MAX = 12;
const GAP_MS = 10 * MINUTE;
const FAIL_HOLD_MS = 30 * MINUTE;
const AROUND_MINUTES = 5;
/** Two looks at one wait put its start a few seconds apart at most. */
const SAME_WAIT_MS = 2 * MINUTE;
/** A poke is answered at most this often, and this many times a day. */
const POKE_GAP_MS = 60_000;
const POKES_DAILY_MAX = 30;

const LIFE = new Set(['hatched', 'stage', 'egg']);

/** Whether a moment that lasts is on: true, false, or null while nobody knows. */
const LASTING = {
  low: (snap) => (snap.usage.tight === null ? null : snap.usage.low),
};

/** The moments whose key is a time, by a clock that starts again with the host (feed.js steady). */
const TIMED = ['wait', 'fresh', 'back'];

/** Of the moments it has spoken about ([stored]), those of before the host's last start: their time is still to come. */
function fromBefore(stored, steady) { return TIMED.filter((name) => Number(stored[name]) > steady); }

/** The lasting moments that are not on now: what was said of the last one holds no longer. */
function over(snap) { return Object.keys(LASTING).filter((name) => LASTING[name](snap) === false); }

/** Whether it has spoken about this one already: [stored] is the key of the last of its kind. */
function spokenOf(stored, c) {
  if (typeof stored !== 'string') return false;
  if (!c.within) return stored === c.key;
  return Math.abs(Number(c.key) - Number(stored)) < c.within;
}

/**
 * Whether what it has said is of something that is over by now: of somebody who waited for an answer, or of an account with little left. What it says of
 * anything else is over with being said.
 *
 * It is of all who waited then: as long as one of those still does it holds, and whoever began later is not one of them. Where nobody has looked after
 * them lately nobody knows.
 * @param line { why, at }, as the talk keeps it
 */
function isOver(state, line, snap) {
  if (line.why === 'long-wait') return snap.work.known && (snap.waiting.since === null || snap.steady - snap.waiting.since < snap.at - line.at);
  // Between then and now there was more, though nobody may know how much there is at this moment.
  return line.why === 'usage-low' && (LASTING.low(snap) === false || !('low' in state.talk.moments));
}

/** Whether it is a morning, in which it says good morning to them. */
const isEarly = ({ hour }) => hour >= 5 && hour < 12;
/** What it has said along with it when it thinks again (again.js) because of [why], as [name, key]: that they are back, or that it has room again, is nothing it says twice. */
function saidWith(why, { snap, clock, now, offset = 0 }) {
  const hour = `${snap.steady}`;
  return why === 'back' ? [['back', hour], ...(isEarly(clock) ? [['morning', S.dayKey(now, offset)]] : [])] : why === 'awake' ? [['fresh', hour]] : [];
}

/**
 * @param o.state  the buddy state      o.snap  feed snapshot      o.mood  mood.moodOf
 * @param o.clock  clock.clockFacts     o.now   ms                 o.offset  minutes from UTC
 * @param o.ready  whether its words can come now, on the route it is set to (hub.js ready)
 * @param o.life   whether one of its life can be tried now: how often it was has to go on the disk first (hub.js speak)
 * @param o.failedAt  when its last call failed (0 if never)
 * @param o.lineAt    when it last spoke by itself (0 if never)
 * @returns {null | { name, key, task, why, also? } | { name, key, said, why }}   also: what is said with it, as [name, key]: not again after that
 */
function nextMoment({ state, snap, mood, clock, now, offset = 0, ready = true, life = true, failedAt = 0, lineAt = state.talk.lastUnpromptedAt }) {
  const m = S.living(state);
  if (!m || !ready) return null;
  if (S.hushed(state, now) || clock.night || mood.pose === 'asleep') return null;
  if (S.lately(failedAt, now, FAIL_HOLD_MS)) return null;
  const day = S.dayKey(now, offset);
  const around = snap.attention.lastOpenedMinutes !== null && snap.attention.lastOpenedMinutes <= AROUND_MINUTES;

  const cands = [{ name: 'hatched', key: `${m.generation}`, task: 'line', why: 'hatched' }];
  if (m.book.stage !== 'hatchling') cands.push({ name: 'stage', key: `${m.generation}:${m.book.stage}`, task: 'learned', why: `grew:${m.book.stage}` });
  if (state.egg) cands.push({ name: 'egg', key: `${m.generation}:egg`, task: 'line', why: 'egg' });
  if (LASTING.low(snap)) cands.push({ name: 'low', key: 'told', task: 'line', why: 'usage-low' });
  if (mood.popOut) cands.push({ name: 'wait', key: `${snap.waiting.since}`, within: SAME_WAIT_MS, task: 'line', why: 'long-wait' });
  // Before any greeting: whoever came by may be gone again in a minute. Whoever is not here is asked on their phone.
  const { idea } = state.mind;
  if (idea && !idea.asked) cands.push({ name: 'idea', key: `${idea.seq}`, said: idea.text, why: 'idea' });
  // New room and a return are news for up to half an hour (feed.js), and never twice within an hour.
  const hour = { key: `${snap.steady}`, within: HOUR, task: 'line' };
  if (snap.usage.switchedRecently) cands.push({ name: 'fresh', ...hour, why: 'account-switched' });
  else if (snap.usage.resetRecently) cands.push({ name: 'fresh', ...hour, why: 'fresh-room' });
  const early = isEarly(clock);
  // They come by for the first time in the morning, as on most days: that is one greeting, and one call.
  if (snap.attention.backFromMinutes >= GLAD_AFTER_MINUTES) cands.push({ name: 'back', ...hour, task: 'greet', why: 'person-back', ...(early && { also: [['morning', day]] }) });
  if (around && early) cands.push({ name: 'morning', key: day, task: 'greet', why: 'morning' });

  const today = state.talk.day === day ? state.talk.today : 0;
  for (const c of cands) {
    if (spokenOf(state.talk.moments[c.name], c)) continue;
    if (snap.usage.low && c.name !== 'low') continue;
    if (!life && LIFE.has(c.name)) continue;
    if (!LIFE.has(c.name)) {
      if (today >= DAILY_MAX) continue;
      if (S.lately(lineAt, now, GAP_MS)) continue;
    }
    return c;
  }
  return null;
}

/**
 * Whether a poke gets a line now (it always counts as play).
 * @param pokes { day, count, lastAt } the hub's own count of answered pokes
 */
function answersPoke({ state, pokes, now, offset = 0, ready = true }) {
  if (!S.living(state) || !ready) return false;
  const day = S.dayKey(now, offset);
  const count = pokes && pokes.day === day ? pokes.count : 0;
  if (count >= POKES_DAILY_MAX) return false;
  return !(pokes && S.lately(pokes.lastAt, now, POKE_GAP_MS));
}

module.exports = { DAILY_MAX, GAP_MS, FAIL_HOLD_MS, POKE_GAP_MS, POKES_DAILY_MAX, LIFE, nextMoment, saidWith, answersPoke, over, isOver, fromBefore };
