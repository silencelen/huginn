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
const fresh = (stop, now) => now - stop < STOP_MS;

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
  const going = stopped.filter((s) => news.some((p) => leadsFrom(p, s.from)) && fresh(s.stop, now) && !wasTold(kept, s)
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
  const left = inLine(kept).filter((n) => now - n.at < ANSWER_MS && fresh(n.stop, now));
  if (left.length === inLine(kept).length) return false;
  kept.next = left;
  return true;
}

/** [n] is told: to be on disk before its message is queued. */
function tell(kept, n, now) {
  leave(kept, n);
  const told = Object.entries(kept.told || {}).filter(([id]) => id !== n.id);
  kept.told = Object.fromEntries([...told, [n.id, n.stop]].slice(-TOLD_MAX));
  kept.toldAt = now;
}

/** [n] was not told after all, and nothing was typed: it stands in line again, as the last one. */
function untell(kept, n) {
  if (wasTold(kept, n)) delete kept.told[n.id];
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

/**
 * What can be said of a session that stands stopped, [s] ({ id, stop, from, told }), besides that (lib/alerts.js):
 *   { goesOn: true }  the answer has been given, and it goes on by itself
 *   { from }          one answer to the question, given in another session from that account, would set it going
 *   { }               neither: it needs a message of its own
 */
function outlook(kept, s, here, now) {
  if (!fresh(s.stop, now)) return {};
  if (inLine(kept).some((n) => same(n, s))) return { goesOn: true };
  if (!Array.isArray(kept.moves) || !s.from || !here || wasTold(kept, s) || asksNothing(kept, s.from, here)) return {};
  return { from: s.from };
}

module.exports = { MESSAGE, ANSWER_MS, fresh, inLine, newPairs, leadsFrom, answered, leave, expire, tell, untell, due, asksNothing, maySend, outlook };
