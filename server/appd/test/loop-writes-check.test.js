'use strict';
// Hostile checks of "write the every-tick files only when they change" (P10b,
// 2026-12-09): the registry heartbeat, account records, headroom.json and its
// stamps, the steadied reset times, fable-sessions and the sentinel heartbeat,
// and the usage ledger's async writer. A FINDING test fails on the commit it
// checks; a GUARD test passes there and must keep passing.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');

const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 }); });

/** Calls of fs[name] whose argument [argIndex] passes [match], while [fn] runs. */
async function counting(name, match, fn, { argIndex = 0 } = {}) {
  const real = fs[name];
  let n = 0;
  fs[name] = function spy(...a) { if (match(String(a[argIndex]))) n++; return real.apply(this, a); };
  try { await fn(); } finally { fs[name] = real; }
  return n;
}

// ---- 1. the registry heartbeat ------------------------------------------------

test('GUARD 1 (registry, the reconcile modelled pass by pass): an end and a launch reach disk at the pass that sees them; a crash after any pass or launch leaves the restore judging every row as an every-pass registry would; a seen row is at most 5 min + a pass old on disk', () => {
  const sessreg = require('../lib/session-registry');
  const lr = require('../lib/lost-restore');
  const RUN = 'run-writes-check';
  const t0 = Date.parse('2026-12-09T03:00:00Z');
  const PASS = 60_000;
  const conv = { A: 'conv-a', B: 'conv-b', C: 'conv-c', D: 'conv-b' }; // D resumes B's conversation
  const launchBefore = { 3: 'C', 12: 'D' };
  const endBefore = { 7: 'A', 16: 'B' };
  const mono = (ms) => ({ run: RUN, at: (ms - t0) * 1000 + 1 });
  const created = { A: Math.floor(t0 / 1000) - 3600, B: Math.floor(t0 / 1000) - 1800 };
  const alive = new Set(['A', 'B']);
  const missing = new Map();
  let every = {};      // the registry as a write on every pass leaves it
  let late = {};       // the registry as the sighting rule leaves it (what a crash finds)
  let persisted = null; // the loss watch as lost-restore.json keeps it: saved when its names change
  let watchKey = null;
  let latest = null;   // the loss watch in memory: the last listing
  let writes = 0;

  const judge = (when) => {
    assert.deepEqual(Object.keys(late).sort(), Object.keys(every).sort(), `${when}: the rows on disk`);
    assert.ok(sessreg.onlySightingsMoved(every, late, new Set(Object.keys(every))), `${when}: the rows differ in more than their sightings`);
    const verdicts = {};
    for (const w of [persisted, latest].filter(Boolean)) {
      for (const name of Object.keys(every)) {
        const a = lr.aliveAtLoss(every[name], w);
        const b = lr.aliveAtLoss(late[name], w);
        assert.equal(b, a, `${when}: ${name} judged ${b ? 'alive' : 'ended'} at a loss, ${a ? 'alive' : 'ended'} with every pass written`);
        assert.equal(b, alive.has(name), `${when}: ${name} judged ${b ? 'alive' : 'ended'} but it is ${alive.has(name) ? 'running' : 'ended'}`);
        verdicts[name] = b;
      }
    }
    const cands = (reg) => Object.keys(reg).filter((n) => verdicts[n]).map((n) => reg[n]);
    const keepA = lr.onePerConversation(cands(every)).keep.map((r) => r.name).sort();
    const keepB = lr.onePerConversation(cands(late)).keep.map((r) => r.name).sort();
    assert.deepEqual(keepB, keepA, `${when}: one row per conversation`);
    const names = Object.keys(every);
    for (const x of names) {
      for (const y of names) {
        const sa = Math.sign(every[x].updatedAtMono - every[y].updatedAtMono);
        const sb = Math.sign(late[x].updatedAtMono - late[y].updatedAtMono);
        assert.ok(sa * sb >= 0, `${when}: ${x} and ${y} seen in the opposite order`);
      }
    }
  };

  for (let k = 0; k <= 30; k++) {
    const passMs = t0 + k * PASS;
    if (launchBefore[k]) {
      // registryAdd: the launch writes its row at once (a fresh sighting), on both.
      const name = launchBefore[k];
      const ms = passMs - 30_000;
      created[name] = Math.floor(ms / 1000);
      const row = { name, createdAt: created[name], claudeSessionId: conv[name], cwd: '/srv/work',
        updatedAt: Math.floor(ms / 1000), updatedAtMs: ms, updatedAtMono: mono(ms).at, updatedRun: RUN };
      every = { ...every, [name]: { ...row } };
      late = { ...late, [name]: { ...row } };
      alive.add(name);
      judge(`a crash right after ${name} was launched (before pass ${k})`);
    }
    if (endBefore[k]) alive.delete(endBefore[k]);
    const askedMs = passMs;
    const nowMs = passMs + 7;
    const now = Math.floor(nowMs / 1000);
    const names = new Set(alive);
    const key = [...names].sort().join(',');
    const listing = { names: [...names], listedAt: now, listedAtMs: askedMs, listedAtMono: mono(askedMs).at, listedRun: RUN };
    if (key !== watchKey) { watchKey = key; persisted = listing; }
    latest = listing;
    for (const name of new Set([...Object.keys(every), ...Object.keys(late)])) {
      if (names.has(name)) missing.delete(name); else missing.set(name, (missing.get(name) || 0) + 1);
    }
    const live = [...names].map((name) => ({ name, createdAt: created[name], claudeSessionId: conv[name], cwd: '/srv/work',
      serverPid: '4242', serverStart: '1765240000' }));
    const step = (reg) => {
      const merged = sessreg.mergeLive(reg, live, now, nowMs, mono(nowMs));
      const keep = new Set(Object.keys(merged).filter((n) => (missing.get(n) || 0) < 3));
      return sessreg.pruneDead(merged, keep).next;
    };
    every = step(every);
    const next = step(late);
    if (sessreg.sightingWriteDue(late, next, names, nowMs)) { late = next; sessreg.sightingWritten(names, nowMs); writes++; }
    judge(`a crash right after pass ${k}`);
    for (const name of names) {
      const age = nowMs - late[name].updatedAtMs;
      assert.ok(age <= 300_000 + PASS, `pass ${k}: ${name}'s sighting on disk is ${age} ms old`);
    }
  }
  assert.ok(writes < 31, `${writes} writes in 31 passes`);
});

// ---- 2. account records -------------------------------------------------------

test('GUARD 2 (accounts): ten passes of one login write nothing new; a re-login is written at once; consolidate keeps the freshest credentials when a stale copy carries the newer savedAt', async () => {
  const { AccountStore } = require('../lib/accounts');
  const root = scratch('lwc-acct-');
  const dir = path.join(root, 'accounts');
  const credsPath = path.join(root, '.credentials.json');
  const cfg = path.join(root, '.claude.json');
  const U = '6f1c2a9e-1b2c-4d3e-8f40-0123456789ab';
  const exp1 = Date.now() + 3_600_000;
  const creds = (at, rt, exp) => ({ claudeAiOauth: { accessToken: at, refreshToken: rt, expiresAt: exp, scopes: ['user:inference'], subscriptionType: 'max' } });
  fs.writeFileSync(credsPath, JSON.stringify(creds('at-1', 'rt-1', exp1)));
  fs.writeFileSync(cfg, '{}');
  const store = new AccountStore(dir, credsPath, cfg);
  const intoDir = (p) => path.dirname(p) === dir && p.endsWith('.json');
  let slug = null;
  const n = await counting('renameSync', intoDir, async () => {
    for (let i = 0; i < 10; i++) slug = store.save('user@example.com', creds('at-1', 'rt-1', exp1), { accountUuid: U });
  }, { argIndex: 1 });
  assert.equal(slug, U);
  assert.ok(n <= 1, `${n} writes for ten passes of the same login`);

  // A re-login: a new refresh token (another fingerprint), the same account: its file, at once.
  const exp2 = exp1 + 60_000;
  fs.writeFileSync(credsPath, JSON.stringify(creds('at-2', 'rt-2', exp2)));
  const m = await counting('renameSync', intoDir, async () => {
    store.save('user@example.com', creds('at-2', 'rt-2', exp2), { accountUuid: U });
  }, { argIndex: 1 });
  assert.equal(m, 1, 'a re-login is a change');
  const live = store.readProfile(U);
  assert.equal(live.credentials.claudeAiOauth.refreshToken, 'rt-2');

  // A stale copy of the same account under an old fingerprint name, saved AFTER the
  // live record's last real write (its savedAt no longer moves every pass).
  const staleSlug = 'a1b2c3d4e5f60718';
  fs.writeFileSync(path.join(dir, `${staleSlug}.json`), JSON.stringify({
    ...live, slug: staleSlug, savedAt: live.savedAt + 600, credentials: creds('at-0', 'rt-0', exp1 - 600_000),
  }), { mode: 0o600 });
  store.consolidate();
  const kept = store.readProfile(U);
  assert.equal(kept.credentials.claudeAiOauth.refreshToken, 'rt-2', 'consolidate kept the stale copy\'s credentials');
  assert.ok(!fs.existsSync(path.join(dir, `${staleSlug}.json`)), 'the stale copy is archived');
});

// ---- 3. headroom.json ---------------------------------------------------------

const { lift: liftLadder } = require('./ladder-lift');
const stateFileLib = require('../lib/statefile');

function headroomBox(dataDir, clock) {
  const FakeDate = class extends Date { static now() { return clock.now; } };
  const box = liftLadder(['hstate', 'saveHeadroomState', 'normalizeHeadroomState'], {
    fs, path, stateFileLib, sentinelsLib: require('../lib/sentinels'), keepAwakeLib: require('../lib/keepawake'),
    DATA_DIR: dataDir,
    HEADROOM_DIR: path.join(dataDir, 'headroom'),
    HEADROOM_STATE_FILE: path.join(dataDir, 'headroom.json'),
    log: () => { },
    Date: FakeDate,
  }, { extra: 'let headroomStateCache = null;' });
  // Written off the loop (lib/statefile saveSoon): each save is waited for until it is on disk.
  const file = path.join(dataDir, 'headroom.json');
  const saveHeadroomState = async (st) => { box.saveHeadroomState(st); assert.equal(await stateFileLib.landed(file), true, 'the save has not landed'); };
  return { hstate: box.hstate, saveHeadroomState, file };
}

test('GUARD 3 (headroom.json): every field a restart reads back is on disk after the tick that changed it, the stamps moving too; no copy of the state carries the memory of what is on disk', async () => {
  const dataDir = scratch('lwc-hr-');
  const clock = { now: Date.parse('2026-12-09T03:00:00Z') };
  const d = headroomBox(dataDir, clock);
  const st = d.hstate();
  const stamp = () => {
    clock.now += 20_000;
    const a = st.accounts['acct-a'] || { email: null, live: true, windows: {}, red: {} };
    st.accounts['acct-a'] = { ...a, readAt: clock.now };
    st.keepAwake = { ...st.keepAwake, evaluatedAt: clock.now };
  };
  for (let i = 0; i < 4; i++) { stamp(); await d.saveHeadroomState(st); }
  const changes = [
    ['a hold armed', (s) => { s.sentinels['STOP-FABLE'] = { account: 'acct-a', reason: 'weekly_fable 100%' }; },
      (r) => r.sentinels['STOP-FABLE'] && r.sentinels['STOP-FABLE'].reason === 'weekly_fable 100%'],
    ['the mode', (s) => { s.mode = 'red'; }, (r) => r.mode === 'red'],
    ['an arbiter verdict', (s) => { s.arbiter.lastAction = { type: 'ladder_down', at: clock.now, name: 'w1', to: 'opus', by: 'arbiter' }; },
      (r) => r.arbiter.lastAction && r.arbiter.lastAction.type === 'ladder_down'],
    ['a session\'s model', (s) => { s.sessions['sid-1'] = { name: 'w1', family: 'fable' }; }, (r) => r.sessions['sid-1'] && r.sessions['sid-1'].family === 'fable'],
    ['the same session moved', (s) => { s.sessions['sid-1'].family = 'opus'; }, (r) => r.sessions['sid-1'].family === 'opus'],
    ['a window gone red', (s) => { s.accounts['acct-a'].red = { weekly_all: { since: clock.now, resetsAt: '2026-12-10T17:00:01.000Z' } }; },
      (r) => r.accounts['acct-a'].red.weekly_all && r.accounts['acct-a'].red.weekly_all.resetsAt === '2026-12-10T17:00:01.000Z'],
    ['a reset seen', (s) => { s.resets.push({ slug: 'acct-a', window: 'weekly_all', percent: 3, at: clock.now }); }, (r) => r.resets.length === 1],
    ['a keep-awake verdict', (s) => { s.keepAwake = { ...s.keepAwake, why: 'no window is running' }; }, (r) => r.keepAwake.why === 'no window is running'],
    ['a hold released', (s) => { s.sentinels['STOP-FABLE'] = null; }, (r) => r.sentinels['STOP-FABLE'] === null],
  ];
  for (const [what, change, seen] of changes) {
    stamp();
    change(st);
    await d.saveHeadroomState(st);
    const back = headroomBox(dataDir, clock).hstate(); // a crash right after this tick, then a start
    assert.ok(seen(back), `${what}: not on disk after the tick that changed it`);
    assert.equal(back.accounts['acct-a'].readAt, clock.now, `${what}: the write carries its tick's stamps`);
  }
  for (const [how, copy] of [['a spread', (s) => ({ ...s })], ['a JSON copy', (s) => JSON.parse(JSON.stringify(s))],
    ['structuredClone', (s) => structuredClone(s)], ['Object.assign', (s) => Object.assign({}, s)]]) {
    const c = copy(st);
    assert.ok(!Object.prototype.hasOwnProperty.call(c, '__onDisk'), `${how} carries the memory of what is on disk`);
    c.mode = `copy-${how}`;
    await d.saveHeadroomState(c);
    assert.equal(JSON.parse(fs.readFileSync(d.file, 'utf8')).mode, `copy-${how}`, `${how}: a changed copy is not on disk`);
  }
});

// ---- 4. the steadied reset time -----------------------------------------------

test('GUARD 4 (steadyResetsAt): a fraction goes up to the next whole second in both payload shapes, never earlier than the endpoint said; whole seconds, zones, garbage and null pass as they came', () => {
  const planLib = require('../lib/plan');
  const rows = (ra) => planLib.normalizePlan({ limits: [{ kind: 'weekly_all', group: 'weekly', percent: 50, severity: 'normal', resets_at: ra, scope: null }] }).limits[0].resetsAt;
  const older = (ra) => planLib.normalizePlan({ five_hour: { utilization: 10, resets_at: ra }, seven_day: { utilization: 20, resets_at: ra } }).limits.map((l) => l.resetsAt);
  assert.equal(rows('2026-08-31T17:00:00.296172+00:00'), '2026-08-31T17:00:01.000Z');
  assert.deepEqual(older('2026-08-31T17:00:00.296172+00:00'), ['2026-08-31T17:00:01.000Z', '2026-08-31T17:00:01.000Z']);
  assert.equal(rows('2026-08-31T17:00:00+00:00'), '2026-08-31T17:00:00+00:00');
  assert.equal(rows('2026-08-31T17:00:00Z'), '2026-08-31T17:00:00Z');
  assert.equal(Date.parse(rows('2026-08-31T22:30:00.5+05:30')), Date.parse('2026-08-31T17:00:01Z'));
  assert.equal(Date.parse(rows('2026-08-31T09:59:59.999-07:00')), Date.parse('2026-08-31T17:00:00Z'));
  for (const g of ['soon', '', 'xT12:00:00.5', '2026-13-01T00:00:00.5Z', '2026-08-31 17:00:00.5 UTC']) assert.equal(rows(g), g, `garbage ${JSON.stringify(g)}`);
  assert.equal(rows(null), null);
  assert.equal(rows(undefined), null);
  assert.equal(rows(1788195600), 1788195600);
  // Many readings of one reset, each with its own microseconds: one value, never earlier.
  const seen = new Set();
  for (let i = 1; i <= 1000; i++) {
    const raw = `2026-08-31T17:00:00.${String(1 + ((i * 7919) % 999_999)).padStart(6, '0')}+00:00`;
    const v = rows(raw);
    seen.add(v);
    assert.ok(Date.parse(v) >= Date.parse(raw), `${raw} steadied to ${v}: earlier than the endpoint said`);
    // Date.parse keeps milliseconds only: .000404 reads as .000, so "under a second" is <= 1000 here.
    assert.ok(Date.parse(v) - Date.parse(raw) <= 1000, `${raw} steadied to ${v}: more than a second late`);
  }
  assert.deepEqual([...seen], ['2026-08-31T17:00:01.000Z']);
  // A real move inside one second is not seen (nothing acts at that precision; still never early).
  assert.equal(rows('2026-08-31T17:00:00.2Z'), rows('2026-08-31T17:00:00.9Z'));
});

// ---- 5. fable-sessions and the sentinels --------------------------------------

test('FINDING 5 (fable-sessions): a list another writer replaced on disk (here emptied) is never rewritten while the daemon\'s list stays the same, so the gate binds the wrong sessions', () => {
  const sentinels = require('../lib/sentinels');
  const dir = path.join(scratch('lwc-fable-'), 'headroom');
  const file = path.join(dir, 'fable-sessions');
  sentinels.writeFableSessions(dir, ['sid-fable-1']);
  assert.equal(fs.readFileSync(file, 'utf8'), 'sid-fable-1\n');
  // The gate binds STOP-FABLE to a session only when its id is a line of this file.
  fs.writeFileSync(file, '');
  for (let i = 0; i < 3; i++) sentinels.writeFableSessions(dir, ['sid-fable-1']); // the next ticks, same list
  assert.equal(fs.readFileSync(file, 'utf8'), 'sid-fable-1\n',
    'the file still holds another writer\'s list after three ticks: a Fable session is not held by STOP-FABLE');
});

test('GUARD 6 (sentinels): the async heartbeat racing a disarm never brings the sentinel back; racing a re-arm, the sentinel stays fresh for the gate', async () => {
  const s = require('../lib/sentinels');
  const dir = scratch('lwc-sent-');
  for (let i = 0; i < 20; i++) {
    s.arm(dir, 'STOP', 'weekly_all 100%');
    const p = s.touchAsync(dir, 'STOP');
    s.clear(dir, 'STOP');
    await p;
    assert.ok(!fs.existsSync(path.join(dir, 'STOP')), `round ${i}: a disarmed STOP came back`);
  }
  s.arm(dir, 'STOP-FABLE', 'weekly_fable 100%');
  const p = s.touchAsync(dir, 'STOP-FABLE', Date.now() - 60_000); // a tick's clock, a minute behind when it lands
  s.clear(dir, 'STOP-FABLE');
  s.arm(dir, 'STOP-FABLE', 'weekly_fable 100%');
  await p;
  const file = path.join(dir, 'STOP-FABLE');
  assert.ok(fs.existsSync(file), 'the re-armed STOP-FABLE is gone');
  const age = (Date.now() - fs.statSync(file).mtimeMs) / 1000;
  assert.ok(age < 900, `the re-armed STOP-FABLE reads ${age} s old: the gate's bound is 900 s`);
});

// ---- 6. the usage ledger's async writer ---------------------------------------

test('GUARD 7 (usage ledger): two saves at once land in order; a stop, a kill or an exit with a write pending leaves a whole file that a start reads', async (t) => {
  const ul = require('../lib/usageledger');
  const file = path.join(scratch('lwc-usage-'), 'usage', 'ledger.json');
  const w = ul.writer(file);
  const l = ul.emptyLedger();
  l.files['/t/a.jsonl'] = { size: 1 };
  const p1 = w.save(l);
  l.files['/t/b.jsonl'] = { size: 2 };
  const p2 = w.save(l);
  assert.deepEqual(await Promise.all([p1, p2]), [true, true]);
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')).files, { '/t/a.jsonl': { size: 1 }, '/t/b.jsonl': { size: 2 } });
  assert.equal(await w.save(l), false, 'the same ledger again is written');
  const oldText = fs.readFileSync(file, 'utf8');
  const lib = path.join(__dirname, '..', 'lib', 'usageledger.js');
  const code = [
    'const ul = require(process.argv[1]); const w = ul.writer(process.argv[2]); const l = ul.emptyLedger();',
    "for (let i = 0; i < 40000; i++) l.files['/t/f' + i + '.jsonl'] = { size: i, pad: 'x'.repeat(40) };",
    'w.save(l).catch(() => {}); const how = process.argv[4];',
    "setTimeout(() => { if (how === 'exit') process.exit(0); process.kill(process.pid, how); }, Number(process.argv[3]));",
  ].join('\n');
  for (const how of ['SIGTERM', 'SIGKILL', 'exit']) {
    for (const ms of [0, 1, 3, 10]) {
      spawnSync(process.execPath, ['-e', code, lib, file, String(ms), how], { timeout: 60_000 });
      const text = fs.readFileSync(file, 'utf8');
      let parsed = null;
      try { parsed = JSON.parse(text); } catch { /* torn */ }
      assert.ok(parsed, `${how} after ${ms} ms: the ledger on disk is not whole (${text.length} B)`);
      assert.ok(text === oldText || Object.keys(parsed.files).length === 40000, `${how} after ${ms} ms: a ledger nobody wrote`);
      assert.ok(Object.keys(ul.load(file).files).length >= 2, `${how} after ${ms} ms: a start reads an empty ledger`);
    }
  }
  const strays = fs.readdirSync(path.dirname(file)).filter((f) => f.endsWith('.tmp'));
  t.diagnostic(`tmp files left by writers stopped mid-write: ${strays.length}`);
});

test('FINDING 8 (usage ledger): a stop (SIGTERM) while a ledger write waits on the disk leaves usage/ledger.json.<pid>.tmp behind, and no start removes it', async () => {
  const ul = require('../lib/usageledger');
  const file = path.join(scratch('lwc-usage-stop-'), 'usage', 'ledger.json');
  const dir = path.dirname(file);
  const old = ul.emptyLedger();
  old.files['/t/old.jsonl'] = { size: 5 };
  assert.equal(await ul.writer(file).save(old), true);
  // The daemon, modelled: its SIGTERM handler flushes its own state-file stores and exits; the
  // usage ledger's writer is not one of them. Its disk stalls: the tmp file is made and half
  // written, then the write waits.
  const lib = path.join(__dirname, '..', 'lib', 'usageledger.js');
  const code = [
    "const fs = require('node:fs'); const ul = require(process.argv[1]); const real = fs.promises.writeFile;",
    'fs.promises.writeFile = async (p, data, opts) => { await real(p, String(data).slice(0, 10), opts);',
    '  await new Promise((ok) => setTimeout(ok, 5000)); return real(p, data, opts); };',
    "const w = ul.writer(process.argv[2]); const l = ul.emptyLedger(); l.files['/t/new.jsonl'] = { size: 9 };",
    "process.on('SIGTERM', async () => { await new Promise((ok) => setTimeout(ok, 50)); process.exit(0); });",
    "w.save(l).catch(() => {}); setTimeout(() => process.kill(process.pid, 'SIGTERM'), 300);",
  ].join('\n');
  const r = spawnSync(process.execPath, ['-e', code, lib, file], { timeout: 60_000 });
  assert.equal(r.status, 0, `the modelled daemon did not stop cleanly: ${String(r.stderr).slice(-300)}`);
  assert.deepEqual(ul.load(file).files, { '/t/old.jsonl': { size: 5 } }, 'the ledger on disk is the last whole one');
  // A start: the ledger read back and its first sweep's save.
  const back = ul.load(file);
  back.files['/t/after.jsonl'] = { size: 1 };
  assert.equal(await ul.writer(file).save(back), true);
  const strays = fs.readdirSync(dir).filter((f) => f.endsWith('.tmp'));
  assert.deepEqual(strays, [], `left behind by the stop, and kept by the start: ${strays.join(', ')}`);
});
