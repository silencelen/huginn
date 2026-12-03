'use strict';
// One name per session (docs/design/session-names.md). The tmux session name is
// THE name: the apps, tmux, the status line, Claude Code's ListAgents and
// SendMessage all use it. Every huginn launch passes `--name <tmux name>` (a
// project member `--name <slug>/<role>`), the rename route queues `/rename
// <new name>` so the address follows, and a title somebody gave the session
// with /rename becomes its description, never its address.
//
// This module is the pure half: the rule a name must pass to ride a launch
// command, the peer-name join, the description choice and the queued
// `/rename`. The daemon owns the fs, tmux and the send queue. No requires, so
// runtime.js, session-registry.js and archive.js can all use it.

/**
 * A name that may follow `--name` as ONE bare shell word: a tmux name
 * (`[A-Za-z0-9_][A-Za-z0-9_.-]{0,49}`, the route grammar) or a project's
 * `<slug>/<role>`. No quote, space, `$`, backtick or `;` can pass, and nothing
 * starts with a dash, so the value can never be read as a flag or as shell.
 */
const LAUNCH_NAME_RE = /^[A-Za-z0-9_][A-Za-z0-9_.-]{0,49}(?:\/[A-Za-z0-9_][A-Za-z0-9_.-]{0,49})?$/;

/** The name if it passes LAUNCH_NAME_RE, else null: a launch then simply goes without `--name`. */
function launchName(name) {
  return typeof name === 'string' && LAUNCH_NAME_RE.test(name) ? name : null;
}

/** ` --name <name>` for a command line, or '' when the name does not pass the rule. */
function nameFlag(name) {
  const n = launchName(name);
  return n ? ` --name ${n}` : '';
}

/**
 * Claude Code's own name for a session (its peer address), when it is NOT the
 * session's tmux name; null when they match or nothing is known.
 *
 * ⚠ JOINED BY `sessionId` ONLY. The native row's `tmux` field is inherited
 * `$TMUX`: socket-blind, duplicated across nested launches and wrong for a
 * `claude -p` (lib/projects.js header). Only a live row (`alive !== false`) of
 * an interactive run (`entrypoint === 'cli'`) counts.
 */
function peerNameFor(rows, sessionId, tmuxName, { pid = null, expected = null } = {}) {
  const best = liveRowFor(rows, sessionId, { pid });
  const name = best && typeof best.name === 'string' ? best.name.trim().slice(0, 200) : '';
  // Drift is a name other than the session's ADDRESS: its tmux name, or for a
  // project member its `<slug>/<role>`, which legitimately differs from it.
  return name && name !== tmuxName && name !== expected ? name : null;
}

/**
 * The live native row of one Claude Code session, joined by `sessionId` only
 * (peerNameFor's rule). With two (a nested or restarted launch), the pane's own
 * Claude Code (`pid`, lib/runtime pickClaudePid) wins; failing that, the newest.
 */
function liveRowFor(rows, sessionId, { pid = null } = {}) {
  if (!sessionId) return null;
  let best = null;
  for (const r of rows || []) {
    if (!r || r.sessionId !== sessionId || r.alive === false || r.entrypoint !== 'cli') continue;
    if (pid != null && Number(r.pid) === Number(pid)) return r;
    if (!best || (Number(r.startedAt) || 0) >= (Number(best.startedAt) || 0)) best = r;
  }
  return best;
}

/**
 * The session's description line: the title somebody gave it with /rename,
 * when that is not one of the session's own names, else Claude Code's
 * `ai-title` as before.
 *
 * `renamed` is `custom-title.json` beside the transcript, which only /rename
 * writes (a `--name` resume leaves it alone); `customTitle` is the transcript's
 * last `custom-title` record, for a Claude Code that keeps no such file. A
 * `--name` launch writes a `custom-title` of the huginn name, and the queued
 * `/rename` writes one too: `selfNames` (the tmux name, and a project member's
 * `<slug>/<role>`) are never a description.
 */
function describeSession({ selfNames = [], renamed = null, customTitle = null, aiTitle = null } = {}) {
  const self = new Set((selfNames || []).filter((s) => typeof s === 'string').map((s) => s.trim()));
  for (const t of [renamed, customTitle]) {
    const s = typeof t === 'string' ? t.trim() : '';
    if (s && !self.has(s)) return s.slice(0, 200);
  }
  return aiTitle || null;
}

/**
 * What the rename route queues after tmux has renamed a session: the text, and
 * the send-queue options. The AUTOMATED lane on purpose: it waits for a turn
 * boundary and for a dialog to close (a person's lane would type mid-turn), and
 * `bareCaret` holds it while somebody's draft is in the box.
 */
function renameSend(name) {
  const n = launchName(name);
  if (!n) return null;
  return {
    text: `/rename ${n}`,
    // `localCommand`: it says nothing to the model, so the person speaking in
    // the turn it waits behind does not drop it (typing.dropReason).
    opts: { automated: true, origin: 'rename', kind: 'rename', submit: true, bareCaret: true, localCommand: true },
  };
}

/**
 * The names this daemon gave a session's Claude Code (its former tmux names,
 * which its launches passed as `--name`, and each queued `/rename`), newest
 * last, the last OWN_NAMES_KEEP. Kept on the
 * session's registry entry: none of them is ever its description, because
 * Claude Code's `custom-title.json` keeps the name the daemon's own /rename
 * wrote long after the session moved on.
 */
const OWN_NAMES_KEEP = 8;
function withOwnName(list, name) {
  const prev = Array.isArray(list) ? list.filter((s) => typeof s === 'string' && s && s !== name) : [];
  return typeof name === 'string' && name ? [...prev, name].slice(-OWN_NAMES_KEEP) : prev.slice(-OWN_NAMES_KEEP);
}

/**
 * What the address reconcile does about one session's wanted address (the
 * rename route records `{want, from}` on its registry entry):
 *   'done'    Claude Code's live name is the wanted one: the record goes.
 *   'yielded' somebody named it otherwise by hand (`nameSource: "user"`, a
 *             name that is neither the one it had nor one this daemon gave
 *             it): the record goes and the person's name stands.
 *   'wait'    nothing known yet, or tried less than `retryMs` ago.
 *   'send'    queue `/rename <want>` again.
 */
function addressStep({ want, from = null, own = [], live = null, liveSource = null, triedAt = 0, now = Date.now(), retryMs }) {
  if (!want) return 'done';
  if (typeof live !== 'string' || !live) return 'wait';
  if (live === want) return 'done';
  const ours = new Set([...(Array.isArray(own) ? own : []), from].filter(Boolean));
  if (liveSource === 'user' && !ours.has(live)) return 'yielded';
  return now - (Number(triedAt) || 0) < retryMs ? 'wait' : 'send';
}

module.exports = {
  LAUNCH_NAME_RE, launchName, nameFlag, peerNameFor, liveRowFor, describeSession, renameSend,
  OWN_NAMES_KEEP, withOwnName, addressStep,
};
