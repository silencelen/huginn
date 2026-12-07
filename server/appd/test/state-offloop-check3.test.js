'use strict';
// Hostile checks on the third fix of the state files kept off the loop: the
// one-at-a-time queue of a file's saves (lib/statefile.js cached().update), the
// project decisions that wait for the folder (projectsDecide), the folder watch's
// "rename under its own name" rule and its 30 s look, and the project files that
// are never read through a link. A FINDING test fails on the code it was written
// against; a guard passes there and keeps it so.
//
// Nothing here starts a daemon: the queue is driven through lib/statefile.js, the
// projects memo and the follow of Claude Code's default model are lifted out of
// huginn-appd.js (test/ladder-lift.js) over scratch folders, and the client
// timeouts are read from the clients' sources.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawnSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./ladder-lift');
const sf = require('../lib/statefile');
const headroomLib = require('../lib/headroom');
const projectsLib = require('../lib/projects');

const APPD = path.join(__dirname, '..', 'huginn-appd.js');
const REPO = path.join(__dirname, '..', '..', '..');
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const jsonCopy = (o) => JSON.parse(JSON.stringify(o));
const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true }); });
async function until(fn, ms, what) {
  const t0 = Date.now();
  for (;;) {
    let v;
    try { v = await fn(); } catch { v = null; }
    if (v) return v;
    if (Date.now() - t0 > ms) throw new Error(`timed out after ${ms} ms: ${what}`);
    await wait(25);
  }
}
/** Which of `p` settles within `ms`: 'settled' or 'waiting'. */
const within = (p, ms) => Promise.race([Promise.resolve(p).then(() => 'settled', () => 'settled'), wait(ms).then(() => 'waiting')]);

// ---- A. the one-at-a-time queue (lib/statefile.js cached().update) -------------------------

const parseN = (t) => (t == null ? { n: 0 } : JSON.parse(t));
function counter(dir, fsp) {
  const file = path.join(dir, 'state.json');
  fs.writeFileSync(file, JSON.stringify({ n: 1 }));
  const c = sf.cached({ file, parse: parseN, ...(fsp ? { fsp } : {}) });
  const save = (v) => { fs.writeFileSync(`${file}.tmp`, JSON.stringify(v)); fs.renameSync(`${file}.tmp`, file); c.note(v); };
  return { file, c, save, onDisk: () => JSON.parse(fs.readFileSync(file, 'utf8')) };
}

test('guard A1 (unit): a step that throws, one that rejects, and one that wrote its .tmp and threw before the rename: each rejects its own caller, every later step still runs on its own read, and the file is never left half-written', async () => {
  const { c, save, onDisk, file } = counter(scratch('soc3-a1-'));
  const r1 = c.update(() => { throw new Error('step threw'); });
  const r2 = c.update(async () => { await wait(10); throw new Error('step rejected'); });
  const r3 = c.update((v) => { fs.writeFileSync(`${file}.tmp`, '{"n": 9'); throw new Error('died before the rename'); });
  const r4 = c.update((v) => { save({ n: v.n + 1 }); return v.n + 1; });
  const r5 = c.update(async (v) => { await wait(5); save({ n: v.n + 1 }); return v.n + 1; });
  await assert.rejects(r1, /step threw/);
  await assert.rejects(r2, /step rejected/);
  await assert.rejects(r3, /died before the rename/);
  assert.deepEqual([await r4, await r5, await c.fresh()], [2, 3, { n: 3 }]);
  assert.deepEqual(onDisk(), { n: 3 });
});

test('FINDING A2 (unit, no bound): a read of the file that never returns (a disk that hangs) holds every later save and fresh() of that file for good: nothing bounds the wait or answers the request that queued it; the loop itself stays free (no worse than before P10)', async (t) => {
  let hangNext = false; // the next open never returns; every open after it is fine
  const opens = { hung: 0, real: 0 };
  const fsp = {
    ...fs.promises,
    open: (...a) => {
      if (hangNext) { hangNext = false; opens.hung++; return new Promise(() => { }); }
      opens.real++;
      return fs.promises.open(...a);
    },
  };
  const { c, save } = counter(scratch('soc3-a2-'), fsp);
  assert.deepEqual(await c.fresh(), { n: 1 });
  hangNext = true;
  c.update((v) => v); // its read never returns
  await until(() => opens.hung === 1, 2000, 'the first step\'s read reaching the disk');
  const later = c.update((v) => { save({ n: v.n + 1 }); return 'saved'; });
  const fresh = c.fresh();
  let ticks = 0;
  const iv = setInterval(() => { ticks++; }, 10);
  await wait(300);
  clearInterval(iv);
  assert.ok(ticks >= 10, `the loop ran ${ticks} timers in 300 ms while the read hung`);
  const [s1, s2] = await Promise.all([within(later, 3000), within(fresh, 10)]);
  t.diagnostic(`after 3 s: the save queued behind the hung read is ${s1}, a fresh() is ${s2}`);
  assert.deepEqual({ save: s1, fresh: s2 }, { save: 'settled', fresh: 'settled' },
    'a save queued behind a read that never returns waits for good (no ceiling, unlike projectsDecide\'s 503)');
});

/** The text between the bracket at `at` and its match, skipping strings, templates and comments. */
function enclosed(src, at, open = '(', close = ')') {
  let depth = 0;
  for (let i = at; i < src.length; i++) {
    const ch = src[i];
    if (ch === '/' && src[i + 1] === '/') { i = src.indexOf('\n', i); continue; }
    if (ch === '/' && src[i + 1] === '*') { i = src.indexOf('*/', i) + 1; continue; }
    if (ch === '"' || ch === "'" || ch === '`') {
      for (i++; i < src.length && src[i] !== ch; i++) if (src[i] === '\\') i++;
      continue;
    }
    if (ch === open) depth++;
    else if (ch === close && --depth === 0) return src.slice(at + 1, i);
  }
  throw new Error(`no match for ${open} at ${at}`);
}

test('guard A3 (static, re-entrancy): no step queued on the settings file is async, awaits, or queues on that file again (or runs a tick that would): a step can never wait on its own queue', () => {
  const src = fs.readFileSync(APPD, 'utf8');
  const sites = [];
  for (let i = src.indexOf('freshHeadroomSettings('); i >= 0; i = src.indexOf('freshHeadroomSettings(', i + 1)) {
    if (src.slice(i - 9, i) === 'function ') continue;
    sites.push({ line: src.slice(0, i).split('\n').length, step: enclosed(src, i + 'freshHeadroomSettings'.length) });
  }
  const bodyOf = (name) => { const i = src.indexOf(`function ${name}(`); return enclosed(src, src.indexOf('{', src.indexOf(')', i)), '{', '}'); };
  const helpers = ['saveHeadroomSettings', 'writeCliDefaultModel', 'rewriteClaudeSettings'].map((n) => ({ line: n, step: bodyOf(n) }));
  assert.ok(sites.length >= 3, `${sites.length} steps found (the PATCH, /v1/autoswitch, the follow)`);
  const queues = /freshHeadroomSettings\(|headroomSettingsFile\(\)\.(update|fresh)\(|headroomTick\(|followCliDefaultModel\(|autoswitchTick\(/;
  for (const s of [...sites, ...helpers]) {
    assert.ok(!/^\s*async\b/.test(s.step), `the step at ${s.line} is async`);
    assert.ok(!/\bawait\b/.test(s.step), `the step at ${s.line} awaits`);
    const hit = s.step.match(queues);
    assert.equal(hit && hit[0], null, `the step at ${s.line} queues on the settings file again`);
  }
});

const FOLLOW_NAMES = ['followCliDefaultModel', 'loadHeadroomSettings', 'freshHeadroomSettings', 'saveHeadroomSettings',
  'headroomSettingsFile', 'parseHeadroomSettings'];

test('guard A4 (lifted): the follow of Claude Code\'s default model under a storm of saves from the apps on a slow disk (its second tick queued mid-storm): the app\'s last pick is what both files say, and the follow writes nothing', async () => {
  const dir = scratch('soc3-a4-');
  const file = path.join(dir, 'headroom-settings.json');
  fs.writeFileSync(file, `${JSON.stringify({ ...headroomLib.defaults(), defaultModel: 'claude-fable-5-1' }, null, 2)}\n`, { mode: 0o600 });
  for (const m of ['sonnet', 'opus', 'claude-fable-5-1']) assert.ok(headroomLib.validateSettings({ defaultModel: m }, headroomLib.defaults()).ok, m);
  let cli = 'opus'; // a /model typed in a pane
  const logs = [];
  const fsp = { ...fs.promises, async open(...a) { await wait(15); return fs.promises.open(...a); } };
  const box = lift(FOLLOW_NAMES, {
    fs, headroomLib, jsonCopy, log: (l) => logs.push(String(l)),
    stateFileLib: { ...sf, cached: (o) => sf.cached({ ...o, fsp }) },
    HEADROOM_SETTINGS_FILE: file, DATA_DIR: dir,
    readClaudeSettings: () => ({ settings: { model: cli } }),
  }, { extra: 'let followRefused = null; let followPending = null; let modelDefaultWatches = 0;' });
  // The PATCH route's step: Claude Code's settings first (writeCliDefaultModel), then this file.
  const patch = (model) => box.freshHeadroomSettings((before) => {
    const r = headroomLib.validateSettings({ defaultModel: model }, before);
    if (!r.ok) return { code: 400, error: r.error };
    if (r.settings.defaultModel !== before.defaultModel) cli = r.settings.defaultModel;
    box.saveHeadroomSettings(r.settings);
    return r;
  });
  assert.equal(await box.followCliDefaultModel({}), false, 'the first tick that sees the pane\'s model waits');
  const picks = ['sonnet', 'claude-fable-5-1', 'sonnet', 'opus', 'claude-fable-5-1', 'opus', 'sonnet'];
  const storm = [];
  picks.forEach((m, i) => { storm.push(patch(m)); if (i === 2) storm.push(box.followCliDefaultModel({})); });
  const answers = await Promise.all(storm);
  for (let k = 0; k < 2; k++) await box.followCliDefaultModel({});
  const onDisk = JSON.parse(fs.readFileSync(file, 'utf8')).defaultModel;
  assert.equal(answers.filter((a) => a && a.ok).length, picks.length, JSON.stringify(answers));
  assert.deepEqual({ onDisk, cli }, { onDisk: 'sonnet', cli: 'sonnet' });
  assert.deepEqual(logs.filter((l) => /host default model is now/.test(l)), []);
});

// ---- B. decisions that wait (projectsDecide), C. the watch, D. links: the memo, lifted ----

const PROJECT_NAMES = ['UUID_RE', 'projectPath', 'loadProject', 'projectIdOf', 'CEILING_MEMO_MS', 'projectsMemo',
  'PROJECTS_STAT_FANOUT', 'projectsById', 'projectUnread', 'projectWritten', 'refreshProjects', 'refreshProjectsAfter',
  'PROJECTS_DECIDE_MS', 'projectsDecide', 'PROJECTS_WATCH_MS', 'startProjectsWatch', 'retryProjectsWatch',
  'projectsStale', 'projectsFresh', 'saveProject', 'listProjects'];

/**
 * The memo's code over `dir`. `readdir` runs after each real folder read (a test
 * holds one there); `scale` shortens the timers (the 20 s ceiling, the 30 s look);
 * the ceiling's timers are tracked while they live.
 */
function projectsBox(dir, { readdir = null, noWatch = false, scale = (ms) => ms } = {}) {
  const logs = [];
  const counts = { readdir: 0 };
  const ceilings = new Set();
  const promises = {
    ...fs.promises,
    async readdir(...a) { counts.readdir++; const r = await fs.promises.readdir(...a); if (readdir) await readdir(); return r; },
  };
  const fsBox = {
    ...fs, promises,
    watch: noWatch ? () => { throw Object.assign(new Error('no watch in this test'), { code: 'ENOSYS' }); } : (...a) => fs.watch(...a),
  };
  const b = lift(PROJECT_NAMES, {
    fs: fsBox, path, stateFileLib: sf, projectsLib, PROJECTS_DIR: dir, jsonCopy, log: (l) => logs.push(String(l)),
    forgetCeilings: () => { },
    setTimeout: (fn, ms, ...a) => { const tm = setTimeout(fn, scale(ms), ...a); if (ms === 20_000) ceilings.add(tm); return tm; },
    clearTimeout: (tm) => { ceilings.delete(tm); clearTimeout(tm); },
  });
  Object.assign(b, { logs, counts, ceilings });
  b.names = () => [...b.projectsMemo.byId.values()].map((p) => p.name).sort();
  b.close = () => {
    const w = b.projectsMemo.watch;
    if (w.handle) w.handle.close();
    for (const tm of [w.kick, w.retry]) if (tm) clearTimeout(tm);
  };
  return b;
}
const proj = (id, name) => ({ id, name, slug: name.toLowerCase().replace(/[^a-z0-9]+/g, '-'), kind: 'software', status: 'drafting', cwd: os.tmpdir(), members: [], createdAt: 1, updatedAt: 1, rev: 1 });
function byHand(dir, p) {
  const f = path.join(dir, `${p.id}.json`);
  fs.writeFileSync(`${f}.edit`, JSON.stringify(p, null, 2), { mode: 0o600 });
  fs.renameSync(`${f}.edit`, f);
}
const restarts = (b) => b.logs.filter((l) => /was (replaced|removed)|watching .* again|could not watch|watch died/.test(l));

test('guard B1 (lifted): twelve decisions arriving while one refresh is out share ONE refresh begun after them, and each answers', async () => {
  const dir = path.join(scratch('soc3-b1-'), 'projects');
  fs.mkdirSync(dir);
  byHand(dir, proj(crypto.randomUUID(), 'One'));
  let hold = null;
  const b = projectsBox(dir, { noWatch: true, readdir: async () => { if (hold) await hold; } });
  b.projectsById();
  let release;
  hold = new Promise((ok) => { release = ok; });
  const out = b.refreshProjects();
  await until(() => b.counts.readdir >= 1, 2000, 'the refresh out');
  const decisions = Array.from({ length: 12 }, (_, i) => b.projectsDecide(`decision ${i}`));
  await wait(50);
  hold = null;
  release();
  const answers = await Promise.all(decisions);
  await out;
  b.close();
  assert.deepEqual(answers, Array(12).fill(null));
  assert.equal(b.counts.readdir, 2, 'the one out, then one shared by all twelve');
  assert.equal(b.ceilings.size, 0, 'a ceiling timer outlived its decision');
});

test('guard B2 (lifted): a folder that cannot be read (a file in its place: ENOTDIR) answers every decision at once with the 503 text, not after the 20 s ceiling; and a refresh that never returns answers each at its ceiling with no timer left behind', async () => {
  const dir = path.join(scratch('soc3-b2-'), 'projects');
  fs.mkdirSync(dir);
  const b = projectsBox(dir, { noWatch: true });
  b.projectsById();
  fs.rmSync(dir, { recursive: true });
  fs.writeFileSync(dir, 'not a folder');
  const t0 = Date.now();
  const answers = await Promise.all([b.projectsDecide('a create'), b.projectsDecide('an adopt')]);
  const took = Date.now() - t0;
  b.close();
  assert.ok(took < 1000, `${took} ms`);
  assert.deepEqual(answers, Array(2).fill('the project files could not be read; try again'));
  // A refresh that never returns (the ceiling scaled 20 s -> 200 ms): each decision answers at its ceiling.
  const dir2 = path.join(scratch('soc3-b2b-'), 'projects');
  fs.mkdirSync(dir2);
  let stuck = false;
  const h = projectsBox(dir2, { noWatch: true, readdir: () => (stuck ? new Promise(() => { }) : null), scale: (ms) => (ms >= 20_000 ? ms / 100 : ms) });
  h.projectsById();
  stuck = true;
  const late = await Promise.all(Array.from({ length: 5 }, (_, i) => h.projectsDecide(`late ${i}`)));
  h.close();
  assert.deepEqual(late, Array(5).fill('the project files could not be read in time; try again'));
  assert.equal(h.ceilings.size, 0, 'a ceiling timer outlived its decision');
});

test('FINDING B3 (contract, wrong message): the 20 s decision ceiling is not shorter than the desktop console\'s own 20 s request timeout (its session rename is a decision), so the console times out first and never shows the 503 text; the apps (30 s read timeout, the core forwards with none) see it', () => {
  const appd = fs.readFileSync(APPD, 'utf8');
  const decideMs = Number(/const PROJECTS_DECIDE_MS = ([\d_]+);/.exec(appd)[1].replace(/_/g, ''));
  const kt = fs.readFileSync(path.join(REPO, 'mobile/core/src/commonMain/kotlin/com/silencelen/huginn/data/HuginnClient.kt'), 'utf8');
  const appReadMs = Number(/const val READ_TIMEOUT_MS: Long = ([\d_]+)/.exec(kt)[1].replace(/_/g, ''));
  const forward = fs.readFileSync(path.join(REPO, 'core/internal/appd/forward.go'), 'utf8');
  const backend = fs.readFileSync(path.join(REPO, 'core/internal/console/backend.go'), 'utf8');
  const consoleMs = 1000 * Number(/hc:\s*&http\.Client\{Timeout: (\d+) \* time\.Second/.exec(backend)[1]);
  assert.ok(/\/rename", map\[string\]string/.test(backend), 'the console renames a session (POST /v1/sessions/<name>/rename)');
  assert.ok(/No request timeout/.test(forward), 'the core forwards the apps\' requests with no timeout of its own');
  const margin = 2000; // the client's clock starts before the daemon's: connect, TLS, the body
  assert.ok(decideMs + margin <= appReadMs, `apps: ${decideMs} ms ceiling vs ${appReadMs} ms read timeout`);
  assert.ok(decideMs + margin <= consoleMs, `console: the ${decideMs} ms ceiling + ${margin} ms is not under its ${consoleMs} ms request timeout`);
});

test('guard C1 (lifted): the daemon\'s own saves (tmp + rename of <uuid>.json) in a burst of 30, one project NAMED like the folder, and edits by hand never mark the watch dead or restart it; the 30 s look is unref\'d and reads no file', async () => {
  const dir = path.join(scratch('soc3-c1-'), 'projects');
  fs.mkdirSync(dir);
  const b = projectsBox(dir, { scale: (ms) => (ms >= 20_000 ? ms / 100 : ms) }); // the 30 s look: 300 ms
  b.projectsById();
  const w = b.projectsMemo.watch;
  const [handle, ident] = [w.handle, w.ident];
  assert.ok(handle && ident, 'watching');
  for (let i = 0; i < 30; i++) b.saveProject(proj(crypto.randomUUID(), i === 0 ? 'projects' : `Own ${i}`));
  const hand = crypto.randomUUID();
  byHand(dir, proj(hand, 'By hand'));
  await until(() => b.names().includes('By hand'), 3000, 'the edit by hand read through the watch');
  await wait(700); // the burst's refreshes settle, then about two 300 ms looks
  const reads = b.counts.readdir;
  await wait(1000); // about three more looks with nothing changing
  assert.equal(b.counts.readdir, reads, 'the 30 s look read the folder');
  assert.equal(!!(w.retry && w.retry.hasRef()), false, 'the 30 s look keeps the process alive');
  const same = w.handle === handle && w.ident === ident;
  b.close();
  assert.deepEqual(restarts(b), []);
  assert.ok(same, 'the watch was replaced');
  assert.equal(b.names().length, 31);
});

test('FINDING C2 (lifted, low): an entry made INSIDE the folder under the folder\'s own name (projects/projects, a stray folder a tool or a hand made) is taken for the folder itself: the watch is marked dead, restarted, and the log says the folder was replaced', async () => {
  const dir = path.join(scratch('soc3-c2-'), 'projects');
  fs.mkdirSync(dir);
  const b = projectsBox(dir);
  b.projectsById();
  const handle = b.projectsMemo.watch.handle;
  fs.mkdirSync(path.join(dir, 'projects'));
  await wait(600);
  const same = b.projectsMemo.watch.handle === handle;
  b.close();
  assert.deepEqual({ restarted: !same, said: restarts(b) }, { restarted: false, said: [] });
});

test('guard D1 (lifted): an operator\'s layout, the DATA folder or the projects folder itself a link to another disk: listed, saved through, decided on, edits by hand read through the watch, no restart; a link named <uuid>.json in it is still refused', async () => {
  const root = scratch('soc3-d1-');
  const layouts = [];
  // 1. the projects folder is a link
  fs.mkdirSync(path.join(root, 'disk2', 'huginn-projects'), { recursive: true });
  fs.mkdirSync(path.join(root, 'data1'));
  fs.symlinkSync(path.join(root, 'disk2', 'huginn-projects'), path.join(root, 'data1', 'projects'));
  layouts.push({ dir: path.join(root, 'data1', 'projects'), real: path.join(root, 'disk2', 'huginn-projects') });
  // 2. the data folder is a link
  fs.mkdirSync(path.join(root, 'disk3', 'data', 'projects'), { recursive: true });
  fs.symlinkSync(path.join(root, 'disk3', 'data'), path.join(root, 'data2'));
  layouts.push({ dir: path.join(root, 'data2', 'projects'), real: path.join(root, 'disk3', 'data', 'projects') });
  for (const { dir, real } of layouts) {
    const first = crypto.randomUUID();
    byHand(real, proj(first, 'First'));
    const outside = path.join(root, `${first}-outside.json`);
    fs.writeFileSync(outside, JSON.stringify(proj(crypto.randomUUID(), 'Outside')));
    const linked = crypto.randomUUID();
    fs.symlinkSync(outside, path.join(real, `${linked}.json`));
    const b = projectsBox(dir, { scale: (ms) => (ms >= 20_000 ? ms / 100 : ms) });
    b.projectsById();
    const created = crypto.randomUUID();
    b.saveProject(proj(created, 'Created'));
    const savedReal = fs.lstatSync(path.join(real, `${created}.json`)).isFile();
    const decided = await b.projectsDecide('a create');
    const taken = projectsLib.nameProblem('First', b.listProjects().map((x) => x.name));
    byHand(real, proj(crypto.randomUUID(), 'By hand'));
    await until(() => b.names().includes('By hand'), 3000, `an edit by hand in ${dir} read through the watch`);
    await wait(700);
    const loaded = [b.loadProject(first) && b.loadProject(first).name, b.loadProject(created) && b.loadProject(created).name, b.loadProject(linked)];
    b.close();
    assert.deepEqual({ names: b.names(), savedReal, decided, nameTaken: !!taken, loaded, restarts: restarts(b) },
      { names: ['By hand', 'Created', 'First'], savedReal: true, decided: null, nameTaken: true, loaded: ['First', 'Created', null], restarts: [] }, dir);
  }
});

test('FINDING D2 (lifted, ghost): a project file that later becomes a link (or a FIFO) stays in the list while every route on it answers 404 (loadProject null); the create and rename name checks still refuse its name, it counts toward the project limit, the apps cannot open, rename or delete it, and a restart drops it', async (t) => {
  const views = [];
  for (const kind of ['link', 'fifo']) {
    const root = scratch(`soc3-d2-${kind}-`);
    const dir = path.join(root, 'projects');
    fs.mkdirSync(dir);
    const ghost = crypto.randomUUID();
    byHand(dir, proj(ghost, 'Ghost'));
    byHand(dir, proj(crypto.randomUUID(), 'Other'));
    const b = projectsBox(dir, { noWatch: true });
    b.projectsById();
    const f = path.join(dir, `${ghost}.json`);
    if (kind === 'link') {
      fs.copyFileSync(f, path.join(root, 'moved.json'));
      fs.symlinkSync(path.join(root, 'moved.json'), `${f}.link`);
      fs.renameSync(`${f}.link`, f);
    } else {
      fs.rmSync(f);
      assert.equal(spawnSync('mkfifo', [f]).status, 0);
    }
    await b.refreshProjects();
    const listed = b.listProjects().map((x) => x.name);
    const opened = b.loadProject(ghost);
    // What POST /v1/projects (and the rename's `taken`) decides on: the names in the list.
    const createRefusal = projectsLib.nameProblem('Ghost', listed);
    b.close();
    const afterRestart = projectsBox(dir, { noWatch: true });
    afterRestart.projectsById();
    afterRestart.close();
    views.push({ kind, listed: listed.includes('Ghost'), opens: !!opened, createRefusal, afterRestart: afterRestart.names() });
  }
  t.diagnostic(JSON.stringify(views));
  assert.deepEqual(views.map((v) => v.listed === v.opens), [true, true],
    `the list and the routes disagree on a project whose file became a link or a FIFO: ${JSON.stringify(views)}`);
});
