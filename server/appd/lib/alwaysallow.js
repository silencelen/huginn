'use strict';
// What "Always allow" allows, in words: what, for how long and where.
//
// A permission request comes with what Claude Code offers for that choice (`permission_suggestions`), and the button gives the very
// same back to it. So the words are made of that, once, here, and every client says the same. They are not read from the dialog's
// own row ("Yes, and don't ask again for …"): that is cut at the width of its window, stands for one of the things offered only,
// and nothing says which request it belongs to when two of them wait.
//
// How Claude Code takes each of them is in its documentation (https://code.claude.com/docs/en/permissions and permission-modes).
// ⚠ THE WORDS NEVER SAY LESS THAN THE RULE ALLOWS. What is not known from there, a kind, a place or a field that is new, is said to
// be unknown and shown as it was sent: half of what a button allows would be a lie.

const LEAD = '“Always allow” also allows, from now on:';
const UNKNOWN = 'It is not known in words what “Always allow” allows here. Claude Code offers:';
const LINES = 30;
const LONG = 300;

const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
const only = (o, keys) => Object.keys(o).every((k) => keys.includes(k));
const count = (n) => String(n).replace(/\B(?=(\d{3})+$)/g, ',');

/** Signs that are not seen, or that turn or break the row they are in: spelled out. */
const HIDING_RE = /[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}\u034f\u115f\u1160\u17b4\u17b5\u2800\u3164\uffa0]/gu;
const seen = (s) => String(s).replace(/\r?\n/g, ' ⏎ ').replace(HIDING_RE, (c) => `\\u{${c.codePointAt(0).toString(16)}}`);
/** Somebody else's text among our words: in quotes that it cannot end. */
const quoted = (s, more = '') => `“${seen(s).replace(/[“”„]/g, '"')}${more}”`;
const head = (s) => s.slice(0, LONG).replace(/[\uD800-\uDBFF]$/, '');
const some = (s) => (s.length > LONG ? `${quoted(head(s), '…')} (${count(s.length)} characters)` : quoted(s));
/** One of the things offered as it was sent. */
const raw = (o) => { const s = String(JSON.stringify(o)); return s.length > LONG ? `${seen(head(s))}… (${count(s.length)} characters)` : seen(s); };
/** A path or a name: bare when it is a plain one. */
const named = (s) => (/^[\p{L}\p{N}/~._+@-]+$/u.test(s) && s.length <= LONG ? s : some(s));

const WHERE = {
  session: 'until this session ends',
  localSettings: 'in this project, on this server',
  projectSettings: 'in this project, for everybody who works on it',
  userSettings: 'in every project on this server',
};

const MODES = {
  // The documentation has mkdir, touch, rm, rmdir, mv, cp and sed, and PowerShell's own; which they are may grow.
  acceptEdits: 'changes to files in this session\'s folders without asking, and commands there that change files, deleting among them: rm, rmdir, mv, cp, sed and other file commands',
  auto: 'what a check of Claude Code\'s own lets through, without asking (auto mode)',
  bypassPermissions: 'EVERYTHING, without asking',
};

/** A rule of nothing but these (`*`, `:*`) leaves nothing out. */
const isAll = (on) => on === null || /^[*: ]*$/.test(on);

function command(on, which = '') {
  if (isAll(on)) return `every ${which}command`;
  // `run_in_background:true` is no command but every one that is run so.
  const field = /^([A-Za-z_]\w*)\s*:\s*(?!\*$)([^]*)$/.exec(on);
  if (field) return field[1] === 'run_in_background' ? `every ${which}command, where ${field[1]} is ${some(field[2])}` : null;
  const start = /^([^*]+?)(?::\*| \*)$/.exec(on);
  if (start) return `${which}commands that begin with ${some(start[1])}`;
  if (on.includes('*')) return `${which}commands like ${some(on)}`;
  return on.length > LONG ? `the one ${which}command that begins with ${quoted(head(on), '…')} and is ${count(on.length)} characters long` : `the ${which}command ${quoted(on)}`;
}

/**
 * Paths: `//x` is one from the root, `~/x` one from home, `x/y` and `./x` one from the session's folder, and a name with nothing before
 * it is that name in every folder below, too. What is matched and is a folder is matched with all that is in it. `/x` looks like one
 * from the root and is not: that is not put in words. Nor is what takes something out (`!x`).
 */
function files(does, on) {
  if (isAll(on) || on === '//**') return `${does} any file`;
  if (/^(?:!|\/(?!\/))/.test(on) || on.includes('\\')) return null;
  const own = 'the session\'s own folder';
  const from = /^(?:\/\/|~\/)/.test(on) ? '' : `, seen from ${own}`;
  const at = on.replace(/^\/\//, '/').replace(/^\.\//, '');
  const below = /^([^*?[\]!]+?)\/(?:\*\*(?:\/\*)?)?$/.exec(at);
  if (below && (on.endsWith('*') || from === '')) return `${does} files in ${named(below[1])} and below${from}`;
  const many = /[*?[\]!]/.test(at);
  const what = many ? `files and folders like ${some(at)}` : named(at);
  const where = from && !on.replace(/\/$/, '').includes('/') ? ` in ${own} and in every folder below it` : from;
  return `${does} ${what}${where}, with all that is ${many ? 'below them' : 'in it if it is a folder'}`;
}

function site(on) {
  if (isAll(on) || /^domain:[*. ]*$/.test(on)) return 'opening any web page';
  const host = /^domain:(.+)$/.exec(on);
  if (!host) return `WebFetch for ${some(on)}`;
  return host[1].includes('*') ? `opening pages of sites like ${some(host[1])}` : `opening pages of ${named(host[1])}`;
}

/** One rule in words, or null. */
function rule(r) {
  if (!isObj(r) || !only(r, ['toolName', 'ruleContent']) || typeof r.toolName !== 'string' || !r.toolName.trim()) return null;
  if (r.ruleContent !== undefined && r.ruleContent !== null && typeof r.ruleContent !== 'string') return null;
  const tool = r.toolName;
  const on = r.ruleContent ?? null;
  if (tool === 'Bash') return command(on);
  // It takes a command by all of its names: `ls` and `dir` for Get-ChildItem.
  if (tool === 'PowerShell') { const c = command(on, 'PowerShell '); return c && !isAll(on) ? `${c}, by any of its names` : c; }
  if (tool === 'Read') return files('reading', on);
  if (['Edit', 'MultiEdit', 'Write', 'NotebookEdit'].includes(tool)) return files('changing', on);
  if (tool === 'WebFetch') return site(on);
  const mcp = /^mcp__(.+?)(?:__(.+))?$/s.exec(tool);
  if ((mcp ? mcp[1] : tool).includes('*')) return null;                    // Claude Code takes no such rule
  // `model:opus`: each use of it in which that field is so.
  const field = isAll(on) ? null : /^([A-Za-z_]\w*)\s*:\s*([^]+)$/.exec(on);
  const narrowed = field ? `, where ${field[1]} is ${field[2].includes('*') ? 'like ' : ''}${some(field[2])}` : '';
  if (mcp && (isAll(on) || field)) {
    const what = !mcp[2] || mcp[2] === '*' ? `every tool of ${named(mcp[1])}`
      : mcp[2].includes('*') ? `every tool of ${named(mcp[1])} that is called like ${some(mcp[2])}` : `everything the tool ${named(mcp[2])} of ${named(mcp[1])} does`;
    return what + narrowed;
  }
  if (field) return `everything ${named(tool)} does${narrowed}`;
  if (!isAll(on)) return `${named(tool)} for ${some(on)}`;
  if (tool === 'WebSearch') return 'searching the web';
  return `everything ${named(tool)} does`;
}

/** What one of the things offered allows, a row for each; null where any of it is not known. */
function words(s) {
  if (!isObj(s)) return null;
  const where = Object.hasOwn(WHERE, s.destination) ? WHERE[s.destination] : null;
  if (!where) return null;
  let what = null;
  if (s.type === 'addRules' && s.behavior === 'allow' && only(s, ['type', 'destination', 'behavior', 'rules']) && Array.isArray(s.rules)) what = s.rules.map(rule);
  if (s.type === 'addDirectories' && only(s, ['type', 'destination', 'directories']) && Array.isArray(s.directories)) {
    what = s.directories.map((d) => (typeof d === 'string' && d.trim() ? `files in ${named(d)} and below, as in the session's own folder` : null));
  }
  if (s.type === 'setMode' && only(s, ['type', 'destination', 'mode'])) what = [Object.hasOwn(MODES, s.mode) ? MODES[s.mode] : null];
  return what && what.length && what.every(Boolean) ? what.map((w) => `${w}, ${where}`) : null;
}

/**
 * @param offered the request's `permission_suggestions`
 * @returns {{known: boolean, lead: string, lines: string[]} | null} null where the choice is not offered. `known` false: some of
 *   `lines` is not in words, and `lead` says that.
 */
function alwaysAllow(offered) {
  if (!Array.isArray(offered) || !offered.length) return null;
  const said = offered.map(words);
  let known = said.every(Boolean);
  let lines = [...new Set(said.flatMap((w, i) => w || [raw(offered[i])]))];
  if (lines.length > LINES) {
    lines = [...lines.slice(0, LINES), `and ${lines.length - LINES} more that are not shown here`];
    known = false;
  }
  return { known, lead: known ? LEAD : UNKNOWN, lines };
}

module.exports = { alwaysAllow, LEAD, UNKNOWN };
