'use strict';
// The fourth fix of the state files kept off the loop, beyond the third check's
// tests: a read of a state file given up at its ceiling (lib/statefile.js
// cached(), readMs), the follow of Claude Code's default model on a disk that
// hangs, the folder watch and entries inside the folder named like it, and a
// project file this process may not read. Nothing here starts a daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./ladder-lift');
const sf = require('../lib/statefile');
const headroomLib = require('../lib/headroom');
const projectsLib = require('../lib/projects');

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const jsonCopy = (o) => JSON.parse(JSON.stringify(o));
const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true }); });
async function until(fn, ms, what) {
  const t0 = Date.now();
  for (;;) {
    if (fn()) return;
    if (Date.now() - t0 > ms) throw new Error(`timed out after ${ms} ms: ${what}`);
    await wait(25);
  }
}
const outcome = (p) => p.then((v) => ({ v }), (e) => ({ e }));

// RESTATED 2026-12-09 for ONE READ AT A TIME (check 4's FINDING 1b/1c): "the next step reads on its own"
// while the given-up read was still out is what piled reads up. Now a step that comes while a read is out
// WAITS for that read, its ceiling counted from when it came; when the disk answers in that time it reads
// on its own and saves. Every other guarantee of this test stands.
test('A (unit, restated for one read at a time): a read past its ceiling is given up: the caller gets a late error, the step never runs (nor writes) when the read comes back; a step that comes while that read is out waits for it without a read of its own and, when the disk answers within its own ceiling, reads on its own and saves; a step that came together with a given-up one is answered late with it; a streak is said once, a read in time ends it, and fresh() has the same ceiling and, after a read of its own that never returns, one more read once that one has been out past the retry time', async () => {
  const dir = scratch('sof4-a-');
  const file = path.join(dir, 'state.json');
  fs.writeFileSync(file, JSON.stringify({ n: 1 }));
  let gate = null; // the next open waits for it
  let hang = 0; // the next `hang` opens never return
  let opens = 0;
  const fsp = {
    ...fs.promises,
    async open(...a) {
      opens++;
      if (hang > 0) { hang--; return new Promise(() => { }); }
      if (gate) { const g = gate; gate = null; await g; }
      return fs.promises.open(...a);
    },
  };
  const hold = () => { let release; gate = new Promise((ok) => { release = ok; }); return release; };
  const logs = [];
  const readMs = 400;
  const retryMs = 1200;
  const c = sf.cached({ file, parse: (t) => (t == null ? { n: 0 } : JSON.parse(t)), fsp, readMs, retryMs, log: (l) => logs.push(String(l)), label: 'fix4' });
  const save = (v) => { fs.writeFileSync(`${file}.tmp`, JSON.stringify(v)); fs.renameSync(`${file}.tmp`, file); c.note(v); };
  let release = hold();
  let ran = 0;
  const slow = outcome(c.update(() => { ran++; save({ n: 100 }); return 'slow'; }));
  await wait(300);
  const next = outcome(c.update((v) => { save({ n: v.n + 1 }); return v.n + 1; })); // its ceiling ends 300 ms after slow's
  const s = await Promise.race([slow, wait(1500).then(() => ({ v: 'still waiting after 1.5 s' }))]);
  assert.ok(s.e && sf.isLate(s.e), `the slow step answered ${JSON.stringify(s.v)}`);
  assert.equal(opens, 1, 'the step that came while the read was out started a read of its own');
  release(); // the disk answers within next's ceiling: the given-up read comes back now
  const n = await next;
  assert.equal(n.v, 2, `the step that waited, once the disk answered: ${n.e ? n.e.message : JSON.stringify(n.v)}`);
  assert.equal(opens, 2);
  await wait(100);
  assert.equal(ran, 0, 'the step of a read given up ran when its read came back');
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')), { n: 2 });
  release = hold(); // a streak: two steps that come together while the disk hangs
  const [a, b] = await Promise.all([outcome(c.update(() => 'a')), outcome(c.update(() => 'b'))]);
  assert.ok(sf.isLate(a.e) && sf.isLate(b.e));
  assert.equal(opens, 3, 'the second step of the streak started a read of its own while the first one was out');
  release();
  assert.equal(await c.update((v) => v.n), 2, 'a read in time');
  hang = 1; // a fresh() whose read never returns
  const tf = Date.now();
  const f = await outcome(c.fresh());
  assert.ok(f.e && sf.isLate(f.e), 'fresh() past its ceiling');
  await wait(Math.max(0, retryMs + 300 - (Date.now() - tf))); // that read has been out past the retry time
  assert.deepEqual(await c.fresh(), { n: 2 }, 'a fresh() once the read that never returns has been out past the retry time');
  assert.equal(logs.filter((l) => /was not read within 400 ms/.test(l)).length, 3, logs.join('\n'));
});

const FOLLOW_NAMES = ['followCliDefaultModel', 'loadHeadroomSettings', 'freshHeadroomSettings', 'saveHeadroomSettings',
  'headroomSettingsFile', 'parseHeadroomSettings'];

// RESTATED 2026-12-09 for ONE READ AT A TIME (check 4's FINDING 1b/1c): a read that NEVER returns must not
// stop the follow for good, which this test guards, but later ticks no longer each start a read of their
// own while it is out: a tick that reads waits for it and answers false at its ceiling; once it has been
// out past the retry time (cached() retryMs), ONE more read starts and the follow adopts as before.
test('B (lifted, restated for one read at a time): the follow\'s step whose read of the settings file never returns: followCliDefaultModel answers false at the ceiling (the tick ends, so headroomBusy is cleared) and writes nothing; while that read is out, a tick that reads waits for it and answers false at its own ceiling without a read of its own; once it has been out past the retry time, one more read starts and the follow adopts on later ticks', async () => {
  const dir = scratch('sof4-b-');
  const file = path.join(dir, 'headroom-settings.json');
  fs.writeFileSync(file, `${JSON.stringify({ ...headroomLib.defaults(), defaultModel: 'sonnet' }, null, 2)}\n`, { mode: 0o600 });
  let hang = 0;
  let opens = 0;
  const fsp = { ...fs.promises, open: (...a) => { opens++; if (hang > 0) { hang--; return new Promise(() => { }); } return fs.promises.open(...a); } };
  const logs = [];
  const retryMs = 1200;
  const box = lift(FOLLOW_NAMES, {
    fs, headroomLib, jsonCopy, log: (l) => logs.push(String(l)),
    stateFileLib: { ...sf, cached: (o) => sf.cached({ ...o, fsp, readMs: 200, retryMs }) },
    HEADROOM_SETTINGS_FILE: file, DATA_DIR: dir,
    readClaudeSettings: () => ({ settings: { model: 'opus' } }),
  }, { extra: 'let followRefused = null; let followPending = null; let modelDefaultWatches = 0;' });
  assert.equal(await box.followCliDefaultModel({}), false, 'the first tick that sees it waits');
  hang = 1;
  const t0 = Date.now();
  const before = opens;
  const second = await Promise.race([box.followCliDefaultModel({}).then((v) => v, (e) => `threw: ${e.message}`), wait(1500).then(() => 'still waiting after 1.5 s')]);
  assert.equal(second, false);
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).defaultModel, 'sonnet');
  // The read that never returns is still out: the next tick that reads waits for it (the tick before it only sees the change).
  const early = [await box.followCliDefaultModel({}), await box.followCliDefaultModel({})];
  assert.deepEqual(early, [false, false]);
  assert.ok(Date.now() - t0 < retryMs, `the early ticks ended ${Date.now() - t0} ms after the read that never returns began: not before the retry time`);
  assert.equal(opens - before, 1, 'a tick started a read of its own while the read that never returns was out');
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).defaultModel, 'sonnet');
  await wait(Math.max(0, retryMs + 100 - (Date.now() - t0))); // it has been out past the retry time now
  const later = [await box.followCliDefaultModel({}), await box.followCliDefaultModel({})];
  assert.deepEqual(later, [false, true]);
  assert.equal(opens - before, 2, 'one more read, not one per tick');
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).defaultModel, 'opus');
  assert.equal(logs.filter((l) => /was not read within/.test(l)).length, 1, logs.join('\n'));
});

const PROJECT_NAMES = ['UUID_RE', 'projectPath', 'loadProject', 'projectIdOf', 'CEILING_MEMO_MS', 'projectsMemo',
  'PROJECTS_STAT_FANOUT', 'projectsById', 'projectUnread', 'projectWritten', 'refreshProjects', 'refreshProjectsAfter',
  'PROJECTS_DECIDE_MS', 'projectsDecide', 'PROJECTS_WATCH_MS', 'startProjectsWatch', 'retryProjectsWatch',
  'projectsStale', 'projectsFresh', 'saveProject', 'listProjects'];
function projectsBox(dir, { stateFileLib = sf, noWatch = false } = {}) {
  const logs = [];
  const fsBox = { ...fs, watch: noWatch ? () => { throw Object.assign(new Error('no watch in this test'), { code: 'ENOSYS' }); } : (...a) => fs.watch(...a) };
  const b = lift(PROJECT_NAMES, {
    fs: fsBox, path, stateFileLib, projectsLib, PROJECTS_DIR: dir, jsonCopy, log: (l) => logs.push(String(l)),
    forgetCeilings: () => { }, setTimeout, clearTimeout,
  });
  b.logs = logs;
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

test('C (lifted): an entry named like the folder that was in it before the watch began, then removed, made again and moved away: never a restart, nothing said; the folder itself removed and made again still is watched anew', async () => {
  const root = scratch('sof4-c-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true }); // a stray one, there before the watch
  const b = projectsBox(dir);
  b.projectsById();
  const handle = b.projectsMemo.watch.handle;
  await wait(200);
  fs.rmdirSync(path.join(dir, 'projects'));
  await wait(400);
  fs.mkdirSync(path.join(dir, 'projects'));
  await wait(400);
  fs.renameSync(path.join(dir, 'projects'), path.join(root, 'moved-away'));
  await wait(400);
  const quiet = { same: b.projectsMemo.watch.handle === handle, said: restarts(b) };
  fs.rmSync(dir, { recursive: true });
  fs.mkdirSync(dir);
  byHand(dir, proj(crypto.randomUUID(), 'After'));
  let seen = true;
  try { await until(() => b.names().includes('After'), 3000, 'a project added by hand after the folder came back'); } catch { seen = false; }
  b.close();
  assert.deepEqual(quiet, { same: true, said: [] });
  assert.ok(seen && restarts(b).length > 0, b.logs.join(' | '));
});

test('D (lifted): a project file this process may not read (EACCES) leaves the list as loadProject and a restart leave it out, said once; one that failed for a moment (EIO) keeps its copy; both are read again by the next refresh', async () => {
  const dir = path.join(scratch('sof4-d-'), 'projects');
  fs.mkdirSync(dir);
  const [denied, flaky] = [crypto.randomUUID(), crypto.randomUUID()];
  byHand(dir, proj(denied, 'Denied'));
  byHand(dir, proj(flaky, 'Flaky'));
  byHand(dir, proj(crypto.randomUUID(), 'Other'));
  const fail = new Map(); // id -> code
  const failing = (f) => { for (const [id, code] of fail) if (f.includes(id)) throw Object.assign(new Error(`${code}: injected`), { code }); };
  const lib = { ...sf, async readSmall(f, o) { failing(f); return sf.readSmall(f, o); }, readSmallSync(f, o) { failing(f); return sf.readSmallSync(f, o); } };
  const b = projectsBox(dir, { stateFileLib: lib, noWatch: true });
  b.projectsById();
  fail.set(denied, 'EACCES').set(flaky, 'EIO');
  const touch = (id) => byHand(dir, { ...JSON.parse(fs.readFileSync(path.join(dir, `${id}.json`), 'utf8')), updatedAt: 2 });
  touch(denied);
  touch(flaky);
  await b.refreshProjects();
  const during = b.names();
  await b.refreshProjects();
  const said = b.logs.filter((l) => l.includes(denied)).length;
  fail.clear();
  await b.refreshProjects();
  const afterward = b.names();
  b.close();
  assert.deepEqual({ during, said, afterward }, { during: ['Flaky', 'Other'], said: 1, afterward: ['Denied', 'Flaky', 'Other'] }, b.logs.join(' | '));
});
