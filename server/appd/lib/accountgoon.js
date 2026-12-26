'use strict';
// The other sessions go on, once their person has answered for one of them.
//
// A change of the host's account stops every session that was started with the old one, and each waits for a message
// from then on (lib/accountstop.js). "Continue, and don't ask again", answered in one of them, holds for all that were
// started with the same account: Claude Code asks none of the others. So the daemon sends those the message they wait
// for, one after the other. It answers no question: it only sees, in Claude Code's own file, that a person did.
//
// What has to be remembered for it stands in the daemon's account-choice.json, beside the choices of a switch:
//
//   moves   the pairs of accounts that were answered for good at the last look (lib/accountswitch.js movesIn). A pair
//           that is not among them is an answer. Where there is no such list nobody has looked yet: nothing is news
//   next    who is still to go on, in the order they stopped: { id (the conversation), stop (when it stopped, ms),
//           from (the account it was started with), at (when the answer was seen, ms) }
//   told    the stop that a conversation was told to go on from: { <conversation>: ms }. Written down before the
//           message is queued, so that no stop gets a second one, whatever becomes of the daemon or of the message.
//           It stays the same stop until Claude has answered since, though its time may look younger by then: the
//           daemon learns that from the transcript, and says so in `told` of a stopped session
//   toldAt  when that was last (ms)
//
// Pure. [kept] is that file's state, changed in place; the daemon reads, types and saves.

/** What each of them is sent. */
const MESSAGE = 'Go on from where you stopped.';

/** An answer counts for a day. Whoever could not go on by then is left to its person. */
const ANSWER_MS = 24 * 3600_000;

/**
 * So does a stop, by its own time. What a session was at longer ago may have been done or overtaken by others since, and
 * nobody has said that it should go on now: it is left to its person, too.
 */
const STOP_MS = 24 * 3600_000;

/** Is a [stop] (ms) that young? One from the future is: the clock was put back since. One without a time is not. */
const young = (stop, now) => now - stop < STOP_MS;

/** So long a message may be on its way: a minute in its session's queue, and what it takes to be typed and to start its turn. */
const WAY_MS = 2 * 60_000;

/** One goes on every twenty seconds. Once nobody has for so long, whoever still stands in line cannot. */
const STUCK_MS = 5 * 60_000;

/** So many conversations are remembered as told, the newest. */
const TOLD_MAX = 1000;

const inLine = (kept) => (Array.isArray(kept.next) ? kept.next.filter((n) => n && typeof n === 'object') : []);
const same = (a, b) => a.id === b.id && a.stop === b.stop;
const wasTold = (kept, { id, stop, told }) => told === true || (kept.told || {})[id] === stop;

/** Those of [pairs] that are answers. On the first look of all none is: it only learns what there is. */
function newPairs(kept, pairs) {
  return Array.isArray(kept.moves) ? pairs.filter((p) => !kept.moves.includes(p)) : [];
}

/** Does [pair] lead away from [account]? */
const leadsFrom = (pair, account) => pair.startsWith(`${account}>`);

/**
 * [pairs] are the ones that are answered for good now. Whoever of [stopped] was started with an account that a new one
 * of them leads from stands in line from now on, unless it stopped too long ago: those are returned, the one that stopped
 * first in front. Where the host has been signed in to yet another account since that answer, they wait there
 * (asksNothing). [stopped]: the sessions that stand stopped now, each { id, stop, from, told, at (when its answer was
 * seen), … }.
 */
function answered(kept, pairs, stopped, now) {
  const news = newPairs(kept, pairs);
  const going = stopped.filter((s) => news.some((p) => leadsFrom(p, s.from)) && young(s.stop, now) && !wasTold(kept, s)
    && !inLine(kept).some((n) => same(n, s))).sort((a, b) => a.stop - b.stop);
  kept.moves = [...pairs];
  kept.next = [...inLine(kept), ...going.map((s) => ({ id: s.id, stop: s.stop, from: s.from, at: s.at ?? now }))];
  return going;
}

/** [n] does not stand in line any more. */
function leave(kept, n) {
  kept.next = inLine(kept).filter((x) => !same(x, n));
}

/** Those leave whose answer or whose stop is too old by now. True where there was one. */
function expire(kept, now) {
  const left = inLine(kept).filter((n) => now - n.at < ANSWER_MS && young(n.stop, now));
  if (left.length === inLine(kept).length) return false;
  kept.next = left;
  return true;
}

/** [n] is told: to be on disk before its message is queued. Returns when the last one was, for `untell`. */
function tell(kept, n, now) {
  const before = kept.toldAt;
  leave(kept, n);
  const told = Object.entries(kept.told || {}).filter(([id]) => id !== n.id);
  kept.told = Object.fromEntries([...told, [n.id, n.stop]].slice(-TOLD_MAX));
  kept.toldAt = now;
  return before;
}

/**
 * [n] was not told after all, and nothing was typed: it stands in line again, as the last one, and the last one told is the
 * one [before]. A try that came to nothing is no sign that the line moves (`outlook`).
 */
function untell(kept, n, before) {
  if (wasTold(kept, n)) delete kept.told[n.id];
  kept.toldAt = before;
  leave(kept, n);
  kept.next = [...inLine(kept), n];
}

/** Is it time for the next one, [gapMs] after the last? A clock that was put back holds nobody up. */
function due(kept, now, gapMs) {
  const since = now - (Number(kept.toldAt) || 0);
  return since < 0 || since >= gapMs;
}

/** Does a session that was started with [from] go on under the account [here] without being asked? */
function asksNothing(kept, from, here) {
  return from === here || (Array.isArray(kept.moves) && kept.moves.includes(`${from}>${here}`));
}

/** May the session of this row in the list be sent anything by itself at all? `autoResume` is its person's word on that. */
function maySend(row) {
  return row.addressable !== false && row.softEnding !== true && !(row.headroom && row.headroom.autoResume === false);
}

/** Has [s] been told so shortly ago that its message may still be on its way? By the last one told, so it may be a little longer. */
const onItsWay = (kept, { id, stop }, now) => (kept.told || {})[id] === stop && Math.abs(now - (Number(kept.toldAt) || 0)) < WAY_MS;

/**
 * What can be said of a session that stands stopped, [s] ({ id, stop, from, told }), besides that (lib/alerts.js).
 * [held]: nobody may go on now, for a hold on new work or for usage. [coming]: new pairs that `answered` is still to be
 * asked about.
 *   { goesOn: true }  the answer has been given, and it goes on by itself: soon, or its message is on its way
 *   { from }          one answer to the question, given in another session from that account, would set it going
 *   { free: true }    its next message brings up no question. With `waits` it is to go on by itself as well, but could not
 *                     for minutes: `hold` when nobody may, or `turn`, where something holds up this one
 *   { }               its next message brings up the question, and no answer in another session sets it going, as with one
 *                     that has had its message for this stop; or nobody can tell
 */
function outlook(kept, s, here, now, { held = false, coming = [] } = {}) {
  if (onItsWay(kept, s, now)) return { goesOn: true };
  if (coming.includes(`${s.from}>${here}`) && young(s.stop, now) && !wasTold(kept, s)) return { goesOn: true };
  const n = young(s.stop, now) ? inLine(kept).find((x) => same(x, s)) : undefined;
  const from = n ? n.from : s.from;
  const free = !!from && !!here && asksNothing(kept, from, here);
  if (n && (free || !here)) {
    if (Math.abs(now - Math.max(Number(n.at) || 0, Number(kept.toldAt) || 0)) < STUCK_MS) return { goesOn: true };
    return free ? { free, waits: held ? 'hold' : 'turn' } : {};
  }
  if (free) return { free };
  return from && here && Array.isArray(kept.moves) && young(s.stop, now) && !wasTold(kept, s) ? { from } : {};
}

module.exports = { MESSAGE, ANSWER_MS, young, inLine, newPairs, leadsFrom, answered, leave, expire, tell, untell, due, asksNothing, maySend, onItsWay, outlook };
