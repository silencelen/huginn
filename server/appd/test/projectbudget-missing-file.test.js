'use strict';
// Hostile check of G5 step 3 fix round 1 (be7b6f30), finding 2.
//
// readConversation builds the conversation's `files` afresh from the agent
// listing, and budgetStep REPLACES the ledger's files with it while it KEEPS the
// week's tokens. An agent transcript that is not listed or cannot be stat'ed at
// one look (the storage cleanup gzipped it beside itself; a failed readdir or
// stat; the folder moved for a moment) is simply left out (`continue`), so its
// entry — offset, identity and `hw` — is gone. When the file is back (the
// cleanup's restore: same records, a new file, its mtime kept by futimes), it is
// "new": read from byte 0 with no floor, and every record of this week in it is
// counted a second time. The function's own contract says a file that is gone
// or unreadable "keeps what it had".
//
// Real files in a scratch folder; prices injected; no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const zlib = require('node:zlib');
const b = require('../lib/projectbudget');

const DAY = 24 * 3600 * 1000;
const T0 = 1_760_000_000_000;
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-checks3fix2-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

// One output token is one cent: a record of 100 output tokens is a dollar.
const cents = (byModel) => Object.values(byModel).reduce((a, t) => a + (t.output || 0), 0) / 100;

let n = 0;
function rec(at, { id = `r${++n}`, output = 100, model = 'claude-haiku-4-5' } = {}) {
  return `${JSON.stringify({
    type: 'assistant', requestId: id, uuid: `u-${++n}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model, content: [{ type: 'text', text: 'x' }],
      usage: { input_tokens: 0, output_tokens: output, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`;
}

function conv(name) {
  const dir = path.join(tmp, name);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}

async function lookAt(ledger, members, now, { weeklyUsd = 10, price = cents } = {}) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  for (const m of members) {
    reads.push(await b.readConversation(b.convOf(carried, m.key), { key: m.key, file: m.file, weekStart }, { pause: async () => {} }));
  }
  return b.budgetStep(carried, reads, { now, weeklyUsd, price });
}

test('an agent transcript missing at one look (gzipped by the storage cleanup, then restored) is not counted twice', async () => {
  const c = conv('gone-agent');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  const dir = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  const agent = path.join(dir, 'agent-a1.jsonl');
  fs.writeFileSync(agent, rec(T0 + 1000) + rec(T0 + 2000));
  s = await lookAt(s.ledger, [c], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  assert.ok(b.convOf(s.ledger, c.key).files['agent-a1.jsonl'], 'the agent has its entry');

  // The cleanup compresses it: <file>.jsonl.gz beside it, the .jsonl removed.
  const st = fs.statSync(agent);
  fs.writeFileSync(`${agent}.gz`, zlib.gzipSync(fs.readFileSync(agent)));
  fs.unlinkSync(agent);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.equal(s.spentUsd, 2, 'nothing new was spent');

  // Restored: the same records in a new file, its times given back (cleanup's finishTmp).
  fs.writeFileSync(agent, zlib.gunzipSync(fs.readFileSync(`${agent}.gz`)));
  fs.unlinkSync(`${agent}.gz`);
  fs.utimesSync(agent, st.atime, st.mtime);
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.equal(s.spentUsd, 2, 'the same two calls, counted once');
});

// ---- fix round 2, item 1: an entry is never dropped because one look did not see its file

const W = b.WEEK_MS;

/**
 * Runs [run] with fs[fn] failing with [code] for [target] alone (an error a look may meet once). The fault is the
 * call's, whichever way the look makes it: `statSync` also fails `fs.promises.stat` for the target, `readdirSync`
 * `fs.promises.readdir`, so a look that reads off the loop meets the very same error. (Restated 2026-12-09, when the
 * budget's walk moved its stats off the loop: these tests pinned the error, not the synchronous call.)
 */
async function withFault(target, fn, code, run) {
  const fail = (p) => { const e = new Error(`${code}: injected, ${fn} '${p}'`); e.code = code; return e; };
  const real = fs[fn];
  fs[fn] = function faulty(p, ...rest) {
    if (String(p) === target) throw fail(p);
    return real.call(this, p, ...rest);
  };
  const twin = { statSync: 'stat', readdirSync: 'readdir', lstatSync: 'lstat' }[fn];
  const realAsync = twin ? fs.promises[twin] : null;
  if (twin) {
    fs.promises[twin] = function faultyAsync(p, ...rest) {
      if (String(p) === target) return Promise.reject(fail(p));
      return realAsync.call(this, p, ...rest);
    };
  }
  try { return await run(); } finally { fs[fn] = real; if (twin) fs.promises[twin] = realAsync; }
}

/** A conversation with one agent: one call in the transcript, one in the agent, both this week. */
async function withAgent(name) {
  const c = conv(name);
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  const dir = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  const agent = path.join(dir, 'agent-a1.jsonl');
  fs.writeFileSync(agent, rec(T0 + 1000));
  fs.appendFileSync(c.file, rec(T0 + 1500));
  s = await lookAt(s.ledger, [c], T0 + 2000);
  assert.equal(s.spentUsd, 2);
  return { c, s, dir, agent };
}

const entryText = (ledger, key) => JSON.stringify(b.convOf(ledger, key));
/** A conversation's file entries named [names], as text. */
const filesText = (ledger, key, names) => JSON.stringify(names.map((nm) => b.convOf(ledger, key).files[nm]));

test('the transcript itself missing for one look (gzipped, then restored as a new file) is counted once', async () => {
  const c = conv('gone-top');
  fs.writeFileSync(c.file, rec(T0 - DAY));
  let s = await lookAt(null, [c], T0);
  fs.appendFileSync(c.file, rec(T0 + 1000) + rec(T0 + 2000));
  s = await lookAt(s.ledger, [c], T0 + 3000);
  assert.equal(s.spentUsd, 2);
  const st = fs.statSync(c.file);
  const kept = entryText(s.ledger, c.key);
  fs.writeFileSync(`${c.file}.gz`, zlib.gzipSync(fs.readFileSync(c.file)));
  fs.unlinkSync(c.file);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.equal(s.spentUsd, 2);
  assert.equal(entryText(s.ledger, c.key), kept, 'its entry is as it was');
  fs.writeFileSync(c.file, zlib.gunzipSync(fs.readFileSync(`${c.file}.gz`)));
  fs.unlinkSync(`${c.file}.gz`);
  fs.utimesSync(c.file, st.atime, st.mtime);
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.equal(s.spentUsd, 2, 'the restored copy is read with the old entry\'s floor');
  fs.appendFileSync(c.file, rec(T0 + 6000));
  s = await lookAt(s.ledger, [c], T0 + 7000);
  assert.equal(s.spentUsd, 3, 'and what is written after it counts');
});

// Fix round 3 changed the error rule: an error other than absence holds back the file or folder it
// struck, never the whole conversation — what can be read is counted and read on, what cannot keeps
// its entry as it was, and the conversation is marked partial (projectbudget-partial.test.js).

test('a readdir error other than ENOENT holds back the agents alone: their entries stay, the transcript counts', async () => {
  const { c, s: s0, dir, agent } = await withAgent('readdir-eacces');
  fs.appendFileSync(c.file, rec(T0 + 2500));
  fs.appendFileSync(agent, rec(T0 + 2600));
  const kept = filesText(s0.ledger, c.key, ['agent-a1.jsonl']);
  let s = await withFault(dir, 'readdirSync', 'EACCES', () => lookAt(s0.ledger, [c], T0 + 3000));
  assert.equal(s.spentUsd, 3, 'the transcript\'s new call; the agent\'s waits');
  assert.equal(filesText(s.ledger, c.key, ['agent-a1.jsonl']), kept, 'the agent\'s entry is as it was: no partial replacement');
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.equal(s.spentUsd, 4, 'the next look reads the agent\'s new call, once');
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.equal(s.spentUsd, 4);
});

test('a workflow folder that cannot be read (EIO) holds back the agents the same way', async () => {
  const { c, s: s0, dir } = await withAgent('readdir-eio');
  const wf = path.join(dir, 'workflows', 'wf_1');
  fs.mkdirSync(wf, { recursive: true });
  fs.writeFileSync(path.join(wf, 'agent-w1.jsonl'), rec(T0 + 2100));
  let s = await lookAt(s0.ledger, [c], T0 + 2200);
  assert.equal(s.spentUsd, 3);
  fs.appendFileSync(path.join(wf, 'agent-w1.jsonl'), rec(T0 + 2300));
  fs.appendFileSync(c.file, rec(T0 + 2400));
  const agents = ['agent-a1.jsonl', 'wf_1/agent-w1.jsonl'];
  const kept = filesText(s.ledger, c.key, agents);
  s = await withFault(wf, 'readdirSync', 'EIO', () => lookAt(s.ledger, [c], T0 + 3000));
  assert.equal(s.spentUsd, 4, 'the transcript\'s new call');
  assert.equal(filesText(s.ledger, c.key, agents), kept);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.equal(s.spentUsd, 5);
});

test('a stat error other than ENOENT on an agent holds back that agent alone; ENOENT keeps its entry', async () => {
  const { c, s: s0, agent } = await withAgent('stat-eio');
  fs.appendFileSync(c.file, rec(T0 + 2500));
  fs.appendFileSync(agent, rec(T0 + 2600));
  const kept = filesText(s0.ledger, c.key, ['agent-a1.jsonl']);
  let s = await withFault(agent, 'statSync', 'EIO', () => lookAt(s0.ledger, [c], T0 + 3000));
  assert.equal(s.spentUsd, 3, 'the transcript\'s new call');
  assert.equal(filesText(s.ledger, c.key, ['agent-a1.jsonl']), kept, 'nothing of the agent replaced');
  // Gone between the listing and its stat (ENOENT): the rest of the conversation is read, its entry stays.
  s = await withFault(agent, 'statSync', 'ENOENT', () => lookAt(s.ledger, [c], T0 + 4000));
  assert.equal(s.spentUsd, 3);
  assert.ok(b.convOf(s.ledger, c.key).files['agent-a1.jsonl'], 'the agent keeps its entry');
  s = await lookAt(s.ledger, [c], T0 + 5000);
  assert.equal(s.spentUsd, 4, 'and is read on from it: its new call once');
});

test('a read part of which an error held back says which (`skipped`), so the daemon can say it; absence is not an error', async () => {
  const { c, s, dir, agent } = await withAgent('skipped-code');
  const read = (conv) => b.readConversation(conv, { key: c.key, file: c.file, weekStart: T0 }, { pause: async () => {} });
  const conv = b.convOf(s.ledger, c.key);
  const r1 = await withFault(dir, 'readdirSync', 'EACCES', () => read(conv));
  assert.deepEqual([!!r1.files, r1.skipped], [true, 'EACCES']);
  const r2 = await withFault(agent, 'statSync', 'EIO', () => read(conv));
  assert.deepEqual([!!r2.files, r2.skipped], [true, 'EIO']);
  const r3 = await withFault(c.file, 'statSync', 'EACCES', () => read(conv));
  assert.deepEqual([!!r3.files, r3.skipped], [true, 'EACCES']);
  const r4 = await withFault(c.file, 'statSync', 'ENOENT', () => read(conv));
  assert.deepEqual([r4.files, r4.skipped], [null, undefined], 'a transcript not found holds nothing back');
  const r5 = await read(conv);
  assert.ok(r5.files && r5.skipped === undefined);
});

test('the transcript\'s own stat error (not ENOENT) keeps its entry as it was; its agents count', async () => {
  const { c, s: s0, agent } = await withAgent('stat-top');
  fs.appendFileSync(agent, rec(T0 + 2600));
  fs.appendFileSync(c.file, rec(T0 + 2700));
  const kept = filesText(s0.ledger, c.key, ['.']);
  let s = await withFault(c.file, 'statSync', 'EACCES', () => lookAt(s0.ledger, [c], T0 + 3000));
  assert.equal(s.spentUsd, 3, 'the agent\'s new call');
  assert.equal(filesText(s.ledger, c.key, ['.']), kept);
  s = await lookAt(s.ledger, [c], T0 + 4000);
  assert.equal(s.spentUsd, 4, 'the transcript\'s new call, once');
});

test('an agent not seen in a week\'s looks keeps its entry for the week; next week, one whose calls are all history is let go', async () => {
  const { c, s: s0, agent } = await withAgent('unseen-week');
  const st = fs.statSync(agent);
  const gz = `${agent}.gz`;
  fs.writeFileSync(gz, zlib.gzipSync(fs.readFileSync(agent)));
  fs.unlinkSync(agent);
  let s = await lookAt(s0.ledger, [c], T0 + 3000);
  s = await lookAt(s.ledger, [c], T0 + 2 * DAY);
  assert.ok(b.convOf(s.ledger, c.key).files['agent-a1.jsonl'], 'kept while its calls are this week\'s');
  assert.equal(s.spentUsd, 2);
  s = await lookAt(s.ledger, [c], T0 + W + 1);   // the next week: its calls are history now
  assert.equal(s.spentUsd, 0);
  assert.equal(b.convOf(s.ledger, c.key).files['agent-a1.jsonl'], undefined, 'nothing it held is this week\'s: let go');
  // Restored next week: what it holds is last week's, so nothing of it counts; what follows does.
  fs.writeFileSync(agent, zlib.gunzipSync(fs.readFileSync(gz)));
  fs.unlinkSync(gz);
  fs.utimesSync(agent, st.atime, st.mtime);
  s = await lookAt(s.ledger, [c], T0 + W + 1000);
  assert.equal(s.spentUsd, 0);
  fs.appendFileSync(agent, rec(T0 + W + 2000));
  s = await lookAt(s.ledger, [c], T0 + W + 3000);
  assert.equal(s.spentUsd, 1);
});
