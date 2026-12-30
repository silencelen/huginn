'use strict';
/**
 * Bringing back the sessions lost with their tmux server, by itself — the pure
 * half. The daemon owns the tmux, journal, /proc and registry I/O around it
 * (huginn-appd.js, "restore after a lost tmux server").
 *
 * ⚠⚠ 2026-11-29. The tmux server was OOM-killed while the daemon kept running.
 * After a REBOOT the daemon brings every recorded session back on its own
 * conversation (restoreSessionsAfterReboot), but that runs only at start-up, so
 * 21 sessions stayed down until an operator resumed them by hand — smallest
 * transcript first, waiting whenever memory was short. The owner's rule: after
 * a crash, EVERY session comes back on its ORIGINAL conversation, projects as
 * they were; never a fresh replacement, never a subset.
 *
 * The decisions, all pure:
 *   * causeFromJournal: why the unit's server stopped, off the unit's journal;
 *   * keepCause: a cause the journal said outlives a later reading that says nothing;
 *   * autoRestorable: which causes bring the sessions back by themselves;
 *   * memFloor / parseMeminfo: the memory each resume waits for;
 *   * restoreOrder: smallest transcript first, a missing one last;
 *   * stormGuard: never two automatic runs within the window;
 *   * the push texts (a session held because its conversation runs elsewhere
 *     named as such, never as one that can be brought back), and the restore
 *     route's body.
 */

const MiB = 1024 ** 2;
const GiB = 1024 ** 3;
// This daemon run's id (the one its monotonic stamps carry): every write it makes is later than every
// listing an EARLIER run took. The same module instance the daemon stamps with.
const THIS_RUN = require('./session-registry').runClock().run;

/**
 * The causes that bring the sessions back by themselves. Only `normal` (a clean
 * stop: a person ran `tmux kill-server` or stopped the unit) never does: those
 * wait for the restore route. `unknown` does: a journal that says nothing
 * readable is no reason to leave the sessions down. And so does `no-unit` (a
 * server in no service unit): every default-socket server runs with exit-empty
 * off since R-lost2, so no server here ends by itself when its last session
 * does — one outside any unit that is gone crashed or was killed, which cannot
 * be told apart, exactly the `unknown` case.
 */
const AUTO = new Set(['oom', 'signal', 'exit-code', 'unknown', 'no-unit']);
const WAITS_FOR_PERSON = new Set(['normal']);

function autoRestorable(cause) { return AUTO.has(cause); }
function waitsForPerson(cause) { return WAITS_FOR_PERSON.has(cause); }

// ---- the cause ---------------------------------------------------------------

/** A line that starts a server in the unit: the stop before it belongs to an older server. */
const STARTED_RE = /\bStart(?:ed|ing)\b/;
const OOM_RE = /killed by the OOM killer/i;

/**
 * What one journal line says about a stop: 'oom' | 'signal' | 'exit-code' |
 * 'normal' | 'other' (a stop that names no cause here), or null for a line
 * that is not about a stop at all. systemd's own words (`-o cat` drops the
 * timestamps but keeps the `<unit>: ` prefix).
 */
function stopOf(line) {
  let m;
  if ((m = /Failed with result '([a-z-]+)'/.exec(line))) {
    if (m[1] === 'oom-kill') return 'oom';
    if (['signal', 'core-dump', 'watchdog'].includes(m[1])) return 'signal';
    if (m[1] === 'exit-code') return 'exit-code';
    return m[1] === 'success' ? 'normal' : 'other';
  }
  if (/\bDeactivated successfully\b/.test(line) || /(^|: )Succeeded\.?$/.test(line)) return 'normal';
  if ((m = /Main process exited, code=(\w+), status=(\d+)/.exec(line))) {
    if (m[1] === 'killed' || m[1] === 'dumped') return 'signal';
    if (m[1] === 'exited') return m[2] === '0' ? 'normal' : 'exit-code';
    return 'other';
  }
  if (OOM_RE.test(line)) return 'oom';
  return null;
}

/**
 * Why the unit's server stopped, from `journalctl -u <unit> -o cat` text:
 * `{ cause, line }`, cause one of oom, signal, exit-code, normal, unknown, and
 * the line that decided it (for the log).
 *
 * ⚠ THE LAST STOP DECIDES, AND ONLY ITS OWN LINES. Walking back from the end
 * to the last line about a stop: that line is the verdict. A clean stop is
 * `normal` whatever came before it — with OOMPolicy=continue a CHILD killed by
 * the OOM killer leaves the unit running, and a person's `kill-server` after
 * that is still a person's stop. A kill by a signal is `oom` only when the OOM
 * killer's line is in the same stop (after the server's own start line, if the
 * window holds one): the kernel's SIGKILL. A new server already started in the
 * same name after the loss puts its start line last — the stop before it is
 * the one asked about. Nothing readable is `unknown`, never a guess.
 */
function causeFromJournal(text) {
  const lines = String(text == null ? '' : text).split('\n').map((l) => l.trim()).filter(Boolean);
  let end = lines.length - 1;
  while (end >= 0 && !stopOf(lines[end])) end -= 1;
  if (end < 0) return { cause: 'unknown', line: null };
  let from = end;
  while (from > 0 && !STARTED_RE.test(lines[from - 1])) from -= 1;
  const verdict = stopOf(lines[end]);
  const line = lines[end];
  if (verdict === 'signal' && lines.slice(from, end).some((l) => OOM_RE.test(l))) return { cause: 'oom', line };
  if (verdict === 'other') return { cause: 'unknown', line };
  return { cause: verdict, line };
}

// ---- memory and order --------------------------------------------------------

/**
 * The MemAvailable a resume waits for, in bytes: min(max(4 GiB, 20% of the
 * total), 50% of the total). The cap is what a small machine can reach:
 * MemAvailable is always under MemTotal, so a bare 4 GiB floor on a host of
 * 4 GiB or less was never met, and nothing lost could ever come back there.
 * An unknown total is the 4 GiB floor.
 */
function memFloor(totalBytes) {
  const t = Number(totalBytes);
  if (!Number.isFinite(t) || t <= 0) return 4 * GiB;
  return Math.min(Math.max(4 * GiB, Math.ceil(0.2 * t)), Math.floor(0.5 * t));
}

/** /proc/meminfo's MemTotal and MemAvailable in bytes, or null when either is missing. */
function parseMeminfo(text) {
  const kb = (key) => {
    const m = new RegExp(`^${key}:\\s+(\\d+)\\s*kB\\s*$`, 'm').exec(String(text == null ? '' : text));
    return m ? Number(m[1]) * 1024 : null;
  };
  const total = kb('MemTotal');
  const available = kb('MemAvailable');
  return total !== null && available !== null ? { total, available } : null;
}

/**
 * How much longer than the usual gap the next session waits after one with a
 * conversation of [bytes] (#92): `claude --resume` reads all of it, at a tenth
 * of what a disk does alone, and the next one would read beside it. Nothing for
 * an everyday conversation; a minute at most. The caller goes on sooner once
 * that session shows its prompt.
 */
function extraGapMs(bytes) {
  const b = Number(bytes) || 0;
  return b < 32 * MiB ? 0 : Math.min(60_000, Math.round((b / (16 * MiB)) * 1000));
}

/**
 * The order a run brings sessions back in: the smallest transcript first (the
 * cheapest resume, so the most sessions are back soonest while memory is
 * short), a session with no transcript last, ties by when the session was made.
 * `sizeOf(entry)` is the transcript's size in bytes, or null/undefined.
 */
function restoreOrder(entries, sizeOf) {
  const size = (e) => { const s = Number(sizeOf(e)); return sizeOf(e) == null || !Number.isFinite(s) ? null : s; };
  return [...(entries || [])].map((e) => ({ e, s: size(e) })).sort((a, b) => {
    if ((a.s === null) !== (b.s === null)) return a.s === null ? 1 : -1;
    if (a.s !== null && a.s !== b.s) return a.s - b.s;
    return (Number(a.e.createdAt) || 0) - (Number(b.e.createdAt) || 0) || String(a.e.name).localeCompare(String(b.e.name));
  }).map(({ e }) => e);
}

/**
 * Whether a row recorded in a lost server was ALIVE when the server went: its
 * name was in that server's last listing ([watch] = `{ names, listedAt }`, the
 * loss watch's record of it), or it was launched after that listing (its
 * updatedAt, which a launch moves, is later). A row neither was ended in that
 * server before it stopped — inside the confirm window, its row not yet pruned
 * — and is an end, not a loss. With no listing known (names null), every row
 * counts: dropping a live session is the worse mistake.
 *
 * ⚠ THE LISTING'S OWN SECOND (2026-12-06). updatedAt and listedAt are whole
 * seconds, so a row last seen by a listing EARLIER in the same second as the
 * last one (passes run every 250 ms in tests) read as launched after it, and a
 * session a person had ended came back after the server was lost.
 *
 * ⚠ ONLY A CLOCK THAT CANNOT STEP ORDERS THEM (2026-12-07). Milliseconds of the
 * wall clock did, and the wall clock steps (NTP steps any offset over 0.4 s, a
 * leap second repeats one): on it alone "last seen before the listing, then
 * ended" and "launched after it, the clock stepped back" look the same, and a
 * live session was dropped. The row's last write and the listing (read BEFORE
 * the listing is asked, so a launch racing it is after it) carry the daemon's
 * monotonic clock and the id of its run (updatedAtMono + updatedRun,
 * listedAtMono + listedRun): from the SAME run they decide, the same instant
 * alive. The row's are believed only as the same write as its seconds stamp
 * (updatedAtMs in updatedAt's second: an older daemon that moved updatedAt left
 * them behind). Anything else (two runs, an older daemon's stamps) is the
 * whole-second rule, where the listing's own second counts, and there a
 * wall-clock millisecond (updatedAtMs, listedAtMs) may keep a row alive, never
 * drop one.
 */
function aliveAtLoss(row, watch) {
  if (!watch || !Array.isArray(watch.names)) return true;
  if (watch.names.includes(row && row.name)) return true;
  const at = Number(watch.listedAt);
  const rowMs = msStamp(row && row.updatedAtMs, (sec) => sec === Number(row.updatedAt));
  const rowMono = rowMs !== null ? monoStamp(row.updatedAtMono, row.updatedRun) : null;
  const atMono = monoStamp(watch.listedAtMono, watch.listedRun);
  if (rowMono && atMono && rowMono.run === atMono.run) return rowMono.at >= atMono.at;
  // ⚠ A ROW THIS RUN WROTE, AGAINST A LISTING FROM AN EARLIER RUN (or an older daemon's, which has no
  // run): the write is later than the listing, whatever the wall clock did across the restart — a
  // relaunch into the old server before this run's first pass, with the clock stepped back, read as
  // "last seen before the listing" and a live session was dropped. Alive.
  if (rowMono && rowMono.run === THIS_RUN && (!atMono || atMono.run !== THIS_RUN)) return true;
  if (Number.isFinite(at) && Number(row && row.updatedAt) >= at) return true;
  const atMs = msStamp(watch.listedAtMs, (sec) => sec <= at);
  return rowMs !== null && atMs !== null && rowMs >= atMs;
}

/** A monotonic stamp and the run that took it as `{ at, run }`, or null when either is missing or junk. */
function monoStamp(at, run) {
  return Number.isSafeInteger(at) && at >= 0 && typeof run === 'string' && run.length > 0 && run.length <= 64 ? { at, run } : null;
}

/**
 * [ms] as a millisecond stamp, or null when it is not one (missing, junk, an
 * older daemon's) or its whole second fails [fits] — a millisecond that is not
 * the same write as its seconds stamp is not believed.
 */
function msStamp(ms, fits) {
  return Number.isSafeInteger(ms) && ms > 0 && fits(Math.floor(ms / 1000)) ? ms : null;
}

/**
 * One conversation is resumed at most once in a run: of the rows sharing a
 * claudeSessionId only one is kept — a project's lead or member
 * ([inProject](row) true) before any plain row, then the one seen most
 * recently (updatedAt, then the later session); the others are `{ name, kept }`
 * in `ended`. Rows with no id are all kept. → `{ keep, ended }`, keep in the
 * order given.
 *
 * ⚠ NEVER A PROJECT ROW ENDED FOR A PLAIN ONE. An ended row is dropped, and a
 * project whose lead or member has no row left is ended by the projects
 * reconcile: the 2026-11-29 harm. A project row that loses to another project
 * row on the same conversation comes back as `{ name, kept, project: true }`:
 * held — not brought back, never dropped.
 */
function onePerConversation(rows, inProject = () => false) {
  const best = new Map();
  const rank = (r) => (inProject(r) ? 1 : 0);
  const newer = (a, b) => rank(a) - rank(b) || (Number(a.updatedAt) || 0) - (Number(b.updatedAt) || 0)
    || (Number(a.createdAt) || 0) - (Number(b.createdAt) || 0) || String(a.name).localeCompare(String(b.name));
  for (const r of rows || []) {
    const id = r && r.claudeSessionId;
    if (!id) continue;
    if (!best.has(id) || newer(r, best.get(id)) > 0) best.set(id, r);
  }
  const keep = [];
  const ended = [];
  for (const r of rows || []) {
    const id = r && r.claudeSessionId;
    if (!id || best.get(id) === r) keep.push(r);
    else ended.push({ name: r.name, kept: best.get(id).name, ...(inProject(r) ? { project: true } : {}) });
  }
  return { keep, ended };
}

/** The causes that say nothing about the stop: what a later look never writes over one that does. */
const SAYS_NOTHING = new Set(['no-unit', 'unknown']);

/**
 * The cause a row keeps when a later look reads [read] for it and it carries
 * [recorded]: a cause the journal said (oom, signal, exit-code, normal) is
 * never replaced by one that says nothing (no-unit, unknown) — a daemon
 * restarted after the loss may no longer know the unit, or read a journal that
 * has moved on, and that is no reason to forget why the sessions were lost.
 * Any other reading replaces it; no reading keeps it.
 */
function keepCause(recorded, read) {
  if (!read) return recorded || null;
  if (recorded && !SAYS_NOTHING.has(recorded) && SAYS_NOTHING.has(read)) return recorded;
  return read;
}

/** `{ ok: true }`, or `{ ok: false, sinceMs }` while the last automatic run STARTED less than [windowMs] ago. */
function stormGuard({ lastAutoAt, now, windowMs }) {
  const last = Number(lastAutoAt);
  if (!Number.isFinite(last) || last <= 0) return { ok: true };
  const since = Number(now) - last;
  return since < windowMs ? { ok: false, sinceMs: since } : { ok: true };
}

// ---- the push texts ----------------------------------------------------------

/** 3:07 PM: the local wall clock, built by hand (ICU's en-US puts a narrow no-break space before PM). */
function clock(ms) {
  const d = new Date(Number(ms));
  if (Number.isNaN(d.getTime())) return 'an unknown time';
  const h = d.getHours() % 12 || 12;
  return `${h}:${String(d.getMinutes()).padStart(2, '0')} ${d.getHours() < 12 ? 'AM' : 'PM'}`;
}

const WORDS = { oom: 'out of memory', signal: 'killed by a signal', 'exit-code': 'exited with an error', unknown: 'cause unknown' };
function causeWords(cause) { return WORDS[cause] || WORDS.unknown; }

const sessions = (n) => `${n} ${n === 1 ? 'session' : 'sessions'}`;
const isAre = (n) => (n === 1 ? 'is' : 'are');

/** a, b and 3 more: a list that never runs past [max] names. */
function list(names, max = 8) {
  const all = [...(names || [])];
  return all.length <= max ? all.join(', ') : `${all.slice(0, max).join(', ')} and ${all.length - max} more`;
}

/**
 * An automatic run begins. [at] is when the daemon NOTICED the stop (a listing
 * comes once a minute), never claimed as the moment it stopped.
 */
function startText({ at, cause, count }) {
  const tail = count === 1 ? 'Bringing back 1 session on its own conversation.'
    : `Bringing back ${count} sessions on their own conversations, smallest first.`;
  return `The terminal server stopped (noticed at ${clock(at)}, ${causeWords(cause)}). ${tail}`;
}

/** 30 minutes, 1 minute, 45 seconds. */
function duration(ms) {
  const s = Math.max(1, Math.round(Number(ms) / 1000) || 0);
  if (s < 60) return `${s} ${s === 1 ? 'second' : 'seconds'}`;
  const m = Math.round(s / 60);
  return `${m} ${m === 1 ? 'minute' : 'minutes'}`;
}

/** Where a held session's conversation still runs, in words: `{ session }`, `{ pid }`, or neither. */
function whereText(h) {
  if (h && h.session) return `in the session ${h.session}`;
  if (h && Number(h.pid) > 0) return `in pid ${Number(h.pid)}`;
  return 'in a Claude process outside tmux';
}

/**
 * The sessions HELD — not brought back because their conversation still runs
 * elsewhere (`[{ name, session } | { name, pid } | { name }]`), and where:
 * "a is held: its conversation still runs in pid 4242". Never offered as ones
 * that can be brought back: they stay lost, for the restore route once the
 * other one has ended.
 */
function heldText(held) {
  const all = [...(held || [])];
  if (all.length === 1) return `${all[0].name} is held: its conversation still runs ${whereText(all[0])}`;
  return `${all.length} are held, their conversations still running elsewhere: ${list(all.map((x) => `${x.name} (${whereText(x)})`))}`;
}

/**
 * A run ended: how many THIS run recreated ([back]: a name a person made again
 * meanwhile is not back), who came back without a conversation, who was running
 * again already, who is held (its conversation runs elsewhere), who could not,
 * who is still kept.
 */
function endText({ total, back, fresh = [], live = [], held = [], failed = [], kept = [], keptWhy = 'memory', waitMs = 30 * 60_000 }) {
  const parts = [back === total
    ? `${total} of ${total} ${total === 1 ? 'session is' : 'sessions are'} back`
    : `${back} of ${total} ${isAre(back)} back`];
  if (fresh.length) {
    parts.push(`${list(fresh)} started without ${fresh.length === 1 ? 'its' : 'their'} conversation (nothing on disk to resume)`);
  }
  if (live.length) parts.push(`${list(live)} ${live.length === 1 ? 'was' : 'were'} running again already`);
  if (held.length) parts.push(heldText(held));
  if (failed.length) parts.push(`${failed.length} could not be recreated: ${list(failed)}`);
  if (kept.length) {
    const why = keptWhy === 'memory' ? `memory stayed low for ${duration(waitMs)}` : 'the terminal server stopped again';
    parts.push(`${kept.length} ${isAre(kept.length)} kept and can be brought back (${why}): ${list(kept)}`);
  }
  return `${parts.join('; ')}.`;
}

/**
 * A REBOOT run ended with sessions still down: every one of the run's [total]
 * named — the ones [back] (names; a bare count names none), the ones of them
 * that came back without their conversation ([fresh]), the ones [kept] (lost,
 * for the restore route: memory stayed under the floor, or they could not be
 * recreated), and the ones [held] (heldText: their conversation runs elsewhere
 * — never offered as ones that can be brought back). null when none is kept or
 * held: that is restartText's. [cut], [from] and [to] as there.
 */
function rebootText({ total, back, fresh = [], kept = [], held = [], cut = [], from = null, to = null }) {
  if (!kept.length && !held.length) return null;
  const names = Array.isArray(back) ? back : null;
  const n = names ? names.length : Number(back) || 0;
  const parts = [`After the restart, ${n} of ${sessions(total)} ${isAre(total === 1 ? 1 : n)} back${names && names.length ? `: ${list(names)}` : ''}`];
  if (fresh.length) {
    parts.push(`${list(fresh)} came back without ${fresh.length === 1 ? 'its' : 'their'} conversation (nothing on disk to resume)`);
  }
  if (kept.length) parts.push(`${kept.length} ${isAre(kept.length)} kept and can be brought back: ${list(kept)}`);
  if (held.length) parts.push(heldText(held));
  const away = awayWords({ from, to });
  return `${parts.join('; ')}.${cutText(cut)}${away ? ` The server was ${away}.` : ''}`;
}

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

/**
 * "down from 3:12 PM to 3:49 PM", with the days when it was not one day; ''
 * for under two minutes, and for times that cannot be (a clock that was wrong).
 */
function awayWords({ from, to }) {
  if (!(Number(from) > 0) || !(Number(to) - Number(from) >= 2 * 60_000)) return '';
  const days = [from, to].map((ms) => { const d = new Date(Number(ms)); return `${d.getDate()} ${MONTHS[d.getMonth()]}`; });
  const on = (i) => (days[0] === days[1] && to - from < 86_400_000 ? '' : ` on ${days[i]}`);
  return `down from ${clock(from)}${on(0)} to ${clock(to)}${on(1)}`;
}

/** The sessions whose answer was cut, after a space, or ''. They are back and do nothing until somebody writes to them. */
function cutText(cut) {
  return cut && cut.length ? ` In the middle of an answer when it stopped, waiting for you now: ${list(cut)}.` : '';
}

/**
 * A REBOOT run ended and left nobody down (#94): when the server was away
 * ([from], [to]: ms, or not known), how many of the run's [total] are back
 * ([back]: names), the ones of them without their conversation ([fresh]), the
 * ones that somebody had running again already ([live]), and the ones that
 * were in the middle of an answer ([cut]). null when none was brought back.
 */
function restartText({ total, back, fresh = [], live = [], cut = [], from = null, to = null }) {
  const n = back.length;
  if (!n) return null;
  const parts = [n < total ? `${n} of ${sessions(total)} ${isAre(n)} back` : n === 1 ? `The session ${back[0]} is back` : `All ${n} sessions are back`];
  if (fresh.length) {
    parts.push(`${list(fresh)} came back without ${fresh.length === 1 ? 'its' : 'their'} conversation (nothing on disk to resume)`);
  }
  if (live.length) parts.push(`${list(live)} ${live.length === 1 ? 'was' : 'were'} running again already`);
  const away = awayWords({ from, to });
  return `${away ? `It was ${away}. ` : ''}${parts.join('; ')}.${cutText(cut)}`;
}

/**
 * The sessions are kept, not brought back by themselves, and why: `normal` (a
 * person's stop), `storm` (the last automatic run began less than [stormMin]
 * minutes ago), `busy` (a run is still going), `refused` (no server could be
 * started for them).
 */
function keptText({ at, cause, count, why, stormMin = 30 }) {
  const kept = `${sessions(count)} ${isAre(count)} kept and can be brought back.`;
  const t = `noticed at ${clock(at)}`;
  if (why === 'normal') return `The terminal server was shut down (${t}). ${kept}`;
  if (why === 'storm') {
    return `The terminal server stopped again (${t}, ${causeWords(cause)}), less than ${stormMin} minutes after the last automatic restore began. ${kept}`;
  }
  if (why === 'busy') return `The terminal server stopped again (${t}, ${causeWords(cause)}) while sessions were still being brought back. ${kept}`;
  return `The terminal server stopped (${t}, ${causeWords(cause)}), and a new one could not be started. ${kept}`;
}

// ---- the route -----------------------------------------------------------------

const NAME_RE = /^[A-Za-z0-9_][A-Za-z0-9_.-]{0,49}$/;

/**
 * `POST /v1/sessions/restore`'s body against the names lost now: `{ names }` —
 * every lost one when the body names none — or `{ error }` (the 400). Every
 * name given must be lost; a name that is not even a session name is not
 * echoed back.
 */
function restoreRequest(body, lostNames) {
  const lost = new Set(lostNames || []);
  if (!body || typeof body !== 'object' || Array.isArray(body)) return { error: 'the body must be a JSON object' };
  if (body.names === undefined || body.names === null) {
    return lost.size ? { names: [...lost] } : { error: 'no session is lost with its tmux server' };
  }
  if (!Array.isArray(body.names) || !body.names.length || body.names.length > 500) {
    return { error: 'names must be a list of 1 to 500 session names' };
  }
  const out = [];
  for (const n of body.names) {
    if (typeof n !== 'string' || !n) return { error: 'names must be a list of session names' };
    if (!lost.has(n)) {
      return { error: NAME_RE.test(n) ? `"${n}" is not a session lost with its tmux server` : 'a name in names is not a session lost with its tmux server' };
    }
    if (!out.includes(n)) out.push(n);
  }
  return { names: out };
}

module.exports = {
  autoRestorable, waitsForPerson, causeFromJournal, memFloor, parseMeminfo, extraGapMs, restoreOrder, stormGuard, aliveAtLoss, onePerConversation,
  keepCause, clock, causeWords, startText, endText, heldText, rebootText, restartText, keptText, restoreRequest, GiB,
};
