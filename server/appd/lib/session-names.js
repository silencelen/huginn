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
 * ⚠ EVERY NAME THE DAEMON CAN HOLD IS PASSED (D13 fix b). A launch used to
 * pass only names of one bare-word grammar and silently left the rest without
 * `--name`, so they lost their address: tmux names made by hand that the
 * registry restores (spaces, non-ASCII, `+`, `@`, even a leading dash), the
 * revive's suffixed names (up to 54 characters), an adopted member's native
 * name (Claude Code's, which can be a sentence). Now a name is refused only
 * for what no name can carry: a control character (C0, DEL, C1; a newline
 * would end the command), a lone surrogate (it has no UTF-8 spelling, so the
 * name Claude Code got would not be this one), nothing but blanks, or more
 * than LAUNCH_NAME_MAX characters. Everything else rides as ONE shell word,
 * single-quoted when it needs it (shellQuote), and a name that leads with a
 * dash goes as `--name=<name>` so it is never read as a flag (Claude Code
 * 2.1.322 registers `--name=-x` as "-x", and `--name 'a b'` as "a b",
 * measured on a private tmux server).
 */
const LAUNCH_NAME_MAX = 200;
const LAUNCH_NAME_BAD = /[\x00-\x1f\x7f-\x9f]|\p{Cs}/u;

/**
 * ⚠ THE QUOTING RULE (D13 fix c). tmux runs a pane's command through the login
 * shell's `-c`, and that shell need not be a POSIX sh: lib/runtime SHELLS counts
 * fish, and the csh family exists. Inside single quotes fish reads `\'` as a
 * quote and `\\` as one backslash, so the POSIX `'\''` idiom right after a
 * backslash ENDS the word: the name `x\';echo PWNED;'` ran `echo PWNED`. So a
 * launch name goes inside single quotes only when it holds no `'`, no `\` and
 * no `!`: without the first two, single quotes are literal in every POSIX shell
 * and in fish, and without `!` csh-family history expansion has nothing to act
 * on. A name holding any of them launches WITHOUT `--name` (the daemon says so
 * once per session): such names are rare, the launch still starts, and Claude
 * Code names the session itself (docs/design/session-names.md).
 */
const LAUNCH_NAME_HELD_OUT = /['\\!]/;

/**
 * The name if it can be a session's Claude Code address at all, else null. The
 * queued `/rename` uses this: it is typed into Claude Code, no shell reads it.
 */
function addressName(name) {
  if (typeof name !== 'string' || !name.trim()) return null;
  if (LAUNCH_NAME_BAD.test(name) || [...name].length > LAUNCH_NAME_MAX) return null;
  return name;
}

/** The name if a launch command can pass it, else null: a launch then simply goes without `--name`. */
function launchName(name) {
  const n = addressName(name);
  return n && !LAUNCH_NAME_HELD_OUT.test(n) ? n : null;
}

/** A name that would be an address but holds `'`, `\` or `!`: its launches go without `--name`. */
function quoteHeldOut(name) {
  return !!addressName(name) && LAUNCH_NAME_HELD_OUT.test(name);
}

/**
 * The argv words that give Claude Code `name`: `['--name', name]`, or
 * `['--name=<name>']` for a name that starts with a dash; [] for none.
 */
function nameArgv(name) {
  const n = launchName(name);
  if (!n) return [];
  return n.startsWith('-') ? [`--name=${n}`] : ['--name', n];
}

/**
 * ⚠ ONE WORD THAT POSIX SHELLS AND FISH READ THE SAME (D13 fix d). Runs of
 * other characters go inside single quotes, and each `'` and `\` goes OUTSIDE
 * them as `\'` and `\\`, which both families read the same outside quotes. The
 * POSIX `'\''` idiom alone kept a `\` inside the quotes, where fish reads `\'`
 * and `\\` as escapes: a replayed word ending in `\` (`C:\`) ended the next
 * quoted word under fish, and whatever followed ran as a command.
 */
function singleQuote(s) {
  return `'${String(s).replace(/['\\]/g, (c) => `'\\${c}'`)}'`;
}

/**
 * One word, safe for any login shell's `-c`: bare when it needs nothing, else
 * singleQuote. A bare word never starts with `=` or `%` (zsh expands `=cmd`,
 * fish `%self` there), so a name that rides bare is literal to every login
 * shell. Launch names keep their own rule besides (launchName holds out `'`,
 * `\` and `!`).
 */
function shellQuote(s) {
  const t = String(s);
  if (t === '') return "''";
  return /^[A-Za-z0-9_@+:,./-][A-Za-z0-9_@%+=:,./-]*$/.test(t) ? t : singleQuote(t);
}

/** ` --name <name>` for a command line, shell-quoted (nameArgv), or '' for no usable name. */
function nameFlag(name) {
  const words = nameArgv(name);
  return words.length ? ` ${words.map(shellQuote).join(' ')}` : '';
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
function describeSession({ selfNames = [], renamed = null, customTitles = null, customTitle = null, kept = null, aiTitle = null } = {}) {
  return personTitle({ selfNames, renamed, customTitles, customTitle }) || notSelf(selfNames, [kept]) || aiTitle || null;
}

/**
 * The person's own last /rename title, from what the session shows now, or
 * null. ⚠ THE LAST ONE THAT IS NOT THE SESSION'S OWN NAME (D13 fix c): the
 * daemon's queued `/rename <new name>` overwrites `custom-title.json` and adds
 * `custom-title` records of its own, so the file alone lost the description at
 * every rename in the app. `customTitles` is the transcript window's custom
 * titles, oldest first (lib/transcript); the newest that is not a self name
 * wins. The daemon keeps the answer on the registry entry (`kept` above), for
 * when the person's record has scrolled out of the window.
 */
function personTitle({ selfNames = [], renamed = null, customTitles = null, customTitle = null } = {}) {
  const titles = Array.isArray(customTitles) && customTitles.length ? [...customTitles].reverse() : [customTitle];
  return notSelf(selfNames, [renamed, ...titles]);
}

function notSelf(selfNames, list) {
  const self = new Set((selfNames || []).filter((s) => typeof s === 'string').map((s) => s.trim()));
  for (const t of list) {
    const s = typeof t === 'string' ? t.trim() : '';
    if (s && !self.has(s)) return s.slice(0, 200);
  }
  return null;
}

/**
 * What the rename route queues after tmux has renamed a session: the text, and
 * the send-queue options. The AUTOMATED lane on purpose: it waits for a turn
 * boundary and for a dialog to close (a person's lane would type mid-turn), and
 * `bareCaret` holds it while somebody's draft is in the box.
 */
function renameSend(name) {
  // addressName, not launchName: no shell reads a /rename, so a name the
  // quoting rule holds out of launches still becomes the address this way.
  const n = addressName(name);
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
  LAUNCH_NAME_MAX, addressName, launchName, quoteHeldOut, nameArgv, personTitle, singleQuote, shellQuote, nameFlag, peerNameFor, liveRowFor, describeSession, renameSend,
  OWN_NAMES_KEEP, withOwnName, addressStep,
};
