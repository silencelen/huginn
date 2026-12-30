'use strict';
/**
 * The runtime GENERATION a Claude Code session was launched under, and the
 * pure half of cycling a session onto the current one (2026-11-07).
 *
 * A Claude Code process loads its MCP servers, its hooks and settings, and its
 * own binary once, at START. A session started before a deploy keeps the old
 * wiring until it is restarted: one session started 10-27 still had no
 * `start_session` tool on 11-07, a tool registered on 11-03. `claude update`
 * is the same story. So the daemon hashes what a session loads at start into a
 * short generation, records it on every session it launches, and a session
 * whose generation is not the current one reads `stale` on its row — and, when
 * `cycleOnDeploy` is on, is quit with `/exit` and relaunched with `--resume` at
 * its own safe point.
 *
 * This module is the decision half — what is hashed, which process in a pane is
 * Claude, how its argv is replayed, what holds a restart, which session the
 * sweep takes next. The daemon owns the fs, /proc and tmux around it, and the
 * unit tests drive these directly.
 */

const { createHash } = require('node:crypto');
const path = require('node:path');
const { launchName, nameArgv, quoteHeldOut, shellQuote } = require('./session-names');

// ------------------------------------------------------------ the generation

/** JSON with every object's keys sorted, so a rewrite that reorders nothing hashes the same. */
function stableStringify(v) {
  if (v === null || typeof v !== 'object') return JSON.stringify(v);
  if (Array.isArray(v)) return `[${v.map(stableStringify).join(',')}]`;
  const keys = Object.keys(v).sort();
  return `{${keys.map((k) => `${JSON.stringify(k)}:${stableStringify(v[k])}`).join(',')}}`;
}

function sha12(text) {
  return createHash('sha256').update(String(text)).digest('hex').slice(0, 12);
}

/**
 * The settings a session reads (`~/.claude/settings.json`), as a digest.
 *
 * ⚠ `fastMode` IS LEFT OUT. The daemon itself writes that one key for
 * `PATCH /v1/settings/claude` (rewriteClaudeSettings), and a toggle from the
 * app is not a reason to call every session on the host stale and cycle them
 * all. Everything else in the file — hooks, the status line, `env`, permissions
 * — is loaded at start and counts. A file that cannot be parsed hashes as its
 * text; no file hashes as `none`.
 */
function settingsDigest(raw) {
  if (raw === null || raw === undefined) return 'none';
  try {
    const o = JSON.parse(raw);
    if (o && typeof o === 'object' && !Array.isArray(o)) {
      const c = { ...o };
      delete c.fastMode;
      return sha12(stableStringify(c));
    }
  } catch { /* not JSON: hash the text */ }
  return sha12(String(raw));
}

/**
 * The user-scope MCP registrations (`mcpServers` in `~/.claude.json`), as a
 * digest — the one thing in that file a session loads at start.
 *
 * ⚠ ONLY `mcpServers`. The file is 115 KB and every running `claude` rewrites it
 * continuously (project entries, the OAuth identity block, counters); hashing
 * the whole of it would move the generation several times an hour. A file
 * caught half-written answers NULL — unreadable, not changed — so the caller
 * keeps its last reading rather than minting a generation off a torn read.
 */
function mcpDigest(raw) {
  if (raw === null || raw === undefined) return 'none';
  try {
    const o = JSON.parse(raw);
    const m = o && typeof o === 'object' && o.mcpServers && typeof o.mcpServers === 'object'
      ? o.mcpServers : {};
    return sha12(stableStringify(m));
  } catch { return null; }
}

/**
 * The `claude` binary's identity: where it really is, how big, when written.
 * It changes exactly when `claude update` (or npm) replaces the binary, which is
 * when the version changes — and it costs a stat, where `claude --version`
 * costs a process. The version STRING rides beside the generation for people
 * to read (claudeVersionFromPath); it is not what is hashed.
 */
function claudeFingerprint({ realPath, size, mtimeMs }) {
  return `${realPath}:${Number(size) || 0}:${Math.floor(Number(mtimeMs) || 0)}`;
}

/**
 * The generation: one short hash over the four things a session loads at start.
 * Each input is a string already (a digest, a fingerprint, the appd version);
 * a missing one reads `none`, so a host without a file still has a generation.
 */
function genOf({ claude, settings, mcp, appd }) {
  const part = (v) => (v === null || v === undefined ? 'none' : String(v));
  return sha12(`${part(claude)}\n${part(settings)}\n${part(mcp)}\n${part(appd)}`);
}

/**
 * `text` when it is version-shaped (`2.1.316`: digits.digits.digits, then at
 * most an optional `-`, `+` or `.` suffix), else null. ⚠ ONLY THIS IS EVER A
 * VERSION (D13 fix d): a wrapper's banner on the first line of `claude
 * --version` (an nvm notice) read as "known, too old for --name", and the
 * address reconcile deleted the addresses it should have kept pending. Every
 * version the daemon reads, caches or saves goes through here.
 */
const CLI_VERSION_SHAPE = /^\d{1,9}\.\d{1,9}\.\d{1,9}(?:[-+.][0-9A-Za-z][0-9A-Za-z.+-]{0,40})?$/;
function cliVersion(text) {
  const v = typeof text === 'string' ? text.trim() : '';
  return CLI_VERSION_SHAPE.test(v) ? v : null;
}

/**
 * Claude Code's version from where its binary lives, without running it: the
 * `package.json` of the npm install the binary sits in, or the native installer's `versions/<v>`
 * (the binary itself, or a directory holding it). Null when neither is there (a
 * stand-in on a test PATH), and the caller may ask `claude --version` instead.
 * Null too for one that is not version-shaped (cliVersion).
 */
function claudeVersionFromPath(realPath, readFile) {
  const p = String(realPath || '');
  if (!p) return null;
  let dir = path.dirname(p);
  for (let i = 0; i < 3; i++) {
    try {
      const pkg = JSON.parse(readFile(path.join(dir, 'package.json')));
      if (pkg && pkg.name === '@anthropic-ai/claude-code' && pkg.version) return cliVersion(String(pkg.version));
    } catch { /* not here */ }
    dir = path.dirname(dir);
  }
  // The native installer's binary IS `versions/<v>` (a file, `~/.local/bin/claude`
  // links to it); `versions/<v>/claude` is read the same. The same two shapes
  // `server/bin/cc` reads, so the two never disagree about a native install.
  const m = /\/versions\/(\d+\.\d+\.\d+[^/]*)(?:\/|$)/.exec(p);
  return m ? cliVersion(m[1]) : null;
}

/**
 * The generation to RECORD for a session nobody recorded one for — one `cc`
 * made, or one that was running when this daemon first learned generations.
 *
 * tmux's `#{session_created}` is the launch time: a session born since the
 * current generation began was launched under it. One born before was launched
 * under some earlier wiring, and nothing can say which, so it stays unrecorded
 * and reads `stale` once — the contract's "sessions launched before the daemon
 * recorded gens count as stale once".
 *
 * @param createdAt  epoch seconds (tmux)
 * @param current    `{gen, claude, since}` (since in epoch seconds), or null
 */
function assignGen({ createdAt, current }) {
  if (!current || !current.gen) return null;
  const born = Number(createdAt);
  if (!Number.isFinite(born) || born <= 0) return null;
  if (!Number.isFinite(Number(current.since)) || born < Number(current.since)) return null;
  return { gen: current.gen, claude: current.claude ?? null };
}

/**
 * The `runtime` field of a session row.
 *
 * `stale` is "the current generation is known and this session's is not it";
 * a session with no recorded generation is stale once a generation exists. With
 * no current generation yet (the daemon is still reading its inputs) nothing is
 * called stale: a false `stale` would start a cycle on no evidence.
 */
function runtimeFor({ recorded = null, current = null, restarting = false } = {}) {
  const gen = recorded && recorded.gen ? String(recorded.gen) : null;
  const cur = current && current.gen ? String(current.gen) : null;
  return {
    stale: !!cur && gen !== cur,
    gen,
    current: cur,
    claude: recorded && recorded.claude ? cliVersion(String(recorded.claude)) : null,
    currentClaude: current && current.claude ? cliVersion(String(current.claude)) : null,
    restarting: !!restarting,
  };
}

// ---------------------------------------------------------- the safe point

/** The words a restart can be held by, in the order of harm. */
const HOLD_WORDS = Object.freeze(['running', 'dialog', 'draft', 'background', 'attached', 'load']);

/**
 * What holds a restart right now, or null: the first true hold in the order of
 * harm. `running` is a turn in progress (the state file's word); `dialog` a
 * selector on screen or a question waiting; `draft` unsent text in the box;
 * `background` a shell or agent the session is still running; `attached` a
 * terminal on the session (skipped by `force`, and by nothing else); `load` the
 * host outside the lull the release cuts wait for (`lull === false`; null and
 * true are no hold).
 */
function safePointHold({
  state = null, dialog = false, draft = false, bg = false, attached = false, force = false, lull = true,
} = {}) {
  if (state === 'running') return 'running';
  if (dialog || state === 'attention') return 'dialog';
  if (draft) return 'draft';
  if (bg) return 'background';
  if (attached && !force) return 'attached';
  if (lull === false) return 'load';
  return null;
}

/**
 * The send queue's own hold word in the restart route's vocabulary, for the
 * `blockedBy` a 202 carries when the queue decided before the job looked.
 * `shell` (no Claude in the pane) has no word here: the job fails on it.
 */
function holdWord(queueWord) {
  switch (queueWord) {
    case 'turn': case 'starting': return 'running';
    case 'modal': case 'trust': case 'attention': return 'dialog';
    case 'draft': return 'draft';
    default: return HOLD_WORDS.includes(queueWord) ? queueWord : null;
  }
}

/**
 * `some avg10=4.56 avg60=11.59 …` from `cpu.pressure` → the avg10 figure, or
 * null when the text is not PSI.
 */
function pressureAvg10(text) {
  const m = /^some\s+avg10=([\d.]+)/m.exec(String(text || ''));
  return m ? Number(m[1]) : null;
}

/**
 * The lull the release cuts wait for before the appd suite: the container's own
 * `cpu.pressure` `some avg10` under 5 % (`/proc/loadavg` in an LXC is the
 * hypervisor's and never settles). A host with no PSI file is not gated.
 */
function pressureLull(text, { avg10Max = 5 } = {}) {
  const v = pressureAvg10(text);
  return v === null ? true : v < avg10Max;
}

/**
 * Whether the disks are calm, from the container's `io.pressure`: for less than
 * [max] % of the last ten seconds something waited for them — with [minute], of
 * the last minute, too, which a queue of long reads that pauses for a moment does
 * not pass. A file that is not there or says something else gates nothing.
 */
function pressureCalm(text, { max = 40, minute = false } = {}) {
  const under = (key) => {
    const m = new RegExp(`^some\\s.*\\b${key}=(\\d+(?:\\.\\d+)?)(?:\\s|$)`, 'm').exec(String(text || ''));
    return !m || Number(m[1]) < max;
  };
  return under('avg10') && (!minute || under('avg60'));
}

// ------------------------------------------------------------- the process

const SHELLS = new Set(['sh', 'bash', 'zsh', 'dash', 'fish', 'ksh', 'ash', 'login']);
const CLAUDE_SCRIPT_RE = /(?:claude-code|\/claude)\/cli\.js$/;

/** Is this argv (and comm) Claude Code: the native binary, or node running its cli.js? */
function looksLikeClaude(argv, comm) {
  if (comm === 'claude') return true;
  if (!Array.isArray(argv) || !argv.length) return false;
  const b0 = path.basename(String(argv[0]));
  if (b0 === 'claude' || b0 === 'claude.exe') return true;
  return argv.some((a) => CLAUDE_SCRIPT_RE.test(String(a)));
}

function isShell(argv, comm) {
  const b0 = Array.isArray(argv) && argv.length ? path.basename(String(argv[0])).replace(/^-/, '') : '';
  return SHELLS.has(b0) || SHELLS.has(String(comm || ''));
}

/**
 * Which process under the pane is the session's Claude Code.
 *
 * `pids` are the pane process's descendants, nearest first. The first that is
 * Claude by name wins (looksLikeClaude); failing that, the first that is not a
 * shell — the pane runs `claude; exec "$SHELL" -l` through `sh -c`, so what the
 * shell is running is the program. Null when nothing but shells is there (Claude
 * has exited to the login shell).
 */
function pickClaudePid(pids, { argvOf, commOf }) {
  const seen = [];
  for (const pid of pids || []) {
    const argv = argvOf(pid);
    const comm = commOf(pid);
    if (!argv && !comm) continue;
    if (looksLikeClaude(argv, comm)) return pid;
    seen.push({ pid, argv, comm });
  }
  const other = seen.find((p) => !isShell(p.argv, p.comm));
  return other ? other.pid : null;
}

/**
 * The flags after the program: `node …/cli.js <flags>` is the flags after the
 * script, `claude <flags>` the flags after argv[0].
 */
function claudeArgs(argv) {
  if (!Array.isArray(argv) || !argv.length) return [];
  const b0 = path.basename(String(argv[0]));
  if (/^(node|nodejs|bun)(\d+)?$/.test(b0)) {
    const i = argv.findIndex((a, k) => k > 0 && /\.[cm]?js$/.test(String(a)));
    return i >= 0 ? argv.slice(i + 1) : argv.slice(1);
  }
  return argv.slice(1);
}

// ------------------------------------------------- Claude Code's own argv
//
// ⚠ A REPLAY THAT DOES NOT KNOW WHICH FLAGS TAKE A VALUE CHANGES WHAT CLAUDE
// READS (D13 check). Claude Code's parser is commander: a REQUIRED value is the
// next word WHATEVER it looks like (`--append-system-prompt '-no emojis'` is a
// prompt of "-no emojis"), an OPTIONAL one only a word that does not start with
// `-`, and a VARIADIC option takes the next word and then every word up to the
// next one that starts with `-`. Read as a `-n` flag, that system prompt was
// stripped as a name and the option swallowed `--effort` instead, so the
// relaunch typed "high" as a prompt; `--model -n x` lost the model's value and
// claude exited to the shell.

/**
 * Every option of Claude Code's main command that takes a value, by arity:
 * 2.1.322's `claude --help`, plus the hidden ones its main command defines
 * beside them (`.hideHelp()`). Pinned by test/claude-argv-replay.test.js. An
 * option missing here is read as a switch, which is what commander does with
 * an option it does not know (it refuses it, so a live argv never holds one).
 */
const CLI_REQUIRED = [
  '--advisor', '--agent', '--agent-color', '--agent-id', '--agent-name', '--agent-type', '--agents',
  '--append-subagent-system-prompt', '--append-subagent-system-prompt-file', '--append-system-prompt',
  '--append-system-prompt-file', '--attach-serve', '--autocompact', '--client-data-url', '--correlation-id',
  '--debug-file', '--deep-link-cwd-b64', '--deep-link-last-fetch', '--deep-link-repo', '--effort', '--environment',
  '--fallback-model', '--fast-mode', '--forward-home-settings', '--inherit-permission-mode', '--input-format',
  '--json-schema', '--managed-settings', '--max-budget-usd', '--max-thinking-tokens', '--max-turns',
  '--messaging-socket-path', '--model', '--name', '--on-branch', '--output-format', '--parent-session-id',
  '--permission-mode', '--permission-prompt-tool', '--permission-prompts', '--plan-mode-instructions', '--plugin-dir',
  '--plugin-dir-no-mcp', '--plugin-url', '--pool', '--prefill', '--prefill-b64', '--proactivity',
  '--project-config-root', '--ref', '--remote-control-session-name-prefix', '--resume-drops-turn',
  '--resume-session-at', '--rewind-files', '--runner-declares', '--sdk-url', '--session-began-as-copy', '--session-id',
  '--setting-sources', '--settings', '--system-prompt', '--system-prompt-file', '--system-prompt-snapshot',
  '--task-budget', '--team-name', '--teammate-mode', '--thinking', '--thinking-display', '--watch-artifact',
  '--watch-artifact-no-autoreact', '--workload',
];
const CLI_VARIADIC = [
  '--add-dir', '--allowedTools', '--allowed-tools', '--betas', '--channels', '--dangerously-load-development-channels',
  '--disallowedTools', '--disallowed-tools', '--file', '--mcp-config', '--tools',
];
const CLI_OPTIONAL = [
  '--cloud', '--debug', '--from-pr', '--prompt-suggestions', '--rc', '--remote', '--remote-control', '--resume',
  '--teleport', '--worktree',
];
/** The short spellings, and the long option each one is. */
const CLI_SHORT = {
  c: '--continue', d: '--debug', h: '--help', n: '--name', p: '--print', r: '--resume', v: '--version', w: '--worktree',
};
const CLI_ARITY = new Map([
  ...CLI_REQUIRED.map((o) => [o, 'required']),
  ...CLI_VARIADIC.map((o) => [o, 'variadic']),
  ...CLI_OPTIONAL.map((o) => [o, 'optional']),
]);

/** 'required' | 'optional' | 'variadic' | 'boolean' for a long option. */
function cliOptionArity(long) { return CLI_ARITY.get(long) || 'boolean'; }
/** The long option a one-letter flag is, or null. */
function cliShortLong(ch) { return Object.prototype.hasOwnProperty.call(CLI_SHORT, ch) ? CLI_SHORT[ch] : null; }
/** The arity of a one-letter flag; an unknown letter is null. */
function cliShortArity(ch) { const l = cliShortLong(ch); return l ? cliOptionArity(l) : null; }

const optionLike = (w) => w.length > 1 && w[0] === '-';

/**
 * The argv cut into what commander reads, word for word (its parseOptions
 * loop): each item is an option with the words that carry it and its value,
 * an operand (a prompt word), or the rest after `--`. `opt` is the long option
 * (`--name` for `-n`, `-nX`, `--name=X`); a cluster of one-letter flags
 * (`-cpnX`) is one item with `parts`. `hungry`: an option that would take the
 * NEXT word if one came straight after it (a variadic run written with a
 * space, an optional value not given), which is what a dropped flag between it
 * and an operand used to prevent.
 */
function argvItems(list) {
  const items = [];
  const takeValue = (arity, i) => {
    // The words after list[i] this option consumes, and whether it stays hungry.
    if (arity === 'required') return { n: i + 1 < list.length ? 1 : 0, hungry: false };
    if (arity === 'variadic') {
      if (i + 1 >= list.length) return { n: 0, hungry: true };
      let n = 1;
      while (i + 1 + n < list.length && !optionLike(list[i + 1 + n])) n++;
      return { n, hungry: true };
    }
    if (arity === 'optional') {
      const has = i + 1 < list.length && !optionLike(list[i + 1]);
      return { n: has ? 1 : 0, hungry: !has };
    }
    return { n: 0, hungry: false };
  };
  for (let i = 0; i < list.length; i++) {
    const a = list[i];
    if (a === '--') { items.push({ rest: true, words: list.slice(i) }); break; }
    if (!optionLike(a)) { items.push({ operand: true, words: [a] }); continue; }
    if (a.startsWith('--')) {
      const eq = a.indexOf('=');
      if (eq > 2 && !CLI_ARITY.has(a)) {
        // `--opt=value`: one word, and it never opens a variadic run.
        items.push({ opt: a.slice(0, eq), words: [a], hungry: false });
        continue;
      }
      const t = takeValue(cliOptionArity(a), i);
      items.push({ opt: a, words: list.slice(i, i + 1 + t.n), hungry: t.hungry });
      i += t.n;
      continue;
    }
    // One dash: `-X` alone, or a cluster `-XYvalue`.
    const first = cliShortArity(a[1]);
    if (first === null) { items.push({ opt: a, words: [a], hungry: false }); continue; }
    if (a.length === 2) {
      const t = takeValue(first, i);
      items.push({ opt: cliShortLong(a[1]), words: list.slice(i, i + 1 + t.n), hungry: t.hungry });
      i += t.n;
      continue;
    }
    // A cluster: switches until a letter that takes a value, which takes the
    // rest of the word, or (with nothing left) what a lone flag would take.
    const parts = [];
    let k = 1;
    let n = 0;
    let hungry = false;
    let opaque = false;
    for (; k < a.length; k++) {
      const ar = cliShortArity(a[k]);
      if (ar === null) { opaque = true; break; }
      const long = cliShortLong(a[k]);
      if (ar === 'boolean') { parts.push({ opt: long, text: `-${a[k]}` }); continue; }
      if (k + 1 < a.length) { parts.push({ opt: long, text: `-${a.slice(k)}` }); break; }
      const t = takeValue(ar, i);
      parts.push({ opt: long, text: `-${a[k]}`, next: list.slice(i + 1, i + 1 + t.n) });
      n = t.n;
      hungry = t.hungry;
      break;
    }
    if (opaque) { items.push({ opt: a, words: [a], hungry: false }); continue; }
    items.push({ cluster: true, parts, words: list.slice(i, i + 1 + n), hungry });
    i += n;
  }
  return items;
}

/**
 * The words of `items` without the options `drop(opt, value)` names (`value`:
 * what the option was given, optValue). A cluster loses
 * only the dropped letters (the others are written one per word). If dropping
 * would hand an operand to a hungry option before it, every operand moves
 * behind a `--` at the end, in order: commander then reads each word as it did.
 */
function argvWithout(items, drop) {
  const kept = [];
  let risk = false;
  let lastKept = null;
  let droppedSince = false;
  for (const it of items) {
    if (it.cluster) {
      const parts = it.parts.filter((p) => !drop(p.opt, optValue(p)));
      if (parts.length === it.parts.length) {
        kept.push(it);
      } else if (parts.length) {
        const words = [];
        for (const p of parts) words.push(p.text, ...(p.next || []));
        const last = parts[parts.length - 1];
        kept.push({ opt: last.opt, words, hungry: it.hungry && last === it.parts[it.parts.length - 1] });
      } else { droppedSince = true; continue; }
    } else if (!it.rest && !it.operand && drop(it.opt, optValue(it))) {
      droppedSince = true;
      continue;
    } else {
      if (it.operand && droppedSince && lastKept && lastKept.hungry) risk = true;
      kept.push(it);
    }
    lastKept = kept[kept.length - 1];
    droppedSince = false;
  }
  if (!risk) return kept.flatMap((it) => it.words);
  const rest = kept.find((it) => it.rest);
  return [
    ...kept.filter((it) => !it.operand && !it.rest).flatMap((it) => it.words),
    '--',
    ...kept.filter((it) => it.operand).flatMap((it) => it.words),
    ...(rest ? rest.words.slice(1) : []),
  ];
}

/**
 * The value an option item (or a cluster's part) was given, undefined for none:
 * `--name X`, `--name=X`, `-n X`, `-nX`, `-cn X`, `-cnX`.
 */
function optValue(it) {
  if (it.cluster || it.rest || it.operand) return undefined;
  if (it.text) return it.next ? it.next[0] : it.text.slice(2);
  const [w0, w1] = it.words;
  return w0.startsWith('--') && w0.includes('=') ? w0.slice(w0.indexOf('=') + 1) : w1;
}

/**
 * The flags with every spelling of `--name` Claude Code's parser takes
 * removed, IN FLAG POSITION ONLY: `--name X`, `--name=X`, `-n X`, `-nX`, and
 * an `n` in a cluster of switches (`-cn X`, `-pnX`; the switches are kept).
 * `-dn`, `-rn`, `-wn` are not names (the n is the optional value of `-d`,
 * `-r`, `-w`), nor is a `-n` another option takes as its value, nor anything
 * after `--`.
 */
function withoutName(list) {
  return argvWithout(argvItems((Array.isArray(list) ? list : []).map(String)), (opt) => opt === '--name');
}

/**
 * The same flags with `--resume <id>` at the head, replacing whatever the
 * session was started with: `--resume [id]`, `--resume=id`, `-r [id]`,
 * `--continue`, `-c` (also inside a cluster of switches). `--resume` takes its
 * value optionally, so a value is consumed only when the next word is not a
 * flag; a word another option takes as its value is never one of these.
 *
 * `name` (the session's huginn name, or a project member's `<slug>/<role>`):
 * every `--name` the session had is stripped and exactly ONE goes back, right
 * after the resume, ahead of any `--` (session-names nameArgv: `--name=<name>`
 * for a name that starts with a dash). Last-wins would leave the old one on the
 * command line. Without a usable name (a CLI too old for `--name` or of unknown
 * version, a name with a control character or absurdly long) the name flags
 * replay as they were, except that an old name flag whose value fails the
 * launch-name rule (session-names launchName) ALWAYS goes, whatever the daemon
 * gives instead (D13 fix d). relaunchCommand quotes every word.
 *
 * A name the quoting rule holds out (session-names quoteHeldOut: it holds `'`,
 * `\` or `!`), or `dropNames` (the daemon held it out already): every name
 * flag goes and none comes back, so no such name is replayed into a login
 * shell's `-c` either.
 */
const RESUME_OPTS = new Set(['--resume', '--continue']);
function replayArgs(args, resumeId, { name = null, dropNames = false } = {}) {
  const want = launchName(name);
  const strip = !!want || dropNames === true || quoteHeldOut(name);
  const all = Array.isArray(args) ? args.map(String) : [];
  const out = argvWithout(argvItems(all), (opt, value) => RESUME_OPTS.has(opt)
    || (opt === '--name' && (strip || !launchName(value))));
  const head = [...(resumeId ? ['--resume', String(resumeId)] : []), ...nameArgv(want)];
  return [...head, ...out];
}

// shellQuote (one word, safe for `sh -c`) lives in lib/session-names, beside
// the name it quotes on every other launch path; exported from here as before.

/**
 * The shell command a relaunched pane runs: `claude` from PATH (the binary a
 * `claude update` just put there, not the path the old process ran from), the
 * replayed flags, and the same tail every session has, so a Claude that exits
 * drops to a login shell as before.
 */
function relaunchCommand(args) {
  return `${['claude', ...(args || []).map(shellQuote)].join(' ')}; exec "$SHELL" -l`;
}

// ------------------------------------------------------------------ the sweep

/**
 * The LINE the automatic sweep works through: every stale session that is not
 * already restarting, idle by its state file (its job would otherwise sit
 * behind a turn while the rest wait), with a Claude session to resume,
 * unattached (an attached session stays `stale` for a manual restart), with no
 * choice to make about its account (`account`, below) and not in `skip` (given
 * up on, backed off, or queued).
 *
 * ⚠ THE ORDER IS NOT "OLDEST FIRST" ALONE (2026-11-08). It was, and on its first
 * real run the sweep picked the oldest stale session — a project member that is
 * never idle for ten minutes — seven times in six hours, alternating with one
 * other, while 27 stale sessions behind it were never looked at. So the ones
 * never tried under this generation come first, oldest first, and a session
 * the sweep has tried goes to the BACK of the line in the order it was tried
 * (`triedAt`: name -> ms). The daemon reads each candidate's safe point in this
 * order and takes the first that is at one now.
 */
function sweepCandidates(rows, { skip = new Set(), triedAt = new Map() } = {}) {
  const fit = (rows || []).filter((r) => r && r.runtime && r.runtime.stale && !r.runtime.restarting
    && r.addressable !== false && r.state === 'idle' && !!r.claudeSessionId
    && !(Number(r.attachedClients) > 0) && r.runtime.autoWhy !== 'account' && !skip.has(r.name));
  const tried = (r) => Number(triedAt.get(r.name)) || 0;
  fit.sort((a, b) => (tried(a) - tried(b)) || ((Number(a.createdAt) || 0) - (Number(b.createdAt) || 0)));
  return fit;
}

/** The head of that line, or null. */
function sweepPick(rows, opts = {}) {
  return sweepCandidates(rows, opts)[0] || null;
}

/**
 * How long the sweep leaves a session alone after an attempt that could not
 * cycle it: the base (ten minutes) at the first, then 3×, 6×, 12×, 24×, 36× it
 * — 10 min, 30, 60, 2 h, 4 h, 6 h — so a session that is never at a safe point
 * costs the sweep less and less, and a new generation starts it over (the
 * daemon clears its levels).
 */
const SWEEP_BACKOFF_STEPS = Object.freeze([1, 3, 6, 12, 24, 36]);
function sweepBackoffMs(level, base = 10 * 60_000) {
  const i = Math.max(0, Math.min(SWEEP_BACKOFF_STEPS.length - 1, Math.floor(Number(level) || 0)));
  return SWEEP_BACKOFF_STEPS[i] * (Number(base) > 0 ? Number(base) : 10 * 60_000);
}

/**
 * The backoff entry after a sweep attempt that could not cycle a session.
 * `prev` is the entry before, `early` says the attempt was an early try (made
 * while the backoff still ran), `yielded` the hold word it yielded on (or null
 * for a failure), `exitAt` when Claude Code's own exit prompt said work is
 * running (the yield on it carries that stamp).
 *
 * An early try does NOT climb the ladder: the rung and its expiry stay, so a
 * try that meets the same work again costs nothing; only a try made once the
 * backoff ran out climbs one rung. `early` counts the early tries on this rung
 * (a normal try starts the next rung at 0).
 */
function sweepBackoffAfter(prev, { now, early = false, yielded = null, exitAt = null, baseMs }) {
  const p = prev || {};
  const wasEarly = !!early && !!prev && Number(p.until) > now;
  const level = wasEarly ? (p.level || 1) : (p.level || 0) + 1;
  const until = wasEarly ? p.until : now + sweepBackoffMs(level - 1, baseMs);
  return {
    until, level, at: now, yielded: !!yielded, word: yielded || null,
    exitAt: exitAt || null, heldAt: 0,
    early: wasEarly ? (p.early || 0) + 1 : 0,
  };
}

/**
 * Is a backed-off session due an early look (a yield on a hold, the hold may
 * have cleared)? At most `earlyMax` per rung; `retryMs` after the try; after
 * Claude Code's own exit prompt also `exitHoldMs` after the prompt (a turn since
 * is no sign the work ended: a background agent's own tool events run turns);
 * and not again until `retryMs` after a look that found it still held
 * (`heldAt`), so a held session does not spend a look every tick.
 */
function sweepEarlyDue(b, now, { retryMs, exitHoldMs, earlyMax = 3 }) {
  if (!b || !b.yielded) return false;
  if ((b.early || 0) >= earlyMax) return false;
  if (now - (b.at || 0) < retryMs) return false;
  if (b.exitAt && now - b.exitAt < exitHoldMs) return false;
  if (b.heldAt && now - b.heldAt < retryMs) return false;
  return true;
}

/**
 * Will the daemon restart this stale session on its own? `{auto, why}`: the
 * clients promise an automatic update only when `auto` is true. False for:
 * cycling off (`off`), a terminal attached (`attached`, the sweep never picks
 * one), a session the daemon gave up on (`gaveup`, two failed relaunches), a
 * session the sweep can never pick (`unpickable`: not addressable, or no
 * Claude session id to resume), and one that has yet to choose how it goes on
 * under the account in use (`account`: started again, Claude Code opens it with
 * that question, and nobody is there who asked for anything).
 */
function autoUpdate({ cycleOn = true, attached = false, gaveUp = false, pickable = true, choosing = false } = {}) {
  if (!cycleOn) return { auto: false, why: 'off' };
  if (gaveUp) return { auto: false, why: 'gaveup' };
  if (attached) return { auto: false, why: 'attached' };
  if (!pickable) return { auto: false, why: 'unpickable' };
  if (choosing) return { auto: false, why: 'account' };
  return { auto: true, why: null };
}

/**
 * The oldest Claude Code known to take `--autocompact`. The changelog never
 * announced the flag; 2.1.304 is the first release whose notes name it. An
 * older CLI refuses an unknown option and exits, so a launch there must look
 * exactly as it did before the project context ceiling existed.
 */
const AUTOCOMPACT_MIN_CLI = '2.1.304';

/** `2.1.322` against a floor, numerically; false for anything that does not parse. */
function cliAtLeast(version, floor) {
  const parse = (x) => {
    const m = /^(\d+)\.(\d+)\.(\d+)/.exec(String(x || '').trim());
    return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : null;
  };
  const a = parse(version);
  const b = parse(floor);
  if (!a || !b) return false;
  for (let i = 0; i < 3; i++) if (a[i] !== b[i]) return a[i] > b[i];
  return true;
}

/** Whether a Claude Code of this version takes `--autocompact`; false when the version is unknown. */
function takesAutocompact(version) { return cliAtLeast(version, AUTOCOMPACT_MIN_CLI); }

/**
 * The oldest Claude Code known to take `--name`: 2.1.258, the release the peer
 * layer (`--name` in `~/.claude/sessions/<pid>.json`, SendMessage by name) was
 * measured on and projects were built against (lib/projects.js header). An
 * older CLI refuses the unknown option and exits, and the pane would land on a
 * bare shell, so a launch there goes without it; so does one whose version is
 * not known yet.
 */
const NAME_MIN_CLI = '2.1.258';

/** Whether a Claude Code of this version takes `--name`; false when the version is unknown. */
function takesName(version) { return cliAtLeast(version, NAME_MIN_CLI); }

/**
 * The oldest Claude Code that takes `--allow-account-switch`: 2.1.341, the release that also began to stop a `claude -p
 * --resume` of a conversation another account started (its release notes). An older CLI ends at once on the unknown
 * option, so a turn there goes without it; so does one whose version is not known yet.
 */
const ACCOUNT_SWITCH_MIN_CLI = '2.1.341';

/** Whether a Claude Code of this version takes `--allow-account-switch`; false when it is unknown, or one before the first. */
function takesAccountSwitch(version) {
  return cliAtLeast(version, ACCOUNT_SWITCH_MIN_CLI) && !String(version).trim().startsWith(`${ACCOUNT_SWITCH_MIN_CLI}-`);
}

module.exports = {
  stableStringify, settingsDigest, mcpDigest, claudeFingerprint, genOf, cliVersion, claudeVersionFromPath,
  assignGen, runtimeFor,
  HOLD_WORDS, safePointHold, holdWord, pressureAvg10, pressureLull, pressureCalm,
  looksLikeClaude, isShell, pickClaudePid, claudeArgs, replayArgs, shellQuote, relaunchCommand,
  sweepCandidates, sweepPick, sweepBackoffMs, sweepBackoffAfter, sweepEarlyDue, autoUpdate, SWEEP_BACKOFF_STEPS,
  AUTOCOMPACT_MIN_CLI, cliAtLeast, takesAutocompact, NAME_MIN_CLI, takesName, withoutName,
  ACCOUNT_SWITCH_MIN_CLI, takesAccountSwitch,
  cliOptionArity, cliShortArity, cliShortLong,
};
