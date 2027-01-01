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
const { hideSecrets, hidesAcross, HIDDEN } = require('./secrets');
const { sentenceOf, withoutEdge, textOf, titleOf, answersFrom } = require('./drawn');

const TOO_LONG = 'Too long to answer here. Open it.';
const SECRET = 'A password or key is hidden here. Open it to answer.';
const UNSAID = 'Open it to see what it is about.';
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

const NOTE_ROOM = 240;
/**
 * What Claude Code says over its question of why it asks (`note`), as a row. It may name a part of the command. That it deletes files
 * (`removes`) is said before the command, and in fewer words. `secret`: a part of it is not said, for the password in it (lib/pane.js remarks).
 */
function noteRow(note, removes = false) {
  const lines = isStr(note) ? note.split('\n').filter((l) => !(removes && /^Dangerous rm operation\b/.test(l))) : [];
  const secret = lines.includes(HIDDEN);
  const said = hideSecrets(clean(lines.filter((l) => l !== HIDDEN).join(' ')).text).replace(/\s+/g, ' ').trim();
  return { row: cut(said, NOTE_ROOM), whole: said.length <= NOTE_ROOM && !secret, secret };
}

/** The same for the card in an app, where all of the command stands under it: a line for each remark. */
const NOTE_SECRET = 'What Claude Code says of it has a password or key in it. The Screen tab shows it.';
const noteInApp = (note) => note.split('\n').map((l) => (l === HIDDEN ? NOTE_SECRET : l)).join('\n');

/**
 * The text of a permission request's notice, and whether that is all somebody needs who answers it there (`whole`).
 */
function notice(q, { removes = q.removes === true, waitsUntil = q.waitsUntil, note = q.note } = {}) {
  const i = q.input || {};
  const about = given(q);
  const s = about ? start(about, { mark: about === i.command ? '$' : '>' }) : { rows: [], whole: true, secret: false };
  const why = noteRow(note, removes);
  const rows = [wants(q, { removes }), ...s.rows, why.row, s.secret || why.secret ? SECRET : s.whole && why.whole ? null : TOO_LONG, waits(waitsUntil)];
  return { text: rows.filter(Boolean).join('\n'), whole: s.whole && !s.secret && why.whole };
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
const RULE_RE = /^╌{10,}$/;
const COUNT_RE = / {2,}\d{1,3} of \d{1,3}$/;
/**
 * A dialog of Claude Code's own in the words it is drawn with, where nobody knows its request, or not any more. `region`: its rows from the
 * border over it on (lib/permhook.js). `title`, and `helper`, whether one of those asks; `under`, the lines between the title and the first
 * rule; `asks`, its question: the last thing over the answers, with a blank row over it where anything else is said there. Null where its border
 * is out of sight: nobody can say then what else stands over it.
 */
function dialogOf(region) {
  const rows = String(region || '').split('\n').map((r) => r.trimEnd());
  const first = answersFrom(rows);
  const at = rows.findIndex((r, k) => k > 0 && r.trim());
  if (!/^─{20,}$/.test(rows[0]) || at < 0 || at >= first) return null;
  const wide = rows[0].length;
  const { title, by, rows: high } = titleOf([rows[at].replace(COUNT_RE, ''), ...rows.slice(at + 1, first)]);
  const rules = rows.map((r, k) => (k > at && k < first && RULE_RE.test(r) ? k : 0)).filter(Boolean);
  const under = rules.length ? rows.slice(at + high, rules[0]).filter((r) => r.trim()) : [];
  let from = first;
  while (from - 1 > (rules.at(-1) || at) && rows[from - 1].trim()) from--;
  return { title, wide, helper: !!by, under: under.length ? textOf(under, wide) : [], asks: sentenceOf(rows.slice(from, first), wide - 2) };
}

/**
 * Of a dialog about a command that very command: the `block` of its rows (lib/permhook.js). ⚠ IN THOSE ROWS: two of them may be one line
 * or two, and a command that is read as the end of the remark over it gets a yes (lib/drawn.js). `read`: in the lines that they most likely
 * are, for where nobody answers it.
 */
function dialogCommand(region, block, { read = false } = {}) {
  const d = dialogOf(region);
  if (!d || d.title !== 'Bash command' || block == null) return null;
  const drawn = block.split('\n');
  return { toolName: 'Bash', input: { command: (read ? textOf(drawn, d.wide) : withoutEdge(drawn).rows).join('\n') }, agentId: d.helper ? 'helper' : null };
}

/** As line(), and as notice(), of a command's dialog alone. */
function dialogLine(region, block, { removes = false } = {}) {
  const q = dialogCommand(region, block, { read: true });
  return q && (hidesAcross(q.input.command) ? wants(q, { removes }) : line(q, { removes }));
}
function dialogNotice(region, block, { removes = false, waitsUntil, note } = {}) {
  const drawn = dialogCommand(region, block);
  if (!drawn || !hidesAcross(drawn.input.command)) return drawn && notice(drawn, { removes, waitsUntil, note });
  // It is answered in the app: so here it may be read, for as much of it as is no password.
  const read = dialogCommand(region, block, { read: true });
  const said = hidesAcross(read.input.command) ? null : notice(read, { removes, waitsUntil, note });
  if (said && said.text.split('\n').includes(SECRET)) return said;
  return { text: [wants(read, { removes }), noteRow(note, removes).row, SECRET, waits(waitsUntil)].filter(Boolean).join('\n'), whole: false };
}

/**
 * A dialog about a page of the web as the request it is for, from the `block` between its rules: its address, which has no blank and so is one word
 * up to the row that says what is looked for there. `url:` stands alone where the address fits a row, but not behind that. Null where it is about
 * something else, or that is not to be made out.
 */
function dialogPage(region, block) {
  const d = dialogOf(region);
  if (!d || d.title !== 'Fetch' || block == null) return null;
  const rows = block.split('\n').map((r) => r.trim());
  const url = /^url: ?(\S+)$/.exec(rows.slice(0, Math.max(0, rows.findIndex((r) => /^prompt:(?: |$)/.test(r)))).join(''));
  return url && { toolName: 'WebFetch', input: { url: url[1] }, agentId: d.helper ? 'helper' : null };
}

/** The questions of Claude Code's that say by themselves what they are for: a file. Of any other that stands over it in the dialog. */
const NAMES_IT_RE = /^Do you want to (?:make this edit to|insert this cell into|delete this cell from|create|overwrite) (\S.*)\?$/;
/** Of a dialog about a file: its question, and the path or whatever else the dialog says of it where that is more than the name. Null where it is about something else. */
function dialogFile(region, { waitsUntil, note } = {}) {
  const d = dialogOf(region);
  const asks = d && NAMES_IT_RE.exec(d.asks);
  if (!asks) return null;
  const one = clean(d.asks);
  const s = start(d.under.filter((l) => l !== asks[1]).join('\n'), { mark: '>' });
  const why = noteRow(note);
  const whole = s.whole && !one.odd && why.whole;
  const rows = [d.helper ? 'A helper asks:' : null, one.text, ...(s.rows[0] === '> ' ? [] : s.rows), why.row, s.secret || why.secret ? SECRET : whole ? null : TOO_LONG, waits(waitsUntil)];
  return { text: rows.filter(Boolean).join('\n'), whole: whole && !s.secret };
}

/** Of a question no more is said anywhere than its first signs (lib/pane.js QUESTION_MAX): a password far behind those needs no look. */
const ASK_LOOK = 4_000;
/** Is a password in a question of the model's own, which its dialog has broken into rows? */
function asksWithSecret(region) {
  const rows = String(region || '').split('\n').map((r) => r.trimEnd());
  const said = rows.slice(1, Math.max(1, answersFrom(rows))).map((r) => r.replace(/^\s*│ ?/, '')).filter((r) => r.trim());
  let signs = 0;
  return hidesAcross(said.filter((r) => { const near = signs < ASK_LOOK; signs += r.length; return near; }).join('\n'));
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

module.exports = { wants, notice, noteInApp, line, dialogOf, dialogLine, dialogNotice, dialogPage, dialogFile, asksWithSecret, row, bodyWords, endsWith, clock, TOO_LONG, SECRET, NOTE_SECRET, UNSAID };
