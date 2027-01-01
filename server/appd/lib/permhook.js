'use strict';
// PermissionRequest answering — the daemon's half of the hook protocol.
//
// Claude Code (>= 2.1.29x) runs a `PermissionRequest` hook for every tool prompt,
// AskUserQuestion included, and a hook that prints a decision ANSWERS it: the tool
// runs (or doesn't) and the TUI dialog closes itself. hooks/huginn-permission-hook
// is that hook. It writes the request where this module can read it and waits;
// /answer, when a person taps an option, writes the decision back here instead of
// typing a digit at the pane. Measured live on 2.1.296 (2026-10-10):
//
//   * allow                          -> the tool runs, the dialog closes
//   * allow + updatedInput.answers   -> AskUserQuestion gets the pick, no keys;
//     {"<question text>": "<label>"}    multi-select is the labels joined ", "
//   * ExitPlanMode                   -> an allow is consumed and IGNORED; plan
//                                       approval stays on the keystroke path
//   * the TUI dialog is drawn WHILE the hook waits, and answering it there does
//     NOT stop the hook — it lingers until its own deadline. A request file is
//     therefore evidence that a hook is alive, never that its prompt is.
//
// So every request is matched against the dialog actually on screen, EXACTLY,
// before anything is written: AskUserQuestion by its whole question text and its
// whole option list, a Bash prompt by its whole command against the dialog's own
// command block (the lines between its `╌╌╌` rules). No other tool takes the hook
// path — their dialog shapes were never captured — and when more than one live
// request matches, nothing does: an approval must bind to exactly one request
// (a prefix or basename match plus a
// newest-wins tie-break could route a Yes to a different, unseen tool call when
// parallel subagents — which share the session id — have prompts pending).
// Anything this module is not sure about returns null, and /answer types the
// digit exactly as it always has.
//
// Hand-off is two renames, so exactly one side owns an answer: appd renames
// `<id>.ans.tmp` -> `<id>.ans`; the hook claims it by renaming `<id>.ans` ->
// `<id>.taken`. If the hook has not claimed it within a moment, appd retracts it by
// renaming `<id>.ans` -> `<id>.retracted` — success means the hook never saw it and
// the keystroke path takes over; ENOENT means the hook won the race and the answer
// was delivered.

const fs = require('fs');
const path = require('path');
const { askTitle } = require('./pane');
const { isDrawnAs, withoutEdge, answersFrom, bareAnswer } = require('./drawn');

const PERM_DIRNAME = '.perm';
const ID_RE = /^[0-9]{6,25}-[0-9]{1,10}$/;
const BACK_MAX_AGE_MS = 24 * 60 * 60 * 1000;
const REQ_MAX_AGE_MS = 65 * 60 * 1000;   // past the hook's own 3600 s deadline

function permDir(stateDir, name) { return path.join(stateDir, PERM_DIRNAME, name); }

function pidAlive(pid) {
  try { process.kill(pid, 0); return true; } catch (e) { return e.code === 'EPERM'; }
}

const stripAnsi = (s) => String(s || '').replace(/\u001b\[[0-9;?]*[ -/]*[@-~]/g, '');
const norm = (s) => String(s || '').replace(/\s+/g, ' ').trim().toLowerCase();
/**
 * ⚠ THE COMMAND BLOCK IS THE AUTHORIZATION BINDING, and it is told by DRAWING the request's command as Claude Code would in a window that
 * wide (lib/drawn.js isDrawnAs), never by reading the rows back. Every looser form let a tap for the dialog on screen approve another
 * request, one that nobody saw: without its blanks `rm -rf ~/tmp/x` was `rm -rf ~ /tmp/x`, and without its line breaks a remark with a
 * command under it was that remark alone.
 *
 * One thing no drawing can tell: a line that is broken into rows looks like as many lines that end where those do. So `sure` asks for more:
 * that no other command would look like it. Where an answer, or the words over it, go by the request and not by the dialog, that is asked.
 */
function showsCommand(region, command, { sure = false } = {}) {
  const block = dialogCommandBlock(region);
  if (!command || block == null) return false;
  const rows = String(region).split('\n').map((r) => r.trim());
  const wide = Math.max(...rows.filter((r) => /^(?:─{10,}|╌{10,})$/.test(r)).map((r) => r.length));
  const as = isDrawnAs(command, block.split('\n'), wide);
  return sure ? as.sure : as.it;
}
/** Without what Claude Code draws in place of a sign that is not seen (`<U+200B>`). */
const lettersOf = (s) => String(s || '').replace(/<U\+[0-9A-F]{4,6}>/g, '').normalize('NFC').replace(/[^\p{L}\p{N}]+/gu, '');
/**
 * Has the dialog the letters of this command, however it draws its signs? For a WARNING that it has: said of one too many it does no harm, and
 * said of none somebody says yes without it. Never for an answer.
 */
function mayShow(region, command) {
  const block = dialogCommandBlock(region);
  const its = block == null ? '' : lettersOf(withoutEdge(block.split('\n')).rows.join(''));
  return !!its && its === lettersOf(command);
}

/** Requests whose hook process is still alive, oldest first. Never throws. */
function liveRequests(stateDir, name, { alive = pidAlive, now = Date.now() } = {}) {
  let files;
  try { files = fs.readdirSync(permDir(stateDir, name)); } catch { return []; }
  const out = [];
  for (const f of files) {
    if (!f.endsWith('.json')) continue;
    const id = f.slice(0, -5);
    if (!ID_RE.test(id)) continue;
    let r;
    try { r = JSON.parse(fs.readFileSync(path.join(permDir(stateDir, name), f), 'utf8')); } catch { continue; }
    if (!r || r.v !== 1 || r.id !== id || !Number.isInteger(r.pid) || typeof r.tool !== 'string') continue;
    if (!Number.isFinite(r.ts) || now - r.ts > REQ_MAX_AGE_MS || r.ts - now > 60_000) continue;
    if (!alive(r.pid)) continue;
    out.push(r);
  }
  return out.sort((a, b) => a.ts - b.ts);
}

const OPTION_ROW_RE = /^\s*(?:❯\s*)?\d{1,2}[.)]\s/;
const indentOf = (s) => /^\s*/.exec(String(s))[0].length;

/**
 * The dialog's CONTENT column: the least-indented option row from option 1 down.
 *
 * ⚠ WHY A RULE HAS TO SIT LEFT OF IT TO COUNT. The border and the dashed rules
 * that frame the command are glyphs a command can print too. Read by glyph, a
 * Bash command carrying its own `───` and `╌╌╌` rows moved the region's start
 * and the command block onto ITS rows, and the hand-off could then match a
 * different live request whose command was only the tail. Claude Code draws a
 * dialog's own rules at its edge and every content row (the command included)
 * one column in, so only a rule left of the options is the dialog's. A layout
 * with no such pad (0) is an AskUserQuestion's, never a Bash dialog's: it has a
 * region but no command block (dialogCommandBlock).
 */
function optionIndent(rows, first) {
  let min = Infinity;
  for (let i = first; i < rows.length; i++) {
    if (OPTION_ROW_RE.test(rows[i]) || bareAnswer(rows, i)) min = Math.min(min, indentOf(rows[i]));
  }
  return Number.isFinite(min) ? min : 0;
}
const structuralIn = (optIndent) => (row) => optIndent === 0 || indentOf(row) < optIndent;

/**
 * The dialog's own lines: from its top border (the full-width `───` rule the
 * TUI draws above every selector) down to the bottom of the pane. Without the
 * border, the last 30 lines.
 */
function dialogRegion(lines) {
  const plain = (lines || []).map(stripAnsi);
  const first = answersFrom(plain.map((l) => l.trimEnd()));
  if (first < 0) return plain.slice(-30).join('\n');
  const structural = structuralIn(optionIndent(plain, first));
  for (let i = first - 1; i >= 0; i--) {
    if (/^\s*─{20,}\s*$/.test(plain[i]) && structural(plain[i])) return plain.slice(i).join('\n');
  }
  return plain.slice(Math.max(0, first - 30)).join('\n');
}

/**
 * The Bash dialog's own command: the lines between the first two `╌╌╌` rules of
 * the dialog region that are the DIALOG's (see optionIndent), or null when the
 * region has no such block.
 */
function dialogCommandBlock(region) {
  const lines = String(region || '').split('\n');
  const first = answersFrom(lines.map((l) => l.trimEnd()));
  // ⚠ A BASH DIALOG PADS ITS CONTENT ONE COLUMN IN, so a region with no option
  // row, or with options at the very edge, has no command block at all. An
  // AskUserQuestion draws its first option at the edge, and read with no pad
  // every row of the model's own question text counted as the dialog's rules.
  const pad = first < 0 ? 0 : optionIndent(lines, first);
  if (pad === 0) return null;
  const structural = structuralIn(pad);
  const rules = [];
  for (let i = 0; i < lines.length && rules.length < 2; i++) {
    if (/^\s*╌{10,}\s*$/.test(lines[i]) && structural(lines[i])) rules.push(i);
  }
  if (rules.length < 2 || rules[1] - rules[0] < 2) return null;
  return lines.slice(rules[0] + 1, rules[1]).join('\n');
}

function askQuestion(req) {
  const qs = req && req.input && Array.isArray(req.input.questions) ? req.input.questions : [];
  return qs.length === 1 && qs[0] && typeof qs[0].question === 'string' ? qs[0] : null;
}

/** Rows the TUI adds under every AskUserQuestion; not part of the tool's options. The last is the only one since 2.1.355. */
const TUI_ASK_ROWS = new Set(['type something.', 'chat about this', 'type something else']);
const isAskRow = (o) => TUI_ASK_ROWS.has(norm(o && o.label));
const drawsAskRows = (prompt) => prompt.options.some(isAskRow);
/** Has the dialog (dialogRegion) the title of a question? Its rows alone do not say so while somebody writes an answer into one of them. */
function hasAskTitle(region) {
  const rows = String(region || '').split('\n');
  return /^─{20,}$/.test(rows[0].trim()) && !!askTitle(rows, 0, rows.length);
}

/** Does it ask for a permission: with a plain Yes first and a plain No, or with these two alone, in either order, where they have no numbers? */
function permits(prompt) {
  const labels = prompt.options.map((o) => o.label);
  return labels.includes('No') && (prompt.unnumbered ? labels.length === 2 && labels.includes('Yes') : labels[0] === 'Yes');
}
/** The same for one that is only looked at: the No of a page from the web has more words, and nobody is answered by that here. */
const wantsLeave = (prompt) => permits(prompt)
  || (prompt.options.some((o) => o.label.startsWith('No, and tell Claude')) && (prompt.unnumbered ? prompt.options.some((o) => o.label === 'Yes') : prompt.options[0].label === 'Yes'));

/**
 * Is this request EXACTLY the dialog on screen?
 * @param opts.askPending the session's hook says a question is waiting
 * @param opts.sure       no other command would be drawn like this one (showsCommand)
 */
function matchesPrompt(req, prompt, region, { askPending = false, sure = false } = {}) {
  if (!req || !prompt || !Array.isArray(prompt.options)) return false;
  if (req.tool === 'AskUserQuestion') {
    // One question only: a tabbed dialog is answered a tab at a time on the
    // pane, and the hook can only answer the whole tool call at once.
    const q = askQuestion(req);
    if (!q) return false;
    if (!norm(q.question) || norm(q.question) !== norm(prompt.question)) return false;
    const want = (Array.isArray(q.options) ? q.options : []).map((o) => norm(o && o.label));
    const got = prompt.options.map((o) => norm(o.label)).filter((l) => !TUI_ASK_ROWS.has(l));
    return want.length > 0 && want.length === got.length && want.every((l, i) => l === got[i]);
  }
  if (req.tool !== 'Bash') return false;
  // ⚠ ONLY A PERMISSION DIALOG ANSWERS A BASH REQUEST. A question's text is the
  // model's own: one that printed `╌╌╌` rows around a command and offered Yes
  // and No read as a Bash dialog showing that command, so a Yes tapped on the
  // QUESTION went to a live, unseen Bash request for it (a background agent's,
  // queued behind the question). While a question is on screen, by its own TUI
  // rows or by the hook's word that one is waiting, nothing here answers Bash.
  if (askPending || drawsAskRows(prompt) || hasAskTitle(region)) return false;
  if (!permits(prompt)) return false;
  return showsCommand(region, req.input && typeof req.input.command === 'string' ? req.input.command : '', { sure });
}

/**
 * The ONE request a tap on this dialog answers, or null. Zero matches or more
 * than one: null, and the tap goes to the keys.
 *
 * ⚠ AND NONE WHERE ONE THAT WAS HANDED BACK (`back`) ASKED FOR THE SAME: the dialog
 * is that one's, and those that wait here still are drawn nowhere. A Yes for the
 * first helper let the second one go on, and a No stopped it, with the question of
 * the first still on the screen.
 */
function pickRequest(reqs, prompt, region, { back = [], ...opts } = {}) {
  const hits = reqs.filter((r) => matchesPrompt(r, prompt, region, opts));
  return hits.length === 1 && !back.some((r) => matchesPrompt(r, prompt, region)) ? hits[0] : null;
}

function exactLabel(q, paneLabel) {
  const opts = Array.isArray(q.options) ? q.options : [];
  const p = String(paneLabel || '').replace(/…$/, '').trim();
  if (!p) return null;
  const exact = opts.find((o) => o && norm(o.label) === norm(p));
  return exact ? exact.label : null;
}

/**
 * The hook decision for a tap, or null when this tap should go to the keys.
 * @param choice {option: n} | {options: [n…]} — the /answer body, validated
 */
function decisionFor(req, prompt, choice) {
  const byNum = (n) => prompt.options.find((o) => o.number === n);
  if (req.tool === 'AskUserQuestion') {
    const q = askQuestion(req);
    if (!q) return null;
    let picked;
    if (Array.isArray(choice.options)) {
      if (!q.multiSelect) return null;
      picked = choice.options.map((n) => exactLabel(q, (byNum(n) || {}).label));
    } else {
      if (q.multiSelect) return null;
      picked = [exactLabel(q, (byNum(choice.option) || {}).label)];
    }
    // "Type something else" / "Chat about this" and anything we could not map: keys.
    if (!picked.length || picked.some((l) => !l)) return null;
    return {
      behavior: 'allow',
      updatedInput: { ...req.input, answers: { [q.question]: picked.join(', ') } },
    };
  }
  if (Array.isArray(choice.options)) return null;
  const label = (byNum(choice.option) || {}).label;
  if (label === 'Yes') return { behavior: 'allow' };
  if (label === 'No') {
    return { behavior: 'deny', message: 'The owner declined this from huginn.', interrupt: true };
  }
  // "Yes, and always allow …", "switch to auto mode": these change standing
  // permissions, which the keystroke path does exactly as the TUI defines.
  return null;
}

const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * Hand a decision to the waiting hook. Resolves true when the hook took it,
 * false when it did not (and the answer was withdrawn — the caller types keys).
 */
async function deliver(stateDir, name, req, decision, { waitMs = 2500, pollMs = 50 } = {}) {
  const dir = permDir(stateDir, name);
  const ans = path.join(dir, `${req.id}.ans`);
  const tmp = `${ans}.tmp`;
  const out = { hookSpecificOutput: { hookEventName: 'PermissionRequest', decision } };
  try {
    fs.writeFileSync(tmp, JSON.stringify(out), { mode: 0o600 });
    fs.renameSync(tmp, ans);
  } catch {
    try { fs.unlinkSync(tmp); } catch { /* never written */ }
    return false;
  }
  const by = Date.now() + waitMs;
  while (Date.now() < by) {
    if (!fs.existsSync(ans)) return true;
    await wait(pollMs);
  }
  try {
    fs.renameSync(ans, path.join(dir, `${req.id}.retracted`));
  } catch (e) {
    return e.code === 'ENOENT';            // claimed in the last instant: delivered
  }
  try { fs.unlinkSync(path.join(dir, `${req.id}.retracted`)); } catch { /* fine */ }
  return false;
}

/**
 * The names that have something parked here. A renamed session's old name is a link to its new one (moveRequests), for its hooks
 * alone, until a new session has that name: both have one folder then, and each takes what is of its own conversation
 * (ofSession).
 */
function names(stateDir) {
  try {
    return fs.readdirSync(path.join(stateDir, PERM_DIRNAME), { withFileTypes: true })
      .filter((e) => e.isDirectory() || (e.isSymbolicLink() && fs.existsSync(path.join(stateDir, e.name)))).map((e) => e.name);
  } catch { return []; }
}
/** Those of `reqs` that conversation `sessionId` asked; all of them while either is not known. */
const ofSession = (reqs, sessionId) => reqs.filter((r) => !sessionId || !r.sessionId || r.sessionId === sessionId);

/** Take a request away: it is over (lib/requestend.js). Its hook sees that the file is gone and leaves without a word. */
function drop(stateDir, name, id) {
  for (const f of [`${id}.json`, `${id}${BACK}`]) {
    try { fs.unlinkSync(path.join(permDir(stateDir, name), f)); } catch { /* not that one, or gone already */ }
  }
}

// ---- what is kept beside the requests ---------------------------------------
//
// Notes of the daemon's own, in the same folder so that they go where the requests go: with the session, over a restart of the
// daemon, and to the new name. `<id>.back.json` is a request that was handed back undecided and still stands, asked by Claude Code
// itself now; the title hook's own rules (its tool ran, its helper stopped) take it away like any other `*.json` there.
const BACK = '.back.json';
/** `.over`: how the last question ended. `.declined`: a helper's that was refused, and whether the session stands still since. `.alike`: lib/alike.js. */
const NOTES = new Set(['over', 'declined', 'alike']);

/** Only into a folder that is there: a session that has ended meanwhile gets none back. */
function put(stateDir, name, file, value) {
  const to = path.join(permDir(stateDir, name), file);
  const tmp = path.join(permDir(stateDir, name), `.${file.replace(/^\./, '')}.tmp`);
  try {
    fs.writeFileSync(tmp, JSON.stringify(value), { mode: 0o600 });
    fs.renameSync(tmp, to);
    return true;
  } catch { return false; }
}

function note(stateDir, name, what) {
  if (!NOTES.has(what)) return null;
  try {
    const o = JSON.parse(fs.readFileSync(path.join(permDir(stateDir, name), `.${what}`), 'utf8'));
    return o && o.v === 1 && Number.isFinite(o.at) ? o : null;
  } catch { return null; }
}
/** `value` null takes it away. */
function setNote(stateDir, name, what, value) {
  if (!NOTES.has(what)) return false;
  if (value) return put(stateDir, name, `.${what}`, { v: 1, ...value });
  try { fs.unlinkSync(path.join(permDir(stateDir, name), `.${what}`)); return true; } catch { return false; }
}

/** `req` was handed back to Claude Code (pass) at `at`. */
function keepHandedBack(stateDir, name, req, at) {
  const { pid, suggestions, ...rest } = req;   // eslint-disable-line no-unused-vars
  return put(stateDir, name, `${req.id}${BACK}`, { ...rest, at });
}
/** The requests that were handed back and are not known to be over, oldest first. */
function handedBack(stateDir, name, { now = Date.now() } = {}) {
  let files;
  try { files = fs.readdirSync(permDir(stateDir, name)); } catch { return []; }
  const out = [];
  for (const f of files) {
    if (!f.endsWith(BACK) || !ID_RE.test(f.slice(0, -BACK.length))) continue;
    try {
      const r = JSON.parse(fs.readFileSync(path.join(permDir(stateDir, name), f), 'utf8'));
      if (r && r.v === 1 && r.id === f.slice(0, -BACK.length) && Number.isFinite(r.ts) && Number.isFinite(r.at)
        && typeof r.tool === 'string' && now - r.at < BACK_MAX_AGE_MS) out.push(r);
    } catch { /* being written */ }
  }
  return out.sort((a, b) => a.at - b.at);
}

/**
 * A session got another name: its requests go with it. Their hooks were started under the old one and look there for their file
 * and their answer for as long as they wait, so the old name stays behind as a link; without that every question of a renamed
 * session was gone from the apps, and its hook with it.
 */
function moveRequests(stateDir, from, to) {
  if (from === to) return;
  const [a, b] = [permDir(stateDir, from), permDir(stateDir, to)];
  try { if (!fs.lstatSync(a).isDirectory()) return; } catch { return; }
  try {
    clearRequests(stateDir, to);
    fs.renameSync(a, b);
    fs.symlinkSync(to, a);
  } catch { /* half of it: what is not found is asked in the session's own screen */ }
}

/**
 * The links that no hook needs any more: nothing waits there that was parked before the rename. What a new session of that name
 * has parked meanwhile (`sessionOf`: name -> its conversation) goes into a folder of its own, in two steps with nothing between
 * them, so that its hook does not miss its file.
 */
function sweepLinks(stateDir, opts = {}) {
  let entries;
  try { entries = fs.readdirSync(path.join(stateDir, PERM_DIRNAME), { withFileTypes: true }); } catch { return; }
  for (const e of entries) {
    if (!e.isSymbolicLink()) continue;
    try {
      const made = fs.lstatSync(permDir(stateDir, e.name)).mtimeMs;
      const live = liveRequests(stateDir, e.name, opts);
      if (live.some((r) => r.ts <= made)) continue;
      const own = opts.sessionOf ? opts.sessionOf(e.name) : null;
      const its = own ? [...live, ...handedBack(stateDir, e.name)].filter((r) => r.sessionId === own) : [];
      const link = permDir(stateDir, e.name);
      if (!its.length) { fs.unlinkSync(link); continue; }
      const next = permDir(stateDir, `.${e.name}.new`);
      fs.rmSync(next, { recursive: true, force: true });
      fs.mkdirSync(next, { mode: 0o700 });
      const files = its.map((r) => (r.at ? `${r.id}${BACK}` : `${r.id}.json`));
      for (const f of files) fs.linkSync(path.join(link, f), path.join(next, f));
      const was = fs.realpathSync(link);
      fs.unlinkSync(link);
      fs.renameSync(next, link);
      for (const f of files) fs.unlinkSync(path.join(was, f));
    } catch { /* gone */ }
  }
}

/** Remove every request file for a name (a name changing hands). */
function clearRequests(stateDir, name) {
  try { fs.rmSync(permDir(stateDir, name), { recursive: true, force: true }); } catch { /* gone */ }
}

/**
 * Hand a parked request back to Claude Code UNDECIDED: the hook claims the
 * answer file, finds no allow/deny in it, prints nothing and exits 0 — exactly
 * its "no answer" path, minus the wait. For a background agent that is the CLI's
 * own decline ("couldn't be asked for here"), which lets the agent carry on and
 * report what it needed instead of sitting out the hook's hour.
 */
function pass(stateDir, name, req, opts = {}) {
  return deliver(stateDir, name, req, null, opts);
}

module.exports = {
  PERM_DIRNAME, permDir, liveRequests, dialogRegion, dialogCommandBlock, matchesPrompt, mayShow, permits, wantsLeave, isAskRow, drawsAskRows, hasAskTitle, pickRequest,
  decisionFor, deliver, pass, clearRequests,
  names, ofSession, drop, note, setNote, keepHandedBack, handedBack, moveRequests, sweepLinks,
};
