'use strict';
// Hostile checks of the session list's preview memo (lib/previewmemo, Train F F-b).
//
// 1. A pane whose text changes while nothing in the memo's key moves (session birth, pane pid,
//    window_activity, the WINDOW's size, the state word) must be captured again: a pane shrunk by
//    a split beside it, a terminal reset (`send-keys -R`), a pane that died under remain-on-exit.
//    tmux moves none of window_activity, pane_pid or window_width/height for these.
// 2. The list's own reads of a moved transcript stay off the event loop on every list path:
//    preview off, `queue=count`, preview on, a row with no transcript, and a transcript whose
//    last MiB is one image line.
//
// Real tmux on a scratch socket; one test daemon with the builder's spy preload
// (list-preview-memo-spy.js), which logs every open of a transcript with the daemon frames that
// asked; a tmux shim logs every tmux the daemon runs.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { untilDrawn } = require('./until-drawn');
const { previewLines } = require('../lib/pane');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
require('./retry-fetch');

const TMUX_SOCK = `huginn-test-stale-${process.pid}`;
const PFX = `ps-${process.pid}`;
const SEP = String.fromCharCode(31);
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const L = (o) => `${JSON.stringify(o)}\n`;
const LIST_FRAMES = /listSessions|transcriptHead|lastWorkAt|ccQueueFor|knownBackgroundIds|backgroundWork|backgroundCount|pollAsync/;

let tmp, projDir, d;
const spawned = [];
const files = {};
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const target = (n) => `=${n}:`;

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.once('error', reject);
    s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
  });
}
async function list(q) {
  const res = await fetch(d.base + q, { headers: { authorization: `Bearer ${d.token}` } });
  assert.equal(res.status, 200, q);
  const body = await res.json();
  return Object.fromEntries(body.sessions.filter((s) => s.name.startsWith(PFX)).map((s) => [s.name, s]));
}
const clearLogs = () => { fs.writeFileSync(d.tmuxLog, ''); fs.writeFileSync(d.spyLog, ''); };
/** The sessions whose panes the daemon captured since the logs were cleared. */
function captured() {
  const out = new Set();
  const text = fs.existsSync(d.tmuxLog) ? fs.readFileSync(d.tmuxLog, 'utf8') : '';
  for (const l of text.split('\n')) {
    const a = l.split(SEP);
    for (let i = 0; i < a.length; i++) if (a[i] === 'capture-pane') { const t = a.slice(i).find((x) => x.startsWith('=')); if (t) out.add(t.slice(1, -1)); }
  }
  return [...out].filter((n) => n.startsWith(PFX)).sort();
}
function syncOpensForList() {
  const text = fs.existsSync(d.spyLog) ? fs.readFileSync(d.spyLog, 'utf8') : '';
  const rs = text.split('\n').filter(Boolean).map((l) => { const [how, file, site] = l.split(' '); return { how, file, site }; });
  return {
    sync: rs.filter((r) => /Sync$/.test(r.how) && LIST_FRAMES.test(r.site)).map((r) => `${r.how} ${r.file} ${r.site}`),
    async: rs.filter((r) => !/Sync$/.test(r.how) && LIST_FRAMES.test(r.site)).length,
  };
}
const freshPreview = (n) => previewLines(tmux(['capture-pane', '-p', '-t', target(n)]).replace(/\n$/, '').split('\n'), 2);

function transcriptText(title) {
  return [
    { type: 'permission-mode', permissionMode: 'default' },
    { type: 'user', timestamp: '2026-10-01T09:00:00.000Z', message: { role: 'user', content: 'question' } },
    { type: 'assistant', timestamp: '2026-10-01T09:00:05.000Z', message: { role: 'assistant', model: 'm', content: [{ type: 'text', text: 'answer' }] } },
    { type: 'ai-title', aiTitle: title },
  ].map(L).join('');
}
/** One user line carrying a ~1.3 MiB base64 image: the last MiB of the file holds no whole event. */
const imageLine = () => L({ type: 'user', timestamp: new Date().toISOString(), message: { role: 'user', content: [
  { type: 'image', source: { type: 'base64', media_type: 'image/png', data: 'A'.repeat(1_300_000) } }] } });

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-ps-'));
  for (const x of ['state', 'claude', 'scratch', 'shim']) fs.mkdirSync(path.join(tmp, x));
  projDir = path.join(tmp, 'claude', 'projects', '-ps');
  fs.mkdirSync(projDir, { recursive: true });
  const realTmux = execFileSync('/bin/sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  fs.writeFileSync(path.join(tmp, 'shim', 'tmux'),
    '#!/bin/sh\n'
    + `line=$(printf '%s\\037' "$@")\n`
    + `printf '%s\\n' "$line" >> "$HG_TMUX_LOG"\n`
    + `exec ${realTmux} "$@"\n`, { mode: 0o755 });
  // The rows with a transcript (part 2); state is stamped after the sessions exist.
  for (const tag of ['plain', 'notr', 'img']) {
    tmux(['new-session', '-d', '-s', `${PFX}-${tag}`, '-c', tmp, '-x', '80', '-y', '10', `printf '%s\\n' 'row ${tag}'; exec cat`]);
    untilDrawn(TMUX_SOCK, `${PFX}-${tag}`, new RegExp(`row ${tag}`));
  }
  await wait(1100);
  for (const [i, tag] of ['plain', 'notr', 'img'].entries()) {
    const sid = `2c0ffee0-0000-4000-8000-${String(i).padStart(12, '0')}`;
    files[tag] = path.join(projDir, `${sid}.jsonl`);
    fs.writeFileSync(files[tag], transcriptText(`Title ${tag}`));
    fs.writeFileSync(path.join(tmp, 'state', `${PFX}-${tag}`), JSON.stringify({
      state: 'idle', sessionId: sid, ...(tag === 'notr' ? {} : { transcript: files[tag] }), cwd: tmp, ts: Date.now(),
    }));
  }
  const dir = path.join(tmp, 'd');
  fs.mkdirSync(path.join(dir, 'data'), { recursive: true });
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(dir, 'token'), token, { mode: 0o600 });
  const port = await freePort();
  d = { base: `http://127.0.0.1:${port}`, token, tmuxLog: path.join(dir, 'tmux.log'), spyLog: path.join(dir, 'spy.log') };
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX|NODE_OPTIONS)/.test(k)));
  const guards = Object.fromEntries(['HUGINN_APPD_TELEGRAM_SCRIPT', 'HUGINN_APPD_MEMPALACE_HOST']
    .filter((k) => k in process.env).map((k) => [k, process.env[k]]));
  d.proc = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      ...guards,
      NODE_OPTIONS: `--require ${path.join(__dirname, 'list-preview-memo-spy.js')}`,
      MEMO_SPY_ROOT: projDir,
      MEMO_SPY_LOG: d.spyLog,
      PATH: `${path.join(tmp, 'shim')}:${process.env.PATH}`,
      HG_TMUX_LOG: d.tmuxLog,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(dir, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(dir, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_FCM_KEY: path.join(tmp, 'no-fcm-key.json'),
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
    },
    stdio: ['ignore', 'ignore', 'ignore', 'ipc'],
  });
  spawned.push(d.proc);
  for (let i = 0; i < 300; i++) {
    try { if ((await fetch(`${d.base}/v1/ping`)).status === 200) break; } catch { /* not listening yet */ }
    await wait(100);
  }
});

after(async () => {
  try { tmux(['kill-server']); } catch { /* none left */ }
  for (const p of spawned) if (p.exitCode === null) { try { p.kill('SIGKILL'); } catch { /* gone */ } }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('DEFECT stale preview: a pane whose text changes while window_activity, pane pid and window size stay put', async (t) => {
  const LONG = `L${'0'.repeat(119)}`;
  const cases = {
    // The active pane goes from 120 to 60 columns; the window stays 120x10.
    split: { size: ['-x', '120', '-y', '10'], cmd: `printf '%s\\n' ${LONG}; exec cat`, drawn: /L0{30}/,
      change: (n) => tmux(['split-window', '-d', '-h', '-t', target(n), 'exec cat']) },
    // A terminal reset clears the screen and prints nothing.
    reset: { cmd: `printf '%s\\n' 'before reset'; exec cat`, drawn: /before reset/,
      change: (n) => tmux(['send-keys', '-R', '-t', target(n)]) },
    // tmux writes "Pane is dead" into the pane itself, not as output of it.
    dead: { cmd: `printf '%s\\n' 'still alive'; sleep 5`, drawn: /still alive/, remain: true,
      change: async (n) => {
        for (let i = 0; i < 100 && tmux(['display-message', '-p', '-t', target(n), '#{pane_dead}']).trim() !== '1'; i++) await wait(100);
      } },
    // Guard: a respawned pane has a new pid, which the key holds.
    respawn: { guard: true, cmd: `printf '%s\\n' 'first life'; exec cat`, drawn: /first life/,
      change: (n) => tmux(['respawn-pane', '-k', '-t', target(n), 'exec cat']) },
  };
  for (const [tag, c] of Object.entries(cases)) {
    const n = `${PFX}-${tag}`;
    tmux(['new-session', '-d', '-s', n, '-c', tmp, ...(c.size || ['-x', '80', '-y', '10']), c.cmd]);
    if (c.remain) tmux(['set-option', '-w', '-t', target(n), 'remain-on-exit', 'on']);
    untilDrawn(TMUX_SOCK, n, c.drawn);
  }
  await wait(1200);   // every pane's last output in a second that is over: the memo may keep it
  await list('/v1/sessions?preview=1');
  clearLogs();
  await list('/v1/sessions?preview=1');
  const notKept = Object.keys(cases).map((tag) => `${PFX}-${tag}`).filter((n) => captured().includes(n));
  assert.deepStrictEqual(notKept, [], 'precondition: the memo holds every pane (else this test proves nothing)');
  const before = {};
  const fmt = '#{window_activity} #{pane_pid} #{window_width}x#{window_height} pane=#{pane_width}x#{pane_height}';
  for (const tag of Object.keys(cases)) before[tag] = tmux(['display-message', '-p', '-t', target(`${PFX}-${tag}`), fmt]).trim();
  for (const [tag, c] of Object.entries(cases)) await c.change(`${PFX}-${tag}`);
  await wait(300);
  const rows = await list('/v1/sessions?preview=1');
  const stale = [];
  const guards = [];
  for (const [tag, c] of Object.entries(cases)) {
    const n = `${PFX}-${tag}`;
    const now = tmux(['display-message', '-p', '-t', target(n), fmt]).trim();
    t.diagnostic(`${tag}: tmux ${before[tag]} -> ${now}`);
    const want = freshPreview(n);
    const got = rows[n] ? rows[n].preview : null;
    if (JSON.stringify(got) !== JSON.stringify(want)) {
      (c.guard ? guards : stale).push(`${tag}: listed ${JSON.stringify(got)}, the pane shows ${JSON.stringify(want)}`);
    }
  }
  assert.deepStrictEqual(guards, [], 'a change the key does hold was served stale');
  assert.deepStrictEqual(stale, [], 'the list served a remembered preview the pane no longer shows');
});

test('guard: preview off, queue=count and preview on open no moved transcript on the loop (a row with no transcript listed too)', async () => {
  for (const q of ['/v1/sessions', '/v1/sessions?queue=count', '/v1/sessions?preview=1']) await list(q);
  const bad = [];
  for (const q of ['/v1/sessions', '/v1/sessions?queue=count', '/v1/sessions?preview=1']) {
    fs.appendFileSync(files.plain, L({ type: 'ai-title', aiTitle: `Title plain ${q}` }));
    clearLogs();
    const rows = await list(q);
    assert.ok(rows[`${PFX}-notr`], `${q}: the row with no transcript is listed`);
    const r = syncOpensForList();
    if (r.sync.length) bad.push(`${q}: ${r.sync.join(' | ')}`);
    if (!r.async) bad.push(`${q}: the moved transcript was not read at all`);
  }
  assert.deepStrictEqual(bad, [], 'a list path read a transcript on the loop');
});

test('DEFECT (known, low) a moved transcript whose last MiB is one image line: which list paths open it on the loop', async () => {
  for (const q of ['/v1/sessions', '/v1/sessions?queue=count', '/v1/sessions?preview=1']) await list(q);
  const bad = [];
  for (const q of ['/v1/sessions', '/v1/sessions?queue=count', '/v1/sessions?preview=1']) {
    fs.appendFileSync(files.img, imageLine());   // the file moves, and its last MiB is one line again
    clearLogs();
    await list(q);
    const r = syncOpensForList();
    if (r.sync.length) bad.push(`${q}: ${r.sync.join(' | ')}`);
  }
  assert.deepStrictEqual(bad, [], 'a list path read a transcript on the loop');
});
