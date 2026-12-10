'use strict';
// Overlapping walks of one session share EVERY step's outcome
// (lib/sessiongraph.js advance()): a step that parsed something, a step that
// found no whole line up to where it read, and a step whose read failed. A step
// that found no whole line is remembered on its cursor, so neither a waiter nor
// the next walk reads the same unfinished line again until the file has grown
// past it, or changed under it. A failure is shared with the walks that came
// before the failing read began; the walks that came while it was already
// under way read once more, together.
//
// Synthetic transcripts in temp dirs and the module called directly: no daemon
// is started, nothing outside the temp dirs is read. Every step read goes
// through fs.promises.open, which the tests wrap to count the bytes read per
// file, to fail a read, or to change a file right after a step read it.
// A test named "(guard)" can pass before the fix too and stays as a fence.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const sg = require(path.join(__dirname, '..', 'lib', 'sessiongraph'));

const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });

const scratch = [];
after(() => { for (const d of scratch) fs.rmSync(d, { recursive: true, force: true }); });
function tmp() { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'sg-stepping-fix-')); scratch.push(d); return d; }

const MB = 1024 * 1024;
const KB = 1024;
const STEP = 2 * MB;
const T0 = Date.parse('2026-12-09T12:00:00.000Z');
const NOW = T0 + 10_000_000;
const iso = (s) => new Date(T0 + s * 1000).toISOString();
const SID = '0a1b2c3d-0000-4000-8000-00000000f001';
const AID = 'a0000000000000f01';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const userLine = (tag, s, pad, side) => JSON.stringify({
  type: 'user', timestamp: iso(s), uuid: `${tag}-u${s}`, ...(side ? { isSidechain: true } : {}),
  message: { role: 'user', content: `ask ${tag} ${s} ${'u'.repeat(pad)}` },
});
const asstLine = (tag, s, pad, side) => JSON.stringify({
  type: 'assistant', timestamp: iso(s), uuid: `${tag}-a${s}`, requestId: `req-${tag}-${s}`,
  ...(side ? { isSidechain: true } : {}),
  message: {
    id: `msg-${tag}-${s}`, role: 'assistant', model: 'claude-opus-4-1',
    content: s % 4 === 1
      ? [{ type: 'tool_use', id: `toolu-${tag}-${s}`, name: 'Read', input: { file_path: `/w/f${s}.txt` } }, { type: 'text', text: 'a'.repeat(pad) }]
      : [{ type: 'text', text: 'a'.repeat(pad) }],
    usage: { input_tokens: 10 + s, output_tokens: 5 + (s % 7), cache_read_input_tokens: s, cache_creation_input_tokens: 2 },
  },
});

/** About `bytes` of whole lines of `each` bytes, user and assistant in turn. */
function lines(tag, bytes, { each = 100 * KB, side = false, from = 0 } = {}) {
  const out = [];
  let n = 0;
  for (let s = from; n < bytes; s++) {
    const l = s % 2 ? asstLine(tag, s, each, side) : userLine(tag, s, each, side);
    out.push(l);
    n += l.length + 1;
  }
  return out.join('\n') + '\n';
}

/** The first `bytes` of a long user line, with no newline: a line still being written. */
function unfinished(tag, bytes, side = false) {
  return userLine(tag, 9999, bytes + 200, side).slice(0, bytes);
}

/** An agent transcript: its task line, then about `bytes` of records. */
function agentText(tag, bytes) {
  const head = JSON.stringify({
    type: 'user', isSidechain: true, agentId: tag, timestamp: iso(0), uuid: `${tag}-task`,
    message: { role: 'user', content: `Task ${tag}` },
  });
  return head + '\n' + lines(tag, bytes, { side: true, from: 1 });
}

function writeStore(dir, sid, parentText, agents = []) {
  const file = path.join(dir, `${sid}.jsonl`);
  fs.writeFileSync(file, parentText);
  const sub = path.join(dir, sid, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  const agentFiles = agents.map(({ id, text }) => {
    const f = path.join(sub, `agent-${id}.jsonl`);
    fs.writeFileSync(f, text);
    fs.writeFileSync(path.join(sub, `agent-${id}.meta.json`), JSON.stringify({ agentType: 'general-purpose', description: `Fix ${id}`, spawnDepth: 1 }));
    return f;
  });
  return { file, agentFiles };
}

/**
 * fs.promises.open, watched for `paths`: the bytes read per file, and
 * `hook(file, args, when)` around each read of one ('before' may wait or throw;
 * 'after' runs once the bytes are in the reader's buffer, before it sees them).
 */
function watchReads(paths, hook = null) {
  const realOpen = fs.promises.open;
  const bytes = new Map();
  fs.promises.open = async function watchedOpen(p, ...rest) {
    const fh = await realOpen.call(fs.promises, p, ...rest);
    const file = String(p);
    if (!paths.includes(file)) return fh;
    const realRead = fh.read.bind(fh);
    fh.read = async (...a) => {
      if (hook) await hook(file, a, 'before');
      const r = await realRead(...a);
      bytes.set(file, (bytes.get(file) || 0) + r.bytesRead);
      if (hook) await hook(file, a, 'after');
      return r;
    };
    return fh;
  };
  return {
    bytes,
    of: (f) => bytes.get(f) || 0,
    restore() { fs.promises.open = realOpen; },
  };
}

const isStepRead = (a) => a[2] === STEP;   // a step's first read asks for a whole STEP when one is left
function eio() { return Object.assign(new Error('EIO: i/o error, read'), { code: 'EIO', errno: -5, syscall: 'read' }); }

const g = (file, sid = SID) => sg.sessionGraphAsync(file, sid, { now: NOW });
const o = (file, sid = SID) => sg.sessionOverviewAsync(file, sid, { now: NOW });
/** A lone walk of the files as they are now, from an empty cache. */
async function cold(file, overview = false) { sg.resetCache(); return (overview ? o : g)(file); }

// ---------------------------------------------------------------- no whole line

test('a cold walk reads a session\'s unfinished last line once, and a walk of it unchanged reads none of it', async (t) => {
  const dir = tmp();
  const { file } = writeStore(dir, SID, lines('t', 1 * MB) + unfinished('t', 3 * MB));
  const size = fs.statSync(file).size;
  const w = watchReads([file]);
  try {
    sg.resetCache();
    const want = await g(file);
    const first = w.of(file);
    w.bytes.clear();
    const again = await g(file);
    const card = await o(file);
    const later = w.of(file);
    t.diagnostic(`a ${size}-byte session: the cold walk read ${first} bytes, a graph and an overview of it unchanged ${later}`);
    assert.deepStrictEqual(again, want, 'the walk of the unchanged session answers as the cold walk did');
    assert.deepStrictEqual(card, await cold(file, true), 'the overview answers as a cold one');
    assert.ok(first <= size + STEP, `the cold walk read ${first} bytes of a ${size}-byte session: its unfinished line twice (the walk and its catch-up)`);
    assert.strictEqual(later, 0, `walks of the unchanged session read ${later} bytes: the unfinished line again, each time`);
  } finally { w.restore(); }
});

test('an agent that ends inside a line: ten overlapping walks read its unfinished line once between them', async (t) => {
  const dir = tmp();
  const { file, agentFiles: [afile] } = writeStore(dir, SID, lines('q', 1 * MB),
    [{ id: AID, text: agentText('q', 1 * MB) + unfinished('q', 3 * MB, true) }]);
  const w = watchReads([afile]);
  try {
    sg.resetCache();
    const wantG = await g(file);
    const lone = w.of(afile);
    const wantO = await cold(file, true);
    w.bytes.clear();
    sg.resetCache();
    const all = await Promise.all(Array.from({ length: 10 }, (_, k) => (k % 3 === 2 ? o : g)(file)));
    const read = w.of(afile);
    t.diagnostic(`one walk read ${lone} bytes of the agent; ten overlapping walks ${read}`);
    all.forEach((x, k) => assert.deepStrictEqual(x, k % 3 === 2 ? wantO : wantG, `walk ${k} answers as a lone walk`));
    assert.ok(read <= lone + 64 * KB, `ten overlapping walks read ${read} bytes of the agent where one walk reads ${lone}: `
      + 'the step that found no whole line was read again by every waiter, in turn');
  } finally { w.restore(); }
});

// ---------------------------------------------------------------- a failed read

test('reads that fail every time, of the parent or of an agent: ten overlapping walks all fail as a lone walk does, and read the failing step at most twice between them', async (t) => {
  const DELAY = 120;
  for (const who of ['parent', 'agent']) {
    const dir = tmp();
    const { file, agentFiles: [afile] } = writeStore(dir, SID, lines(`x${who}`, 3 * MB), [{ id: AID, text: agentText(`x${who}`, 3 * MB) }]);
    const target = who === 'parent' ? file : afile;
    let reads = 0;
    const w = watchReads([target], async (f, a, when) => {
      if (when === 'before' && isStepRead(a)) { reads++; await sleep(DELAY); throw eio(); }
    });
    try {
      sg.resetCache();
      await assert.rejects(g(file), { code: 'EIO' });
      assert.strictEqual(reads, 1, `${who}: a lone walk reads the failing step once`);
      reads = 0;
      sg.resetCache();
      const settled = await Promise.allSettled(Array.from({ length: 10 }, (_, k) => (k % 3 === 2 ? o : g)(file)));
      t.diagnostic(`${who}: ten overlapping walks read the failing step ${reads} times`);
      settled.forEach((s, k) => assert.ok(s.status === 'rejected' && s.reason.code === 'EIO', `${who}: walk ${k} fails as a lone walk does (${s.status})`));
      // The walk that began the step, and once more for the walks that came
      // while it was under way (an agent's walks may come in two waves).
      assert.ok(reads <= (who === 'parent' ? 2 : 3), `${who}: ten overlapping walks read the failing step ${reads} times, one after another`);
    } finally { w.restore(); }
  }
});

// ---------------------------------------------------------------- what is remembered

test('(guard) "no whole line up to here" is not trusted once the file changed: grown past it, cut back and rewritten in place, replaced by another inode, an agent rewritten in place, grown while a waiter waited: every answer a cold walk\'s', async () => {
  const head = lines('k', 1 * MB);
  const tailBytes = 3 * MB;
  const rest = '"}}\n';   // what closes the unfinished line's JSON
  const cases = ['grown', 'rewritten', 'replaced', 'agent-rewritten', 'grown-in-flight'];
  for (const how of cases) {
    const dir = tmp();
    const agent = how === 'agent-rewritten';
    const parentText = agent ? head : head + unfinished('k', tailBytes);
    const ahead = agentText('k', 1 * MB);
    const atext = agent ? ahead + unfinished('k', tailBytes, true) : agentText('k', 256 * KB);
    const { file, agentFiles: [afile] } = writeStore(dir, SID, parentText, [{ id: AID, text: atext }]);
    sg.resetCache();
    if (how === 'grown-in-flight') {
      // Walk A's step over the unfinished line has read its first bytes; the
      // line is finished then, and walk B, which saw the file grown, waits on A.
      const at = Buffer.byteLength(head);
      let late = null;
      const w = watchReads([file], (f, a, when) => {
        if (when !== 'after' || late || a[3] !== at || !isStepRead(a)) return;
        fs.appendFileSync(file, rest + lines('k2', 200 * KB, { from: 600 }));
        late = g(file);
      });
      let first;
      try { first = await g(file); } finally { w.restore(); }
      assert.ok(late, `${how}: walk B came while walk A read the unfinished line`);
      const second = await late;
      const want = await cold(file);
      assert.deepStrictEqual(second, want, `${how}: the walk that saw the file grown reads on its own`);
      assert.deepStrictEqual(first, want, `${how}: the walk that began the step catches up on the line finished meanwhile`);
      continue;
    }
    const target = agent ? afile : file;
    const keep = Buffer.byteLength(agent ? ahead : head);
    await g(file);   // records "no whole line" from `keep` to the end
    const before = fs.statSync(target);
    await sleep(30);   // the next write's mtime is a later one
    if (how === 'grown') fs.appendFileSync(target, rest + lines('k3', 300 * KB, { from: 700 }));
    else if (how === 'replaced') {
      // Another inode with the same lines before the cursor and whole lines
      // after it, no longer than before, and an older mtime (a file moved into
      // place keeps its own): only the inode says.
      const other = path.join(dir, 'replacement.tmp');
      fs.writeFileSync(other, head + lines('k4', 1 * MB, { from: 800 }));
      fs.utimesSync(other, before.atime, new Date(before.mtimeMs - 10_000));
      fs.renameSync(other, target);
    } else {
      // The same inode, cut back to the cursor and written again with whole
      // lines, no longer than before: only the mtime says.
      fs.truncateSync(target, keep);
      fs.appendFileSync(target, lines('k5', 1 * MB, { from: 900, side: agent }));
    }
    const now = fs.statSync(target);
    if (how !== 'grown') {
      assert.ok(now.size <= before.size, `${how}: the file is no longer than when the line was found unfinished`);
      if (how === 'replaced') {
        assert.notStrictEqual(now.ino, before.ino, `${how}: another inode`);
        assert.ok(now.mtimeMs < before.mtimeMs, `${how}: an older mtime`);
      }
      else assert.ok(now.mtimeMs > before.mtimeMs, `${how}: the rewrite moved the mtime`);
    }
    const gotG = await g(file);
    const gotO = await o(file);
    assert.deepStrictEqual(gotG, await cold(file), `${how}: the graph answers as a cold walk of the file as it is`);
    assert.deepStrictEqual(gotO, await cold(file, true), `${how}: the overview answers as a cold one`);
  }
});

test('(guard) no unhandled rejection in this file, the failures shared included', async () => {
  sg.resetCache();
  await sleep(150);
  assert.deepStrictEqual(unhandled.map(String), [], 'unhandled rejections');
});
