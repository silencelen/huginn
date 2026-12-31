'use strict';
// What is plainly a password or a key, out of a text that goes into a notice or to Telegram: other people's servers carry both.
//
// ⚠ ONLY THE VALUE GOES, AND NEVER ANYTHING THAT DOES SOMETHING. A command is somebody else's text, and one that could have a
// part of itself hidden would hide the `rm` there. So a value is a run of signs without any that a shell acts on: it ends at a
// blank, a quote, `;`, `|`, `&`, `$`, a bracket or a wildcard, whatever quotes it stands in, and what comes after that is shown.
// Rather the rest of a strange password than a command nobody sees. A path is no secret either: it says what is touched.
//
// Every pattern takes one pass, whatever the text (it may be a command of megabytes).

const HIDDEN = '•••';
const VALUE = '[^\\s;|&<>()$`\'"\\\\*?\\[\\]{}\\u0000-\\u001f]+';
const NAME = '(?:password|passwd|passphrase|secret|token|(?:api|access|private|secret|encryption|decryption|master|auth|account|shared)[_-]?key'
  + '|secret[_-]?key[_-]?base|(?<=[a-z0-9]_)pwd|(?<=[a-z0-9]_)pass)';
const OPEN = '[\'"]?';
/** A path, or what may be one. */
const PATH_RE = /^[/~.]|\.\.|:\/\//;

const VALUES = [
  // PASSWORD=x, PGPASSWORD='x', ?token=x, --password=x, --api-key x
  new RegExp(`(${NAME}\\s?=${OPEN})(${VALUE})`, 'gi'),
  new RegExp(`(--[a-z0-9-]{0,40}?${NAME}\\s{1,8}${OPEN})(?!-)(${VALUE})`, 'gi'),
  // "password": "x"
  new RegExp(`(${NAME}\\\\?["']\\s{0,8}:\\s{0,8}\\\\?["'])(${VALUE})`, 'gi'),
  // Authorization: Bearer x, X-Api-Key: x, Private-Token: x
  new RegExp(`(authorization\\s{0,8}[:=]\\s{0,8}${OPEN}(?:[a-z][a-z0-9-]{0,20}\\s{1,8}(?=[^\\s'"]))?)(${VALUE})`, 'gi'),
  new RegExp(`(\\b(?:[a-z0-9]{1,20}-){1,4}(?:key|token|secret)\\s{0,8}:\\s{0,8}${OPEN})(${VALUE})`, 'gi'),
  new RegExp(`(\\bbearer\\s{1,8})(${VALUE.slice(0, -1)}{16,})`, 'gi'),
  // sshpass -p x
  new RegExp(`(\\bsshpass\\s{1,8}-p\\s{0,8}${OPEN})(${VALUE})`, 'gi'),
];
/**
 * Any other name with "secret" in it, or that ends in "_key". Most of those are none (`sort_key=name`, `primary_key=id`,
 * `secret_name=db`), so it goes by the value: one that looks like a key, under a name that is not known for others.
 */
const SOME_KEY_RE = new RegExp(`(?<![a-z0-9_-])([a-z0-9_-]{0,60}?(?:secret[a-z0-9_-]{1,40}|[_-]key)\\s?[=:]\\s?${OPEN})(${VALUE})`, 'gi');
const NO_SECRET_RE = /(?:sort|primary|foreign|partition|cache|hash|public|host|object|row|range|group|routing|idempotency|dedup)[_-]?key/i;
/** Sixteen letters and digits in a row, of both: no word, no date, and no path. */
const looksLikeKey = (v) => (v.match(/[a-z0-9]{16,}/gi) || []).some((r) => /\d/.test(r) && /[a-z]/i.test(r));
/**
 * `Password: x`, as it stands in a text or a file. Nothing says there whether a word is one or goes on with a sentence
 * (`password: a new page`): the last of its line is one, unless it is a word that is said of passwords; any other has to look like one.
 */
const SAID_RE = new RegExp(`(\\b(?:password|passwd|passphrase)\\s{0,4}:[ \\t]{1,8}${OPEN})(${VALUE})`, 'gi');
const LINE_ENDS_RE = /^['"]?[ \t]{0,8}(?:$|[\r\n])/;
const SAID_OF_IT_RE = /^(?:required|optional|missing|empty|none|null|unset|set|unchanged|changed|reset|wrong|invalid|incorrect|expired|accepted|rejected|hidden|ok|yes|no|on|off|enabled|disabled|true|false|string|text)[.,!]?$/i;
const oddWord = (v) => v.length >= 6 && (/\d/.test(v) || /[a-z][A-Z]/.test(v) || /[!@#%^+=~]/.test(v));
/** What only some programs mean by a short option: `mysql -px`, `docker login -p x`, `redis-cli -a x`. */
const OPTIONS = [
  [/\b(?:mysql(?:dump|admin|import|check|show|slap)?|mariadb(?:-[a-z]{1,12})?)\s[^\n;|&]*/g, new RegExp(`(\\s-p${OPEN})(${VALUE})`, 'g')],
  [/\b(?:docker|podman|nerdctl|buildah|skopeo|crane|oras|helm\s{1,8}registry|az|oc|cf)\s{1,8}login\s[^\n;|&]*/g, new RegExp(`(\\s-p[\\s=]{0,8}${OPEN})(?!-)(${VALUE})`, 'g')],
  [/\b(?:redis|valkey)-cli\s[^\n;|&]*/g, new RegExp(`(\\s(?:-a|--pass)[\\s=]{1,8}${OPEN})(?!-)(${VALUE})`, 'g')],
];
/** `echo x | sudo -S`, `echo x | docker login --password-stdin`: what reads a password there. `sudo -s` reads commands, and so may what sudo runs. */
const PIPED_RE = new RegExp(`(\\b(?:echo|printf)(?:\\s{1,8}-[a-zA-Z]{1,4})?(?:\\s{1,8}['"]?%s(?:\\\\n)?['"]?)?\\s{1,8}${OPEN})(?!-)(${VALUE})(?=['"]?\\s{0,8}\\|\\s{0,8}(?:`
  + 'sudo(?:\\s{1,8}(?:-[ughpCTRD]\\s{1,8}\\S{1,40}|--?[a-zA-Z-]{1,20}(?:=\\S{0,40})?)){0,6}?\\s{1,8}(?:-[a-zA-Z]{0,8}S[a-zA-Z]{0,8}|--stdin)(?!\\S)'
  + '|[^\\n;|&]{0,300}\\s--password-stdin(?!\\S)))', 'g');
/** https://alex:x@host */
const IN_URL_RE = /(\b[a-z][a-z0-9+.-]{1,20}:\/\/[^\s:/@'"]{0,100}:)([^\s:/@'"$`]+)(?=@)/gi;
/** `curl -u alex:x`. Other programs mean a user and a group by it, or somebody's folder. */
const OF_CURL_RE = new RegExp(`(\\s(?:-u|-U|--user|--proxy-user)[\\s=]{0,8}${OPEN}[^\\s:'"$\`;|&]{1,100}:)(${VALUE})`, 'g');
const CURL_RE = /\bcurl\b[^\n;|&]*/g;
/** Keys that say themselves what they are: their beginning stays. */
const KEYS = [
  /\b(sk-(?:ant-|proj-|live-)?|sk_live_|rk_live_|gh[opsur]_|github_pat_|glpat-|xox[abeprs]-|npm_|pypi-|hf_|tskey-|dop_v1_|SG\.)[A-Za-z0-9_-]{12}[\w.-]*/g,
  /\b(AKIA|ASIA)[A-Z0-9]{16}\b/g,
  /\b(AIza)[\w-]{30,}/g,
  /\b(eyJ)[\w-]{8,}\.[\w-]{8,}(?:\.[\w-]*)?/g,
  /\b(\d{6,12}:AA)[\w-]{30,}/g,
];
const BLOCK_RE = /(-----BEGIN [A-Z ]{0,30}PRIVATE KEY-----)[A-Za-z0-9+/=\s]+/g;

/**
 * So much of a text is looked through, on the daemon's loop. ⚠ WHAT LIES BEHIND THAT DOES NOT GO OUT AT ALL, and neither does the
 * end of what was looked through: what makes a word a password may stand behind it (`echo x | sudo -S`), and that was cut off.
 */
const LOOKED_AT = 64_000;
const NOT_SURE = 4_000;

/**
 * A command goes on in the next row after a `\`: to the shell that is a blank, and so it is to every pattern here. `curl \`, `-u alex:x`
 * was no command of curl's, and `--password \`, `x` no password. SEAM is a blank that nobody types.
 */
const SEAM = '\u205f';
const SEAMS_RE = /[ \t]*\\\r?\n[ \t]*|\u205f/g;

/** `text` without its secrets; the very same text when there are none. One that is longer than LOOKED_AT ends before that, with `…`. */
function hideSecrets(text) {
  if (typeof text !== 'string' || !text) return text;
  if (text.length > LOOKED_AT) return `${hideSecrets(text.slice(0, LOOKED_AT)).slice(0, -NOT_SURE).replace(/[\uD800-\uDBFF]$/, '')}…`;
  const seams = [];
  // No value has a blank in it, and so none of those is lost with one.
  let out = text.replace(BLOCK_RE, `$1${HIDDEN}`).replace(SEAMS_RE, (s) => { seams.push(s); return SEAM; });
  const put = (all, before, value) => (PATH_RE.test(value) ? all : `${before}${HIDDEN}`);
  for (const re of VALUES) out = out.replace(re, put);
  out = out.replace(SOME_KEY_RE, (all, before, value) => (looksLikeKey(value) && !NO_SECRET_RE.test(before) ? put(all, before, value) : all))
    .replace(SAID_RE, (all, before, value, at, line) => ((LINE_ENDS_RE.test(line.slice(at + all.length, at + all.length + 12)) ? !SAID_OF_IT_RE.test(value) : oddWord(value)) ? put(all, before, value) : all))
    .replace(PIPED_RE, put);
  for (const [program, re] of OPTIONS) out = out.replace(program, (cmd) => cmd.replace(re, put));
  out = out.replace(IN_URL_RE, `$1${HIDDEN}`).replace(CURL_RE, (cmd) => cmd.replace(OF_CURL_RE, put));
  for (const re of KEYS) out = out.replace(re, `$1${HIDDEN}`);
  return seams.length ? out.replace(/\u205f/g, () => seams.shift()) : out;
}

/**
 * ⚠ ROWS MAY HAVE BEEN ONE LINE, and then half a password stands in each: one half is hidden, and the other nobody knows for one. So the
 * rows in `said` are looked through as one row as well, with a blank at every joint, and from each of them on without: is there more to hide?
 */
function hidesAcross(said) {
  const rowsOf = (s) => s.split('\n').map((r) => r.trim()).filter(Boolean);
  const joined = (rows) => [rows.join(' '), ...rows.map((_, k) => rows.slice(k).join(''))];
  const left = joined(rowsOf(hideSecrets(said)));
  return left.length > 2 && joined(rowsOf(said)).some((one, k) => hideSecrets(one) !== left[k]);
}

/** The same of all that a notice says: its title, its text, its question and its answers. */
function hideInNotice(a) {
  const out = { ...a };
  for (const k of ['title', 'text', 'question', 'label']) if (typeof out[k] === 'string') out[k] = hideSecrets(out[k]);
  if (Array.isArray(out.options)) out.options = out.options.map((o) => (o && typeof o.label === 'string' ? { ...o, label: hideSecrets(o.label) } : hideSecrets(o)));
  return out;
}

module.exports = { hideSecrets, hidesAcross, hideInNotice, HIDDEN };
