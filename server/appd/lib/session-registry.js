'use strict';
const { nameFlag } = require('./session-names');
const { launchFolder } = require('./seedstate');
// A durable list of the tmux sessions worth bringing back after the box reboots.
//
// tmux keeps a session alive only as long as its server process lives, and the
// server lives in its own systemd scope (see ensureTmuxServerScope in the daemon),
// so an ordinary `systemctl restart huginn-appd` leaves every session untouched.
// A POWER CUT or a host reboot is different: the server dies with everything else,
// and Claude Code's own transcripts are the only thing left — a conversation you
// could `claude --resume` if you still knew its session id and which tmux session
// it belonged to. This registry is that missing map, written to DATA_DIR (which
// survives the reboot) so the daemon can recreate each session on the way back up.
//
// The per-session STATE files the title hook writes cannot serve this: they live
// under /run, which is tmpfs and is wiped by the very reboot we exist for. So the
// id is copied into DATA_DIR here while the session is alive, and read back from
// DATA_DIR after the reboot.
//
// This module is the pure decision half — merge, prune, plan, command. The daemon
// owns the fs and tmux I/O around it, and unit tests drive these directly.

// The auth flow's throwaway session (server sign-in). It is never a conversation
// worth resuming and recreating it would relaunch a login prompt nobody asked for.
// ⚠ AND THE THREE THE STATE DIRECTORY OWNS. The title hook keeps its prompt
// sidecars in STATE_DIR/.ask, /.plan and /.compacting; before they were
// dot-prefixed those were `ask`, `plan` and `compacting`, sharing a namespace
// with the flat per-session state files — so a session called `plan` either
// never got a state file (its JSON was moved INTO the directory, and the app
// showed it with no state, no transcript and no conversation, forever) or, in
// the other create order, stopped EVERY session on the host from getting a
// sidecar at all. The prefix makes the collision impossible; these stay
// reserved so nobody can reintroduce it, and because they are confusing names
// for a session on a host whose state words are exactly those.
const RESERVED = new Set(['login', 'ask', 'plan', 'compacting']);

// A Claude Code session id is a v4-shaped uuid; findTranscriptFile gates on the
// same shape. Validating it here is also what makes it safe to drop into the shell
// string tmux runs — nothing but [0-9a-f-] can reach the command line.
const UUID_RE = /^[0-9a-f-]{36}$/;

function isReserved(name) { return RESERVED.has(name); }

// ---- the server a session lived in (2026-11-29) ---------------------------
//
// ⚠⚠ A SESSION LOST WITH ITS SERVER IS NOT A SESSION THAT ENDED. The tmux
// server was OOM-killed and every session died with it; the next server that
// answered was a NEW one, and to it every recorded name was "no such session".
// That is tmux's own word from a living server, after the confirm window — the
// rule the reconciles wait on — so within a minute every row here was pruned
// and two projects were archived for a lead that was "gone". A server that a
// session never lived in cannot say it ended.
//
// So every live row carries the server it was last seen in: tmux's `#{pid}`
// AND `#{start_time}` (the pid alone can be reused; the start time alone is one
// second wide). "Gone" is believed only from that same server. A row whose
// server is gone and another one answering is LOST WITH ITS SERVER: it is kept
// for a restore (`lostAt`, `lostServer`), never pruned or archived for, and
// dropped only once it has waited LOST_KEEP_S without coming back — and never
// while an open project counts it (the daemon's reconcile decides that). A row
// whose server STILL RUNS behind the one answering (a swept socket, a second
// server on its path) is held, not lost: its session has not died. A row with
// no server recorded (written by an older daemon) keeps the old rule.

/**
 * How long a row lost with its server is kept for a restore, in seconds —
 * unless it is the lead or a member of a project that is not archived, which
 * keeps it until a person restores, reopens or ends that project.
 */
const LOST_KEEP_S = 7 * 24 * 60 * 60;

function posInt(v) {
  if ((typeof v !== 'number' && typeof v !== 'string') || v === '') return null;
  const n = Number(v);
  return Number.isSafeInteger(n) && n > 0 ? n : null;
}

/** `{ pid, start }` from a server's two parts, or null unless both are whole and positive. */
function serverFrom(pid, start) {
  const p = posInt(pid);
  const s = posInt(start);
  return p && s ? { pid: p, start: s } : null;
}

/** The server a row was last seen alive in, or null (an older daemon's row, or nothing usable). */
function serverOf(row) {
  return row && typeof row === 'object' ? serverFrom(row.serverPid, row.serverStart) : null;
}

/** One server is the same pid AND the same start time. Two unknowns are not a match. */
function sameServer(a, b) {
  return !!a && !!b && a.pid === b.pid && a.start === b.start;
}

/** The identity a probe printed (`#{pid}\t#{start_time}`, its first non-empty line), or null. */
function parseServer(text) {
  const line = String(text || '').split('\n').map((l) => l.trim()).find(Boolean);
  if (!line) return null;
  const parts = line.split('\t');
  return parts.length === 2 ? serverFrom(parts[0], parts[1]) : null;
}

/** Whether a row is marked lost with its server. */
function isLost(row) {
  return !!row && typeof row === 'object' && posInt(row.lostAt) !== null;
}

/** Whether a lost row has waited out LOST_KEEP_S (strictly older than it). */
function lostExpired(row, now, keepS = LOST_KEEP_S) {
  return isLost(row) && Number(now) - Number(row.lostAt) > keepS;
}

/** A unix-seconds stamp as local wall-clock time, `YYYY-MM-DD HH:MM:SS`, for a log line. */
function localTime(sec) {
  const d = new Date(Number(sec) * 1000);
  if (Number.isNaN(d.getTime())) return String(sec);
  const two = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${two(d.getMonth() + 1)}-${two(d.getDate())} `
    + `${two(d.getHours())}:${two(d.getMinutes())}:${two(d.getSeconds())}`;
}

/**
 * The hold a lost (or not yet marked, but foreign-server) row is probed to:
 * `{ gone: null, lost: true, why, lostServer }`. `why` names the row's LAST
 * SIGHTING — updatedAt, which only a live listing moves — and says so: it is
 * not the moment the server stopped, only the last time it was seen running
 * (a pass or more before). Nothing in it changes from pass to pass: the
 * projects reconcile says a hold once per distinct reason.
 */
function lostHold(row, server) {
  const at = posInt(row && row.updatedAt);
  return {
    gone: null,
    lost: true,
    why: at ? `it was in a tmux server that is gone (last seen ${localTime(at)}) — kept for restore`
      : 'it was in a tmux server that is gone — kept for restore',
    lostServer: server || null,
  };
}

/**
 * The hold for a row whose recorded server STILL RUNS while another one
 * answers (a swept socket with a second server started on its path): its
 * session has not died, so it is not lost — `{ gone: null, why }`, held, and
 * nothing marks it. Its pid alone names it; nothing in it changes from pass to
 * pass, so it is said once.
 */
function strandedHold(server) {
  return { gone: null, why: `the tmux server it was in (pid ${server.pid}) still runs but is not the one answering` };
}

/**
 * Whether a probe's verdict is a living server's "no current target": it has
 * no sessions at all. Proof of an end only from the server the session lived
 * in — a new, empty server says the same to every name.
 */
function saysNoSessions(verdict) {
  return verdict.gone === null && /^no current target/i.test(String(verdict.why || ''));
}

/**
 * A probe's `{ gone, why }` (lib/tmux-socket.js probeVerdict), read against the
 * server the row was last seen in. `here` is the identity of the server that
 * answered the probe, printed in the same tmux call ([parseServer]); `row` is
 * the registry row, or null.
 *
 *   * a row marked lost: held for restore, whatever a probe said (the daemon
 *     does not even ask);
 *   * tmux has the session: kept, in whichever server;
 *   * NO ROW AT ALL: the verdict as it was — unless [ended], an end proved
 *     from the server its row named before the row went (endMemory's recall,
 *     `{ pid, start, at }`), names the server that answered, and that server
 *     has no sessions left ("no current target"): the server it ended in is
 *     still up and still empty, so it ended. Nothing else changes: another
 *     server, an unknown one or a timeout holds as before, and "can't find
 *     session" with no row was already an end;
 *   * no server recorded (an older daemon's row): the verdict as it was;
 *   * the answering server unknown: a "gone" is held — it cannot be compared;
 *   * the SAME server: the verdict as it was — a real end is an end;
 *   * ANOTHER server, whatever it said ("can't find session", or an empty
 *     one's "no current target"): lost with its server, held for restore —
 *     unless `serverRuns(pid)` (the daemon's look at /proc) says the recorded
 *     server still runs, which is a hold that marks nothing ([strandedHold]).
 *     "Another server answered" is not "its server is gone" (2026-10-27: the
 *     socket was swept, a second server started on its path, and the first
 *     ran on with every session in it).
 */
function endedVerdict(v, here, row, serverRuns = null, ended = null) {
  if (isLost(row)) return lostHold(row, serverFrom(row.lostServer && row.lostServer.pid, row.lostServer && row.lostServer.start));
  const verdict = v && typeof v === 'object' ? v : { gone: null, why: 'not probed' };
  if (verdict.gone === false) return verdict;
  const was = serverOf(row);
  if (!was) {
    const endedIn = !row && ended && typeof ended === 'object' ? serverFrom(ended.pid, ended.start) : null;
    if (sameServer(endedIn, here) && saysNoSessions(verdict)) {
      return { gone: true, why: `the tmux server it ended in has no sessions left (the end was confirmed ${localTime(ended.at)})` };
    }
    return verdict;
  }
  if (!here) {
    return verdict.gone === true ? { gone: null, why: 'tmux did not say which server answered' } : verdict;
  }
  if (sameServer(was, here)) {
    // The server this row lived in is alive and has NO sessions left: tmux then
    // answers has-session with "no current target" instead of "can't find
    // session", and on its own that is no proof (a new, empty server says the
    // same to every name). From the SAME server it is: the session really
    // ended. Held instead, the row of a host's last session stayed forever, and
    // the next restore would bring back a session somebody had ended.
    if (saysNoSessions(verdict)) {
      return { gone: true, why: 'the tmux server it lived in has no sessions left' };
    }
    return verdict;
  }
  // Not asked when the ANSWERING server holds the recorded pid (reused, with
  // another start time): one pid is one process, so the recorded server cannot
  // run there, and the title found would be the new server's own.
  if (typeof serverRuns === 'function' && here.pid !== was.pid && serverRuns(was.pid)) return strandedHold(was);
  return lostHold(row, was);
}

// ---- an end, remembered past its row (2026-12-04) --------------------------
//
// ⚠ THE LEAD THAT WAS ITS SERVER'S LAST SESSION. A server outlives its last
// session (exit-empty off) and then answers every name with "no current
// target": an end only from the server the session lived in, which its row
// names (endedVerdict). The registry reconcile pruned the row on that word;
// the projects reconcile asked about the lead next, found no row to compare
// servers with, and held, so the project read "active" with a dead lead for
// as long as the empty server ran. Which reconcile asked first decided it.
//
// So an end proved from the server the row named is remembered, in memory,
// for ENDED_KEEP_S: that server and the time. A name with NO row is read
// against it (endedVerdict's `ended`), and only that same server, alive and
// still empty, confirms the end; nothing else it says changes. A crash, a
// swept socket or a new server never writes one (none of them is the row's
// own server confirming an end), a name live again is forgotten, and a
// restart forgets everything: never a write sooner than the row would have
// allowed, only the one the race between the two reconciles lost.
//
// ⚠ A NOTE NEVER OUTLIVES A SIGHTING (2026-12-04, hostile check). Only the
// registry pass forgot a note, but the projects pass decides from its own
// listing: the lead ended as X's last session (noted), a second server took
// the socket path, the lead was made again there and listed by the projects
// pass only, that server's socket went, and X answered again, empty, inside
// the keep: the note archived a project whose lead was running. Every place
// the daemon learns a name is alive now forgets its note (`forget`: the
// listings through rememberBorn, a launch, tmux saying it has it), and a
// question asked before such a sighting can no longer write one (`ask`).
// The keep is on a monotonic clock: a wall clock stepped back made a note
// sleep and wake later. The wall time is kept to say when the end was
// confirmed, and a wall clock that reads before it drops the note.

/** How long an end proved from the same server is remembered after the proof, in seconds. */
const ENDED_KEEP_S = 10 * 60;

/** Seconds on a clock that never steps (process.hrtime): what a note's keep is measured on. */
function monoSeconds() {
  return Number(process.hrtime.bigint() / 1000n) / 1e6;
}

/**
 * The daemon's memory of the ends it proved from the same server.
 *
 *   * `ask()`, before the tmux question that may prove an end: the moment it
 *     was asked, for note();
 *   * `note(name, server, now, asked)` records one: a whole `{ pid, start }`,
 *     the wall time `now` in unix seconds, and the monotonic time the keep is
 *     measured on. Refused (false) for anything less, and when the name was
 *     seen alive at or after `asked`: the end that question proved is not the
 *     last word about the name. A note drops the stale ones;
 *   * `recall(name, now)` gives a copy of `{ pid, start, at }` while the note
 *     is at most `keepS` old on the monotonic clock and the wall clock `now`
 *     does not read before it; a note that fails either is dropped, so it never
 *     sleeps and wakes;
 *   * `forget(name)`: the name was seen alive. Its note goes, and a question
 *     asked before this moment cannot write one.
 *
 * [clock] is the monotonic clock in seconds (a test's own, or process.hrtime).
 */
function endMemory(keepS = ENDED_KEEP_S, clock = monoSeconds) {
  const ends = new Map();    // name -> { pid, start, at, t }
  const seen = new Map();    // name -> monotonic time of the last sighting
  const fresh = (e, now, t) => {
    const wall = Number(now);
    return Number.isFinite(wall) && wall >= e.at && Number.isFinite(t) && t >= e.t && t - e.t <= keepS;
  };
  return {
    ask() { return clock(); },
    note(name, server, now, asked = null) {
      const srv = server && typeof server === 'object' ? serverFrom(server.pid, server.start) : null;
      const at = posInt(now);
      const t = clock();
      if (typeof name !== 'string' || !name || !srv || !at) return false;
      for (const [n, e] of ends) if (!fresh(e, at, t)) ends.delete(n);
      for (const [n, s] of seen) if (t - s > keepS) seen.delete(n);
      if (asked !== null && !(seen.has(name) ? Number(asked) > seen.get(name) : Number.isFinite(Number(asked)))) return false;
      ends.set(name, { pid: srv.pid, start: srv.start, at, t });
      return true;
    },
    recall(name, now) {
      const e = ends.get(name);
      if (!e) return null;
      if (!fresh(e, now, clock())) { ends.delete(name); return null; }
      return { pid: e.pid, start: e.start, at: e.at };
    },
    forget(name) {
      ends.delete(name);
      seen.set(name, clock());
    },
    get size() { return ends.size; },
  };
}

/**
 * The registry with [name] marked lost with [server] at [now] — once; updatedAt
 * is left as the last sighting. [boot], the kernel's boot id when the mark is
 * made, goes on as `lostBoot`: what tells a later start of the daemon whether
 * the machine has rebooted since.
 */
function markLost(registry, name, server, now, boot = null) {
  const prev = registry && registry[name];
  if (!prev || typeof prev !== 'object' || isLost(prev)) return registry;
  const srv = server ? serverFrom(server.pid, server.start) : null;
  return { ...registry, [name]: { ...prev, lostAt: now, lostServer: srv, ...(boot ? { lostBoot: boot } : {}) } };
}

/**
 * The rows lost with their server, as a restore after the loss needs them:
 * `{ name, claudeSessionId, cwd, lostAt, lostServer }`, oldest session first
 * (restorePlan's order).
 */
function lostRows(registry) {
  return Object.values(registry && typeof registry === 'object' ? registry : {})
    .filter((e) => isLost(e) && e.name)
    .sort((a, b) => (Number(a.createdAt) || 0) - (Number(b.createdAt) || 0))
    .map((e) => ({
      name: e.name,
      claudeSessionId: e.claudeSessionId || null,
      cwd: e.cwd || null,
      lostAt: e.lostAt,
      lostServer: e.lostServer || null,
    }));
}

/**
 * Why a lost row's server stopped, as a restore after the loss recorded it
 * (`lostCause`, lib/lost-restore.js), or null: not lost, or no restore has
 * looked yet.
 */
function lostCauseOf(row) {
  return isLost(row) && typeof row.lostCause === 'string' ? row.lostCause : null;
}

/**
 * The registry with [fields] set on each named row that is LOST — a restore's
 * `lostCause`, its `restorePending` (a field given as undefined is removed).
 * Any other row, and a name with no row, is left alone: a row that came back
 * (live again, its marks cleared) must not be marked by a restore that looked
 * before it did.
 */
function setLostFields(registry, names, fields) {
  const next = { ...(registry || {}) };
  for (const name of names || []) {
    const row = next[name];
    if (!isLost(row)) continue;
    const r = { ...row };
    for (const [k, v] of Object.entries(fields || {})) {
      if (v === undefined) delete r[k]; else r[k] = v;
    }
    next[name] = r;
  }
  return next;
}

/** The rows a restore run still has to bring back (`restorePending`), oldest first. */
function pendingRows(registry) {
  return Object.values(registry && typeof registry === 'object' ? registry : {})
    .filter((e) => e && e.name && !isReserved(e.name) && e.restorePending === true)
    .sort((a, b) => (Number(a.createdAt) || 0) - (Number(b.createdAt) || 0));
}

/** The marks a restore after the loss leaves on a row, all of them: what a row that runs again loses. */
const LOST_MARKS = ['lostAt', 'lostServer', 'lostCause', 'restorePending', 'lostBoot'];

/**
 * Folds the live tmux sessions into the stored registry: records ones not seen
 * before, fills in a claudeSessionId/cwd once the title hook has written it, and
 * moves updatedAt. Sessions created outside the daemon (`cc`, the interactive
 * launcher) are picked up here rather than at a create route they never hit.
 *
 * Deliberately ADD-ONLY. Dropping ended sessions is pruneDead's job and a separate
 * step, because the restore path has to read the registry at a moment when NOTHING
 * is live yet — folding "not live -> drop" into the merge would erase everything a
 * reboot is supposed to bring back.
 *
 * An id/cwd, once known, is sticky: a later merge whose state read came back empty
 * (the /run file is gone, or the hook has not rewritten it yet) keeps the value it
 * had rather than blanking it.
 */
function mergeLive(registry, live, now, nowMs = null, mono = null) {
  const next = { ...registry };
  // The listing's millisecond, when it is the same reading as [now]: what
  // tells a row last seen earlier in the same second as a later listing from
  // one launched after it (lib/lost-restore aliveAtLoss). Never made up from
  // [now], and an older one is never carried: without it the row has none.
  const ms = Number.isSafeInteger(nowMs) && Math.floor(nowMs / 1000) === now ? nowMs : null;
  // [mono] `{ run, at }`: the same reading on the daemon's monotonic clock and
  // the run that took it, what orders this write against a listing of the same
  // run whatever the wall clock did. Recorded only with the millisecond (the
  // pair is believed as the same write as updatedAt), never carried.
  const mark = ms !== null && mono && Number.isSafeInteger(mono.at) && mono.at >= 0
    && typeof mono.run === 'string' && mono.run.length > 0 && mono.run.length <= 64
    ? { updatedAtMono: mono.at, updatedRun: mono.run } : null;
  for (const s of live || []) {
    if (!s || !s.name || isReserved(s.name)) continue;
    const prev = next[s.name];
    // The server this listing saw it in, whole, or the one recorded before.
    const server = serverFrom(s.serverPid, s.serverStart) || serverOf(prev);
    const launchCwd = (prev && prev.launchCwd) || launchFolder({ transcript: s.transcript, cwd: s.cwd });
    next[s.name] = {
      name: s.name,
      createdAt: (prev && prev.createdAt) || s.createdAt || now,
      claudeSessionId: s.claudeSessionId || (prev && prev.claudeSessionId) || null,
      cwd: s.cwd || (prev && prev.cwd) || null,
      // The folder it was STARTED in, set once and kept (#93): `cwd` follows
      // every `cd` of the session, and a relaunch belongs in this one.
      // For one this daemon did not start, read off its transcript's own folder.
      ...(launchCwd ? { launchCwd } : {}),
      // When APPD last recreated this session (a reboot restore), or null for
      // one that has simply been running. Carried through the merge because
      // this function rebuilds an entry from an explicit field list and anything
      // not named here evaporates on the next reconcile — which for this field
      // would silently turn "restored, so the CLI's usage-limit wait died with
      // the old process" back into "armed", and auto-resume would then wait 90
      // seconds for a continuation nobody is going to send.
      restoredAt: (prev && prev.restoredAt) || null,
      // The runtime generation this session was launched under (lib/runtime.js),
      // recorded at launch and carried for the same reason as `restoredAt`:
      // anything not named here evaporates on the next reconcile, and a session
      // whose generation evaporated would read stale and be cycled for nothing.
      runtimeGen: (prev && prev.runtimeGen) || null,
      runtimeClaude: (prev && prev.runtimeClaude) || null,
      // The names this daemon gave its Claude Code (launch `--name`, queued
      // `/rename`; lib/session-names withOwnName), and the address a queued
      // `/rename` must still reach (`{want, from, at, triedAt}`, the address
      // reconcile): carried for the same reason, or a restart forgets both. And
      // a rename's wish (`{want, at, born, from}`), kept when no registry read
      // came back for its /rename: the reconcile takes it back after a restart.
      ...(prev && Array.isArray(prev.claudeNames) ? { claudeNames: prev.claudeNames } : {}),
      ...(prev && prev.address ? { address: prev.address } : {}),
      ...(prev && prev.addressWish ? { addressWish: prev.addressWish } : {}),
      // The person's own /rename title, the description (D13 fix c), likewise,
      // with the Claude session id of the conversation it names (D13 fix d).
      ...(prev && typeof prev.description === 'string'
        ? { description: prev.description, descriptionSessionId: prev.descriptionSessionId || null } : {}),
      // The tmux server it was last seen alive in (pid + start time), stamped on
      // every pass and carried like `restoredAt` when a listing has none: what
      // lets a later "no such session" be believed only from that same server.
      serverPid: server ? server.pid : null,
      serverStart: server ? server.start : null,
      // ⚠ `lostAt` / `lostServer` are deliberately NOT carried: a row that is
      // live is not lost, so a lost name back in a listing (restored, or made
      // again) comes out of this merge with its marks cleared — and so do a
      // restore's `lostCause` and `restorePending` (LOST_MARKS).
      updatedAt: now,
      ...(ms !== null ? { updatedAtMs: ms } : {}),
      ...(mark || {}),
    };
  }
  return next;
}

/**
 * Drops the entries whose session is no longer live — the ones that ended without
 * going through the kill path (a bare `exit`, a closed `cc` window). Returns the
 * trimmed registry and the names removed, for a log line.
 *
 * ⚠ ONLY call this against a CLEAN tmux listing. A failed `list-sessions` must
 * never reach here: read as "nothing is live" it would empty the registry in one
 * tick, and the next reboot would then restore nothing. The daemon skips the whole
 * reconcile when the listing errors — the same failure-to-observe guard listSessions
 * carries, learned the same way.
 *
 * ⚠ AND A CLEAN LISTING IS STILL ONE LOOK (2026-11-06: one came back empty while
 * every session was alive). The daemon passes `liveNames` PLUS every recorded name
 * whose absence it has not confirmed — missing from every listing for its window
 * (lib/absence.js) and then `tmux has-session` saying there is no such session —
 * so a row goes only on that confirmation, never because one listing lacked it.
 */
function pruneDead(registry, liveNames) {
  const set = liveNames instanceof Set ? liveNames : new Set(liveNames || []);
  const next = {};
  const removed = [];
  for (const [name, entry] of Object.entries(registry || {})) {
    if (set.has(name)) next[name] = entry;
    else removed.push(name);
  }
  return { next, removed };
}

/**
 * The sessions to recreate at boot: everything recorded that is not already live
 * and not reserved, oldest first so the list comes back in roughly the order it
 * grew.
 *
 * `liveNames` is the crux of not double-creating. On a cold boot the tmux server
 * is gone and the set is empty, so every recorded session is planned. On an
 * appd-only restart the server survived, every session is already in the set, and
 * this returns nothing — which is exactly right, because they never died.
 */
function restorePlan(registry, liveNames) {
  const set = liveNames instanceof Set ? liveNames : new Set(liveNames || []);
  const plan = [];
  for (const entry of Object.values(registry || {})) {
    if (!entry || !entry.name || isReserved(entry.name)) continue;
    if (set.has(entry.name)) continue;
    plan.push(entry);
  }
  plan.sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
  return plan;
}

/**
 * The registry's entries, newest session first: by `createdAt`, then
 * `updatedAt`, then the later-recorded entry first.
 *
 * ⚠ NOT BY `updatedAt` ALONE (2026-11-03). mergeLive stamps EVERY live entry's
 * updatedAt on each reconcile pass, so on a host whose reconcile has run they
 * all share one value (27 entries at the same second, measured) and a sort on
 * it changes nothing: the create dialog's "recent" directories came out in the
 * order the entries were first written — the newest session's directory last,
 * and past the list's cap, gone. `createdAt` is kept through every merge.
 */
function newestFirst(registry) {
  return Object.values(registry || {})
    .map((entry, at) => ({ entry, at }))
    .filter(({ entry }) => entry && typeof entry === 'object')
    .sort((a, b) => (Number(b.entry.createdAt) || 0) - (Number(a.entry.createdAt) || 0)
      || (Number(b.entry.updatedAt) || 0) - (Number(a.entry.updatedAt) || 0)
      || b.at - a.at)
    .map(({ entry }) => entry);
}

/**
 * The shell command a restored tmux session runs. Resumes by id when we have a
 * valid one AND its transcript is still on disk; otherwise a plain `claude`, which
 * is the create route's own default — a named session back in the right place is
 * worth more than no session when there is nothing left to resume.
 *
 * `hasTranscript` is passed in because that is an fs check the caller already knows
 * how to make (findTranscriptFile); keeping it out of here keeps the module pure.
 * The tail (`exec "$SHELL" -l`) mirrors the create route exactly, so a resumed
 * session that exits drops to a login shell the same way a fresh one does.
 *
 * `autocompact` is a project session's context ceiling, already range- and
 * version-checked by the daemon (a resumed conversation does not keep it); only
 * a positive whole number is passed, anything else leaves the command as it was.
 *
 * `name` is what `--name` gets (the tmux name, or a project member's
 * `<slug>/<role>`), version-checked by the daemon. Any name rides, shell-quoted
 * (session-names nameFlag: spaces, quotes, `$(…)`, a leading dash), so nothing in
 * it reaches a shell as syntax; one launchName refuses is left off.
 */
function resumeCommand(entry, hasTranscript, { autocompact = null, name = null } = {}) {
  const id = entry && entry.claudeSessionId;
  const canResume = !!id && UUID_RE.test(id) && !!hasTranscript;
  const launch = canResume ? `claude --resume ${id}` : 'claude';
  const ceiling = Number.isSafeInteger(autocompact) && autocompact > 0 ? ` --autocompact ${autocompact}` : '';
  return { canResume, command: `${launch}${ceiling}${nameFlag(name)}; exec "$SHELL" -l` };
}

/**
 * This daemon run and its monotonic clock, `{ run, at }`: a random id made once
 * per process, and microseconds since the process started. A row's last write
 * and a listing taken by ONE run are ordered by `at`, never by the wall clock,
 * which steps (mergeLive, lib/lost-restore aliveAtLoss). Kept here rather than
 * in the daemon's own scope, so its functions reach it through this module.
 */
const DAEMON_RUN = require('node:crypto').randomUUID();
function runClock() { return { run: DAEMON_RUN, at: Math.floor(performance.now() * 1000) }; }

/**
 * The sessions whose rows this run took off for they have ended, and when (runClock).
 *
 * ⚠ A LISTING THAT WAS ASKED FOR BEFORE THAT STILL HAS THEM. It wrote them down again as running, for a minute or two; a machine that
 * went down in that time brought them back at its next start, empty, though they had been ended or archived.
 */
const removedAt = new Map();
function noteRemoved(name) { removedAt.set(name, runClock().at); }
/** The names taken off since [asked] (runClock), when a listing was asked for. Those from before it are forgotten: listings come one by one. */
function removedSince(asked) {
  for (const [name, at] of removedAt) if (at < asked.at) removedAt.delete(name);
  return [...removedAt.keys()];
}

/** The stamps mergeLive moves on every row a listing saw: a sighting, not a change. */
const SIGHTING_FIELDS = ['updatedAt', 'updatedAtMs', 'updatedAtMono', 'updatedRun'];

/**
 * How long a sighting alone may wait to be written (P10b, 2026-12-09).
 *
 * ⚠ THE SIGHTING IS A HEARTBEAT, so it is written late, never dropped. Its
 * readers: lostHold's "last seen" (a lost row's last sighting), and the order
 * of rows (onePerConversation, newestFirst), where a row seen later must stay
 * later. aliveAtLoss does not need it pass by pass: a pass that stamps a row
 * also lists it in the loss watch, the same reading. So the reconcile writes
 * the file when anything else changed, when the set of rows it sees changed
 * (a row that stops being seen keeps an older stamp than every row still seen,
 * as before), and otherwise at every SIGHTING_PASSES-th reconcile pass, never
 * less often than this: on disk, a seen row's stamp is at most that plus a pass
 * old. Counted in passes, a shorter pass (a test's) shortens it with it, so a
 * reader that reasons in passes sees the same rhythm at any pass length.
 */
const SIGHTING_REFRESH_S = 300;
const SIGHTING_PASSES = 5;
// The reconcile's pass, read as huginn-appd.js reads RECONCILE_MS (60 s unless set).
const RECONCILE_PASS_MS = Math.max(200, Math.min(60_000, Number(process.env.HUGINN_APPD_RECONCILE_MS) || 60_000));

/** [v] as text with its keys sorted and undefined fields left out (JSON's own rule), for a comparison. */
function canon(v) {
  if (Array.isArray(v)) return `[${v.map((x) => (x === undefined ? 'null' : canon(x))).join(',')}]`;
  if (v && typeof v === 'object') {
    return `{${Object.keys(v).sort().filter((k) => v[k] !== undefined)
      .map((k) => `${JSON.stringify(k)}:${canon(v[k])}`).join(',')}}`;
  }
  const s = JSON.stringify(v);
  return s === undefined ? 'null' : s;
}

/**
 * True when [next] differs from [prev] (the registry as read from disk) only in
 * the sighting stamps of the rows named in [seen] (the names the listing saw):
 * a write of [next] would only move those. Key order does not count. Any other
 * difference (a field, a row added or dropped, a mark set or cleared, a stamp
 * on a row the listing did not see) is a change.
 */
function onlySightingsMoved(prev, next, seen) {
  const names = seen instanceof Set ? seen : new Set(seen || []);
  const a = prev && typeof prev === 'object' ? prev : {};
  const b = next && typeof next === 'object' ? next : {};
  const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
  const strip = (row, name) => {
    if (!names.has(name) || !row || typeof row !== 'object') return row;
    const out = { ...row };
    for (const f of SIGHTING_FIELDS) delete out[f];
    return out;
  };
  for (const k of new Set([...Object.keys(a), ...Object.keys(b)])) {
    if (!own(a, k) || !own(b, k)) return false;
    if (canon(strip(a[k], k)) !== canon(strip(b[k], k))) return false;
  }
  return true;
}

// The reconcile's last registry write (one per process): the names that pass
// saw, and when. The bound is SIGHTING_PASSES passes (5 min at the 60 s pass),
// at most SIGHTING_REFRESH_S; a test may set it outright (HUGINN_APPD_SIGHTING_MS).
let sightingWrite = { seen: null, atMs: 0 };
const SIGHTING_REFRESH_MS = Math.max(200, Math.min(SIGHTING_REFRESH_S * 1000,
  Number(process.env.HUGINN_APPD_SIGHTING_MS) || SIGHTING_PASSES * RECONCILE_PASS_MS));
const seenKey = (seen) => [...(seen || [])].sort().join('\n');

/**
 * True when a reconcile pass must write [next] over [prev] (as read from disk):
 * something besides the sightings of the names in [seen] changed, the set of
 * names seen is not the one the last write saw, or that write is
 * SIGHTING_REFRESH_MS old. After a write, sightingWritten(seen, nowMs).
 */
function sightingWriteDue(prev, next, seen, nowMs) {
  return !onlySightingsMoved(prev, next, seen) || seenKey(seen) !== sightingWrite.seen
    || Math.abs(nowMs - sightingWrite.atMs) >= SIGHTING_REFRESH_MS;
}
function sightingWritten(seen, nowMs) { sightingWrite = { seen: seenKey(seen), atMs: nowMs }; }

module.exports = {
  onlySightingsMoved, sightingWriteDue, sightingWritten, SIGHTING_REFRESH_S, SIGHTING_PASSES, SIGHTING_REFRESH_MS, SIGHTING_FIELDS,
  mergeLive, runClock, noteRemoved, removedSince, pruneDead, restorePlan, newestFirst, resumeCommand, isReserved, RESERVED, UUID_RE,
  LOST_KEEP_S, serverOf, sameServer, parseServer, isLost, lostExpired, localTime, endedVerdict, markLost, lostRows,
  setLostFields, pendingRows, lostCauseOf, LOST_MARKS, ENDED_KEEP_S, endMemory,
};
