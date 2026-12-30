'use strict';
// Server storage cleanup: the scanner, the safe rules, the protected-path check,
// the deleter, and transcript compress/restore.
//
// THE SHAPE, each part the answer to something the feature has to be:
//
//  * NO TOKENS. A deterministic scanner a timer runs (huginn-cleanup run, 04:30).
//    Claude only reads the report when somebody asks it to.
//  * TWO KINDS OF THING. A short list of SAFE rules runs on its own: scratch
//    folders of ended sessions, Claude Code's debug logs, appd's own upload
//    retention, tool caches past a cap (through each tool's own command), rotated
//    logs. Everything else is an ITEM in the report that a person approves one by
//    one. Transcripts are never automatic.
//  * THIS RUNS AS ROOT AND DELETES. So the deleter refuses, whatever it is handed,
//    anything [isProtected] names a reason for, judged on the REALPATH; and a
//    delete by id re-validates everything the scan saw, because the world moves
//    between a 04:30 scan and a tap at lunch (see [deleteItems]).
//  * NEVER FOLLOW A LINK. Trees are removed entry by entry with lstat: a symlink
//    is unlinked as itself, never walked into, so a link in a scratch folder that
//    points at a key removes the link and leaves the key.
//  * NEVER READ CONTENTS TO SIZE THEM. Sizes are allocated bytes (st_blocks*512)
//    from lstat; the host disk may be a slow RAID. The big walks go to C where
//    the host has it (du -s for a folder's total, find -prune for big files,
//    both through ctx.exec, the Node walk when they are missing). The scan has a
//    wall-clock budget, sliced per phase so one slow phase cannot starve the
//    rest, and reports what it has, per phase, when a slice runs out; the
//    report's phasesMs says where the time went on a slow host.
//
// Everything takes a `ctx`: the fs, exec, which and clock are injected, and so
// are the facts (home, uid, dataDir, the roots, the live sessions, settings), so
// a test drives the whole thing against a temp-dir world. The I/O is synchronous
// inside; the entry points are async so a caller can await them, but a daemon
// should run a SCAN out of process (the huginn-cleanup CLI) - a two-minute walk
// on the event loop would stall everything else it does.

const nodeFs = require('node:fs');
const nodePath = require('node:path');
const os = require('node:os');
const crypto = require('node:crypto');
const zlib = require('node:zlib');
const { pipeline } = require('node:stream/promises');
const { spawnSync } = require('node:child_process');
const { Worker, isMainThread, parentPort, workerData } = require('node:worker_threads');
const { DENY_DIRS, DENY_SEGMENTS, DENY_HOME_FILES, DENY_NAME_RES } = require('./outbox');
const { uploadPrunable } = require('./uploads');
const { holdsAll } = require('./archive-copy');

const P = nodePath.posix;
const KiB = 1024;
const MiB = 1024 * KiB;
const GiB = 1024 * MiB;
const HOUR = 60 * 60 * 1000;
const DAY = 24 * HOUR;
const REPORT_VERSION = 1;
const HISTORY_KEEP = 7;
// `archive` = one of appd's archived sessions (<DATA_DIR>/archive/<id>/). Listed
// by the scan; deleted ONLY through the ctx.removeArchive hook appd passes (its
// own archive code, so the archive index stays consistent) - never a raw delete,
// so the CLI, which has no such hook, refuses it.
const KINDS = ['transcripts', 'worktree', 'big_file', 'cache', 'docker', 'coredump', 'archive'];
/** The ages GET /v1/cleanup's transcripts block is bucketed by (and the transcripts route accepts). */
const BY_AGE_DAYS = [7, 14, 30, 60, 90];
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ROTATED_RE = /\.(gz|\d+)$/;
/** Dirs the walk never descends into: nothing in them is ever deleted. */
const NEVER_DESCEND = new Set(['node_modules', '.git', ...DENY_SEGMENTS]);

/**
 * Every threshold, overridable in <DATA_DIR>/cleanup/settings.json. Sizes are
 * binary (GiB), as journalctl and du count them.
 */
const DEFAULTS = Object.freeze({
  autoEnabled: true,
  compressTranscripts: false,
  notifyPercent: 85,
  notifyReclaimableBytes: 10 * GiB,
  budgetMs: 120_000,
  scratchpadDays: 7,
  debugDays: 14,
  gradleLogDays: 7,
  rotatedLogDays: 30,
  watchHours: 24,
  caps: Object.freeze({ go: 5 * GiB, npm: 2 * GiB, pip: 2 * GiB, apt: 1 * GiB }),
  journalCapBytes: 2 * GiB,
  bigFileBytes: 1 * GiB,
  bigFileDays: 7,
  // The temp folders are searched only this deep. A busy server's /tmp can hold
  // tens of thousands of leftover folders (measured: ~43k at its top level, where
  // even a two-level listing did not finish in 120 s); the large files worth
  // listing sit near the top, and Claude Code's scratch folders have their own rule.
  tmpMaxDepth: 3,
  cacheDirBytes: 1 * GiB,
  gradleMinBytes: 100 * MiB,
  // A transcript written this recently is treated as live even when no state
  // file or process names its session: a session nobody registered is still a
  // session, and an hour costs nothing on a 30-day rule.
  liveGraceMinutes: 60,
  worktreeDepth: 3,
  // A restored transcript larger than this uncompressed is refused (a gzip bomb
  // fills the disk or, restored in memory, the daemon); 256 MiB at most in memory.
  restoreMaxBytes: 8 * GiB,
});

const RULE_LABELS = {
  scratchpads: 'Scratch folders of ended sessions',
  claude_debug: "Claude Code's old debug logs and shell snapshots",
  uploads: 'Old non-image uploads and sent files',
  tool_caches: 'Tool caches over their size cap',
  logs: 'Old rotated logs and the journal over its cap',
  watch_replays: 'Old watch replays',
  share_replays: 'Screen-share frames of shares that ended over a day ago',
};

// ---------------------------------------------------------------- the pure part

/** The safe rules' decisions, each over stat facts only. */
const RULES = {
  /** A scratch folder goes when its session is not live and nothing in it is newer than the window. */
  scratchpad({ id, newestMtimeMs, now, liveIds }, s = DEFAULTS) {
    if (!UUID_RE.test(String(id)) || liveIds.has(id)) return false;
    return Number.isFinite(newestMtimeMs) && newestMtimeMs < now - s.scratchpadDays * DAY;
  },
  olderThan({ mtimeMs, now }, ms) {
    return Number.isFinite(mtimeMs) && mtimeMs < now - ms;
  },
  /** A tool's cache is cleaned when the tool is there and the cache is past its cap. */
  toolCache({ installed, bytes, cap }) {
    return Boolean(installed) && Number.isFinite(bytes) && Number.isFinite(cap) && bytes > cap;
  },
  journal({ bytes, cap }) {
    return Number.isFinite(bytes) && bytes > cap;
  },
  rotatedLog({ name, mtimeMs, now }, s = DEFAULTS) {
    return ROTATED_RE.test(String(name)) && RULES.olderThan({ mtimeMs, now }, s.rotatedLogDays * DAY);
  },
};

/** id = the first 12 hex of sha256(kind + "\0" + realpath). */
function itemId(kind, real) {
  return crypto.createHash('sha256').update(`${kind}\0${real}`).digest('hex').slice(0, 12);
}

/**
 * "3.2G" (journalctl, binary) and "1.5GB" (docker, decimal) to bytes. A bare
 * unit letter or an `iB` is binary; a unit letter followed by `B` is decimal.
 */
function parseSize(text) {
  const m = /^\s*([\d.]+)\s*([kKmMgGtTpP]?)(i?)([bB]?)\s*$/.exec(String(text || ''));
  if (!m) return null;
  const n = Number(m[1]);
  if (!Number.isFinite(n)) return null;
  const pow = { '': 0, k: 1, m: 2, g: 3, t: 4, p: 5 }[m[2].toLowerCase()];
  const decimal = m[4] && !m[3] && m[2];
  return Math.round(n * (decimal ? 1000 : 1024) ** pow);
}

function sizeArg(bytes) {
  return bytes % GiB === 0 ? `${bytes / GiB}G` : `${Math.max(1, Math.floor(bytes / MiB))}M`;
}

function human(bytes) {
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let v = Number(bytes) || 0; let i = 0;
  while (v >= 1024 && i < units.length - 1) { v /= 1024; i++; }
  return `${v >= 10 || i === 0 ? Math.round(v) : v.toFixed(1)} ${units[i]}`;
}

const under = (p, d) => p === d || p.startsWith(d === '/' ? '/' : d + '/');

// ---------------------------------------------------------------- ctx

function mergeSettings(...layers) {
  const out = { ...DEFAULTS, caps: { ...DEFAULTS.caps } };
  for (const l of layers) {
    if (!l || typeof l !== 'object') continue;
    for (const [k, v] of Object.entries(l)) {
      if (k === 'caps' && v && typeof v === 'object') {
        for (const [t, n] of Object.entries(v)) if (Object.hasOwn(DEFAULTS.caps, t) && Number.isFinite(n) && n >= 0) out.caps[t] = n;
      } else if (Object.hasOwn(DEFAULTS, k) && k !== 'caps') {
        if (typeof DEFAULTS[k] === 'boolean' ? typeof v === 'boolean' : (Number.isFinite(v) && v >= 0)) out[k] = v;
      }
    }
  }
  return out;
}

function readJson(fs, f) {
  try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch { return null; }
}

/** [f] as JSON when it is a regular file of at most 1 MiB, opened without following a link or blocking. */
function readSmallJson(c, f) {
  const st = lstatOr(c, f);
  if (!st || !st.isFile() || st.size > MiB) return null;
  const fd = openSame(c, f, st);
  if (fd === null) return null;
  try { return JSON.parse(c.fs.readFileSync(fd, 'utf8')); } catch { return null; } finally { try { c.fs.closeSync(fd); } catch { /* closed */ } }
}

function safeReal(fs, p) {
  try { return fs.realpathSync(p); } catch { return null; }
}

function defaultWhich(fs, env) {
  return (cmd) => {
    for (const d of String(env.PATH || process.env.PATH || '').split(':')) {
      if (!d) continue;
      const f = P.join(d, cmd);
      try { fs.accessSync(f, fs.constants.X_OK); if (fs.statSync(f).isFile()) return f; } catch { /* next */ }
    }
    return null;
  };
}

// Root never runs a tool with another account's HOME or environment: a home's
// own config files (~/.config/go/env, ~/.gitconfig, a user site-packages .pth,
// ~/.docker) would otherwise run that account's code as root. A tool that works
// on a home's own files runs AS the home's owner (opts.uid/gid, opts.home); one
// that must stay root gets root's own home. Nothing else of appd's environment
// is passed on.
const ROOT_HOME = (() => { try { return os.userInfo().homedir || '/root'; } catch { return '/root'; } })();
const IS_ROOT = typeof process.getuid === 'function' && process.getuid() === 0;

function execEnv(opts = {}) {
  const env = {
    PATH: process.env.PATH || '/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin',
    HOME: opts.home || ROOT_HOME, LC_ALL: 'C', LANG: 'C',
    GIT_TERMINAL_PROMPT: '0', GOTOOLCHAIN: 'local', PYTHONNOUSERSITE: '1',
  };
  if (process.env.TZ) env.TZ = process.env.TZ;
  if (!Number.isInteger(opts.uid)) {             // root's git reads no user or system config
    env.GIT_CONFIG_GLOBAL = '/dev/null';
    env.GIT_CONFIG_NOSYSTEM = '1';
  }
  return env;
}

function defaultExec() {
  return (cmd, args = [], opts = {}) => {
    const as = Number.isInteger(opts.uid) ? { uid: opts.uid, gid: opts.gid } : {};
    const r = spawnSync(cmd, args, {
      ...as, encoding: 'utf8', cwd: opts.cwd || '/', timeout: opts.timeoutMs || 10 * 60_000, maxBuffer: 64 * MiB,
      env: execEnv(opts), stdio: ['ignore', 'pipe', 'pipe'],
    });
    return { status: r.status, signal: r.signal, stdout: r.stdout || '', stderr: r.stderr || '', error: r.error };
  };
}

/**
 * The account [uid] names: `{uid, gid, home}` from its passwd entry (getent, so
 * NSS accounts count), or null when there is none.
 */
function defaultLookupUser(uid) {
  const parse = (line) => {
    const f = String(line || '').trim().split(':');
    return f.length >= 7 && Number(f[2]) === uid && /^\d+$/.test(f[3]) ? { uid, gid: Number(f[3]), home: f[5] || '/nonexistent' } : null;
  };
  const r = spawnSync('getent', ['passwd', String(uid)], { encoding: 'utf8', timeout: 10_000, env: { PATH: '/usr/bin:/bin' } });
  if (r.status === 0) return parse(r.stdout.split('\n')[0]);
  if (r.status === 2) return null;   // getent's own "no such account"; every other end is no answer
  try {
    for (const line of nodeFs.readFileSync('/etc/passwd', 'utf8').split('\n')) { const a = parse(line); if (a) return a; }
  } catch { /* none */ }
  return null;
}

/**
 * How to run a tool over what [st] belongs to → opts to spread into c.exec, or
 * null when it must not run at all.
 * - not root: as ourselves, with our home;
 * - root, and [st] is root's: as root, with root's own home;
 * - root, and [st] is another account's: AS THAT ACCOUNT, with the group of its
 *   passwd entry (never the file's group, which the account may not be in) and
 *   no other groups; HOME is the home being cleaned when the account owns it,
 *   else its own. An owner with no account, or no [st] at all: null.
 */
function runAs(c, st) {
  if (!c.isRoot) return { home: c.home };
  if (!st || !Number.isInteger(st.uid)) return null;
  if (st.uid === 0) return { home: ROOT_HOME };
  if (!c.users.has(st.uid)) c.users.set(st.uid, c.lookupUser(st.uid));
  const acct = c.users.get(st.uid);
  if (!acct || !Number.isInteger(acct.gid)) return null;
  const ownsHome = c.homeSt && c.homeSt.uid === st.uid;
  return { uid: st.uid, gid: acct.gid, home: ownsHome ? c.home : '/nonexistent' };
}

/** What c.exec answers for a run that runAs refused. */
function notRun(why) {
  return { status: null, stdout: '', stderr: why, error: Object.assign(new Error(why), { code: 'EOWNER' }) };
}

/**
 * The ctx every entry point works from. Accepts what a caller passes (see the
 * module header) and fills the rest with the real thing.
 */
function prepare(ctx = {}) {
  if (ctx && ctx.__prepared) return ctx;
  const fs = ctx.fs || nodeFs;
  const env = ctx.env || {};
  const home = P.normalize(ctx.home || os.homedir());
  const dataDir = P.normalize(ctx.dataDir || '/var/lib/huginn-appd');
  const r = ctx.roots || {};
  const roots = {
    tmp: (r.tmp || ['/tmp', '/var/tmp']).map((d) => P.normalize(d)),
    claudeTmp: P.normalize(r.claudeTmp || (r.tmp && r.tmp[0]) || '/tmp'),
    varLog: P.normalize(r.varLog || '/var/log'),
    coredump: P.normalize(r.coredump || '/var/lib/systemd/coredump'),
    aptCache: P.normalize(r.aptCache || '/var/cache/apt/archives'),
  };
  const cleanupDir = P.join(dataDir, 'cleanup');
  const s = mergeSettings(readJson(fs, P.join(cleanupDir, 'settings.json')), ctx.settings);
  const appdDirs = ['uploads', 'outbox', 'watch', 'shares'].map((d) => P.join(dataDir, d));
  // Claude Code's dir: ~/.claude unless the daemon runs with HUGINN_APPD_CLAUDE_DIR.
  // One outside the home adds only its projects/ (transcripts) to the allowed
  // roots; its settings and credentials stay protected (step 6 of protectedReason).
  const claudeDir = typeof ctx.claudeDir === 'string' && ctx.claudeDir.startsWith('/') && P.normalize(ctx.claudeDir) !== '/'
    ? P.normalize(ctx.claudeDir).replace(/\/$/, '') : P.join(home, '.claude');
  const allowed = [home, ...roots.tmp, roots.varLog, roots.coredump, ...appdDirs];
  if (!under(claudeDir, home)) allowed.push(P.join(claudeDir, 'projects'));
  const keep = [];
  try {
    for (const line of fs.readFileSync(P.join(cleanupDir, 'keep'), 'utf8').split('\n')) {
      const k = line.trim();
      if (!k || k.startsWith('#') || !k.startsWith('/')) continue;
      keep.push(P.normalize(k).replace(/(.)\/$/, '$1'));
      const real = safeReal(fs, k);
      if (real && real !== P.normalize(k)) keep.push(real);
    }
  } catch { /* no keep file */ }
  const keepDays = Math.max(1, Number(env.HUGINN_APPD_UPLOAD_KEEP_DAYS) || 7);
  const c = {
    __prepared: true,
    fs,
    exec: ctx.exec || defaultExec(),
    isRoot: typeof ctx.isRoot === 'boolean' ? ctx.isRoot : IS_ROOT,
    homeSt: (() => { try { return fs.lstatSync(home); } catch { return null; } })(),
    lookupUser: typeof ctx.lookupUser === 'function' ? ctx.lookupUser : defaultLookupUser,
    users: new Map(),
    which: ctx.which || defaultWhich(fs, env),
    now: ctx.now || Date.now,
    getLive: typeof ctx.getLive === 'function' ? ctx.getLive : null,
    rawLive: ctx.live || {},
    home, dataDir, roots, env, s, keep, allowed, appdDirs, cleanupDir,
    uid: Number.isInteger(ctx.uid) ? ctx.uid : (typeof process.getuid === 'function' ? process.getuid() : 0),
    uploadKeepMs: Number.isFinite(ctx.uploadKeepMs) ? ctx.uploadKeepMs : keepDays * DAY,
    claudeDir,
    projectsDir: P.join(claudeDir, 'projects'),
    // Where either is a link, what it leads to: reached by that road, what is in it is no large file of nobody's.
    linkedTo: [claudeDir, P.join(claudeDir, 'projects')].map((d) => [d, safeReal(fs, d)]).filter(([d, real]) => real && !under(real, claudeDir)).map(([, real]) => real),
    archiveDir: P.join(dataDir, 'archive'),
    removeArchive: typeof ctx.removeArchive === 'function' ? ctx.removeArchive : null,
    gitCache: new Map(),
    deadline: Infinity, over: false,
    endAt: null,   // a run's one end, for its cleaning and its scan together (run)
    stopped: typeof ctx.stopped === 'function' ? ctx.stopped : () => false,   // somebody asked this command to end
  };
  lookAgain(c);
  return c;
}

/** Live facts, resolved. A cwd that IS a root (the home, /tmp) is "broad": see [isProtected]. */
function normLive(c, live = {}) {
  const res = (p) => {
    if (typeof p !== 'string' || !p.startsWith('/')) return null;
    return safeReal(c.fs, p) || P.normalize(p);
  };
  const ids = new Set([...(live.sessionIds || [])].filter((x) => typeof x === 'string' && x));
  const cwds = []; const broad = [];
  for (const p of live.cwds || []) {
    const r = res(p); if (!r) continue;
    if (c.allowed.some((a) => under(a, r))) broad.push(r); else cwds.push(r);
  }
  const transcripts = new Set();
  for (const p of live.transcripts || []) { const r = res(p); if (r) transcripts.add(r); }
  return { ids, cwds, broad, transcripts, daemon: live.daemon === true, unread: typeof live.unread === 'string' && live.unread ? live.unread : null };
}

/** Why nothing can be known about this server's chats and sessions, or null: a fact that is missing is no "none". */
function factsMissing(c) {
  let why = null;
  try { if (!c.fs.statSync(c.dataDir).isDirectory()) why = 'it is not a folder'; } catch (e) { why = errno(e); }
  return why && `huginn-appd's data folder is not there (${c.dataDir}: ${why}). Bring its disk back, or name the right folder in front of the command: HUGINN_APPD_DATA=<folder> huginn-cleanup`;
}

function lookAgain(c) {
  c.live = normLive(c, c.getLive ? c.getLive() : c.rawLive);
  c.live.unread ??= factsMissing(c);
  c.kept = null;   // read when somebody asks (keptOf)
}

function refreshLive(c) {
  if (c.getLive) lookAgain(c); else c.kept = null;
}

/**
 * Right before something goes, for a job may take hours: who lives is asked each time, and the lists are read again
 * when a record came or went, or after two seconds - of a clock that nobody sets back.
 */
const LOOK_AGAIN_MS = 2000;
function look(c) {
  const { kept } = c;
  if (c.getLive) lookAgain(c);
  if (kept && kept.unread === c.live.unread && performance.now() - kept.at < LOOK_AGAIN_MS && kept.mark === listsMark(c)) c.kept = kept;
  else c.kept = null;
  return unreadNow(c);
}

/** Why it cannot be told which conversations are in use, or null. */
function unreadNow(c) { return c.live.unread || keptOf(c).unread; }

/** When a record last came to one of the lists, or left it. */
function listsMark(c) {
  return ['chats', 'rounds', 'projects', 'archive'].map((d) => { try { return c.fs.statSync(P.join(c.dataDir, d)).mtimeMs; } catch { return 0; } }).join();
}

// ------------------------------------------------- what the lists still open
//
// "No live session" is not "nobody needs it". A chat has no session while it rests, and opens on Claude Code's own
// conversation: so does a round's run, a project that is opened again, and an archived session of which there is no whole
// copy. They keep theirs for as long as their record stands, and count as nobody's ended session. WHAT CANNOT BE READ
// COUNTS AS IN USE: then no conversation is deleted or packed at all (`unread`), for it may be the one.

const KEPT_WHY = {
  chats: 'it is the conversation of a chat in your list',
  rounds: "it is the conversation of a round's run",
  projects: 'a project in your list starts again from this conversation',
  archives: 'an archived session in your list has no whole copy of this conversation',
};
const noneKept = () => ({ chats: 0, rounds: 0, projects: 0, archives: 0 });
/** [unread] as `why, … cannot be told; [nothing was done]. what to do about it.` */
function cannotTell(unread, nothing = null) {
  const [why, ...todo] = unread.split('. ');
  return `${why}, so which conversations are still in use cannot be told${nothing ? `; ${nothing}` : ''}${todo.length ? `. ${todo.join('. ')}` : ''}`;
}
/**
 * What the app calls the chat whose record [f] is too large to be read: by the beginning of it, or by its end. → `{name, run}`;
 * `run`: of a round, which is in no list of chats. In a message that quotes such a record every quote has a `\\` before it.
 */
function tooLargeOne(c, f) {
  const PART = 1024 * KiB;
  let fd;
  try {
    fd = c.fs.openSync(f, 'r');
    const { size } = c.fs.fstatSync(fd);
    const part = (at) => { const b = Buffer.alloc(Math.min(PART, size)); return b.subarray(0, c.fs.readSync(fd, b, 0, b.length, at)).toString('utf8'); };
    const text = `${part(0)}\n${part(Math.max(0, size - PART))}`;
    const m = /(?<!\\)"title"\s{0,8}:\s{0,8}("(?:[^"\\\n]|\\.){1,2000}")/.exec(text);
    let name = null;
    try { name = m && JSON.parse(m[1]).replace(/\s+/g, ' ').trim().slice(0, 80); } catch { /* cut in the middle */ }
    return { name: name || null, run: /(?<!\\)"roundId"\s{0,8}:\s{0,8}"/.test(text) };
  } catch { return { name: null, run: false }; } finally { if (fd !== undefined) try { c.fs.closeSync(fd); } catch { /* it is only read */ } }
}

/** For the sentence about the record [f] of a list: what a person can do. [chat]: the app has a way for it. [large]: tooLargeOne's. */
function whatToDo(f, why, chat, large = null) {
  if (large && !large.run) {
    return `. In the app's list of chats it is called ${large.name ? `"${large.name.replace(/"/g, "'")}" or ` : ''}"Damaged chat": delete it there, then try again`;
  }
  if (large) return `. It is the run ${large.name ? `"${large.name.replace(/"/g, "'")}" ` : ''}of a round. Move the file away on the server, then try again: mv '${f}' '${f}.large'`;
  if (why !== 'it is damaged') return `. Look on the server what is wrong there: ls -l '${f}'`;
  return chat ? '. In the app\'s list of chats it is called "Damaged chat": delete it there, then try again'
    : `. Move the file away on the server, then try again: mv '${f}' '${f}.damaged'`;
}
const RECORD_MAX = 32 * 1024 * KiB;
const TOO_LARGE = 'it is too large';
/** So many of the conversations that a damaged record names are said. */
const NAMED_MAX = 3;

const errno = (e) => (e && (e.code || oneLine(e.message))) || 'unknown';
/** Whether [e] says that there is nothing of that name. A link that leads nowhere is not that: its disk may be missing. */
function notThere(c, p, e) {
  if (!e || (e.code !== 'ENOENT' && e.code !== 'ENOTDIR')) return false;
  const leadsNowhere = (x) => {
    try { if (!c.fs.lstatSync(x).isSymbolicLink()) return false; } catch { return false; }
    try { c.fs.statSync(x); return false; } catch { return true; }
  };
  return !leadsNowhere(p) && !leadsNowhere(P.dirname(p));
}

/** The record [f] → `{rec}`, `{}` where there is none, or `{why}` it cannot be read, with the `text` of a damaged one. */
function readRecord(c, f) {
  let text;
  try {
    const st = c.fs.statSync(f);
    if (!st.isFile()) return { why: 'it is not a file' };
    if (st.size > RECORD_MAX) return { why: TOO_LARGE };
    text = c.fs.readFileSync(f, 'utf8');
    const rec = JSON.parse(text);
    return rec && typeof rec === 'object' && !Array.isArray(rec) ? { rec } : { why: 'it is damaged', text };
  } catch (e) {
    if (e instanceof SyntaxError) return { why: 'it is damaged', text };
    return notThere(c, f, e) ? {} : { why: errno(e) };
  }
}

/** The names in the folder [d] of a list; none where there is no such list, and said in [kept] where it cannot be read. */
function listNames(c, kept, d, what, must = false) {
  try { return c.fs.readdirSync(d); } catch (e) {
    if (must || !notThere(c, d, e)) kept.unread ??= `${what} cannot be read (${d}: ${errno(e)})${whatToDo(d, errno(e))}`;
    return [];
  }
}

/**
 * The conversations that the [text] of a damaged chat record names. The one it opens stands behind `claudeSessionId`:
 * where the text broke off before that it may be any, so other ids in it do not count for it. → ids, none if so
 */
function idsInDamaged(text) {
  if (!/"claudeSessionId"\s*:\s*"[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"/i.test(String(text))) return [];
  return [...new Set(text.toLowerCase().match(/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}/g))];
}

/**
 * The conversations the app's lists still open → `{ids: id → chats|rounds|projects, archives: id → size, unread, notes}`.
 * An archived session needs the original for as long as its copy does not hold all of it: a copy of `size` bytes holds
 * none that is longer, and 0 is no whole copy. That it does hold it is looked at before one goes (archiveHolds).
 * `notes`: what a person should know, though the work goes on.
 */
function keptOf(c) {
  if (c.kept) return c.kept;
  const kept = c.kept = { ids: new Map(), archives: new Map(), unread: c.live.unread, notes: [], at: performance.now(), mark: listsMark(c) };
  const keep = (id, kind) => { if (typeof id === 'string' && id) kept.ids.set(id.toLowerCase(), kept.ids.get(id.toLowerCase()) || kind); };
  // The runs of a round that was deleted are in no list any more.
  let rounds = null;
  try { rounds = new Set(c.fs.readdirSync(P.join(c.dataDir, 'rounds')).map((n) => n.toLowerCase())); } catch { /* not known: kept */ }
  const goneRound = (id) => !!rounds && UUID_RE.test(String(id)) && !rounds.has(`${id}.json`.toLowerCase());
  const chats = P.join(c.dataDir, 'chats');
  // The daemon makes this folder when it starts: where it is gone although there is a daemon, a disk is missing.
  for (const n of listNames(c, kept, chats, 'the list of chats', c.live.daemon)) {
    const f = P.join(chats, n, 'meta.json');
    const { rec, why, text } = readRecord(c, f);
    if (rec && !goneRound(rec.roundId)) keep(rec.claudeSessionId, rec.roundId ? 'rounds' : 'chats');
    if (!why) continue;
    const ids = idsInDamaged(text).filter((id) => id !== n.toLowerCase());
    ids.forEach((id) => keep(id, 'chats'));
    if (ids.length) {
      const more = ids.length - NAMED_MAX;
      kept.notes.push(`A chat's record is damaged (${f}). ${ids.length === 1 ? 'The conversation it names was' : `The ${ids.length} conversations it names were`} kept: `
        + `${ids.slice(0, NAMED_MAX).join(', ')}${more > 0 ? ` and ${more} more` : ''}`);
    } else kept.unread ??= `a chat's record cannot be read (${f}: ${why})${whatToDo(f, why, true, why === TOO_LARGE ? tooLargeOne(c, f) : null)}`;
  }
  const projects = P.join(c.dataDir, 'projects');
  for (const n of listNames(c, kept, projects, 'the list of projects')) {
    if (!/^[0-9a-f-]{36}\.json$/i.test(n)) continue;
    const f = P.join(projects, n);
    const { rec: project, why } = readRecord(c, f);
    if (why) kept.unread ??= `a project's record cannot be read (${f}: ${why})${whatToDo(f, why)}`;
    if (!project) continue;
    try {
      keep(project.lead && project.lead.sessionId, 'projects');
      for (const m of [...require('./projects').reopenPlan(project).members, ...(project.members || [])]) keep(m && m.sessionId, 'projects');
    } catch { kept.unread ??= `a project's record cannot be read (${f}: it is damaged)${whatToDo(f, 'it is damaged')}`; }
  }
  for (const n of listNames(c, kept, c.archiveDir, 'the list of archived sessions')) {
    if (!UUID_RE.test(n)) continue;
    const { rec, why } = readRecord(c, P.join(c.archiveDir, n, 'record.json'));
    if (!rec && !why) continue;
    const st = lstatOr(c, archivedCopy(c, n));
    const over = !!rec && !rec.transcriptTruncated && Number.isFinite(rec.endedAt) && rec.endedAt > 0;
    kept.archives.set(n.toLowerCase(), over && st && st.isFile() ? st.size : 0);
  }
  return kept;
}

const archivedCopy = (c, id) => P.join(c.archiveDir, id, 'transcript.jsonl');

/** Which list still opens conversation [id], whose file has [size] bytes (0: packed): a key of KEPT_WHY, or null. */
function keptBy(c, id, size) {
  const kept = keptOf(c); const key = id.toLowerCase();
  const copy = kept.archives.get(key);
  return kept.ids.get(key) || (copy !== undefined && (copy === 0 || size > copy) ? 'archives' : null);
}

/**
 * For a conversation of an archived session: whether the archive's copy holds all of what is about to go, read now and
 * byte for byte. Each file's stat in [g] is then the one that was read. True where there is no such session.
 */
async function archiveHolds(c, g) {
  if (!keptOf(c).archives.has(g.id.toLowerCase())) return true;
  for (const p of g.paths) {
    if (!p.endsWith('.jsonl') && !p.endsWith('.gz')) continue;   // the helpers' folder: the archive has the conversation itself
    const st = await holdsAll(archivedCopy(c, g.id), p, { fs: c.fs, packed: p.endsWith('.gz') });
    if (!st) return false;
    g.stats.set(p, st);
  }
  return true;
}

/** Why a path in Claude Code's projects folder is still needed by a list, or null. */
function keptReason(p, c, holds) {
  if (p === c.projectsDir || !under(p, c.projectsDir)) return null;
  const [, name] = P.relative(c.projectsDir, p).split('/');
  if (!name && !holds) return null;
  const unread = unreadNow(c);
  if (unread) return cannotTell(unread);
  for (const n of name ? [name] : readdirOr(c, p)) {
    const id = /^([0-9a-f-]{36})(\.|$)/i.exec(n);
    const st = id && lstatOr(c, name ? p : P.join(p, n));
    const kind = st && keptBy(c, id[1], n.endsWith('.jsonl') && st.isFile() ? st.size : 0);
    if (kind) return name ? KEPT_WHY[kind] : `in it: ${KEPT_WHY[kind]}`;
  }
  return null;
}

function startBudget(c) {
  c.over = false;
  c.deadline = c.now() + c.s.budgetMs;
}

function overBudget(c) {
  if (c.over) return true;
  if (c.now() >= c.deadline || asked(c)) c.over = true;
  return c.over;
}

/** Whether this command was asked to end, and since when (c.askedAt). */
function asked(c) {
  if (!c.stopped()) return false;
  c.askedAt ??= c.now();
  return true;
}

/**
 * So long a removal that has begun may go on once the command is asked to end:
 * well inside the service's TimeoutStopSec, after which it would be killed.
 */
const FINISH_MS = 45_000;
function mayFinish(c) { return !asked(c) || c.now() - c.askedAt < FINISH_MS; }

/** An exec's timeout: [capMs], or less when the current phase's slice ends sooner (never under a second). */
function timeoutFor(c, capMs) {
  const left = c.deadline - c.now();
  return Number.isFinite(left) ? Math.floor(Math.max(1000, Math.min(capMs, left))) : capMs;
}

/** What went wrong with an exec: 'missing' (no such program), 'timeout', 'failed' (did not start), or null. */
function execProblem(r) {
  if (!r) return 'missing';
  const code = r.error && r.error.code;
  if (code === 'ENOENT') return 'missing';
  if (code === 'ETIMEDOUT' || (r.signal && r.status === null)) return 'timeout';
  return r.error ? 'failed' : null;
}

/**
 * git's own answer to a yes-or-no question (rev-parse --verify --quiet,
 * merge-base --is-ancestor, symbolic-ref --quiet): true for its 0, false for its
 * 1, and null for every other end. Ended by a signal (a stop goes to every
 * process of the service), out of time, a repository it cannot read: not known.
 */
function gitSays(r) {
  if (execProblem(r) || r.signal) return null;
  return r.status === 0 ? true : r.status === 1 ? false : null;
}

// ---------------------------------------------------------------- protection

/**
 * Why [real] may not be deleted, or null when it may. [real] should be a
 * realpath; it is resolved again here when it exists, and both spellings must
 * pass.
 *
 * opts.holds (default true): also refuse a path that HOLDS a protected one (a
 * folder above a live session's cwd, above a kept path). Off only where the
 * caller deletes the protected thing's siblings one by one (a project's
 * transcripts folder that also holds a live transcript).
 * opts.git (default true): also refuse inside a git working tree with
 * uncommitted changes (asks git; cached per scan).
 * opts.live (default true): the live-session checks, and what the app's lists
 * still open (keptOf).
 */
function isProtected(real, ctx, opts = {}) {
  const c = prepare(ctx);
  const p = P.normalize(String(real || ''));
  if (!p.startsWith('/')) return 'the path must be absolute';
  const why = protectedReason(p, c, opts);
  if (why) return why;
  const r = safeReal(c.fs, p);
  if (r && r !== p) return protectedReason(r, c, opts);
  return null;
}

function protectedReason(p, c, { holds = true, git = true, live = true } = {}) {
  const holdsP = (x) => holds && x !== p && under(x, p);
  // 1. the person's own keep list
  for (const k of c.keep) {
    if (under(p, k)) return `it is on your keep list (${k})`;
    if (holdsP(k)) return `it holds ${k}, which is on your keep list`;
  }
  // 2. live sessions
  if (live) {
    for (const d of c.live.cwds) {
      if (under(p, d)) return `it is in the working folder of a live session (${d})`;
      if (holdsP(d)) return `it holds the working folder of a live session (${d})`;
    }
    for (const d of c.live.broad) if (holdsP(d) || p === d) return `it holds the working folder of a live session (${d})`;
    for (const t of c.live.transcripts) {
      if (p === t) return 'it is the transcript of a live session';
      if (holdsP(t)) return 'it holds the transcript of a live session';
    }
    for (const seg of p.split('/')) {
      for (const id of c.live.ids) if (seg === id || seg.startsWith(`${id}.`)) return `it belongs to a live session (${id})`;
    }
    const why = keptReason(p, c, holds);
    if (why) return why;
  }
  // 3. the system
  for (const d of ['/etc', '/boot', '/usr', '/bin', '/sbin', '/proc', '/sys', '/dev', '/run']) {
    if (under(p, d)) return `files under ${d} are never deleted`;
  }
  if (/^\/lib[^/]*(\/|$)/.test(p)) return 'system libraries are never deleted';
  const exceptions = [c.roots.coredump, ...c.appdDirs];
  if (under(p, '/var/lib') && !exceptions.some((e) => p !== e && under(p, e))) return 'system state under /var/lib is never deleted';
  if (under(p, c.dataDir) && !c.appdDirs.some((e) => p !== e && under(p, e))) return "huginn's own state is never deleted";
  // 4. credentials (outbox.js's lists: what is never sent is never deleted)
  for (const d of DENY_DIRS) if (under(p, d)) return `files under ${d} are never deleted`;
  const parts = p.split('/').filter(Boolean);
  for (const seg of parts) if (DENY_SEGMENTS.includes(seg)) return `it is in a ${seg} folder, which holds credentials`;
  const base = parts[parts.length - 1] || '';
  if (DENY_HOME_FILES.includes(base)) return `${base} holds credentials`;
  for (const re of DENY_NAME_RES) if (re.test(base)) return `${base} looks like a credential`;
  // 5. only inside the allowed roots, never a root itself or what holds one
  for (const a of c.allowed) {
    if (p === a) return 'it is one of the folders the cleanup works in, not something in them';
    if (under(a, p)) return `it holds ${a}, a folder the cleanup works in`;
  }
  if (!c.allowed.some((a) => under(p, a))) return 'it is outside the folders the cleanup may touch';
  // 6. Claude Code's own state: only transcripts, debug logs and shell snapshots
  if (c.linkedTo.some((d) => under(p, d))) return "Claude Code's own files, reached past the link that leads to them, are never deleted";
  if (under(p, c.claudeDir)) {
    const ok = ['projects', 'debug', 'shell-snapshots'].map((d) => P.join(c.claudeDir, d));
    if (!ok.some((d) => p !== d && under(p, d))) return "Claude Code's own settings and state are never deleted";
    if (under(p, c.projectsDir) && p.split('/').includes('memory')) return "a project's memory is never deleted";
  }
  // 7. uncommitted work
  if (git) {
    const why = gitDirty(p, c);
    if (why) return why;
  }
  return null;
}

/** The root of [p]'s allowed tree: the walk up for `.git` stops there. */
function rootOf(p, c) {
  let best = null;
  for (const a of c.allowed) if (under(p, a) && (!best || a.length > best.length)) best = a;
  return best;
}

/**
 * Every git call: read-only where git allows it (--no-optional-locks: a status
 * never takes index.lock out from under a session committing in the same repo),
 * and no repo-configured program runs as root (fsmonitor, hooks).
 */
function gitArgs(dir, ...args) {
  return ['--no-optional-locks', '-C', dir, '-c', 'core.fsmonitor=false', '-c', 'core.hooksPath=/dev/null', ...args];
}

/** A reason when [p] is in (or is) a git working tree with uncommitted changes. */
function gitDirty(p, c) {
  const stop = rootOf(p, c);
  let d = p;
  try { if (!c.fs.lstatSync(p).isDirectory()) d = P.dirname(p); } catch { d = P.dirname(p); }
  while (d && (!stop || under(d, stop))) {
    if (P.basename(d) === '.git') return "it is inside a git repository's own data";
    let gst = null; let dst = null;
    try { gst = c.fs.lstatSync(P.join(d, '.git')); dst = c.fs.lstatSync(d); } catch { gst = null; }
    if (gst && dst && gst.uid !== dst.uid) {
      // A .git another account owns. At an allowed root itself (/tmp, a
      // group-writable /var/log) it is planted: ignoring it keeps anyone from
      // switching off a whole root. Below a root it may be someone's real tree
      // (made with sudo, or by a safe.directory=* account): kept, not judged.
      if (d === stop) { gst = null; } else return `it is inside ${d}, whose .git belongs to another account, so its state is not judged`;
    }
    const has = !!gst;
    if (has) {
      if (!c.gitCache.has(d)) c.gitCache.set(d, treeDirtyReason(d, c));
      return c.gitCache.get(d);
    }
    if (d === stop || d === '/') break;
    d = P.dirname(d);
  }
  return null;
}

function treeDirtyReason(top, c, st = null) {
  // Flags, not the repo's own config: status.showUntrackedFiles=no or a
  // submodule ignore setting must not make a tree look clean.
  const args = ['status', '--porcelain', '--untracked-files=normal', '--ignore-submodules=none'];
  // With [st] (what a descriptor walk holds), git runs as THAT folder's owner,
  // whatever the path leads to now: a repo swapped in by someone else is then
  // refused as of dubious ownership, never judged by its planter.
  const r = st ? gitAs(c, st, top, ...args) : git(c, top, ...args);
  if (r.error || r.status !== 0) return `it is inside a git working tree whose state could not be checked (${top})`;
  if (String(r.stdout).trim()) return `it is inside a git working tree with uncommitted changes (${top})`;
  return null;
}

// ---------------------------------------------------------------- walking

/**
 * du for [p]: allocated bytes, the newest mtime, never following a link, never
 * reading a file, never leaving the filesystem it started on. Stops when the
 * budget runs out (c.over is then set; the total is partial).
 */
function du(p, c, { skip = null } = {}) {
  const out = { bytes: 0, newestMtimeMs: 0, files: 0 };
  let st0;
  try { st0 = c.fs.lstatSync(p); } catch { return out; }
  const seen = new Set();
  const count = (st) => {
    if (st.nlink > 1 && !st.isDirectory()) {
      const k = `${st.dev}:${st.ino}`;
      if (seen.has(k)) return;
      seen.add(k);
    }
    out.bytes += (st.blocks || 0) * 512;
    if (st.mtimeMs > out.newestMtimeMs) out.newestMtimeMs = st.mtimeMs;
    if (!st.isDirectory()) out.files++;
  };
  count(st0);
  if (!st0.isDirectory()) return out;
  const stack = [p];
  while (stack.length) {
    if (overBudget(c)) break;
    const d = stack.pop();
    let names;
    // A folder that cannot be read may hold something new: the whole is then never old.
    try { names = c.fs.readdirSync(d); } catch (e) { if (e.code !== 'ENOENT') out.newestMtimeMs = Infinity; continue; }
    for (const n of names) {
      if (overBudget(c)) break;
      const f = P.join(d, n);
      if (skip && skip(f, n)) continue;
      let st;
      try { st = c.fs.lstatSync(f); } catch { continue; }
      if (st.dev !== st0.dev) continue;
      count(st);
      if (st.isDirectory()) stack.push(f);
    }
  }
  return out;
}

/**
 * A directory's total, the fast way: `du -s -x` (allocated bytes, hardlinks once,
 * never following a link, never leaving the filesystem - what [du] counts, in C)
 * with --time for the newest mtime. Through ctx.exec with the phase's time left
 * as its timeout. No du, or one that cannot do this (busybox has no --time): the
 * Node walk. → `{bytes, newestMtimeMs}`, or null when the phase ran out of time
 * (c.over is then set): a size that is only part of the truth is not listed.
 */
function sizeTree(p, c) {
  if (c.which('du')) {
    const r = c.exec('du', ['-s', '-x', '--block-size=1', '--time', '--time-style=+%s', '--', p], { timeoutMs: timeoutFor(c, 30 * 60_000) });
    const why = execProblem(r);
    if (why === 'timeout') { c.over = true; return null; }
    if (!why) {
      // du exits 1 when a subfolder could not be read and still prints the total.
      const m = /^(\d+)\t(\d+)\t/.exec(String(r.stdout || ''));
      if (m) return { bytes: Number(m[1]), newestMtimeMs: Number(m[2]) * 1000 };
    }
  }
  const out = du(p, c);
  return c.over ? null : out;
}

function lstatOr(c, p) {
  try { return c.fs.lstatSync(p); } catch { return null; }
}

/** The names in [d], or none when [d] is reached through a link (nothing below a link is the cleanup's). */
function readdirOr(c, d) {
  if (safeReal(c.fs, d) !== P.normalize(d)) return [];
  try { return c.fs.readdirSync(d); } catch { return []; }
}

// Every delete and every write below a folder goes through a descriptor of that
// folder, never through its path string again. A folder is opened one component
// at a time, each relative to the last and never through a symlink, and an entry
// is then named as `/proc/self/fd/<fd>/<name>`, which the kernel resolves through
// the descriptor (Node has no unlinkat/openat). Root deletes in /tmp, /var/tmp and
// folders other accounts own, so a folder swapped for a symlink between the check
// and the delete must be refused, not followed. Without /proc nothing is deleted.
const FD_DIR = '/proc/self/fd';

function dirFlags(c) {
  const k = c.fs.constants || nodeFs.constants;
  return k.O_RDONLY | k.O_DIRECTORY | k.O_NOFOLLOW;
}

/**
 * Opens the absolute folder [dir] without following a symlink anywhere along it
 * → an fd, or null (a component is a symlink, is gone, or /proc is missing).
 */
function openDirNoFollow(c, dir) {
  let fd;
  try { fd = c.fs.openSync('/', dirFlags(c)); } catch { return null; }
  for (const name of String(dir).split('/').filter(Boolean)) {
    let next = null;
    try { next = c.fs.openSync(`${FD_DIR}/${fd}/${name}`, dirFlags(c)); } catch { next = null; }
    try { c.fs.closeSync(fd); } catch { /* closed */ }
    if (next === null) return null;
    fd = next;
  }
  return fd;
}

/**
 * Runs [fn](at) with [real]'s folder held open, where at(name) names an entry
 * of exactly that folder → fn's answer, or [onFail] when the folder cannot be
 * opened without following a link.
 */
async function inParentAsync(c, real, onFail, fn) {
  const fd = openDirNoFollow(c, P.dirname(real));
  if (fd === null) return onFail;
  try { return await fn((name) => `${FD_DIR}/${fd}/${name}`); } finally { try { c.fs.closeSync(fd); } catch { /* closed */ } }
}

function inParent(c, real, onFail, fn) {
  const fd = openDirNoFollow(c, P.dirname(real));
  if (fd === null) return onFail;
  try { return fn((name) => `${FD_DIR}/${fd}/${name}`); } finally { try { c.fs.closeSync(fd); } catch { /* closed */ } }
}

function sameFile(a, b) {
  return !!(a && b && a.dev === b.dev && a.ino === b.ino);
}

/**
 * Removes [real] (already validated by the caller) without following anything.
 * Below it: a symlink is unlinked as itself; an entry [isProtected] names (a
 * credential by name, a kept or live path) is left; a folder holding `.git` with
 * uncommitted work is left whole; a folder that is not the one just looked at
 * (swapped mid-walk) or is on another filesystem is left. What could not go
 * keeps its parents. Every step is through descriptors (see FD_DIR).
 *
 * [real] is the very path the caller checked, resolved: it is never resolved
 * again here (that would follow a last component swapped for a link since the
 * check). A symlink anywhere above it makes the delete refuse; [expect], the
 * caller's lstat of it, must still be what is there, or nothing goes.
 *
 * opts.keepGitDirs: a git directory below is left whole.
 * opts.asItWas: a file goes only as [expect] has it, not a byte longer: this is asked right before it goes.
 *
 * ⚠ ONCE BEGUN IT IS FINISHED (#95). The run's time limit is asked before a
 * removal, not in the middle of one: what was left of a git checkout read as one
 * with uncommitted changes, and stayed for good. Only a stop ends one half way,
 * FINISH_MS after it was asked for, and a power cut; and for those a checkout's
 * `.git` goes first, in one step (dropGit): what is left is a plain folder then.
 *
 * Whatever the opts: an entry owned by another account than [real]'s owner is
 * left whole. Root then never deletes more than the item's own owner could:
 * another account's files placed inside it (a shared 0777 subfolder, say) are
 * not the item.
 */
function removeTree(real, c, expect = null, opts = {}) {
  const acc = { bytes: 0, count: 0, kept: 0 };
  const fd = openDirNoFollow(c, P.dirname(real));
  if (fd === null) { if (lstatOr(c, real)) acc.kept++; return acc; }
  const { deadline } = c;
  c.deadline = Infinity;   // git, asked about a checkout further down, has its whole time too
  try {
    removeAt(fd, P.basename(real), real, c, acc, null, expect, { ...opts, ownerUid: null });
  } finally { c.deadline = deadline; try { c.fs.closeSync(fd); } catch { /* closed */ } }
  return acc;
}

/**
 * Takes the `.git` out of the clean checkout held open at [dfd], before anything
 * else of it goes: a file (a linked worktree's) or a link is removed, a folder is
 * renamed first and then removed under that name. False when it could not be:
 * then nothing of the checkout is removed.
 */
function dropGit(dfd, logical, c, acc, dev, opts) {
  const at = `${FD_DIR}/${dfd}/.git`;
  const st = lstatOr(c, at);
  if (!st) return true;
  if (st.uid !== opts.ownerUid || protectedReason(P.join(logical, '.git'), c, { holds: false, git: false })) return false;
  let name = '.git';
  if (st.isDirectory()) {
    if (opts.keepGitDirs) return true;               // it stays, whole
    name = `.git-removed-${crypto.randomBytes(4).toString('hex')}`;
    try { c.fs.renameSync(at, `${FD_DIR}/${dfd}/${name}`); } catch { return false; }
  }
  // Judged by the name it had: what is kept in there by that is kept still.
  removeAt(dfd, name, P.join(logical, '.git'), c, acc, dev, st, opts);
  return st.isDirectory() || !lstatOr(c, at);
}

/** A folder that holds a git repository's data, whatever its name (HEAD, objects/, refs/). */
function looksLikeGitDir(c, at) {
  const h = lstatOr(c, `${at}/HEAD`); const o = lstatOr(c, `${at}/objects`); const r = lstatOr(c, `${at}/refs`);
  return !!(h && h.isFile() && o && o.isDirectory() && r && r.isDirectory());
}

function removeAt(pfd, name, logical, c, acc, dev, expect = null, opts = {}) {
  const at = `${FD_DIR}/${pfd}/${name}`;
  const st = lstatOr(c, at);
  if (!st) return;
  if (expect && !sameFile(st, expect)) { acc.kept++; return; }
  if (expect && opts.asItWas && !st.isDirectory() && !unchanged(st, expect)) { acc.kept++; return; }
  if (opts.ownerUid === null) opts = { ...opts, ownerUid: st.uid };   // the item's owner
  else if (st.uid !== opts.ownerUid) { acc.kept++; return; }           // another account's: not the item
  if (!st.isDirectory()) {
    try {
      c.fs.unlinkSync(at);
      if (st.nlink <= 1 && !st.isSymbolicLink()) acc.bytes += (st.blocks || 0) * 512;
    } catch { acc.kept++; }
    return;
  }
  if (dev !== null && st.dev !== dev) { acc.kept++; return; }
  if (opts.keepGitDirs && dev !== null && (name === '.git' || looksLikeGitDir(c, at))) { acc.kept++; return; }
  const checkout = !!lstatOr(c, P.join(logical, '.git'));
  if (checkout) {
    // git looks by path; the walk goes by descriptor. git runs as the owner of
    // the folder being walked, and only when the path leads to that folder
    // before and after does its answer describe it.
    if (!sameFile(lstatOr(c, logical), st) || treeDirtyReason(logical, c, st) || !sameFile(lstatOr(c, logical), st)) { acc.kept++; return; }
  }
  let dfd;
  try { dfd = c.fs.openSync(at, dirFlags(c)); } catch { acc.kept++; return; }
  try {
    if (!sameFile(c.fs.fstatSync(dfd), st)) { acc.kept++; return; }
    if (checkout && !dropGit(dfd, logical, c, acc, st.dev, opts)) { acc.kept++; return; }
    let names = [];
    try { names = c.fs.readdirSync(`${FD_DIR}/${dfd}`); } catch { /* unreadable: kept */ }
    for (const n of names) {
      if (!mayFinish(c)) { acc.kept++; break; }   // killed otherwise: the next run goes on here
      const child = P.join(logical, n);
      if (protectedReason(child, c, { holds: false, git: false })) { acc.kept++; continue; }
      removeAt(dfd, n, child, c, acc, st.dev, null, opts);
    }
  } finally { try { c.fs.closeSync(dfd); } catch { /* closed */ } }
  try { c.fs.rmdirSync(at); acc.bytes += (st.blocks || 0) * 512; } catch { /* not empty: something was kept */ }
}

// ---------------------------------------------------------------- safe rules

function autoEnabled(c) {
  return String(c.env.HUGINN_CLEANUP || '').toLowerCase() !== 'off' && c.s.autoEnabled !== false;
}

/**
 * Applies the safe rules and answers the `auto` block:
 * `{ranAt, enabled, freedBytes, actions: [{rule, label, bytes, count}], errors}`.
 * With a [report], also sets report.auto (without `errors`) and appends the
 * errors to report.errors. Nothing happens when HUGINN_CLEANUP=off or the
 * person turned it off.
 */
async function applySafeRules(report, ctx) {
  const c = prepare(ctx);
  const enabled = autoEnabled(c);
  const auto = { ranAt: null, enabled, freedBytes: 0, actions: [], errors: [], phasesMs: {} };
  if (enabled && c.live.unread) auto.errors.push(`Nothing was cleaned: ${c.live.unread}`);
  else if (enabled) {
    auto.ranAt = c.now();
    startBudget(c);
    // Half of what a run has left (#95): what the cleaning does not need is the scan's.
    if (c.endAt !== null) c.deadline = auto.ranAt + (c.endAt - auto.ranAt) / 2;
    const limitMs = c.deadline - auto.ranAt;
    const t = auto.ranAt;
    for (const [rule, fn] of [['scratchpads', ruleScratchpads], ['claude_debug', ruleClaudeDebug], ['uploads', ruleUploads],
      ['tool_caches', ruleToolCaches], ['logs', ruleLogs], ['watch_replays', ruleWatch], ['share_replays', ruleShares]]) {
      if (c.stopped()) break;
      const acc = { bytes: 0, count: 0 };
      const t0 = c.now();
      try { fn(c, t, acc, auto.errors); } catch (e) { auto.errors.push(`The ${rule} rule failed: ${oneLine(e && e.message)}`); }
      auto.phasesMs[rule] = Math.max(0, c.now() - t0);
      if (acc.count > 0) auto.actions.push({ rule, label: RULE_LABELS[rule], bytes: acc.bytes, count: acc.count });
      auto.freedBytes += acc.bytes;
    }
    if (c.over && !c.stopped()) auto.errors.push(`The automatic cleaning stopped after ${Math.round(limitMs / 1000)} s; the rest waits for the next run.`);
    c.over = false; c.deadline = Infinity;
  }
  if (report) {
    const { errors, phasesMs, ...rest } = auto;
    report.auto = rest;
    report.errors = [...(report.errors || []), ...errors];
    report.phasesMs = { ...phasesMs, ...(report.phasesMs || {}) };
  }
  return auto;
}

function oneLine(s) {
  return String(s || '').split('\n').map((l) => l.trim()).filter(Boolean)[0] || 'no reason given';
}

/**
 * Deletes [real] when nothing protects it; adds what went to [acc]. Nothing once
 * the time is up: a folder whose newest file was still to be seen looks old.
 */
function removeIfAllowed(p, c, acc) {
  if (overBudget(c)) return false;
  const real = safeReal(c.fs, p);
  if (!real || real !== P.normalize(p)) return false;   // reached through a link: not the rule's to judge
  const st = lstatOr(c, real);
  if (!st || isProtected(real, c)) return false;
  const a = removeTree(real, c, st);
  if (a.bytes > 0 || !lstatOr(c, real)) { acc.bytes += a.bytes; acc.count++; }
  return true;
}

function ruleScratchpads(c, t, acc, errors = []) {
  const base = P.join(c.roots.claudeTmp, `claude-${c.uid}`);
  const bst = lstatOr(c, base);
  if (!bst) return;
  // Another account may have made this folder first in a shared /tmp: then it is not ours to clean.
  if (!bst.isDirectory() || bst.uid !== c.uid || (bst.mode & 0o022)) {
    errors.push(`${base} is not a private folder of this account, so its scratch folders were left.`);
    return;
  }
  // A chat and a project go on later, in the folder they had: theirs is no ended session's.
  const { ids, unread } = keptOf(c);
  if (unread) { errors.push(`The scratch folders were left: ${cannotTell(unread)}`); return; }
  const goesOn = (id) => ['chats', 'projects'].includes(ids.get(id.toLowerCase()));
  for (const proj of readdirOr(c, base)) {
    const pd = P.join(base, proj);
    const pst = lstatOr(c, pd);
    if (!pst || !pst.isDirectory()) continue;
    for (const id of readdirOr(c, pd)) {
      const d = P.join(pd, id);
      const st = lstatOr(c, d);
      if (!st || !st.isDirectory() || goesOn(id)) continue;
      const { newestMtimeMs } = du(d, c);
      if (c.over) return;
      if (!RULES.scratchpad({ id, newestMtimeMs, now: t, liveIds: c.live.ids }, c.s)) continue;
      removeIfAllowed(d, c, acc);
    }
  }
}

function ruleClaudeDebug(c, t, acc) {
  for (const sub of ['debug', 'shell-snapshots']) {
    const d = P.join(c.claudeDir, sub);
    for (const n of readdirOr(c, d)) {
      const f = P.join(d, n);
      const st = lstatOr(c, f);
      if (!st) continue;
      const newest = st.isDirectory() ? du(f, c).newestMtimeMs : st.mtimeMs;
      if (RULES.olderThan({ mtimeMs: newest, now: t }, c.s.debugDays * DAY)) removeIfAllowed(f, c, acc);
    }
  }
}

function ruleUploads(c, t, acc) {
  const cutoff = t - c.uploadKeepMs;
  for (const d of [P.join(c.dataDir, 'uploads'), P.join(c.dataDir, 'outbox')]) {
    for (const n of readdirOr(c, d)) {
      const f = P.join(d, n);
      const st = lstatOr(c, f);
      if (!st || !st.isFile()) continue;
      if (!uploadPrunable(n, st.mtimeMs, cutoff)) continue;   // appd's own keep rule
      removeIfAllowed(f, c, acc);
    }
  }
}

function runTool(c, cmd, args, errors, label, as = {}) {
  if (overBudget(c)) return null;
  const r = c.exec(cmd, args, { timeoutMs: timeoutFor(c, 30 * 60_000), ...as });
  if (r.error || r.status !== 0) {
    errors.push(`${label} could not clean its cache: ${oneLine(r.stderr || (r.error && r.error.message) || `exit ${r.status}`)}`);
    return null;
  }
  return r;
}

function ruleToolCaches(c, t, acc, errors) {
  const tools = [
    { key: 'go', cmd: 'go', args: ['clean', '-cache'], home: true, dir: () => {
      const as = runAs(c, c.homeSt);
      const r = as ? c.exec('go', ['env', 'GOCACHE'], { timeoutMs: timeoutFor(c, 60_000), ...as }) : null;
      const d = r && r.status === 0 ? P.normalize(String(r.stdout).trim()) : '';
      // What go says is the home owner's word: only a folder inside the home is sized.
      return d.startsWith('/') && d !== c.home && under(d, c.home) ? d : P.join(c.home, '.cache', 'go-build');
    } },
    { key: 'npm', cmd: 'npm', args: ['cache', 'clean', '--force'], home: true, dir: () => P.join(c.home, '.npm', '_cacache') },
    { key: 'pip', cmd: c.which('pip') ? 'pip' : 'pip3', args: ['cache', 'purge'], home: true, dir: () => P.join(c.home, '.cache', 'pip') },
    { key: 'apt', cmd: 'apt-get', args: ['clean'], dir: () => c.roots.aptCache },
  ];
  for (const tool of tools) {
    if (overBudget(c)) return;
    if (!c.which(tool.cmd)) continue;                  // not installed: skipped, silently
    const dir = tool.dir();
    const before = du(dir, c).bytes;
    if (!RULES.toolCache({ installed: true, bytes: before, cap: c.s.caps[tool.key] })) continue;
    const as = tool.home ? runAs(c, c.homeSt) : {};
    if (!as) { errors.push(`${tool.cmd} was not run: the home's owner has no account here.`); continue; }
    if (!runTool(c, tool.cmd, tool.args, errors, tool.cmd, as)) continue;
    const after = du(dir, c).bytes;
    acc.bytes += Math.max(0, before - after);
    acc.count++;
  }
  // Gradle: only the daemons' own logs; the rest of ~/.gradle is an approval item.
  const gd = P.join(c.home, '.gradle', 'daemon');
  for (const v of readdirOr(c, gd)) {
    const vd = P.join(gd, v);
    if (!(lstatOr(c, vd) || { isDirectory: () => false }).isDirectory()) continue;
    for (const n of readdirOr(c, vd)) {
      if (!n.endsWith('.log')) continue;
      const f = P.join(vd, n);
      const st = lstatOr(c, f);
      if (st && st.isFile() && RULES.olderThan({ mtimeMs: st.mtimeMs, now: t }, c.s.gradleLogDays * DAY)) removeIfAllowed(f, c, acc);
    }
  }
}

function ruleLogs(c, t, acc, errors) {
  if (!overBudget(c) && c.which('journalctl')) {
    const r = c.exec('journalctl', ['--disk-usage'], { timeoutMs: timeoutFor(c, 120_000) });
    const m = /take up\s+([\d.]+\s*[KMGTP]?i?B?)/i.exec(`${r.stdout || ''} ${r.stderr || ''}`);
    const bytes = m ? parseSize(m[1]) : null;
    if (r.status === 0 && RULES.journal({ bytes, cap: c.s.journalCapBytes })) {
      const v = runTool(c, 'journalctl', [`--vacuum-size=${sizeArg(c.s.journalCapBytes)}`], errors, 'journalctl');
      if (v) {
        const f = /freed\s+([\d.]+\s*[KMGTP]?i?B?)/i.exec(`${v.stdout} ${v.stderr}`);
        acc.bytes += (f && parseSize(f[1])) || 0;
        acc.count++;
      }
    }
  }
  const stack = [c.roots.varLog];
  while (stack.length) {
    if (overBudget(c)) break;
    const d = stack.pop();
    for (const n of readdirOr(c, d)) {
      const f = P.join(d, n);
      const st = lstatOr(c, f);
      if (!st) continue;
      if (st.isDirectory()) { if (!(d === c.roots.varLog && n === 'journal')) stack.push(f); continue; }
      if (st.isFile() && RULES.rotatedLog({ name: n, mtimeMs: st.mtimeMs, now: t }, c.s)) removeIfAllowed(f, c, acc);
    }
  }
}

function ruleWatch(c, t, acc) {
  const d = P.join(c.dataDir, 'watch');
  for (const n of readdirOr(c, d)) {
    const f = P.join(d, n);
    const st = lstatOr(c, f);
    if (!st) continue;
    const newest = st.isDirectory() ? du(f, c).newestMtimeMs : st.mtimeMs;
    if (RULES.olderThan({ mtimeMs: newest, now: t }, c.s.watchHours * HOUR)) removeIfAllowed(f, c, acc);
  }
}

/**
 * DATA/shares/<id>/ (lib/shares.js): a share's frames go when the share ended
 * more than [watchHours] ago (its share.json's `endedAt`); a folder with no
 * readable share.json goes by its newest file, like ruleWatch. The daemon
 * removes its own 24 h after the end; this is the backstop. A link in the
 * folder is never followed: share.json is read only when it is a plain small
 * file, and removeIfAllowed passes over anything reached through a link.
 */
function ruleShares(c, t, acc) {
  const d = P.join(c.dataDir, 'shares');
  for (const n of readdirOr(c, d)) {
    const f = P.join(d, n);
    const st = lstatOr(c, f);
    if (!st || !st.isDirectory()) continue;
    let since = null;
    const j = lstatOr(c, P.join(f, 'share.json'));
    if (j && j.isFile() && j.size <= 256 * 1024) {
      try {
        const o = JSON.parse(c.fs.readFileSync(P.join(f, 'share.json'), 'utf8'));
        if (o && Number.isSafeInteger(o.endedAt)) since = o.endedAt;
        else if (o && o.endedAt === null) since = du(f, c).newestMtimeMs;
      } catch { /* unreadable: by age */ }
    }
    if (since === null) since = du(f, c).newestMtimeMs;
    if (RULES.olderThan({ mtimeMs: since, now: t }, c.s.watchHours * HOUR)) removeIfAllowed(f, c, acc);
  }
}

// ---------------------------------------------------------------- transcripts

/**
 * The sessions in one project folder: `<id>.jsonl`, `<id>.jsonl.gz` and the
 * `<id>/` folder (subagents, tool results), grouped by id. Only names that are
 * session ids: a project's `memory/` and anything else stay out of it.
 */
function sessionGroups(projDir, c, names = readdirOr(c, projDir)) {
  const groups = new Map();
  for (const n of names) {
    const m = /^([0-9a-f-]{36})(\.jsonl(\.gz)?)?$/i.exec(n);
    if (!m || !UUID_RE.test(m[1])) continue;
    const f = P.join(projDir, n);
    const st = lstatOr(c, f);
    if (!st || st.isSymbolicLink()) continue;
    if (!m[2] && !st.isDirectory()) continue;
    if (m[2] && !st.isFile()) continue;
    const g = groups.get(m[1]) || { id: m[1], dir: projDir, paths: [], stats: new Map(), size: 0, bytes: 0, newestMtimeMs: 0, jsonl: [] };
    const sz = st.isDirectory() ? du(f, c) : { bytes: (st.blocks || 0) * 512, newestMtimeMs: st.mtimeMs };
    g.paths.push(f); g.stats.set(f, st);
    g.bytes += sz.bytes;
    g.newestMtimeMs = Math.max(g.newestMtimeMs, sz.newestMtimeMs);
    if (m[2] === '.jsonl') { g.jsonl.push(f); g.size = st.size; }
    groups.set(m[1], g);
  }
  return [...groups.values()];
}

/** The group [g] as its files are now, or null when none is left: it was listed when the job began, maybe an hour ago. */
function groupNow(g, c) {
  return sessionGroups(g.dir, c, ['.jsonl', '.jsonl.gz', ''].map((end) => g.id + end).filter((n) => lstatOr(c, P.join(g.dir, n))))[0] || null;
}

function groupLive(g, c, t) {
  if (c.live.ids.has(g.id)) return true;
  if (g.paths.some((p) => c.live.transcripts.has(p))) return true;
  return g.newestMtimeMs > t - c.s.liveGraceMinutes * 60_000;
}

/** Whether only a time in the future makes [g] look live: a wrong clock wrote it. It is left alone, and is nobody's session. */
function fromTheFuture(g, c, t) {
  return g.newestMtimeMs > t + HOUR && !groupLive({ ...g, newestMtimeMs: 0 }, c, t);
}

/** Whether the person's keep list has anything of [g]: then it is not offered, and not touched. */
const keepListed = (g, c) => c.keep.some((k) => g.paths.some((p) => under(p, k) || under(k, p)));

function projectDirs(c) {
  const out = [];
  for (const n of readdirOr(c, c.projectsDir)) {
    const d = P.join(c.projectsDir, n);
    const st = lstatOr(c, d);
    if (st && st.isDirectory()) out.push(d);
  }
  return out;
}

/**
 * Removes one session's files, the conversation first and the folder of its helpers only after it, each judged on its
 * own and only as it was when it was looked at (g.stats). → the bytes freed, and why any was refused.
 */
function removeGroup(g, c) {
  let bytes = 0;
  for (const p of [...g.paths].sort((a, b) => Number(g.stats.get(a).isDirectory()) - Number(g.stats.get(b).isDirectory()))) {
    const real = safeReal(c.fs, p);
    if (!real) continue;
    if (real !== P.normalize(p)) return { bytes, refused: 'it was reached through a link' };
    const why = isProtected(real, c, { holds: false });
    if (why) return { bytes, refused: why };
    const was = g.stats.get(p);
    const st = lstatOr(c, real);
    if (!st) continue;
    if (!was.isDirectory() && !unchanged(st, was)) return { bytes, refused: 'it was written again meanwhile' };
    const gone = removeTree(real, c, st, { asItWas: true });
    bytes += gone.bytes;
    if (!st.isDirectory() && gone.kept) return { bytes, refused: 'it was written again meanwhile, or could not be deleted' };
  }
  return { bytes, refused: null };
}

const unchanged = (a, b) => sameFile(a, b) && a.size === b.size && a.mtimeMs === b.mtimeMs;

/**
 * What stands between the listed group [listed] and its removal or packing, looked at now → `{g}`, the group as it is, or
 * `{stay}`: 'gone', 'live', a key of KEPT_WHY, or 'unread' (then nothing more may go). [t]: when the job began.
 */
async function lastLook(listed, c, t, cutoff = Infinity) {
  const judge = () => {
    if (look(c)) return { stay: 'unread' };
    const g = groupNow(listed, c);
    if (!g || g.newestMtimeMs >= cutoff || fromTheFuture(g, c, t) || keepListed(g, c)) return { stay: 'gone' };
    if (groupLive(g, c, t)) return { stay: 'live', g };
    const kind = keptBy(c, g.id, g.size);
    return kind ? { stay: kind, g } : { g };
  };
  const first = judge();
  if (first.stay || !c.kept.archives.has(first.g.id.toLowerCase())) return first;
  // Reading both may take a while, and the session may come back in it.
  if (!await archiveHolds(c, first.g)) return { stay: 'archives', g: first.g };
  const again = judge();
  return again.stay ? again : first;   // with the stats of what was read
}

/**
 * Every transcript of an ENDED session older than [olderThanDays], deleted or
 * gzipped beside itself. A live session is skipped and counted in skippedLive,
 * what the app's lists still open in `kept` (keptOf), its size in `keptBytes`.
 * Where one of those lists cannot be read nothing is done, and `refused` says why.
 * → `{ok, count, freedBytes, skippedLive, kept, keptBytes, errors, refused?}`.
 */
async function transcripts(olderThanDays, action, ctx) {
  const days = Number(olderThanDays);
  const res = { ok: true, count: 0, freedBytes: 0, skippedLive: 0, kept: noneKept(), keptBytes: noneKept(), errors: [] };
  const no = (why) => ({ ...res, ok: false, errors: [...res.errors, why] });
  if (!Number.isFinite(days) || days < 1) return no('Give the age in whole days, 1 or more.');
  if (action !== 'delete' && action !== 'compress') return no('The action is delete or compress.');
  const c = prepare(ctx);
  refreshLive(c);
  const t = c.now();
  const cutoff = t - days * DAY;
  const unread = unreadNow(c);
  if (unread) {
    const refused = cannotTell(unread, `nothing was ${action === 'delete' ? 'deleted' : 'changed'}`);
    return { ...no(refused), refused };
  }
  res.errors.push(...keptOf(c).notes);
  for (const pd of projectDirs(c)) {
    for (const listed of sessionGroups(pd, c)) {
      if (listed.newestMtimeMs >= cutoff) continue;
      const { g, stay } = await lastLook(listed, c, t, cutoff);
      if (stay === 'unread') return no(cannotTell(unreadNow(c), 'the rest was left as it was'));
      if (stay === 'gone') continue;
      if (stay === 'live') { res.skippedLive++; continue; }
      if (stay) { res.kept[stay]++; res.keptBytes[stay] += g.bytes; continue; }
      if (action === 'delete') {
        const r = removeGroup(g, c);
        res.freedBytes += r.bytes;
        if (r.refused) res.errors.push(`Kept part of ${g.id}: ${r.refused}.`); else res.count++;
      } else {
        const files = [...g.jsonl];
        for (const p of g.paths) {
          const st = lstatOr(c, p);
          if (st && st.isDirectory()) files.push(...jsonlUnder(p, c));
        }
        if (!files.length) continue;
        let any = false;
        for (const f of files) {
          const r = await compressTranscript(f, c);
          if (r.ok) { res.freedBytes += r.freedBytes; any = true; } else res.errors.push(`${f}: ${r.error}`);
        }
        if (any) res.count++;
      }
    }
  }
  return res;
}

function jsonlUnder(dir, c, end = '.jsonl') {
  const out = []; const stack = [dir];
  while (stack.length) {
    const d = stack.pop();
    for (const n of readdirOr(c, d)) {
      const f = P.join(d, n);
      const st = lstatOr(c, f);
      if (!st) continue;
      if (st.isDirectory()) stack.push(f);
      else if (st.isFile() && n.endsWith(end)) out.push(f);
    }
  }
  return out;
}

function tmpName(p) {
  return `${p}.tmp-${process.pid}-${crypto.randomBytes(4).toString('hex')}`;
}

/** Opens the file [at] for reading, never through a symlink, and only if it is still [st] → an fd, or null. */
function openSame(c, at, st) {
  const k = c.fs.constants || nodeFs.constants;
  let fd;
  try { fd = c.fs.openSync(at, k.O_RDONLY | k.O_NOFOLLOW | k.O_NONBLOCK); } catch { return null; }
  const fst = c.fs.fstatSync(fd);
  if (fst.isFile() && sameFile(fst, st)) return fd;
  try { c.fs.closeSync(fd); } catch { /* closed */ }
  return null;
}

/**
 * The written [wfd] (named [tmp]) given [st]'s owner, mode and times through its
 * descriptor, then linked as [dst] (never over an existing file) and checked to
 * be the same file.
 */
function finishTmp(c, wfd, tmp, dst, st) {
  c.fs.fsyncSync(wfd);
  try { c.fs.fchownSync(wfd, st.uid, st.gid); } catch { /* not root: it is ours already */ }
  c.fs.fchmodSync(wfd, st.mode & 0o777);
  c.fs.futimesSync(wfd, st.atime, st.mtime);
  c.fs.linkSync(tmp, dst);                   // fails when dst exists: never clobbers
  if (!sameFile(lstatOr(c, dst), c.fs.fstatSync(wfd))) {
    try { c.fs.unlinkSync(dst); } catch { /* gone */ }
    throw new Error('the folder changed while the file was written');
  }
}

/**
 * Writes [src] (which must still be [st]) through [transform] to [dst], never
 * over an existing file; keeps mode, owner and times. [src] and [dst] are
 * descriptor-anchored names (inParent).
 */
async function streamTo(c, src, dst, transform, st, maxOut = Infinity) {
  const rfd = openSame(c, src, st);
  if (rfd === null) throw new Error('it changed since it was checked');
  const tmp = tmpName(dst);
  let wfd = null;
  try {
    wfd = c.fs.openSync(tmp, 'wx', 0o600);
    let out = 0;
    const cap = new (require('node:stream').Transform)({ transform(chunk, _e, cb) {
      out += chunk.length;
      cb(out > maxOut ? new Error(`it would be larger than ${human(maxOut)} uncompressed`) : null, chunk);
    } });
    await pipeline(c.fs.createReadStream(null, { fd: rfd, autoClose: false }), transform, cap,
      c.fs.createWriteStream(null, { fd: wfd, autoClose: false }));
    finishTmp(c, wfd, tmp, dst, st);
  } finally {
    try { c.fs.closeSync(rfd); } catch { /* closed */ }
    if (wfd !== null) { try { c.fs.closeSync(wfd); } catch { /* closed */ } }
    try { c.fs.unlinkSync(tmp); } catch { /* gone */ }
  }
}

const FOLDER_CHANGED = 'refused: its folder changed since it was checked (a link where a folder was)';

function transcriptPathProblem(real, c) {
  if (!under(real, c.projectsDir) || real === c.projectsDir) return 'only a transcript under ~/.claude/projects can be compressed or restored';
  return null;
}

/** `<file>.jsonl` → `<file>.jsonl.gz` beside it, the original removed. Refused for a live session. */
async function compressTranscript(file, ctx) {
  const c = prepare(ctx);
  const real = safeReal(c.fs, String(file || ''));
  if (!real) return { ok: false, error: 'it no longer exists' };
  const st = lstatOr(c, real);
  if (!st || !st.isFile() || !real.endsWith('.jsonl')) return { ok: false, error: 'only a .jsonl transcript can be compressed' };
  const bad = transcriptPathProblem(real, c) || isProtected(real, c, { holds: false });
  if (bad) return { ok: false, error: `refused: ${bad}` };
  if (st.mtimeMs > c.now() - c.s.liveGraceMinutes * 60_000) return { ok: false, error: 'refused: it was written in the last hour, so its session may be live' };
  const name = P.basename(real);
  return inParentAsync(c, real, { ok: false, error: FOLDER_CHANGED }, async (at) => {
    const src = at(name);
    const gz = at(`${name}.gz`);
    if (!sameFile(lstatOr(c, src), st)) return { ok: false, error: 'it changed since it was checked; left as it was' };
    dropLeftovers(c, at, `${name}.gz`);
    if (lstatOr(c, gz)) return { ok: false, error: `${name}.gz already exists` };
    try {
      await streamTo(c, src, gz, zlib.createGzip({ level: 6 }), st);
    } catch (e) { return { ok: false, error: `could not compress it: ${oneLine(e && e.message)}` }; }
    const gst = lstatOr(c, gz);
    // The session may have resumed while the copy was written: then the copy is stale and goes.
    const now = lstatOr(c, src);
    if (!sameFile(now, st) || now.size !== st.size || now.mtimeMs !== st.mtimeMs) {
      try { c.fs.unlinkSync(gz); } catch { /* gone */ }
      return { ok: false, error: 'it changed while it was being compressed; left as it was' };
    }
    // And somebody may have started on it, though nothing is written yet.
    const why = look(c) ? cannotTell(unreadNow(c)) : protectedReason(real, c, { holds: false, git: false });
    if (why) {
      try { c.fs.unlinkSync(gz); } catch { /* gone */ }
      return { ok: false, error: `left as it was: ${why}` };
    }
    c.fs.unlinkSync(src);
    return { ok: true, path: `${real}.gz`, freedBytes: Math.max(0, (st.blocks || 0) * 512 - ((gst && gst.blocks) || 0) * 512) };
  });
}

/** What restore and restoreSync check first: → `{c, real, st, target}` or `{error}`. */
function restoreCheck(gzPath, ctx) {
  const c = prepare(ctx);
  const real = safeReal(c.fs, String(gzPath || ''));
  if (!real) return { error: 'no such file' };
  const st = lstatOr(c, real);
  if (!st || !st.isFile() || !real.endsWith('.jsonl.gz')) return { error: 'only a compressed transcript (.jsonl.gz) can be restored' };
  const bad = transcriptPathProblem(real, c) || isProtected(real, c, { holds: false, live: false });
  if (bad) return { error: `refused: ${bad}` };
  const target = real.slice(0, -3);
  if (lstatOr(c, target)) return { error: `${P.basename(target)} already exists` };
  return { c, real, st, target };
}

/** What a killed command or daemon left of [name] (tmpName) in the folder [at] leads to: half a conversation, as large as one. */
function dropLeftovers(c, at, name) {
  let names = [];
  try { names = c.fs.readdirSync(at('.')); } catch { /* none */ }
  for (const n of names) {
    const m = n.startsWith(`${name}.tmp-`) && /^(\d+)-[0-9a-f]{8}$/.exec(n.slice(name.length + 5));
    if (!m) continue;
    let runs = true;
    try { process.kill(Number(m[1]), 0); } catch (e) { runs = e.code !== 'ESRCH'; }
    // A number is given to another program again: whoever still writes it did so within the hour.
    if (runs && !((lstatOr(c, at(n)) || {}).ctimeMs < Date.now() - HOUR)) continue;
    try { c.fs.unlinkSync(at(n)); } catch { /* gone */ }
  }
}

/** Packed files found damaged: real path → its stat then, and what was wrong. Read again only when the file is another. */
const foundDamaged = new Map();
function knownDamage(real, st) {
  const was = foundDamaged.get(real);
  if (was && unchanged(was.st, st)) return was.error;
  foundDamaged.delete(real);
  return null;
}

/** Why [st], the packed file held at [src], does not fit on its disk unpacked, or null. It says itself how long it was. */
function noRoomFor(c, src, st) {
  let fd = null;
  try {
    fd = openSame(c, src, st);
    const end = Buffer.alloc(4);
    c.fs.readSync(fd, end, 0, 4, st.size - 4);
    const need = end.readUInt32LE(0);   // modulo 4 GB: it needs at least that
    const f = c.fs.statfsSync(P.dirname(src));
    const free = f.bavail * f.bsize;
    // No gzip packs better than 1 to 1032: a larger number is no length.
    return need <= st.size * 1032 && need + 16 * MiB > free ? `there is not enough room to unpack it: it needs ${human(need)}, and ${human(free)} are free` : null;
  } catch { return null; } finally { if (fd !== null) { try { c.fs.closeSync(fd); } catch { /* closed */ } } }
}

/**
 * `<file>.jsonl.gz` → `<file>.jsonl`, byte-identical, its age kept; the .gz removed. Then the conversations of its
 * helpers, packed with it. A damaged file is read once and its answer kept (`damaged`, and `known` the next time).
 */
async function restore(gzPath, ctx) {
  const r = await restoreOne(gzPath, ctx);
  if (!r.ok) return r;
  const c = prepare(ctx);
  for (const f of jsonlUnder(r.path.slice(0, -'.jsonl'.length), c, '.jsonl.gz')) await restoreOne(f, c);   // one that fails stays packed
  return r;
}

async function restoreOne(gzPath, ctx) {
  const k = restoreCheck(gzPath, ctx);
  if (k.error) return { ok: false, error: k.error };
  const { c, real, st, target } = k;
  const damage = knownDamage(real, st);
  if (damage) return { ok: false, error: damage, damaged: true, known: true };
  return inParentAsync(c, real, { ok: false, error: FOLDER_CHANGED }, async (at) => {
    const src = at(P.basename(real));
    dropLeftovers(c, at, P.basename(target));
    const full = noRoomFor(c, src, st);
    if (full) return { ok: false, error: full, full: true };
    try {
      await streamTo(c, src, at(P.basename(target)), zlib.createGunzip(), st, c.s.restoreMaxBytes);
    } catch (e) {
      const error = `could not restore it: ${oneLine(e && e.message)}`;
      if (!/^Z_/.test((e && e.code) || '')) return { ok: false, error, full: !!e && e.code === 'ENOSPC' };
      foundDamaged.set(real, { st, error });
      return { ok: false, error, damaged: true };
    }
    c.fs.unlinkSync(src);
    return { ok: true, path: target };
  });
}

/**
 * [restore] for a caller that must not wait at any disk: in a thread of its own, once for a file however many ask, so
 * they all get the one answer. [ctx] is plain data (home, claudeDir, dataDir, env).
 */
const unpacking = new Map();
function restoreAside(gzPath, ctx) {
  const c = prepare(ctx);
  const real = safeReal(c.fs, String(gzPath || ''));
  const st = real && lstatOr(c, real);
  const damage = st && knownDamage(real, st);
  if (damage) return Promise.resolve({ ok: false, error: damage, damaged: true, known: true });
  const key = real || String(gzPath);
  if (!unpacking.has(key)) {
    unpacking.set(key, new Promise((resolve) => {
      const w = new Worker(__filename, { workerData: { huginnUnpack: String(gzPath), ctx } });
      w.once('message', resolve);
      w.once('error', (e) => resolve({ ok: false, error: `could not restore it: ${oneLine(e && e.message)}` }));
      w.once('exit', () => resolve({ ok: false, error: 'could not restore it: it ended without an answer' }));
    }).catch((e) => ({ ok: false, error: `could not restore it: ${oneLine(e && e.message)}` })).then((r) => {
      unpacking.delete(key);
      if (r.damaged && st) foundDamaged.set(real, { st, error: r.error });
      return r;
    }));
  }
  return unpacking.get(key);
}

/**
 * [restore], synchronously, for a caller that cannot await (appd's chat run
 * start). The whole file is inflated in memory, so only a transcript up to
 * [maxBytes] compressed is restored this way.
 */
function restoreSync(gzPath, ctx, { maxBytes = 64 * MiB } = {}) {
  const k = restoreCheck(gzPath, ctx);
  if (k.error) return { ok: false, error: k.error };
  const { c, real, st, target } = k;
  if (st.size > maxBytes) return { ok: false, error: 'it is too large to restore here; run huginn-cleanup restore' };
  return inParent(c, real, { ok: false, error: FOLDER_CHANGED }, (at) => {
    const src = at(P.basename(real));
    const dst = at(P.basename(target));
    const tmp = tmpName(dst);
    const rfd = openSame(c, src, st);
    if (rfd === null) return { ok: false, error: 'could not restore it: it changed since it was checked' };
    let wfd = null;
    try {
      const data = zlib.gunzipSync(c.fs.readFileSync(rfd), { maxOutputLength: Math.min(c.s.restoreMaxBytes, 256 * MiB) });
      wfd = c.fs.openSync(tmp, 'wx', 0o600);
      c.fs.writeFileSync(wfd, data);
      finishTmp(c, wfd, tmp, dst, st);
    } catch (e) {
      return { ok: false, error: `could not restore it: ${oneLine(e && e.message)}` };
    } finally {
      try { c.fs.closeSync(rfd); } catch { /* closed */ }
      if (wfd !== null) { try { c.fs.closeSync(wfd); } catch { /* closed */ } }
      try { c.fs.unlinkSync(tmp); } catch { /* gone */ }
    }
    c.fs.unlinkSync(src);
    return { ok: true, path: target };
  });
}

// ---------------------------------------------------------------- the scan

function blankAuto(c) {
  return { ranAt: null, enabled: autoEnabled(c), freedBytes: 0, actions: [] };
}

/**
 * The report (see CLEANUP-CONTRACT). Reads nothing but metadata, applies no
 * rule, writes nothing. `auto` is carried over from the stored report.
 */
async function scan(ctx, { auto = null } = {}) {
  const c = prepare(ctx);
  refreshLive(c);
  const start = c.now();
  startBudget(c);
  c.gitCache = new Map();
  const prev = auto ? null : readReport(c);
  const report = {
    v: REPORT_VERSION, scannedAt: start, durationMs: 0,
    host: { claudeCleanupPeriodDays: null },
    disk: { path: c.home, totalBytes: 0, usedBytes: 0, freeBytes: 0, percent: 0 },
    auto: auto || (prev && prev.auto ? { ...prev.auto, enabled: autoEnabled(c) } : blankAuto(c)),
    items: [],
    transcripts: { totalBytes: 0, count: 0, live: 0, kept: noneKept(), keptBytes: noneKept(), byAge: BY_AGE_DAYS.map((d) => ({ olderThanDays: d, bytes: 0, count: 0 })) },
    reclaimableBytes: 0,
    errors: [],
  };
  const items = [];
  const phasesMs = {};
  report.phasesMs = phasesMs;
  const worktreePaths = [];
  const sized = [];   // folders the caches phase sized as items: the big-file search skips them
  // Cheap first. Each budgeted phase gets a slice of what is left, in proportion
  // to its weight, so one slow phase ends "Incomplete: <name>" and the phases
  // after it still get their own time; what a fast phase leaves rolls forward.
  const phases = [
    ['disk', 'the disk', 0, () => {
      const f = c.fs.statfsSync(c.home);
      const total = f.blocks * f.bsize; const free = f.bavail * f.bsize; const used = (f.blocks - f.bfree) * f.bsize;
      report.disk = { path: c.home, totalBytes: total, usedBytes: used, freeBytes: free,
        percent: used + free > 0 ? Math.round((used / (used + free)) * 1000) / 10 : 0 };
    }],
    ['claude_settings', "Claude Code's settings", 0, () => {
      const s = readSmallJson(c, P.join(c.claudeDir, 'settings.json'));
      const n = s && s.cleanupPeriodDays;
      report.host.claudeCleanupPeriodDays = Number.isFinite(n) ? n : null;
    }],
    ['coredump', 'crash dumps', 1, () => {
      for (const n of readdirOr(c, c.roots.coredump)) {
        if (overBudget(c)) return;
        const f = P.join(c.roots.coredump, n);
        const st = lstatOr(c, f);
        if (!st || !st.isFile()) continue;
        items.push(mkItem(c, 'coredump', f, (st.blocks || 0) * 512, st.mtimeMs, start,
          `Crash dump ${n}`, 'A core dump systemd kept after a program crashed; only useful for debugging that crash.'));
      }
    }],
    ['docker', 'docker', 1, () => scanDocker(c, items, report)],
    ['archives', 'archived sessions', 1, () => scanArchives(c, start, items)],
    ['transcripts', 'conversations', 6, () => scanTranscripts(c, start, report, items)],
    ['worktrees', 'git worktrees', 6, () => scanWorktrees(c, start, items, worktreePaths)],
    ['caches', 'caches', 8, () => scanCaches(c, start, items, sized)],
    ['big_files', 'large files', 12, () => scanBigFiles(c, start, items, [...worktreePaths, ...sized], [c.home])],
    // The temp folders last, in a phase of their own: on a busy host /tmp can
    // hold millions of entries left by test runs, and walking them must not cost
    // the home its answer. When this one runs out, the report says so by name.
    ['big_files_tmp', 'large files in the temp folders', 6, () => scanBigFiles(c, start, items, [...worktreePaths, ...sized], c.roots.tmp)],
  ];
  const end = c.endAt ?? start + c.s.budgetMs;
  const limitMs = Math.max(0, end - start);
  let weightLeft = phases.reduce((n, ph) => n + ph[2], 0);
  const skipped = [];
  for (const [key, name, weight, fn] of phases) {
    const t0 = c.now();
    weightLeft -= weight;
    if (weight > 0 && (t0 >= end || c.stopped())) { skipped.push(name); continue; }
    c.over = false;
    c.deadline = weight > 0 ? t0 + ((end - t0) * weight) / (weightLeft + weight) : Infinity;
    try { fn(); } catch (e) { report.errors.push(`Could not check ${name}: ${oneLine(e && e.message)}`); }
    const t1 = c.now();
    phasesMs[key] = Math.max(0, t1 - t0);
    if (c.over && c.stopped()) skipped.push(name);
    else if (c.over) {
      report.errors.push(`Incomplete: ${name} - that check stopped after its share of the scan's time (${Math.round((c.deadline - t0) / 1000)} s), so what it lists there is partial.`);
    }
  }
  c.over = false; c.deadline = Infinity;   // a delete later on the same ctx is not bound by this scan's clock
  if (skipped.length) report.errors.push(`${c.stopped() ? 'The scan was stopped' : `The scan stopped after ${Math.round(limitMs / 1000)} s`}; what it lists is incomplete (not checked: ${skipped.join(', ')}).`);
  // Every item passes the protection check before it is shown; one id once.
  const tv = c.now();
  const seen = new Set();
  for (const it of items) {
    if (!it || seen.has(it.id)) continue;
    if (it.kind === 'archive' ? archiveProblem(it.path, c) : (it.kind !== 'docker' && isProtected(it.path, c, { holds: it.kind !== 'transcripts' }))) continue;
    seen.add(it.id);
    report.items.push(it);
  }
  phasesMs.verify = Math.max(0, c.now() - tv);
  report.items.sort((a, b) => b.bytes - a.bytes);
  report.reclaimableBytes = report.items.reduce((s, i) => s + i.bytes, 0);
  report.durationMs = Math.max(0, c.now() - start);
  return report;
}

function mkItem(c, kind, p, bytes, newestMtimeMs, t, title, detail, extra = {}) {
  const real = kind === 'docker' ? p : (safeReal(c.fs, p) || p);
  return {
    id: itemId(kind, real), kind, title, path: real, bytes,
    ageDays: newestMtimeMs ? Math.max(0, Math.floor((t - newestMtimeMs) / DAY)) : 0,
    detail, canCompress: kind === 'transcripts', ...extra,
  };
}

/**
 * appd's archived sessions, one item each: `<DATA_DIR>/archive/<uuid>/` holding
 * record.json (the card) and the transcript copy. Only finished rows (endedAt
 * set) whose conversation is not live; a row whose session is genuinely alive
 * is not a thing to delete.
 */
function scanArchives(c, t, items) {
  for (const n of readdirOr(c, c.archiveDir)) {
    if (overBudget(c)) return;
    if (!UUID_RE.test(n)) continue;
    const d = P.join(c.archiveDir, n);
    const st = lstatOr(c, d);
    if (!st || !st.isDirectory()) continue;
    const rec = readJson(c.fs, P.join(d, 'record.json'));
    if (!rec || rec.id !== n || !Number.isFinite(rec.endedAt) || rec.endedAt <= 0) continue;
    if (archiveProblem(d, c)) continue;
    const sz = du(d, c);
    const name = oneLine(rec.title || rec.tmuxName || n).slice(0, 120) || n;
    items.push(mkItem(c, 'archive', d, sz.bytes, rec.endedAt * 1000, t, name,
      'An archived session: its card and the copy of its transcript Huginn kept. Deleting it removes it from Archived sessions for good.'));
  }
}

/** Why the archive folder [p] may not be listed or deleted, or null. */
function archiveProblem(p, c) {
  const d = P.normalize(String(p || ''));
  const id = P.basename(d);
  if (P.dirname(d) !== c.archiveDir || !UUID_RE.test(id)) return 'it is not an archived session of this server';
  const real = safeReal(c.fs, d);
  if (real && real !== d) return 'its folder is a link; scan again';
  for (const k of c.keep) {
    if (under(d, k)) return `it is on your keep list (${k})`;
    if (k !== d && under(k, d)) return `it holds ${k}, which is on your keep list`;
  }
  if (c.live.ids.has(id)) return 'its conversation is running again (live)';
  return null;
}

function projectLabel(dirName) {
  // Claude Code names a project folder after its cwd with every / and . as '-'.
  return dirName.replace(/^-/, '/').replace(/-/g, '/');
}

function scanTranscripts(c, t, report, items) {
  const tr = report.transcripts;
  const unread = unreadNow(c);
  if (unread) throw new Error(cannotTell(unread, 'none is offered for deletion'));
  report.errors.push(...keptOf(c).notes);
  for (const pd of projectDirs(c)) {
    if (overBudget(c)) return;
    let bytes = 0; let count = 0; let newest = 0;
    for (const g of sessionGroups(pd, c)) {
      if (fromTheFuture(g, c, t) || keepListed(g, c)) continue;
      if (groupLive(g, c, t)) { tr.live++; continue; }
      const kind = keptBy(c, g.id, g.size);
      if (kind) { tr.kept[kind]++; tr.keptBytes[kind] += g.bytes; continue; }
      bytes += g.bytes; count++; newest = Math.max(newest, g.newestMtimeMs);
      for (const b of tr.byAge) if (g.newestMtimeMs < t - b.olderThanDays * DAY) { b.bytes += g.bytes; b.count++; }
    }
    tr.totalBytes += bytes; tr.count += count;
    if (count === 0) continue;
    const it = mkItem(c, 'transcripts', pd, bytes, newest, t, `Transcripts of ended sessions in ${projectLabel(P.basename(pd))}`,
      `${count} transcript${count === 1 ? '' : 's'} of sessions that have ended; the newest is ${Math.max(0, Math.floor((t - newest) / DAY))} days old.`);
    items.push(it);
  }
}

function findRepos(c) {
  const repos = [];
  const walk = (d, depth) => {
    if (depth > c.s.worktreeDepth || overBudget(c)) return;
    for (const n of readdirOr(c, d)) {
      if (n.startsWith('.') || n === 'node_modules') continue;
      const f = P.join(d, n);
      const st = lstatOr(c, f);
      if (!st || !st.isDirectory()) continue;
      const g = lstatOr(c, P.join(f, '.git'));
      if (g && g.isDirectory()) repos.push(f);
      walk(f, depth + 1);
    }
  };
  walk(c.home, 1);
  return repos;
}

function git(c, dir, ...args) {
  // As the owner of the folder git will really work in (-C follows a link).
  let st = null;
  try { st = c.fs.statSync(dir); } catch { /* gone: not run below */ }
  const as = runAs(c, st);
  if (!as) return notRun(`git did not run in ${dir}: its owner could not be found`);
  return c.exec('git', gitArgs(dir, ...args), { timeoutMs: timeoutFor(c, 60_000), ...as });
}

/**
 * [git] as the account that owns [st] when we are root and it is not: what git
 * then removes, it removes with that account's rights, never root's.
 */
function gitAs(c, st, dir, ...args) {
  const as = runAs(c, st);
  if (!as) return notRun(`git did not run in ${dir}: its owner could not be found`);
  return c.exec('git', gitArgs(dir, ...args), { timeoutMs: timeoutFor(c, 60_000), ...as });
}

/** The branch others are merged into, null when there is none, or undefined when git did not say: no other one is taken for it then. */
function defaultBranch(c, repo) {
  const r = git(c, repo, 'symbolic-ref', '--quiet', '--short', 'refs/remotes/origin/HEAD');
  const head = gitSays(r);
  if (head === null) return undefined;
  if (head && String(r.stdout).trim()) return String(r.stdout).trim();
  for (const b of ['main', 'master']) {
    const there = gitSays(git(c, repo, 'rev-parse', '--verify', '--quiet', `refs/heads/${b}`));
    if (there === null) return undefined;
    if (there) return b;
  }
  return null;
}

/**
 * Why the linked worktree [wt] (parseWorktrees' record) of [repo] is over, in
 * words that end a sentence, or null: it is not, or git did not say. Asked when
 * it is listed and once more right before it is deleted.
 */
function worktreeOver(c, repo, wt, def) {
  if (def === undefined || wt.bare || wt.locked || wt.prunable) return null;
  const branch = typeof wt.branch === 'string' ? wt.branch.replace(/^refs\/heads\//, '') : null;
  const merged = (ref) => !!def && gitSays(git(c, repo, 'merge-base', '--is-ancestor', ref, def)) === true;
  if (!branch) return typeof wt.HEAD === 'string' && merged(wt.HEAD) ? `its detached commit is already in ${def}` : null;
  if (branch === def) return null;
  const there = gitSays(git(c, repo, 'rev-parse', '--verify', '--quiet', `refs/heads/${branch}`));
  if (there === false) return `its branch ${branch} no longer exists`;
  return there && merged(`refs/heads/${branch}`) ? `its branch ${branch} is merged into ${def}` : null;
}

function parseWorktrees(text) {
  const out = []; let cur = null;
  // -z: every attribute ends in NUL and a record ends in an empty one, so a path may hold a newline.
  for (const line of String(text).split(String(text).includes('\0') ? '\0' : '\n')) {
    if (!line.trim()) { if (cur) out.push(cur); cur = null; continue; }
    const sp = line.indexOf(' ');
    const k = sp < 0 ? line : line.slice(0, sp); const v = sp < 0 ? '' : line.slice(sp + 1);
    if (k === 'worktree') { if (cur) out.push(cur); cur = { path: v }; } else if (cur) cur[k] = v || true;
  }
  if (cur) out.push(cur);
  return out;
}

/** Why [repo], the repository a worktree item names, is not one the scan could have found, or null. */
function listingRepoProblem(c, repo) {
  const st = lstatOr(c, repo); const g = lstatOr(c, P.join(repo, '.git'));
  if (!st || !st.isDirectory() || safeReal(c.fs, repo) !== repo || !under(repo, c.home) || repo === c.home) return 'its repository is not a folder in the home';
  if (!g || !g.isDirectory()) return 'its repository has no .git folder';
  return null;
}

/**
 * Why [real] is NOT a linked worktree of [repo] that may be removed, or null.
 * `git worktree list` is the listing repo owner's word (it runs as them), so its
 * paths prove nothing: a forged entry can name anybody's clean repository. A
 * linked worktree has a `.git` FILE, a git dir under the listing repo's
 * `.git/worktrees/`, that repo as its common dir, the same owner, and here no
 * submodules (whose history lives only in it).
 */
function linkedWorktreeProblem(c, real, repo) {
  const rp = listingRepoProblem(c, repo);
  if (rp) return rp;
  const gst = lstatOr(c, P.join(real, '.git'));
  if (!gst || !gst.isFile()) return 'it is not a linked worktree (its .git is not a file)';
  let wst = null; let rst = null;
  try { wst = c.fs.statSync(real); rst = c.fs.statSync(repo); } catch { /* below */ }
  if (!wst || !rst || wst.uid !== rst.uid) return 'it does not belong to the owner of the repository that lists it';
  const out = (r) => (r.status === 0 ? P.normalize(String(r.stdout).trim()) : '');
  const gd = out(git(c, real, 'rev-parse', '--path-format=absolute', '--git-dir'));
  const cd = out(git(c, real, 'rev-parse', '--path-format=absolute', '--git-common-dir'));
  const repoGit = safeReal(c.fs, P.join(repo, '.git'));
  if (!gd.startsWith('/') || !cd.startsWith('/') || !repoGit || safeReal(c.fs, cd) !== repoGit) return 'its repository is not the one that lists it';
  const gdReal = safeReal(c.fs, gd);
  if (!gdReal || gdReal === repoGit || P.dirname(gdReal) !== P.join(repoGit, 'worktrees')) return 'it is not a linked worktree of that repository';
  if (lstatOr(c, P.join(real, '.gitmodules')) || lstatOr(c, P.join(gdReal, 'modules'))) return 'it has submodules, whose history may live only in it';
  return null;
}

function scanWorktrees(c, t, items, worktreePaths) {
  if (!c.which('git')) return;
  for (const repo of findRepos(c)) {
    if (overBudget(c)) return;
    const r = git(c, repo, 'worktree', 'list', '--porcelain', '-z');
    if (gitSays(r) !== true) continue;
    const wts = parseWorktrees(r.stdout).slice(1);   // the first is the repo itself
    if (!wts.length) continue;
    const def = defaultBranch(c, repo);
    for (const wt of wts) {
      if (wt.bare || wt.locked || wt.prunable || !wt.path.startsWith('/')) continue;
      const real = safeReal(c.fs, wt.path);
      if (!real) continue;
      // Proven first: a forged entry must not hide a folder from the big-file scan either.
      if (linkedWorktreeProblem(c, real, repo)) continue;
      worktreePaths.push(real);
      if (overBudget(c)) return;
      const branch = typeof wt.branch === 'string' ? wt.branch.replace(/^refs\/heads\//, '') : null;
      const why = worktreeOver(c, repo, wt, def);
      if (!why) continue;
      // git status last, only for what the ref checks kept: it reads the whole
      // tree, the slow part on a big checkout. Its answer is cached, so the
      // protection check before listing does not ask again.
      if (!c.gitCache.has(real)) c.gitCache.set(real, treeDirtyReason(real, c));
      if (c.gitCache.get(real)) continue;
      const sz = sizeTree(real, c);
      if (!sz) return;
      items.push(mkItem(c, 'worktree', real, sz.bytes, sz.newestMtimeMs, t,
        `Git worktree ${P.basename(real)} (${branch || 'detached'})`, `It has no uncommitted changes, and ${why}. Removing it deletes the folder and has git forget it.`, { repo }));
    }
  }
}

function scanCaches(c, t, items, sized = []) {
  for (const [p, title, min] of [
    [P.join(c.home, '.gradle', 'caches'), 'Gradle download cache', c.s.gradleMinBytes],
    [P.join(c.home, '.gradle', 'wrapper', 'dists'), 'Gradle wrapper downloads', c.s.gradleMinBytes],
  ]) {
    if (overBudget(c)) return;
    const st = lstatOr(c, p);
    if (!st || !st.isDirectory()) continue;
    const sz = sizeTree(p, c);
    if (!sz) return;
    sized.push(p);
    if (sz.bytes >= min) items.push(mkItem(c, 'cache', p, sz.bytes, sz.newestMtimeMs, t, title, 'Gradle downloads these again the next time a build needs them.'));
  }
  const cd = P.join(c.home, '.cache');
  for (const n of readdirOr(c, cd)) {
    if (overBudget(c)) return;
    const p = P.join(cd, n);
    const st = lstatOr(c, p);
    if (!st || !st.isDirectory()) continue;
    const sz = sizeTree(p, c);
    if (!sz) return;
    sized.push(p);
    if (sz.bytes >= c.s.cacheDirBytes) {
      items.push(mkItem(c, 'cache', p, sz.bytes, sz.newestMtimeMs, t, `Cache folder ~/.cache/${n}`, 'A cache: the program that made it rebuilds what it needs.'));
    }
  }
}

function scanDocker(c, items) {
  if (!c.which('docker')) return;
  const r = c.exec('docker', ['system', 'df', '--format', '{{json .}}'], { timeoutMs: 120_000 });
  if (r.status !== 0) throw new Error(oneLine(r.stderr) || 'docker system df failed');
  for (const line of String(r.stdout).split('\n')) {
    let o; try { o = JSON.parse(line); } catch { continue; }
    if (!o || o.Type !== 'Images') continue;
    const bytes = parseSize(String(o.Reclaimable || '').split('(')[0]) || 0;
    if (bytes <= 0) continue;
    items.push({ ...mkItem(c, 'docker', 'docker:images', bytes, 0, 0, 'Unused Docker images',
      'docker system df counts these as reclaimable. Removing runs docker image prune -f, which drops dangling images only.'), path: '/var/lib/docker' });
  }
}

/** A path as a find -path pattern that matches only itself. */
function globLiteral(p) {
  return p.replace(/[\\*?[\]]/g, '\\$&');
}

/** The folders the big-file search never enters below [root]: see [scanBigFiles]. */
function bigFileSkips(c, extra) {
  return new Set([c.projectsDir, c.claudeDir, P.join(c.home, '.cache'), P.join(c.home, '.gradle'), P.join(c.home, '.npm'),
    ...DENY_DIRS, ...extra].map((d) => P.normalize(d)));
}

/**
 * Regular files of at least bigFileBytes untouched for bigFileDays, under the
 * home, /tmp and /var/tmp, one filesystem each. Never inside node_modules, .git,
 * a credential folder, Claude Code's dir, the caches (sized as items of their
 * own) or a worktree (an item of its own).
 *
 * `find -xdev ... -prune ... -print0` through ctx.exec does the walking (C, one
 * process per root, the phase's time left as its timeout); without find, the
 * Node walk below. find only NOMINATES: every hit is checked again here with
 * lstat - an absolute, normal path under the root, not reached through a link,
 * not below a skipped folder, a regular file on the root's filesystem, big and
 * old enough by the same rule - and then by the protection check like every item.
 */
function scanBigFiles(c, t, items, extraSkips = [], roots = [c.home, ...c.roots.tmp]) {
  const skipDirs = bigFileSkips(c, extraSkips);
  const minBytes = c.s.bigFileBytes;
  const oldMs = c.s.bigFileDays * DAY;
  const consider = (f, root, dev) => {
    if (typeof f !== 'string' || !f.startsWith('/') || P.normalize(f) !== f || f === root || !under(f, root)) return;
    for (let d = P.dirname(f); d !== root && under(d, root); d = P.dirname(d)) {
      if (NEVER_DESCEND.has(P.basename(d)) || skipDirs.has(d)) return;
    }
    const st = lstatOr(c, f);
    if (!st || !st.isFile() || st.dev !== dev) return;
    const bytes = (st.blocks || 0) * 512;
    if (bytes < minBytes || !RULES.olderThan({ mtimeMs: st.mtimeMs, now: t }, oldMs)) return;
    if (safeReal(c.fs, f) !== f) return;            // reached through a link
    items.push(mkItem(c, 'big_file', f, bytes, st.mtimeMs, t, `Large file ${P.basename(f)}`,
      `${human(bytes)}, not changed for ${Math.floor((t - st.mtimeMs) / DAY)} days.`));
  };
  const useFind = Boolean(c.which('find'));
  for (const root of roots) {
    if (overBudget(c)) return;
    const st0 = lstatOr(c, root);
    if (!st0 || !st0.isDirectory()) continue;
    if (useFind) {
      const tmpDepth = (c.roots.tmp || []).includes(root) ? c.s.tmpMaxDepth : null;
      const hits = findBig(c, root, skipDirs, minBytes, oldMs, tmpDepth);
      if (hits) {
        for (const f of hits) consider(f, root, st0.dev);
        continue;
      }
      if (c.over) return;
    }
    walkBig(c, root, st0, skipDirs, consider);
  }
}

/**
 * find's candidates under [root], or null when find could not do it (then the
 * caller walks). On a timeout c.over is set and what find printed so far is
 * still answered: each hit is validated anyway.
 */
function findBig(c, root, skipDirs, minBytes, oldMs, maxDepth = null) {
  const prune = ['(', '(', '-name', 'node_modules'];
  for (const n of NEVER_DESCEND) if (n !== 'node_modules') prune.push('-o', '-name', n);
  prune.push(')', '-type', 'd');
  for (const d of skipDirs) if (d !== root && under(d, root)) prune.push('-o', '-path', globLiteral(d));
  prune.push(')', '-prune');
  // A little under both thresholds (find counts the apparent size and whole
  // minutes); the exact allocated-bytes and age rule is applied to every hit.
  const depth = Number.isInteger(maxDepth) && maxDepth > 0 ? ['-maxdepth', String(maxDepth)] : [];
  const argv = [root, '-xdev', ...depth, ...prune, '-o', '-type', 'f', '-size', `+${Math.max(0, minBytes - MiB - 1)}c`,
    '-mmin', `+${Math.max(0, Math.floor(oldMs / 60_000) - 1)}`, '-print0'];
  const r = c.exec('find', argv, { timeoutMs: timeoutFor(c, 30 * 60_000) });
  const why = execProblem(r);
  if (why === 'timeout') c.over = true;
  else if (why) return null;
  else if (r.status !== 0) {
    // 1 = some folder could not be read; the rest was searched. Anything else
    // (a find without one of these options) falls back to the walk.
    const errs = String(r.stderr || '').split('\n').filter(Boolean);
    if (r.status !== 1 || !errs.every((l) => /: (Permission denied|No such file or directory)$/.test(l))) return null;
  }
  const parts = String(r.stdout || '').split('\0');
  parts.pop();                                       // '' after the last NUL, or a name cut off by the timeout
  return parts;
}

/** The big-file search without find: the walk, one lstat per entry. */
function walkBig(c, root, st0, skipDirs, consider) {
  const stack = [root];
  while (stack.length) {
    if (overBudget(c)) return;
    const d = stack.pop();
    for (const n of readdirOr(c, d)) {
      if (overBudget(c)) return;
      const f = P.join(d, n);
      const st = lstatOr(c, f);
      if (!st || st.dev !== st0.dev) continue;
      if (st.isDirectory()) {
        if (!NEVER_DESCEND.has(n) && !skipDirs.has(f)) stack.push(f);
        continue;
      }
      if (st.isFile()) consider(f, root, st0.dev);
    }
  }
}

// ---------------------------------------------------------------- the report

function reportPath(c) { return P.join(c.cleanupDir, 'report.json'); }

function atomicWrite(c, f, text) {
  const tmp = tmpName(f);
  try {
    c.fs.writeFileSync(tmp, text, { mode: 0o600, flag: 'wx' });
    c.fs.renameSync(tmp, f);
  } catch (e) {
    try { c.fs.unlinkSync(tmp); } catch { /* gone */ }
    throw e;
  }
}

/** report.json (tmp + rename, 0600) and report-<scannedAt>.json beside it; the last 7 of those kept. */
function writeReport(report, ctx) {
  const c = prepare(ctx);
  // Never the data folder itself: made on the empty place of a disk that is away, it looks like a server without chats.
  if (factsMissing(c)) throw new Error(`the report was not kept, for ${factsMissing(c)}`);
  c.fs.mkdirSync(c.cleanupDir, { recursive: true, mode: 0o700 });
  try { c.fs.chmodSync(c.cleanupDir, 0o700); } catch { /* best effort */ }
  const text = `${JSON.stringify(report)}\n`;
  atomicWrite(c, reportPath(c), text);
  const ts = Number.isFinite(report.scannedAt) ? report.scannedAt : c.now();
  atomicWrite(c, P.join(c.cleanupDir, `report-${ts}.json`), text);
  const hist = readdirOr(c, c.cleanupDir).map((n) => /^report-(\d+)\.json$/.exec(n)).filter(Boolean)
    .sort((a, b) => Number(b[1]) - Number(a[1]));
  for (const m of hist.slice(HISTORY_KEEP)) { try { c.fs.unlinkSync(P.join(c.cleanupDir, m[0])); } catch { /* gone */ } }
  return report;
}

function readReport(ctx) {
  const c = prepare(ctx);
  const r = readJson(c.fs, reportPath(c));
  return r && r.v === REPORT_VERSION && Array.isArray(r.items) ? r : null;
}

/**
 * What the timer runs: the safe rules, then a scan, then the report written.
 *
 * ⚠ ONE END FOR BOTH (#95). Each used to start a budget of its own, so 20 minutes
 * were 40, and on a busy disk the service manager's hour ran out first: killed,
 * with no report. Asked to end sooner (ctx.stopped), it writes what it has.
 */
async function run(ctx) {
  const c = prepare(ctx);
  const t0 = c.now();
  c.endAt = t0 + c.s.budgetMs;
  const auto = await applySafeRules(null, c);
  const { errors, phasesMs, ...rest } = auto;
  const report = await scan(c, { auto: rest });
  c.endAt = null;
  report.errors = [...(c.stopped() ? ['The run was stopped before it was done. The next one does the rest.'] : []), ...errors, ...report.errors];
  // The run's timings: the safe rules, then the scan; durationMs covers both.
  report.phasesMs = { ...phasesMs, ...report.phasesMs };
  report.durationMs = Math.max(0, c.now() - t0);
  try { writeReport(report, c); } catch (e) { report.errors.push(`This report could not be written down: ${oneLine(e && e.message)}`); }
  return report;
}

/** The first minutes after a start belong to it, and how long a start counts as a recent one. */
const AFTER_BOOT_MS = 10 * 60_000;
const RECENT_BOOT_MS = 6 * HOUR;

/**
 * A run missed while the machine was off comes right after its start (#95), when
 * every session that is brought back reads its whole conversation. Waits until ten
 * minutes after the start no restore is under way (appd's lost-restore.json) and
 * the disks have been calm for a minute, [maxMs] at most.
 * → 'go'; 'busy' when that never came; 'stopped' when asked to end meanwhile.
 * A machine that has been up for long, or does not say, waits for nothing.
 */
async function settledAfterBoot({ dataDir, procDir = '/proc', pressureFile = '/sys/fs/cgroup/io.pressure', maxMs, checkMs = 15_000, sleep, stopped = () => false }) {
  const read = (f) => { try { return nodeFs.readFileSync(f, 'utf8'); } catch { return ''; } };
  const up = parseFloat(read(P.join(procDir, 'uptime'))) * 1000;
  if (!(up >= 0) || up >= RECENT_BOOT_MS) return 'go';
  const began = performance.now();
  for (;;) {
    if (stopped()) return 'stopped';
    const waited = performance.now() - began;
    let restoring = false;
    try { restoring = !!JSON.parse(read(P.join(dataDir, 'lost-restore.json'))).run; } catch { /* no restore known */ }
    if (up + waited >= AFTER_BOOT_MS && !restoring && require('./runtime').pressureCalm(read(pressureFile), { minute: true })) return 'go';
    if (waited >= maxMs) return 'busy';
    await sleep(Math.min(checkMs, Math.max(1, maxMs - waited)));
  }
}

// ---------------------------------------------------------------- delete by id

/**
 * Deletes the items [ids] of the CURRENT stored report, each re-validated:
 * it is in the report; its path still exists and still resolves to what the id
 * was minted from; it is not protected now; it has not grown more than 10%; for
 * transcripts, only sessions that are not live now. Every refusal names its
 * reason. → `{results: [{id, ok, freedBytes, error?}], report}` with the deleted
 * items gone from the stored report.
 */
async function deleteItems(ids, ctx) {
  const c = prepare(ctx);
  refreshLive(c);
  const report = readReport(c);
  const list = [...new Set((Array.isArray(ids) ? ids : [ids]).map(String))];
  if (!report) return { results: list.map((id) => ({ id, ok: false, freedBytes: 0, error: 'there is no report yet; scan first' })), report: null };
  const results = [];
  if (c.live.unread) return { results: list.map((id) => ({ id, ok: false, freedBytes: 0, error: `refused: ${cannotTell(c.live.unread, 'nothing was deleted')}` })), report };
  for (const id of list) {
    const item = report.items.find((i) => i && i.id === id);
    if (!item) { results.push({ id, ok: false, freedBytes: 0, error: 'it is not in the current report; scan again' }); continue; }
    if (asked(c)) { results.push({ id, ok: false, freedBytes: 0, error: 'the command was stopped before it came to this one' }); continue; }
    let r;
    try { r = await deleteOne(item, c); } catch (e) { r = { ok: false, freedBytes: 0, error: `it could not be deleted: ${oneLine(e && e.message)}` }; }
    results.push({ id, ...r });
  }
  const gone = new Set(results.filter((r) => r.ok).map((r) => r.id));
  if (gone.size) {
    report.items = report.items.filter((i) => !gone.has(i.id));
    report.reclaimableBytes = report.items.reduce((s, i) => s + (i.bytes || 0), 0);
    writeReport(report, c);
  }
  return { results, report };
}

async function deleteOne(item, c) {
  const fail = (error) => ({ ok: false, freedBytes: 0, error });
  if (!KINDS.includes(item.kind)) return fail('it is not a kind of thing the cleanup deletes');
  if (item.kind === 'archive') return deleteArchive(item, c, fail);
  if (item.kind === 'docker') {
    if (itemId('docker', 'docker:images') !== item.id) return fail('it is not the Docker images item of this report');
    if (!c.which('docker')) return fail('docker is no longer installed');
    const r = c.exec('docker', ['image', 'prune', '-f'], { timeoutMs: 30 * 60_000 });
    if (r.error || r.status !== 0) return fail(`docker image prune failed: ${oneLine(r.stderr)}`);
    const m = /reclaimed space:\s*([\d.]+\s*[kKMGTP]?i?B?)/i.exec(r.stdout || '');
    return { ok: true, freedBytes: (m && parseSize(m[1])) || 0 };
  }
  const p = String(item.path || '');
  if (!p.startsWith('/')) return fail('its path is not absolute');
  if (!lstatOr(c, p)) return fail('it no longer exists');
  const real = safeReal(c.fs, p);
  if (!real) return fail('it no longer exists');
  if (itemId(item.kind, real) !== item.id) return fail(`the path changed since the scan (it now leads to ${real}); scan again`);
  const why = isProtected(real, c, { holds: item.kind !== 'transcripts' });
  if (why) return fail(`refused: ${why}`);
  const st = lstatOr(c, real);
  const limit = (Number(item.bytes) || 0) * 1.1;
  const grew = (now) => (now > limit ? fail(`it grew from ${human(item.bytes)} to ${human(now)} since the scan; scan again`) : null);

  if (item.kind === 'transcripts') {
    if (!st.isDirectory() || P.dirname(real) !== c.projectsDir) return fail('it is not a project folder of transcripts');
    const t = c.now();
    if (look(c)) return fail(`refused: ${cannotTell(unreadNow(c))}`);
    const groups = sessionGroups(real, c).filter((g) => !fromTheFuture(g, c, t));
    const ended = groups.filter((g) => !groupLive(g, c, t) && !keepListed(g, c) && !keptBy(c, g.id, g.size));
    if (groups.length && !ended.length) return fail('all that is in it is still in use: live, or kept for one of your lists; scan again');
    const g1 = grew(ended.reduce((s, g) => s + g.bytes, 0));
    if (g1) return g1;
    let freed = 0; const kept = [];
    for (const listed of ended) {
      const { g, stay } = await lastLook(listed, c, t);
      if (stay === 'unread') { kept.push(cannotTell(unreadNow(c))); break; }
      if (stay) { if (stay !== 'gone') kept.push(KEPT_WHY[stay] || 'a session started on it again'); continue; }
      const r = removeGroup(g, c);
      freed += r.bytes;
      if (r.refused) kept.push(r.refused);
    }
    return kept.length ? { ok: false, freedBytes: freed, error: `part was kept: ${kept[0]}` } : { ok: true, freedBytes: freed };
  }
  if (item.kind === 'worktree') {
    if (!st.isDirectory()) return fail('it is not a folder any more');
    const sz = sizeTree(real, c);
    if (!sz) return fail('it could not be sized again in time; scan again');
    const g1 = grew(sz.bytes);
    if (g1) return g1;
    const repo = typeof item.repo === 'string' && item.repo.startsWith('/') ? P.normalize(item.repo) : null;
    if (!repo) return fail('the report does not say which repository lists it; scan again');
    const notLinked = linkedWorktreeProblem(c, real, repo);
    if (notLinked) return fail(`refused: ${notLinked}`);
    const dirty = treeDirtyReason(real, c);
    if (dirty) return fail(`refused: ${dirty}`);
    // And over still: a branch may have come back, or have gone on, since the scan.
    const ls = git(c, repo, 'worktree', 'list', '--porcelain', '-z');
    const wt = gitSays(ls) === true && parseWorktrees(ls.stdout).slice(1).find((x) => safeReal(c.fs, x.path) === real);
    if (!wt || !worktreeOver(c, repo, wt, defaultBranch(c, repo))) return fail('refused: its branch is there and not merged, or git could not say; scan again');
    // Removed through the descriptor walk (git's own remove deletes by path, and
    // as root for a root-owned tree), never into a nested .git folder; then git
    // forgets it, as the repo's owner.
    const a = removeTree(real, c, st, { keepGitDirs: true });
    let rst = null;
    try { rst = c.fs.statSync(repo); } catch { /* gone */ }
    const pr = gitAs(c, rst, repo, 'worktree', 'prune');
    if (lstatOr(c, real)) return { ok: false, freedBytes: a.bytes, error: `part was kept (${a.kept} entr${a.kept === 1 ? 'y' : 'ies'} protected or in use)` };
    if (pr.error || pr.status !== 0) return { ok: true, freedBytes: sz.bytes, error: `removed; git worktree prune said: ${oneLine(pr.stderr)}` };
    return { ok: true, freedBytes: sz.bytes };
  }
  if (item.kind === 'big_file' || item.kind === 'coredump') {
    if (!st.isFile()) return fail('it is not a regular file any more');
    const g1 = grew((st.blocks || 0) * 512);
    if (g1) return g1;
    const a = removeTree(real, c, st);
    return lstatOr(c, real) ? fail('it could not be removed') : { ok: true, freedBytes: a.bytes };
  }
  // cache
  if (!st.isDirectory()) return fail('it is not a folder any more');
  const sz = sizeTree(real, c);
  if (!sz) return fail('it could not be sized again in time; scan again');
  const g1 = grew(sz.bytes);
  if (g1) return g1;
  const a = removeTree(real, c, st);
  return lstatOr(c, real) ? { ok: false, freedBytes: a.bytes, error: `part was kept (${a.kept} entr${a.kept === 1 ? 'y' : 'ies'} protected or in use)` }
    : { ok: true, freedBytes: a.bytes };
}

/** An archive item: re-validated here, removed by appd's own archive code (ctx.removeArchive). */
function deleteArchive(item, c, fail) {
  const p = String(item.path || '');
  const bad = archiveProblem(p, c);
  if (bad) return fail(`refused: ${bad}`);
  const st = lstatOr(c, p);
  if (!st) return fail('it no longer exists');
  if (!st.isDirectory()) return fail('it is not an archive folder any more');
  if (itemId('archive', p) !== item.id) return fail('it is not the archive this item was listed for; scan again');
  const id = P.basename(p);
  const rec = readJson(c.fs, P.join(p, 'record.json'));
  if (!rec || rec.id !== id) return fail('its archive card is gone; scan again');
  const sz = du(p, c);
  if (sz.bytes > (Number(item.bytes) || 0) * 1.1) return fail(`it grew from ${human(item.bytes)} to ${human(sz.bytes)} since the scan; scan again`);
  if (!c.removeArchive) return fail("an archived session is deleted through Huginn's own archive (Server storage or Archived sessions in the app), not here");
  let ok;
  try { ok = c.removeArchive(id); } catch (e) { return fail(`the archive could not remove it: ${oneLine(e && e.message)}`); }
  if (ok === false || lstatOr(c, p)) return fail('the archive could not remove it');
  return { ok: true, freedBytes: sz.bytes };
}

// ---------------------------------------------------------------- live facts

/**
 * The live sessions as this host knows them, for a caller with no better source
 * (the CLI; appd hands its own): every state file in [stateDir] (sessionId, cwd,
 * transcript) and every running claude process (its cwd, and the id after
 * --resume / --session-id). → `{sessionIds, cwds, transcripts}`, arrays.
 *
 * With [dataDir], also every session on the daemon's own list: after a restart of
 * the server its state file is gone, and it is about to be started again. `unread`
 * says why that list could not be read. With [claudeDir], also the conversation a
 * claude has open by its own word (sessions/<pid>.json), whatever its session is
 * called now. A [stateDir] or [procDir] of null is not looked at.
 */
function gatherLive({ stateDir = '/run/huginn-claude-state', procDir = '/proc', dataDir = null, claudeDir = null, fs = nodeFs } = {}) {
  const ids = new Set(); const cwds = new Set(); const trs = new Set();
  let unread;
  if (dataDir) {
    const f = P.join(dataDir, 'active-sessions.json');
    const { rec, why } = readRecord({ fs }, f);
    const rows = rec && rec.sessions;
    if (why || (rec && (!rows || typeof rows !== 'object'))) unread = `the list of sessions cannot be read (${f}: ${why || 'it is damaged'})${why && why !== 'it is damaged' ? whatToDo(f, why) : '. Start a session in the app, which writes it anew, then try again'}`;
    for (const row of Object.values((!unread && rows) || {})) {
      if (row && typeof row.claudeSessionId === 'string' && row.claudeSessionId) ids.add(row.claudeSessionId);
      if (row && typeof row.cwd === 'string' && row.cwd.startsWith('/')) cwds.add(row.cwd);
    }
  }
  for (const n of stateDir ? readdirOr({ fs }, stateDir) : []) {
    if (n.includes('.tmp') || n.startsWith('.')) continue;
    const f = P.join(stateDir, n);
    let st; try { st = fs.lstatSync(f); } catch { continue; }
    if (!st.isFile() || st.size > 256 * KiB) continue;
    const o = readJson(fs, f);
    if (!o || typeof o !== 'object') continue;
    if (typeof o.sessionId === 'string' && o.sessionId) ids.add(o.sessionId);
    if (typeof o.cwd === 'string' && o.cwd.startsWith('/')) cwds.add(o.cwd);
    if (typeof o.transcript === 'string' && o.transcript.startsWith('/')) trs.add(o.transcript);
  }
  for (const pid of procDir ? readdirOr({ fs }, procDir) : []) {
    if (!/^\d+$/.test(pid)) continue;
    let argv;
    try { argv = fs.readFileSync(P.join(procDir, pid, 'cmdline'), 'utf8').split('\0').filter(Boolean); } catch { continue; }
    const isClaude = argv.slice(0, 2).some((a) => P.basename(a) === 'claude' || /claude-code\/cli\.m?js$/.test(a));
    if (!isClaude) continue;
    try { const cwd = fs.readlinkSync(P.join(procDir, pid, 'cwd')); if (cwd.startsWith('/')) cwds.add(cwd.replace(/ \(deleted\)$/, '')); } catch { /* gone */ }
    for (let i = 0; i < argv.length - 1; i++) {
      if (['--resume', '-r', '--session-id'].includes(argv[i]) && UUID_RE.test(argv[i + 1])) ids.add(argv[i + 1]);
    }
    const { rec } = claudeDir ? readRecord({ fs }, P.join(claudeDir, 'sessions', `${pid}.json`)) : {};
    if (rec && typeof rec.sessionId === 'string' && rec.sessionId) ids.add(rec.sessionId);
  }
  return { sessionIds: [...ids], cwds: [...cwds], transcripts: [...trs], ...(unread && { unread }) };
}

module.exports = {
  scan, run, settledAfterBoot, applySafeRules, deleteItems, transcripts, compressTranscript, restore, restoreAside, restoreSync,
  isProtected, writeReport, readReport, gatherLive, prepare, itemId, parseSize,
  RULES, DEFAULTS, KINDS, RULE_LABELS, BY_AGE_DAYS, human,
  _removeTree: removeTree, _execEnv: execEnv,   // for the hostile tests only
};

// The thread of [restoreAside].
if (!isMainThread && workerData && workerData.huginnUnpack) {
  restore(workerData.huginnUnpack, workerData.ctx).then((r) => parentPort.postMessage(r),
    (e) => parentPort.postMessage({ ok: false, error: `could not restore it: ${oneLine(e && e.message)}` }));
}
