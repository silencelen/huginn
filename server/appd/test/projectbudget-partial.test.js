'use strict';
// Hostile check of G5 step 3 fix round 2 (85acf487), finding 1 (fixed in round 3: see the tests after it).
//
// readConversation answers `files: null` + `skipped` when a folder or a file of
// the conversation fails with an error other than ENOENT/ENOTDIR, and budgetStep
// then changes NOTHING of that conversation, its main transcript included. An
// error that does not pass (a folder the daemon may not read, a bad sector: EIO,
// here a link to itself: ELOOP, since root bypasses permissions) holds it back at
// EVERY look: the member's spend never reaches the week, no threshold is ever
// said, and budgetStep's answer (so the dashboard's `budget`) carries nothing
// that says the figure leaves a conversation out — the daemon only logs it once.
// And while it is held, each look reads its transcript again from the last good
// offset: the cost grows with the time held, not with the new bytes.
//
// Real files in a scratch folder; prices injected; no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const b = require('../lib/projectbudget');

const T0 = 1_760_000_000_000;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-checks3fix2-1-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

// One output token is one cent: a record of 100 output tokens is a dollar.
const cents = (byModel) => Object.values(byModel).reduce((a, t) => a + (t.output || 0), 0) / 100;

let n = 0;
function rec(at) {
  n += 1;
  return `${JSON.stringify({
    type: 'assistant', requestId: `r${n}`, uuid: `u-${n}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model: 'claude-haiku-4-5', content: [{ type: 'text', text: 'x'.repeat(2000) }],
      usage: { input_tokens: 0, output_tokens: 100, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`;
}

function conv(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}

/** Its agents' folder made unreadable for good: a link to itself (readdir: ELOOP). */
function breakAgents(c) {
  const conversationDir = path.join(path.dirname(c.file), c.key);
  fs.mkdirSync(conversationDir, { recursive: true });
  fs.symlinkSync('subagents', path.join(conversationDir, 'subagents'));
}

async function lookAt(ledger, members, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  for (const m of members) {
    reads.push(await b.readConversation(b.convOf(carried, m.key), { key: m.key, file: m.file, weekStart }, { pause: async () => {} }));
  }
  const step = b.budgetStep(carried, reads, { now, weeklyUsd: 10, price: cents });
  return { ...step, reads };
}

test('a conversation held back at every look is either counted or flagged in the answer', async () => {
  const ok = conv('fine');
  const held = conv('held');
  fs.writeFileSync(ok.file, '');
  fs.writeFileSync(held.file, '');
  breakAgents(held);
  let s = await lookAt(null, [ok, held], T0);
  // The week: $1 by the readable one, $6 by the held one's main transcript (which reads fine).
  fs.appendFileSync(ok.file, rec(T0 + 1000));
  for (let i = 1; i <= 6; i++) fs.appendFileSync(held.file, rec(T0 + i * 1000));
  for (let look = 1; look <= 5; look++) s = await lookAt(s.ledger, [ok, held], T0 + 60_000 * look);
  assert.equal(s.reads[1].skipped, 'ELOOP', 'the held one is held back by its agents folder');
  const flagged = Object.keys(s).filter((k) => /held|skip|stale|incomplete|partial/i.test(k) && s[k]);
  assert.ok(s.spentUsd === 7 || flagged.length > 0,
    `after five looks the week says $${s.spentUsd} of the $7 spent, and nothing in the answer `
    + `(${Object.keys(s).join(', ')}) says a conversation was left out`);
});

test('while a conversation is held back, a look reads only its new bytes', async () => {
  const c = conv('regrow');
  fs.writeFileSync(c.file, '');
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + 1000));
  s = await lookAt(s.ledger, [c], T0 + 2000);
  assert.equal(s.spentUsd, 1, 'read while its folder was fine');
  breakAgents(c);
  const perLook = Buffer.byteLength(rec(T0 + 3000));
  fs.appendFileSync(c.file, rec(T0 + 3000));
  let last = 0;
  for (let look = 1; look <= 6; look++) {
    fs.appendFileSync(c.file, rec(T0 + 3000 + look * 1000));
    s = await lookAt(s.ledger, [c], T0 + 3500 + look * 1000);
    last = s.reads[0].bytes;
  }
  assert.ok(last <= 2 * perLook,
    `the sixth held look read ${last} bytes of its transcript for ${perLook} new ones: everything since it was held, every look`);
});

// ---- fix round 3, item 1: what can be read is counted and read on; what cannot keeps its entry as it
// was; the answer says the figure may be incomplete (`incomplete`, from the ledger's `partial` mark)
// until a look reads the conversation whole. Each file stands alone: the listing, the transcript's
// stat, an agent's stat, an open, a read partway through.

const PAD = (kb) => 'x'.repeat(kb * 1024);

/** A call of 100 output tokens (a dollar) at [at], its text [text]. */
function call(at, text = 'x') {
  n += 1;
  return `${JSON.stringify({
    type: 'assistant', requestId: `q${n}`, uuid: `v-${n}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model: 'claude-haiku-4-5', content: [{ type: 'text', text }],
      usage: { input_tokens: 0, output_tokens: 100, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`;
}

// The three helpers below meet a fault however the look makes the call (restated 2026-12-09, when the budget's walk
// moved its reads off the loop: these tests pinned the error and the bad sector, not the synchronous call). A fault on
// `statSync` / `openSync` / `readdirSync` / `lstatSync` also fails `fs.promises.stat` / `open` / `readdir` / `lstat`
// for the target; a bad sector also fails `read()` on handles `fs.promises.open` gives for the target, counted with
// the synchronous reads (`withBadSector`) or judged by the same position (`withBadSectorAt`).

/** Runs [run] with fs[fn] failing with [code] for [target] alone. */
async function withFault(target, fn, code, run) {
  const fail = (p) => { const e = new Error(`${code}: injected, ${fn} '${p}'`); e.code = code; return e; };
  const real = fs[fn];
  fs[fn] = function faulty(p, ...rest) {
    if (String(p) === target) throw fail(p);
    return real.call(this, p, ...rest);
  };
  const twin = { statSync: 'stat', openSync: 'open', readdirSync: 'readdir', lstatSync: 'lstat' }[fn];
  const realAsync = twin ? fs.promises[twin] : null;
  if (twin) {
    fs.promises[twin] = function faultyAsync(p, ...rest) {
      if (String(p) === target) return Promise.reject(fail(p));
      return realAsync.call(this, p, ...rest);
    };
  }
  try { return await run(); } finally { fs[fn] = real; if (twin) fs.promises[twin] = realAsync; }
}

/** Runs [run] with the handles `fs.promises.open` gives for [target] reading through [fail] (null: read as usual). */
function wrapHandles(target, fail) {
  const realOpen = fs.promises.open;
  fs.promises.open = async function open(p, ...rest) {
    const fh = await realOpen.call(this, p, ...rest);
    if (String(p) !== target) return fh;
    const realHandleRead = fh.read;
    fh.read = function read(buf, off, len, at) {
      const e = fail(at, len);
      if (e) return Promise.reject(e);
      return realHandleRead.apply(fh, arguments);
    };
    return fh;
  };
  return () => { fs.promises.open = realOpen; };
}

/** Runs [run] with every read of [target] from its [nth] on (over every descriptor opened on it) failing: a bad sector. */
async function withBadSector(target, nth, run) {
  const real = { openSync: fs.openSync, readSync: fs.readSync, closeSync: fs.closeSync };
  const fds = new Set();
  let reads = 0;
  const eio = () => Object.assign(new Error('EIO: injected, read'), { code: 'EIO' });
  fs.openSync = function open(p, ...rest) {
    const fd = real.openSync.call(this, p, ...rest);
    if (String(p) === target) fds.add(fd);
    return fd;
  };
  fs.closeSync = function close(fd) { fds.delete(fd); return real.closeSync.call(this, fd); };
  fs.readSync = function read(fd, ...rest) {
    if (fds.has(fd) && ++reads >= nth) throw eio();
    return real.readSync.call(this, fd, ...rest);
  };
  const unwrap = wrapHandles(target, () => (++reads >= nth ? eio() : null));
  try { return await run(); } finally { Object.assign(fs, real); unwrap(); }
}

/** Runs [run] with every read of [target] that covers byte [pos] failing: a bad sector at that place. */
async function withBadSectorAt(target, pos, run) {
  const real = { openSync: fs.openSync, readSync: fs.readSync, closeSync: fs.closeSync };
  const fds = new Set();
  const covers = (at, len) => typeof at === 'number' && at <= pos && pos < at + len;
  const eio = () => Object.assign(new Error('EIO: injected, read'), { code: 'EIO' });
  fs.openSync = function open(p, ...rest) {
    const fd = real.openSync.call(this, p, ...rest);
    if (String(p) === target) fds.add(fd);
    return fd;
  };
  fs.closeSync = function close(fd) { fds.delete(fd); return real.closeSync.call(this, fd); };
  fs.readSync = function read(fd, buf, off, len, at) {
    if (fds.has(fd) && covers(at, len)) throw eio();
    return real.readSync.call(this, fd, buf, off, len, at);
  };
  const unwrap = wrapHandles(target, (at, len) => (covers(at, len) ? eio() : null));
  try { return await run(); } finally { Object.assign(fs, real); unwrap(); }
}

function agentFile(c, name = 'agent-a1.jsonl') {
  const dir = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  return path.join(dir, name);
}

const entryOf = (ledger, key, name) => JSON.stringify(b.convOf(ledger, key).files[name]);

test('an agents folder that cannot be listed: the transcript counts and reads on, the agents keep their entries, the answer says incomplete', async () => {
  const c = conv('list-eio');
  fs.writeFileSync(c.file, call(T0 + 1000));
  const a = agentFile(c);
  fs.writeFileSync(a, call(T0 + 1100));
  let s = await lookAt(null, [c], T0);
  assert.deepEqual([s.spentUsd, s.incomplete], [2, false]);
  const agentWas = entryOf(s.ledger, c.key, 'agent-a1.jsonl');
  fs.appendFileSync(c.file, call(T0 + 2000));
  fs.appendFileSync(a, call(T0 + 2100));
  for (const code of ['EIO', 'EACCES']) {
    s = await withFault(path.dirname(a), 'readdirSync', code, () => lookAt(s.ledger, [c], T0 + 3000));
    assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [3, true, code],
      'the transcript\'s new call counts; the agent\'s waits for a listing');
    assert.equal(entryOf(s.ledger, c.key, 'agent-a1.jsonl'), agentWas, 'the agent\'s entry is as it was');
  }
  assert.equal(s.reads[0].bytes, 0, 'the second held look read nothing already counted');
  // Read back as a restart reads it, in the dashboard's view (no look): still incomplete.
  const view = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: T0 + 4000, weeklyUsd: 10, price: cents });
  assert.deepEqual([view.spentUsd, view.incomplete], [3, true]);
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [4, false, undefined], 'listed again: the agent\'s call, once');
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.deepEqual([s.spentUsd, s.incomplete], [4, false]);
});

test('an agent whose stat fails keeps its entry; the transcript and the other agents count; its call counts once when it reads', async () => {
  const c = conv('agent-stat-eio');
  fs.writeFileSync(c.file, call(T0 + 1000));
  const a1 = agentFile(c, 'agent-a1.jsonl');
  const a2 = agentFile(c, 'agent-a2.jsonl');
  fs.writeFileSync(a1, call(T0 + 1100));
  fs.writeFileSync(a2, call(T0 + 1200));
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 3);
  const a1Was = entryOf(s.ledger, c.key, 'agent-a1.jsonl');
  for (const f of [c.file, a1, a2]) fs.appendFileSync(f, call(T0 + 2000));
  s = await withFault(a1, 'statSync', 'EIO', () => lookAt(s.ledger, [c], T0 + 3000));
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [5, true, 'EIO']);
  assert.equal(entryOf(s.ledger, c.key, 'agent-a1.jsonl'), a1Was);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.deepEqual([s.spentUsd, s.incomplete], [6, false]);
});

test('a transcript whose own stat fails keeps its entry; its agents count; its call counts once when it reads', async () => {
  const c = conv('top-stat-eacces');
  fs.writeFileSync(c.file, call(T0 + 1000));
  const a = agentFile(c);
  fs.writeFileSync(a, call(T0 + 1100));
  let s = await lookAt(null, [c], T0);
  const topWas = entryOf(s.ledger, c.key, '.');
  fs.appendFileSync(c.file, call(T0 + 2000));
  fs.appendFileSync(a, call(T0 + 2100));
  s = await withFault(c.file, 'statSync', 'EACCES', () => lookAt(s.ledger, [c], T0 + 3000));
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [3, true, 'EACCES']);
  assert.equal(entryOf(s.ledger, c.key, '.'), topWas);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.deepEqual([s.spentUsd, s.incomplete], [4, false]);
});

test('a file that cannot be opened is held back and said, never read as an empty one', async () => {
  const c = conv('open-eacces');
  fs.writeFileSync(c.file, call(T0 + 1000));
  const a = agentFile(c);
  fs.writeFileSync(a, call(T0 + 1100));
  let s = await withFault(a, 'openSync', 'EACCES', () => lookAt(null, [c], T0));
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [1, true, 'EACCES']);
  assert.equal(b.convOf(s.ledger, c.key).files['agent-a1.jsonl'], undefined, 'no entry for a file never read');
  s = await lookAt(s.ledger, [c], T0 + 2000);
  assert.deepEqual([s.spentUsd, s.incomplete], [2, false]);
});

test('a read that fails partway keeps what it read through, adds nothing of the failed step, and the next look reads on from there', async () => {
  const c = conv('bad-sector');
  fs.writeFileSync(c.file, call(T0 + 1000));
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 1);
  // A look reads 2 MiB a step: B fills most of the first, C runs past its end.
  const C = call(T0 + 3000, PAD(400));
  fs.appendFileSync(c.file, call(T0 + 2000, PAD(1900)) + C);
  s = await withBadSector(c.file, 2, () => lookAt(s.ledger, [c], T0 + 4000));
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [2, true, 'EIO'], 'B, read through; nothing of C');
  s = await withBadSector(c.file, 1, () => lookAt(s.ledger, [c], T0 + 5000));
  assert.deepEqual([s.spentUsd, s.incomplete], [2, true], 'still failing: nothing counted twice, nothing lost');
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.deepEqual([s.spentUsd, s.incomplete], [3, false]);
  assert.equal(s.reads[0].bytes, Buffer.byteLength(C), 'only C is read: B is not read again');
});

test('a file read again from byte 0 that fails partway is held back whole: its old entry and floor stay, nothing counts twice', async () => {
  const c = conv('bad-sector-restart');
  fs.writeFileSync(c.file, call(T0 + 1000, PAD(1900)));
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 1);
  const was = entryOf(s.ledger, c.key, '.');
  // Another file now (made beside it, then renamed over it: a new inode), with one more call past the first step.
  // Its first call is the same call (id, time) in other bytes, so it is not a copy (fix round 4: a copy reads on
  // from the old place): it is read again from byte 0. The bad sector lies past the first step, in the new call.
  const other = fs.readFileSync(c.file, 'utf8').replace(/x{1024,}/g, (m) => 'y'.repeat(m.length));
  fs.writeFileSync(`${c.file}.new`, other + call(T0 + 2000, PAD(400)));
  fs.renameSync(`${c.file}.new`, c.file);
  const sector = fs.statSync(c.file).size - 100;
  assert.ok(sector > 2 * 1024 * 1024, 'past the first step');
  s = await withBadSectorAt(c.file, sector, () => lookAt(s.ledger, [c], T0 + 3000));
  assert.ok(s.reads[0].bytes > 0, 'the first step was read through before the bad sector');
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [1, true, 'EIO']);
  assert.equal(entryOf(s.ledger, c.key, '.'), was, 'as it was: the next look starts again under the same floor');
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.deepEqual([s.spentUsd, s.incomplete], [2, false], 'the first call once, the new one once');
});

test('the mark is the week\'s: the view keeps it past the week\'s end, a look begins the next week unmarked and marks again what it still holds back', async () => {
  const W = b.WEEK_MS;
  const held = conv('mark-held');
  const goneTop = conv('mark-gone');
  for (const c of [held, goneTop]) {
    fs.writeFileSync(c.file, call(T0 + 1000));
    agentFile(c);
  }
  let s = await withFault(path.dirname(agentFile(goneTop)), 'readdirSync', 'EIO',
    () => withFault(path.dirname(agentFile(held)), 'readdirSync', 'EIO', () => lookAt(null, [held, goneTop], T0)));
  assert.deepEqual([s.spentUsd, s.incomplete], [2, true]);
  // The week ends. Before any look the view still says what the last look found.
  const view = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: T0 + W + 10, weeklyUsd: 10, price: cents });
  assert.equal(view.incomplete, true);
  // A member's transcript is gone for good (compressed when it ended): nothing of it can be read, nor held back.
  fs.renameSync(goneTop.file, `${goneTop.file}.away`);
  s = await withFault(path.dirname(agentFile(held)), 'readdirSync', 'EIO', () => lookAt(s.ledger, [held, goneTop], T0 + W + 20));
  assert.equal(s.incomplete, true, 'the one still held back is marked again');
  assert.equal(b.convOf(s.ledger, goneTop.key).partial, undefined, 'the gone one is not left marked for good');
  s = await lookAt(s.ledger, [held, goneTop], T0 + W + 30);
  assert.equal(s.incomplete, false);
});
