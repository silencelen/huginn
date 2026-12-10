'use strict';
// G5 step 3 fix round 4.
//
// (1) A transcript or an agent that comes back as ANOTHER file (a restore from
// .gz, a copy, a move: a new inode or a new path) with the same bytes where the
// ledger left it reads on from there: nothing is read again, nothing counts
// twice — whatever the records' timestamps say. Only a file that really differs
// there is read again from byte 0 under its timestamp floor, as before.
// (2) A conversation held back by an error keeps its mark (`incomplete`) across
// the week's turn, while the look lists it, until a look reads it with nothing
// held back.
//
// The first test is the hostile check of fix round 3 (4545bc9a), attack (b), as
// the checker wrote it: a record stamped far ahead is filed as of the look and hw
// is capped at the look's time, so the floor of a file read again from byte 0 (a
// restore: new inode) is the FIRST look's time. At the next look the same far
// records are clamped to that look's later clock, which is past the floor: they
// were counted a second time (all but the last 4 request ids).
//
// Real files in a scratch folder; prices injected; no daemon.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const b = require('../lib/projectbudget');

const T0 = 1_760_000_000_000;
const W = b.WEEK_MS;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-checks3fix3-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));
// One output token is one cent: a record of 100 output tokens is a dollar.
const cents = (byModel) => Object.values(byModel).reduce((a, t) => a + (t.output || 0), 0) / 100;
const rec = (at, id, text = 'x') => `${JSON.stringify({
  type: 'assistant', requestId: id, uuid: `u-${id}`, timestamp: new Date(at).toISOString(),
  message: { role: 'assistant', model: 'claude-haiku-4-5', content: [{ type: 'text', text }],
    usage: { input_tokens: 0, output_tokens: 100, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 } },
})}\n`;

async function look(ledger, key, file, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const r = await b.readConversation(b.convOf(carried, key), { key, file, weekStart, now }, { pause: async () => {} });
  return b.budgetStep(carried, [r], { now, weeklyUsd: 1000, price: cents });
}

test('a far-future record re-read from byte 0 at a later look is not counted twice', async () => {
  const key = 'sid-x';
  const file = path.join(tmp, `${key}.jsonl`);
  const far = T0 + 30 * 24 * 3600 * 1000;
  const body = Array.from({ length: 8 }, (_, i) => rec(far + i, `r${i}`)).join('');
  fs.writeFileSync(file, body);
  const s1 = await look(null, key, file, T0);
  assert.strictEqual(s1.spentUsd, 8);
  // restore: same records, new file
  fs.writeFileSync(file + '.new', body);
  fs.renameSync(file + '.new', file);
  const s2 = await look(s1.ledger, key, file, T0 + 3600 * 1000);
  assert.strictEqual(s2.spentUsd, 8);
});

// ---------------------------------------------------------------- the builder's attacks

const FAR = T0 + 30 * 24 * 3600 * 1000;

/** A call with no request id and no uuid: nothing to dedupe it by. */
const bare = (at) => `${JSON.stringify({
  type: 'assistant', timestamp: new Date(at).toISOString(),
  message: { role: 'assistant', model: 'claude-haiku-4-5', content: [{ type: 'text', text: 'x' }],
    usage: { input_tokens: 0, output_tokens: 100, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 } },
})}\n`;

function conv(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}

function agentFile(c, name = 'agent-a1.jsonl') {
  const dir = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  return path.join(dir, name);
}

/** [file] given back as another file (a new inode) with [body]. */
function restore(file, body) {
  fs.writeFileSync(`${file}.new`, body);
  fs.renameSync(`${file}.new`, file);
}

/**
 * One look over [members] at [now]: `{key, file}` read, `{key, unread: true}`
 * present but not read, `{key, file, weekStart}` read against that week.
 */
async function lookAt(ledger, members, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  for (const m of members) {
    if (m.unread) { reads.push({ key: m.key }); continue; }
    reads.push(await b.readConversation(b.convOf(carried, m.key),
      { key: m.key, file: m.file, weekStart: m.weekStart || weekStart, now }, { pause: async () => {} }));
  }
  return { ...b.budgetStep(carried, reads, { now, weeklyUsd: 1000, price: cents }), reads };
}

/** A ledger whose week began at [at], nothing in it yet. */
const begun = (at) => b.budgetStep(null, [], { now: at, weeklyUsd: 1000, price: cents }).ledger;

const entry = (ledger, key, name = '.') => b.convOf(ledger, key).files[name];

/**
 * Runs [run] with every read that covers byte [sector] of a file failing with EIO (a bad sector), whichever way the
 * look reads: `fs.readSync` at a position, or `read(buffer, offset, length, position)` on a handle from
 * `fs.promises.open`. (Restated 2026-12-09, when the budget's walk moved its reads off the loop: this test pinned the
 * failing sector, not the synchronous call.)
 */
async function withBadSector(sector, run) {
  const covers = (at, n) => typeof at === 'number' && at <= sector && sector < at + n;
  const eio = () => Object.assign(new Error('EIO: injected, read'), { code: 'EIO' });
  const realRead = fs.readSync;
  fs.readSync = function read(fd, buf, off, n, at) {
    if (covers(at, n)) throw eio();
    return realRead.call(this, fd, buf, off, n, at);
  };
  const realOpen = fs.promises.open;
  fs.promises.open = async function open(...a) {
    const fh = await realOpen.apply(this, a);
    const realHandleRead = fh.read;
    fh.read = function read(buf, off, n, at) {
      if (covers(at, n)) return Promise.reject(eio());
      return realHandleRead.apply(fh, arguments);
    };
    return fh;
  };
  try { return await run(); } finally { fs.readSync = realRead; fs.promises.open = realOpen; }
}

test('a copy that grew reads on from where the ledger left it: nothing read again, the new calls count once', async () => {
  const c = conv('grown-copy');
  const body = Array.from({ length: 8 }, (_, i) => rec(FAR + i, `g${i}`)).join('');
  fs.writeFileSync(c.file, body);
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 8);
  const added = rec(T0 + 2 * 3600e3, 'g8') + rec(T0 + 2 * 3600e3 + 1, 'g9');
  restore(c.file, body + added);
  s = await lookAt(s.ledger, [c], T0 + 3 * 3600e3);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [10, Buffer.byteLength(added)], 'only the added bytes are read');
  const st = fs.statSync(c.file);
  assert.equal(entry(s.ledger, c.key).node, `${st.dev}:${st.ino}`, 'the entry names the file it reads now');
  s = await lookAt(s.ledger, [c], T0 + 4 * 3600e3);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [10, 0]);
});

test('calls with no request id, stamped far ahead, given back as another file: counted once', async () => {
  const c = conv('bare-ids');
  const body = Array.from({ length: 6 }, (_, i) => bare(FAR + i)).join('');
  fs.writeFileSync(c.file, body);
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 6);
  restore(c.file, body);
  s = await lookAt(s.ledger, [c], T0 + 3600e3);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [6, 0]);
  restore(c.file, body);
  s = await lookAt(s.ledger, [c], T0 + 2 * 3600e3);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [6, 0], 'a second restore, still once');
});

test('a file that differs where the ledger left it (same length) is read again from byte 0 under its floor', async () => {
  const c = conv('differs-at-end');
  const ledger = begun(T0);
  fs.writeFileSync(c.file, rec(T0 + 1000, 'a1') + rec(T0 + 2000, 'b1'));
  let s = await lookAt(ledger, [c], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  const other = rec(T0 + 1000, 'a1') + rec(T0 + 5000, 'b2');
  assert.equal(Buffer.byteLength(other), fs.statSync(c.file).size, 'the same length: only the bytes say it differs');
  restore(c.file, other);
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [3, Buffer.byteLength(other)], 'read whole; a1 under the floor, b2 new');
});

test('request records after the last call (stepped over, never parsed) do not hide the place: a restore reads on', async () => {
  const c = conv('request-tail');
  const request = (at) => `${JSON.stringify({ type: 'api-request', timestamp: new Date(at).toISOString(), body: 'q'.repeat(100 * 1024) })}\n`;
  const body = Array.from({ length: 8 }, (_, i) => rec(FAR + i, `q${i}`)).join('') + request(T0 + 10) + request(T0 + 20);
  fs.writeFileSync(c.file, body);
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 8);
  assert.equal(entry(s.ledger, c.key).off, Buffer.byteLength(body), 'read to its end');
  restore(c.file, body);
  s = await lookAt(s.ledger, [c], T0 + 3600e3);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [8, 0]);
});

test('a copy shorter than the place is another file: read again from byte 0 under its floor', async () => {
  const c = conv('shorter-copy');
  const ledger = begun(T0);
  const first = rec(T0 + 1000, 'c1');
  fs.writeFileSync(c.file, first + rec(T0 + 2000, 'c2'));
  let s = await lookAt(ledger, [c], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  restore(c.file, first);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [2, Buffer.byteLength(first)], 'read whole, nothing new in it');
  fs.appendFileSync(c.file, rec(T0 + 5000, 'c3'));
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.equal(s.spentUsd, 3);
});

test('an agent given back as another file reads on from where it was: nothing counted twice', async () => {
  const c = conv('agent-restored');
  fs.writeFileSync(c.file, rec(T0 + 1000, 'top1'));
  const a = agentFile(c);
  const body = Array.from({ length: 8 }, (_, i) => rec(FAR + i, `ag${i}`)).join('');
  fs.writeFileSync(a, body);
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 9);
  restore(a, body);
  s = await lookAt(s.ledger, [c], T0 + 3600e3);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [9, 0]);
});

test('a conversation moved with its agents (the same bytes at another path) reads on; what is added after counts once', async () => {
  const c = conv('moved-from');
  fs.writeFileSync(c.file, Array.from({ length: 8 }, (_, i) => rec(FAR + i, `mt${i}`)).join(''));
  fs.writeFileSync(agentFile(c), Array.from({ length: 8 }, (_, i) => rec(FAR + 100 + i, `ma${i}`)).join(''));
  let s = await lookAt(null, [c], T0);
  assert.equal(s.spentUsd, 16);
  const dir = path.join(tmp, 'moved-to');
  fs.renameSync(path.dirname(c.file), dir);
  const moved = { key: c.key, file: path.join(dir, path.basename(c.file)) };
  s = await lookAt(s.ledger, [moved], T0 + 3600e3);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes], [16, 0], 'nothing read again at the new path');
  assert.equal(entry(s.ledger, c.key).path, moved.file);
  fs.appendFileSync(moved.file, rec(T0 + 2 * 3600e3, 'mt8'));
  s = await lookAt(s.ledger, [moved], T0 + 3 * 3600e3);
  assert.equal(s.spentUsd, 17);
});

test('a copy whose read fails partway keeps what it read through under its new name; the next look reads on', async () => {
  const c = conv('copy-bad-sector');
  const body = rec(T0 + 1000, 'k1', 'p'.repeat(1900 * 1024));
  fs.writeFileSync(c.file, body);
  let s = await lookAt(begun(T0), [c], T0 + 2000);
  assert.equal(s.spentUsd, 1);
  const k2 = rec(T0 + 3000, 'k2', 'p'.repeat(1900 * 1024));
  const grown = body + k2 + rec(T0 + 4000, 'k3', 'p'.repeat(400 * 1024));
  restore(c.file, grown);
  const sector = Buffer.byteLength(grown) - 50;   // in k3, past the step that reads k2
  s = await withBadSector(sector, () => lookAt(s.ledger, [c], T0 + 5000));
  const st = fs.statSync(c.file);
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [2, true, 'EIO']);
  assert.deepEqual([entry(s.ledger, c.key).node, entry(s.ledger, c.key).off],
    [`${st.dev}:${st.ino}`, Buffer.byteLength(body + k2)]);
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.deepEqual([s.spentUsd, s.incomplete], [3, false]);
});

// Fix round 5: the print is a chain over every record before the place, so a read
// that goes on from a place it has no chain for cannot vouch for the bytes before
// it: the entry stays without one, and a restore is no match (read again from byte
// 0 under its floor). That read starts the chain; the next restore reads on.
test('a ledger written before the chain: a read going on cannot vouch for the bytes before it; a restore is read again under its floor, which chains it', async () => {
  const c = conv('old-ledger');
  const body = Array.from({ length: 8 }, (_, i) => rec(T0 + 1000 + i, `o${i}`)).join('');
  fs.writeFileSync(c.file, body);
  let s = await lookAt(begun(T0), [c], T0 + 2000);
  assert.equal(s.spentUsd, 8);
  const old = JSON.parse(JSON.stringify(s.ledger));
  delete old.convs[c.key].files['.'].fp;
  s = await lookAt(old, [c], T0 + 3000);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes, entry(s.ledger, c.key).fp], [8, 0, null], 'quiet: nothing read, no chain');
  const more = rec(T0 + 4000, 'o8');
  fs.appendFileSync(c.file, more);
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.deepEqual([s.spentUsd, s.reads[0].bytes, entry(s.ledger, c.key).fp], [9, Buffer.byteLength(more), null],
    'read on: a chain of what it read would not cover what it did not');
  restore(c.file, body + more);
  s = await lookAt(s.ledger, [c], T0 + 6000);
  assert.deepEqual([s.spentUsd, s.reads[0].checked, s.reads[0].bytes], [9, 0, Buffer.byteLength(body + more)],
    'no chain, no match: read again from byte 0, all of it under its floor');
  assert.match(entry(s.ledger, c.key).fp, /^[0-9a-f]{32}$/, 'that read starts the chain');
  restore(c.file, body + more);
  s = await lookAt(s.ledger, [c], T0 + 7000);
  assert.deepEqual([s.spentUsd, s.reads[0].checked, s.reads[0].bytes], [9, Buffer.byteLength(body + more), 0], 'checked once, read on');
});

test('a damaged print is no print: the conversation is kept, nothing counted twice, nothing thrown', async () => {
  const c = conv('bad-print');
  fs.writeFileSync(c.file, rec(T0 + 1000, 'd1') + rec(T0 + 2000, 'd2'));
  const first = await lookAt(begun(T0), [c], T0 + 3000);
  assert.equal(first.spentUsd, 2);
  for (const bad of ['zz', 42, {}, ['x'], 'a'.repeat(31), null]) {
    const l = JSON.parse(JSON.stringify(first.ledger));
    l.convs[c.key].files['.'].fp = bad;
    const s = await lookAt(l, [c], T0 + 4000);
    assert.deepEqual([s.spentUsd, s.reads[0].bytes], [2, 0], JSON.stringify(bad));
    assert.equal(entry(s.ledger, c.key).off, fs.statSync(c.file).size);
  }
});

// ---------------------------------------------- (2) the mark across the week's turn

/** Its agents' folder made unreadable for good: a link to itself (readdir: ELOOP). */
function breakAgents(c) {
  const conversationDir = path.join(path.dirname(c.file), c.key);
  fs.mkdirSync(conversationDir, { recursive: true });
  fs.symlinkSync('subagents', path.join(conversationDir, 'subagents'));
}
function mendAgents(c) {
  const link = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.unlinkSync(link);
  fs.mkdirSync(link);
}

// Fix round 5: the mark goes on over the turn only with a conversation the look
// still lists (projectbudget-unlisted-mark.test.js: one no longer listed is let go,
// mark and all, when it holds nothing of the week that begins).
test('a held-back conversation the look lists but does not read at the week\'s turn keeps its mark until a read holds nothing back', async () => {
  const held = conv('turn-held');
  const other = conv('turn-other');
  fs.writeFileSync(held.file, rec(T0 + 1000, 'h1'));
  fs.writeFileSync(other.file, rec(T0 + 1000, 'o1'));
  breakAgents(held);
  let s = await lookAt(begun(T0), [held, other], T0 + 2000);
  assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [2, true, 'ELOOP']);
  // The week turns; the look lists it but does not read it.
  s = await lookAt(s.ledger, [{ key: held.key, unread: true }, other], T0 + W + 10);
  assert.equal(s.incomplete, true, 'listed, not read: its problem may persist');
  assert.equal(b.convOf(s.ledger, held.key).partial, true);
  // The view (no look) lists nothing and lets nothing go: it says the same.
  const view = b.budgetStep(JSON.parse(JSON.stringify(s.ledger)), null, { now: T0 + 2 * W, weeklyUsd: 1000, price: cents });
  assert.equal(view.incomplete, true);
  // Read at the next turn, and still held back: marked.
  s = await lookAt(s.ledger, [held, other], T0 + 2 * W + 10);
  assert.deepEqual([s.incomplete, s.reads[0].skipped], [true, 'ELOOP']);
  // Read with nothing held back: the mark goes.
  mendAgents(held);
  s = await lookAt(s.ledger, [held, other], T0 + 2 * W + 20);
  assert.deepEqual([s.incomplete, s.reads[0].skipped], [false, undefined]);
  assert.equal(b.convOf(s.ledger, held.key).partial, undefined);
});

test('a held-back conversation whose read was taken against the week before keeps its mark at the turn', async () => {
  const held = conv('turn-stale-read');
  fs.writeFileSync(held.file, rec(T0 + 1000, 's1'));
  breakAgents(held);
  let s = await lookAt(begun(T0), [held], T0 + 2000);
  assert.equal(s.incomplete, true);
  // Mended, and read clean, but against the old week: a read the ledger does not take.
  mendAgents(held);
  s = await lookAt(s.ledger, [{ ...held, weekStart: T0 }], T0 + W + 10);
  assert.equal(s.reads[0].skipped, undefined);
  assert.equal(s.incomplete, true, 'nothing of that read was taken: what it held back is held back still');
  s = await lookAt(s.ledger, [held], T0 + W + 20);
  assert.equal(s.incomplete, false);
});
