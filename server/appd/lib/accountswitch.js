'use strict';
// What a change of the host's account does to the Claude Code sessions that run.
//
// Before 2.1.339 a running `claude` kept the login it was started with, whatever the login file said. Since then a
// session is bound to that login and looks at the file: one of its next requests after another account has been
// written there is refused, the session stops (lib/accountstop.js), and its next message brings up the question of
// how it goes on. "Don't ask again" is remembered there for the pair of accounts, and holds for every session.
//
// So three things decide it, and the daemon can read each of them: the version a session runs (Claude Code's own
// registry), the login it was started with (`session-owner`, a note in its transcript) and the pairs that were
// answered for good (`approvedAccountMoves` in Claude Code's .claude.json). Where one of them is not known, a session
// "may" stop. A choice made for one session alone is written nowhere: such a session goes by its first login here.
//
// Pure, but for the reads of lastOwner, which are the caller's.

const { cliAtLeast } = require('./runtime');
const { named } = require('./alerts');

/** The first Claude Code that binds a session to the login it was started with. */
const BOUND_MIN_CLI = '2.1.339';
const UUID = /[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}/i;
const idOf = (v) => { const m = UUID.exec(String(v ?? '')); return m ? m[0].toLowerCase() : null; };

/** Whether a Claude Code of this version keeps its login whatever the login file says; false when it is unknown. */
function keepsLogin(version) {
  return /^\d+\.\d+\.\d+/.test(String(version ?? '')) && !cliAtLeast(version, BOUND_MIN_CLI);
}

/** In a text that quotes the note its quotes are escaped, so these bytes are only in a record's own fields. */
const OWNER_MARK = Buffer.from('"session-owner"');

/** The last `session-owner` note in these bytes of a transcript: { account, via }, or null. */
function ownerInBytes(buf) {
  for (let i = buf.lastIndexOf(OWNER_MARK); i >= 0; i = i ? buf.lastIndexOf(OWNER_MARK, i - 1) : -1) {
    const z = buf.indexOf(0x0a, i);
    const line = buf.toString('utf8', buf.lastIndexOf(0x0a, i) + 1, z < 0 ? buf.length : z);
    let rec = null;
    try { rec = JSON.parse(line); } catch { /* cut off, or a note in the middle of something else */ }
    if (rec && rec.type === 'session-owner') return { account: idOf(rec.accountUuid), via: rec.via ?? 'login' };
  }
  return null;
}

/**
 * The login a session was started with, by the last such note in its transcript; null when there is none in reach, or
 * no read came back. A transcript can be 1 GB on a slow disk, so it is read from its end, [step] bytes at a time, and
 * no further back than [reach].
 *
 * @param read (from, max) => Promise<{buf, size}|null>: that many bytes from there on, at the most to the end
 * @param over () => boolean: nobody waits for the answer any more
 */
async function lastOwner(read, { step = 256 * 1024, reach = 8 * 1024 * 1024, over = () => false } = {}) {
  const end = await read(Infinity, 0);
  if (!end) return null;
  const floor = Math.max(0, end.size - reach);
  for (let to = end.size; to > floor && !over();) {
    const from = Math.max(floor, to - step);
    const got = await read(from, to - from);
    if (!got) return null;
    const owner = ownerInBytes(got.buf);
    if (owner || from === floor) return owner;
    to = from + 4096;   // a note across the edge of two windows is whole in the next one
  }
  return null;
}

/**
 * The pairs of accounts that were answered with "don't ask again", each as `<from>><to>`; null when Claude Code's file
 * was not read. It lists them as `<kind>:<account>:<organisation>><kind>:<account>:<organisation>`: true.
 */
function movesIn(config) {
  if (!config || typeof config !== 'object') return null;
  return Object.entries(config.approvedAccountMoves || {}).filter(([, yes]) => yes === true)
    .map(([key]) => key.split('>').map(idOf)).filter((ids) => ids.length === 2 && ids.every(Boolean)).map((ids) => ids.join('>'));
}

/** The same as a question: (from, to) => boolean, or null. */
function approvedMoves(config) {
  const pairs = movesIn(config);
  return pairs && ((from, to) => pairs.includes(`${from}>${to}`));
}

/**
 * What happens to one session now that the host is signed in to [account]:
 *   stops   at one of its next requests, and asks at the message after that
 *   on      it goes on
 *   keeps   it goes on with the old account, until it restarts
 *   may     not known well enough
 */
function fateOf({ version, owner, account, approved }) {
  if (keepsLogin(version)) return 'keeps';
  const from = owner && owner.account;
  if (owner && owner.via !== 'login') return 'on';
  if (from && account && (from === account || (approved && approved(from, account)))) return 'on';
  return version && from && account && approved ? 'stops' : 'may';
}

/** Claude's answer so long after a switch shows that the session goes on, whether or not anybody saw it ask. */
const CHOICE_OPEN_MS = 24 * 3600_000;

/**
 * Has a session that ran at the switch, at [at], said how it goes on? An answer of Claude's tells, and only one after
 * its question was on the screen, or after its stop ([askedAt]; 0: neither yet): before that it may still have come on
 * the login that the session holds in memory. All in ms; [turn] is lib/transcript's word on the last work, at [workAt].
 */
function choiceMade({ at, askedAt, workAt, turn }) {
  if (turn !== 'on' && turn !== 'over') return false;
  return workAt > at + CHOICE_OPEN_MS || (askedAt > 0 && workAt > askedAt);
}

/**
 * What the notice of a switch says about the sessions that run. [fates]: Map(name -> fateOf), null when nobody knows
 * which run. They stop by themselves, in the middle of their work; the question comes up with the next message.
 */
function runningText(fates) {
  const stop = (their) => `stop at one of ${their} next steps, and then ask how to go on`;
  if (!fates) return `Running sessions that were started with another account may ${stop('their')}.`;
  const of = (fate) => [...fates].filter(([, f]) => f === fate).map(([name]) => name);
  const stops = of('stops');
  const may = of('may').length;
  const keeps = of('keeps').length;
  const running = (n, verb, names = '') => `${n} running session${n === 1 ? '' : 's'}${names} ${verb} ${stop(n === 1 ? 'its' : 'their')}.`;
  let text = 'No running session has to stop for it.';
  if (stops.length) text = running(stops.length, 'will', ` (${named(stops)})`) + (may ? ` ${may} more may.` : '');
  else if (may) text = running(may, 'may');
  if (keeps) {
    text += ` ${keeps} on an older Claude Code `
      + `${keeps === 1 ? 'keeps the old account until it restarts' : 'keep the old account until they restart'}.`;
  }
  return text;
}

module.exports = { lastOwner, movesIn, approvedMoves, fateOf, choiceMade, runningText };
