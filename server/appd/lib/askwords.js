'use strict';
// A question in the words of a notice: what Claude wants, then the START of the command or the path.
//
// A notice used to begin with the tool's name, or with whatever part of the dialog was on the pane: of a command longer than its
// window that is the END ("EOF"), under which nobody can say yes or no. So first comes what is wanted, in words of ours, then the
// beginning of the thing itself, and where that is not all of it, that it cannot be answered there.
//
// ⚠ ALL BUT OUR OWN WORDS IS SOMEBODY ELSE'S TEXT, and none of it may be read as ours ("It waits until 23:59."). A command stands
// on rows of its own behind a `$`, whatever else a tool is given on rows behind a `>`, and a name in the middle of our words is
// one row, in quotes unless it is a plain one. Signs that turn or hide what stands beside them are taken out and make it one that
// is answered in the app; so does a password, which a notice does not have (lib/secrets.js).

const path = require('path');
const { hideSecrets } = require('./secrets');

const TOO_LONG = 'Too long to answer here. Open it.';
const SECRET = 'A password or key is hidden here. Open it to answer.';
/** The words that only a notice may begin a row with. */
const OURS_RE = /^\s*(?:It waits|Too long to answer|A password or key is|(?:A helper w|W)ants to|Nobody answered a helper|A helper's question)/i;
/** So much of a command goes into a push, which other people's servers carry: no more than ever did. */
const ROOM = 200;
const ROWS = 4;
/** Of a longer one no more than this is looked at: what is shown stands far before it. */
const LOOK = 32_000;
const START_ROWS = 2;
/** Signs that are not seen, or that turn or break the row they are in: by their kind, and those that are drawn as nothing. */
const HIDING_RE = /(?![\t\n])[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}\u034f\u115f\u1160\u17b4\u17b5\u2800\u3164\uffa0\u{e0100}-\u{e01ef}]/u;
const HIDING_ALL_RE = new RegExp(HIDING_RE.source, 'gu');
/** What follows so many blanks is out of sight. */
const BLANKS_RE = /[^\S\n]{5,}/g;
const ANSI_RE = /\u001b\[[0-9;?]*[ -/]*[@-~]/g;
const isStr = (v) => typeof v === 'string' && v.trim() !== '';
const cut = (s, n) => (s.length > n ? `${s.slice(0, n - 1).trimEnd()}…` : s);

/** 16:59, by this computer's clock. */
function clock(ms) {
  const d = new Date(ms);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
}
const waits = (until) => (Number.isFinite(until) ? `It waits until ${clock(until)}.` : null);

/** What a permission request wants, in words. `removes`: Claude Code asks because of what the command deletes. */
function wants(q, { removes = false } = {}) {
  const i = q.input || {};
  const who = q.agentId ? 'A helper wants to' : 'Wants to';
  const file = isStr(i.file_path) ? i.file_path : isStr(i.notebook_path) ? i.notebook_path : null;
  const name = file && named(path.basename(file), 60);
  if (isStr(i.command)) return `${who} run a command${removes ? ' that deletes files' : ''}`;
  if (name && (q.toolName === 'Edit' || q.toolName === 'MultiEdit' || q.toolName === 'NotebookEdit')) return `${who} edit ${name}`;
  if (name && q.toolName === 'Write') return `${who} write ${name}`;
  if (name && q.toolName === 'Read') return `${who} read ${name}`;
  if (q.toolName === 'WebFetch') return `${who} open a web page`;
  if (q.toolName === 'WebSearch') return `${who} search the web`;
  const tool = named(String(q.toolName).replace(/^mcp__[^_]+(?:_[^_]+)*__/, ''), 60);
  return `${who} use ${tool}${q.mcpServer ? ` from ${named(q.mcpServer, 40)}` : ''}`;
}

/** A name for the middle of our words: one row, and in quotes when it is more than a plain one. */
function named(s, n) {
  const one = cut(clean(s).text.replace(/\s+/g, ' ').trim(), n);
  return /^[\p{L}\p{N}._+@~-]+…?$/u.test(one) ? one : `"${one.replace(/["“”„]/g, "'")}"`;
}

/** Somebody's text on rows of its own: without what hides or turns it (`odd`: there was some). */
function clean(s) {
  const plain = String(s).replace(ANSI_RE, '\u007f').replace(/\r\n?/g, '\n').replace(/\t/g, ' ');
  const odd = HIDING_RE.test(plain);
  return { text: (odd ? plain.replace(HIDING_ALL_RE, ' ') : plain).replace(BLANKS_RE, '    '), odd };
}

/**
 * The beginning of `s`, as `rows` behind their `mark`: `whole`, whether that is all of it, and `secret`, whether something in it
 * is hidden. That is done before it is cut: half a key is one, too.
 */
function start(s, { mark = '$', room = ROOM, hide = true } = {}) {
  const { text: said, odd } = clean(String(s).slice(0, LOOK));
  const text = hide ? hideSecrets(said) : said;
  const all = text.split('\n').map((r) => r.trimEnd()).filter((r) => r.trim());
  const whole = String(s).length <= LOOK && all.length <= ROWS && all.join('\n').length <= room;
  let rows = all;
  if (!whole) {
    const two = all.slice(0, START_ROWS).join('\n');
    rows = `${two.length > room - 1 ? two.slice(0, room - 1).trimEnd() : two}…`.split('\n');
  }
  return { rows: rows.map((r, k) => (k && mark === '$' ? '  ' : `${mark} `) + r), whole: whole && !odd, secret: text !== said };
}

const KNOWN = ['command', 'file_path', 'notebook_path', 'url', 'query', 'pattern'];
/** What a tool is given, for its notice: of one of Claude Code's own the one thing that says it, of any other all of it. */
function given(q) {
  const i = q.input || {};
  const own = !String(q.toolName).startsWith('mcp__') && !q.mcpServer ? KNOWN.map((k) => i[k]).find(isStr) : null;
  if (own) return own;
  const all = Object.entries(i).filter(([, v]) => v !== null && v !== undefined && v !== '');
  const say = (v) => (typeof v === 'string' ? v : JSON.stringify(v));
  return all.length === 1 && isStr(all[0][1]) ? all[0][1] : all.map(([k, v]) => `${k}: ${say(v)}`).join('\n');
}

/**
 * The text of a permission request's notice, and whether that is all somebody needs who answers it there (`whole`).
 */
function notice(q, { removes = q.removes === true, waitsUntil = q.waitsUntil } = {}) {
  const i = q.input || {};
  const about = given(q);
  const s = about ? start(about, { mark: about === i.command ? '$' : '>' }) : { rows: [], whole: true, secret: false };
  const rows = [wants(q, { removes }), ...s.rows, s.secret ? SECRET : s.whole ? null : TOO_LONG, waits(waitsUntil)];
  return { text: rows.filter(Boolean).join('\n'), whole: s.whole && !s.secret };
}

/** So much is said of it in a row of a list; and no more than this is looked at for it. */
const ROW_ROOM = 200;
const ROW_LOOK = 8_000;
/** Somebody's text as one row: hidden and cut as in a notice, a new row as `⏎`. */
function row(s, room = ROW_ROOM) {
  const { text } = clean(String(s).slice(0, ROW_LOOK));
  const one = hideSecrets(text).split('\n').map((r) => r.replace(/\s+/g, ' ').trim()).filter(Boolean).join(' ⏎ ');
  const start = one.length > room ? one.slice(0, room - 1).replace(/[\uD800-\uDBFF]$/, '').trimEnd() : one;
  return start.length < one.length || String(s).length > ROW_LOOK ? `${start}…` : one;
}

/** A permission request in one line, for the row of its session: what the notice says of it, without what it says of itself. */
function line(q, { removes = q.removes === true } = {}) {
  const i = q.input || {};
  // Of a file its name is said already.
  const file = !isStr(i.command) && ['Edit', 'MultiEdit', 'NotebookEdit', 'Write', 'Read'].includes(q.toolName);
  const about = file ? '' : row(given(q));
  return `${wants(q, { removes })}${about ? `: ${about}` : ''}`;
}

const TITLE_RE = /^\s*Bash command(\s·\s.*)?$/;
/**
 * As line(), of a command whose request is not known any more, by its dialog alone: `region`, its rows from the rule over it on, and the
 * `block` of its command among them (lib/permhook.js). Null where that is no dialog about a command.
 */
function dialogLine(region, block, { removes = false } = {}) {
  const rows = String(region || '').split('\n');
  const title = rows.slice(0, 4).map((r) => TITLE_RE.exec(r)).find(Boolean);
  if (!title || block == null || !/^─{20,}$/.test(rows[0].trim())) return null;
  // The dialog breaks a row that is too long for it in the middle of a word: one that goes to its edge goes on in the next.
  const wide = rows[0].trim().length;
  const command = block.split('\n').map((r) => r.replace(/^\s*│ ?/, ' ')).reduce((all, r) => {
    const last = all.at(-1);
    return last !== undefined && last.trimEnd().length >= wide - 1 ? [...all.slice(0, -1), last.trimEnd() + r.replace(/^ /, '')] : [...all, r];
  }, []).map((r) => r.replace(/^ /, '')).join('\n');
  return line({ toolName: 'Bash', input: { command }, agentId: title[1] ? 'helper' : null }, { removes });
}

const squash = (s) => String(s).replace(/\s+/g, '');
/** Fewer signs than this at the end of a command are the end of many. */
const TAIL_MIN = 8;

/** Does what the pane shows of a command (`tail`, its last rows) belong to `command`? */
function endsWith(command, tail) {
  const end = squash(tail);
  return isStr(command) && end.length >= TAIL_MIN && squash(command).endsWith(end);
}

/**
 * The words of a dialog (lib/pane.js bodySaid) for a notice: `body` with what is wanted in place of the dialog's title, and over
 * its question what the notice itself has to say. A dialog that is all there and says no more than its command stays as it is.
 * Where the top of the dialog is out of sight (`tail`: what is there of the command), the beginning of `command`, if that is
 * known, stands in place of the end. This is what the app's own card shows, where one decides: no password is hidden on it.
 */
function bodyWords(prompt, { command = null } = {}) {
  const { body, bodyCut, question, tail, removes = false, waitsUntil } = prompt;
  if (typeof body !== 'string' || !body) return {};
  // Its own rows stay as they are drawn, but for one that begins with words of ours.
  let rows = body.split('\n').map((r) => (OURS_RE.test(r) ? `> ${r.trimStart()}` : r));
  const title = TITLE_RE.exec(rows[0]);
  const helper = title ? !!title[1] : false;
  const what = wants({ toolName: 'Bash', input: { command: 'x' }, agentId: helper }, { removes });
  if (tail != null && body.startsWith(tail)) {
    const rest = body.slice(tail.length).replace(/^\n+/, '');
    rows = [what, ...(command ? start(command, { hide: false }).rows : []), '', ...rows.slice(body.split('\n').length - rest.split('\n').length)];
  } else if (title && (removes || helper || bodyCut || waits(waitsUntil))) rows[0] = what;
  const more = [bodyCut ? TOO_LONG : null, waits(waitsUntil)].filter(Boolean);
  const asks = rows.map((r) => r.trim()).lastIndexOf(String(question || '').trim());
  if (more.length) rows.splice(asks < 0 ? rows.length : asks, 0, ...more, ...(asks < 0 ? [] : ['']));
  return { body: rows.join('\n') };
}

module.exports = { wants, notice, line, dialogLine, row, bodyWords, endsWith, clock, TOO_LONG, SECRET };
