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
function peerNameFor(rows, sessionId, tmuxName) {
  if (!sessionId) return null;
  let best = null;
  for (const r of rows || []) {
    if (!r || r.sessionId !== sessionId || r.alive === false || r.entrypoint !== 'cli') continue;
    if (!best || (Number(r.startedAt) || 0) >= (Number(best.startedAt) || 0)) best = r;
  }
  const name = best && typeof best.name === 'string' ? best.name.trim().slice(0, 200) : '';
  return name && name !== tmuxName ? name : null;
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
    opts: { automated: true, origin: 'rename', kind: 'rename', submit: true, bareCaret: true },
  };
}

module.exports = { LAUNCH_NAME_RE, launchName, nameFlag, peerNameFor, describeSession, renameSend };
