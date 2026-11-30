'use strict';
/**
 * Which systemd unit holds the tmux server, and which one a new server gets.
 *
 * ⚠⚠ 2026-11-29: A NAME THAT WAS HELD, AND A NAME THAT WAS HARD-CODED. After an
 * OOM kill, processes stuck in D state kept huginn-tmux.service loaded —
 * inactive, no main process, its transient fragment still there — for about
 * 45 minutes. A session started from the app ran `systemd-run
 * --unit=huginn-tmux`, systemd answered "Unit huginn-tmux.service was already
 * loaded or has a fragment file", and the daemon started the server inside
 * itself: every session in the daemon's cgroup and its read-only mount
 * namespace. The server then started by hand as huginn-tmux-2.service was
 * invisible to every unit-aware path, because each of them asked about
 * huginn-tmux.service by name.
 *
 * The decisions, all pure — the caller runs systemctl and reads /proc:
 *
 *   * pickUnit: a new server goes into the first FREE name of huginn-tmux,
 *     huginn-tmux-2 … huginn-tmux-9 (systemd has never heard of it). A name
 *     that is loaded, failed, masked or stopping is skipped. A name with a
 *     LIVING main process stops the pick: a server is alive there that tmux
 *     cannot reach, and a second one would strand every session in the first
 *     (2026-10-27). Nine names and no more: past that, a refusal, never a server
 *     inside the daemon.
 *   * unitFromCgroup + learned: the unit a running server is in, from its
 *     /proc/<pid>/cgroup — and it counts only when systemd says the server IS
 *     that unit's main process. A server started from an SSH login on a host
 *     without logind sits in ssh.service's cgroup; one inherited from an older
 *     daemon sits in huginn-appd.service's. Their main processes are sshd and
 *     the daemon, and the swept-socket recovery sends the unit's main process
 *     SIGUSR1. A server in a login scope (a `cc` over SSH) has no unit at all.
 *   * validUnit: every name that reaches an argv — a cgroup's, the remembered
 *     file's — is a plain `<name>.service`: never a path, never an option.
 */

const BASE = 'huginn-tmux';
const MAX_UNITS = 9;
const DEFAULT_UNIT = `${BASE}.service`;

/** huginn-tmux.service, huginn-tmux-2.service … huginn-tmux-9.service, in the order they are tried. */
function candidates(base = BASE, max = MAX_UNITS) {
  const out = [`${base}.service`];
  for (let n = 2; n <= max; n++) out.push(`${base}-${n}.service`);
  return out;
}

/** What `systemd-run --unit=` takes: the name without its `.service`. */
function runName(unit) {
  return String(unit).replace(/\.service$/, '');
}

/**
 * A plain service name, safe as one argv element: letters, digits and `@._-`,
 * ending in `.service`, not starting with `-` (an option) or `.`, at most 255
 * characters (systemd's own limit). No `/`, so never a path; no whitespace or
 * newline, so never two names, never a second line in a log.
 */
const UNIT_RE = /^[A-Za-z0-9@._-]+\.service$/;
function validUnit(name) {
  return typeof name === 'string' && name.length <= 255 && UNIT_RE.test(name)
    && !name.startsWith('-') && !name.startsWith('.');
}

/**
 * `systemctl show <units…> -p Id -p LoadState -p ActiveState -p MainPID`, read
 * into Id → { load, active, pid }. systemd prints one block per unit with a
 * blank line between, its properties in its own order. A pid that is not a
 * whole number is null.
 */
function parseShow(text) {
  const out = new Map();
  for (const block of String(text || '').split(/\n[ \t]*\n/)) {
    const props = {};
    for (const line of block.split('\n')) {
      const m = /^([A-Za-z]+)=(.*)$/.exec(line.trim());
      if (m) props[m[1]] = m[2];
    }
    if (!props.Id) continue;
    out.set(props.Id, {
      load: props.LoadState || null,
      active: props.ActiveState || null,
      pid: /^\d+$/.test(props.MainPID || '') ? Number(props.MainPID) : null,
    });
  }
  return out;
}

/**
 * One unit's state, as a pick reads it:
 *
 *   'free'     systemd has never heard of it (not-found, inactive, no pid):
 *              `systemd-run --unit=` can create it.
 *   'running'  it has a living main process (active, activating, reloading).
 *   'held'     anything else — loaded, failed, masked, a fragment left behind,
 *              or stopping with its main process stuck. systemd-run refuses it.
 *   null       systemd did not say.
 */
function unitState(s) {
  if (!s || !s.load || s.pid === null || s.pid === undefined) return null;
  if (s.pid > 0 && ['active', 'activating', 'reloading'].includes(s.active)) return 'running';
  if (s.pid === 0 && s.load === 'not-found' && (!s.active || s.active === 'inactive')) return 'free';
  return 'held';
}

/**
 * Which names a new server may be started as, from parseShow's answer:
 * `{ ok: true, units }` — every free name, in order, so one taken in a race
 * falls through to the next — or `{ ok: false, reason }`:
 *
 *   'running'  `unit` has a living main process `pid`: never a second server.
 *   'unknown'  systemd did not answer for `unit` (or at all).
 *   'held'     every name is held.
 */
function pickUnit(states, names = candidates()) {
  const free = [];
  for (const name of names) {
    const s = states && states.get(name);
    const st = unitState(s);
    if (st === null) return { ok: false, reason: 'unknown', unit: name };
    if (st === 'running') return { ok: false, reason: 'running', unit: name, pid: s.pid };
    if (st === 'free') free.push(name);
  }
  return free.length ? { ok: true, units: free } : { ok: false, reason: 'held' };
}

/** The refusal a failed pick answers with: the create route's 503, the log line, /v1/status. */
function refusal(pick, why = '', names = candidates()) {
  if (pick.reason === 'running') {
    return `tmux: ${pick.unit} is running a server (pid ${pick.pid}) that tmux cannot reach — `
      + 'not starting a second one beside it';
  }
  if (pick.reason === 'held') {
    return `tmux: every unit name from ${names[0]} to ${names[names.length - 1]} is held (loaded, failed or left `
      + 'with a fragment) — not starting a server inside this daemon; `systemctl reset-failed` or a stop frees one';
  }
  return `tmux: systemd could not say which ${BASE} unit is free (${why || 'no answer'}) — `
    + 'not starting a server inside this daemon';
}

/** systemd-run's own words for a name that is taken: the next name is tried, nothing else. */
function runHeld(stderr) {
  return /was already loaded or has a fragment file|Unit \S+ already exists/i.test(String(stderr || ''));
}

/** The refusal for a systemd-run that failed any other way. */
function runFailure(unit, stderr) {
  const said = String(stderr || '').trim().split('\n')[0].slice(0, 160) || 'systemd-run failed';
  return `tmux: could not start the server as ${unit} (${said}) — not starting it inside this daemon`;
}

/**
 * The unit a server is in, from the text of its /proc/<pid>/cgroup:
 *
 *   { kind: 'service', unit }  the deepest `.service` on its path, a plain name.
 *   { kind: 'outside' }        no service holds it: a login scope (a `cc` over
 *                              SSH), a slice, the root cgroup.
 *   { kind: 'rejected', why }  text this cannot vouch for: a name that fails
 *                              validUnit, a `.`/`..` segment, whitespace, a
 *                              line that is not a cgroup line (a newline in a
 *                              name splits one). Nothing comes out of it.
 *   { kind: 'unreadable' }     no text at all.
 *
 * cgroup v2 writes one line, `0::<path>`; v1 one per controller, read from its
 * `name=systemd` line, as lib/cgroup.js does.
 */
function unitFromCgroup(text) {
  const raw = String(text == null ? '' : text);
  if (!raw.trim()) return { kind: 'unreadable' };
  const lines = raw.split('\n').filter((l) => l !== '');
  let v2 = null;
  let v1 = null;
  for (const line of lines) {
    const m = /^(\d+):([^:]*):(\/.*)$/.exec(line);
    if (!m) return { kind: 'rejected', why: 'a line that is not a cgroup line' };
    if (m[1] === '0' && m[2] === '') v2 = m[3];
    else if (/(^|,)name=systemd(,|$)/.test(m[2])) v1 = m[3];
  }
  const p = v2 !== null ? v2 : v1;
  if (p === null) return { kind: 'rejected', why: 'no unified or name=systemd line' };
  if (p === '/') return { kind: 'outside' };
  const segs = p.slice(1).split('/');
  for (const seg of segs) {
    if (seg === '' || seg === '.' || seg === '..') return { kind: 'rejected', why: 'an empty, . or .. segment' };
    if (/[\s\0]/.test(seg)) return { kind: 'rejected', why: 'whitespace in a segment' };
  }
  let deepest = null;
  for (const seg of segs) if (/\.(?:service|scope|slice)$/.test(seg)) deepest = seg;
  if (!deepest || !deepest.endsWith('.service')) return { kind: 'outside' };
  if (!validUnit(deepest)) return { kind: 'rejected', why: 'not a plain unit name' };
  return { kind: 'service', unit: deepest };
}

/**
 * What a look at a running server teaches, given unitFromCgroup's verdict,
 * systemd's MainPID for that unit (null when it did not answer or was not
 * asked) and the server's own pid:
 *
 *   { unit: <name> }  the server IS that unit's main process: remember it.
 *   { unit: null }    no unit holds it — a login scope, or a unit whose main
 *                     process is something else (sshd, this daemon). Today's
 *                     semantics: the default name is the one asked.
 *   { keep: true }    nothing learned (systemd did not answer, the text was
 *                     rejected or unreadable): what is remembered stays.
 */
function learned(cg, mainPid, serverPid) {
  if (!cg || cg.kind === 'rejected' || cg.kind === 'unreadable') return { keep: true };
  if (cg.kind !== 'service') return { unit: null };
  if (mainPid === null || mainPid === undefined) return { keep: true };
  return Number(mainPid) === Number(serverPid) && Number(serverPid) > 0 ? { unit: cg.unit } : { unit: null };
}

/** The unit named by the remembered file's text, or null for anything but a plain name. */
function rememberedUnit(text) {
  let j;
  try { j = JSON.parse(String(text == null ? '' : text)); } catch { return null; }
  if (!j || typeof j !== 'object' || Array.isArray(j)) return null;
  return validUnit(j.unit) ? j.unit : null;
}

module.exports = {
  BASE, MAX_UNITS, DEFAULT_UNIT, candidates, runName, validUnit, parseShow, unitState, pickUnit,
  refusal, runHeld, runFailure, unitFromCgroup, learned, rememberedUnit,
};
