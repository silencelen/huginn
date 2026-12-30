'use strict';
// After a restart a session's map is counted from where it was, not from the start
// (lib/keptmaps.js, keepMapsIn). A restart is here what it is to the library:
// another instance of it, with the same folder. Every answer is held to a walk from
// the start, and what is read of the transcripts is counted.

const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { KB, MB, freshLib, tmp, sleep, lines, store, watchReads, graph, lone } = require('./walk-help');
const keptMaps = require('../lib/keptmaps');

/** Everything is worth keeping here. */
const KNOBS = { HUGINN_APPD_MAPS_KEEP_FROM: 4 };
const libs = [];
/** A daemon that starts, with its kept maps in `dir`. */
function start(dir, env = {}, opts = {}) {
  const lib = freshLib({ ...KNOBS, ...env });
  lib.keepMapsIn(dir, opts);
  libs.push(lib);
  return lib;
}
test.after(() => { for (const l of libs) l.keepMapsIn(null); });

const mapsOf = (dir) => fs.readdirSync(dir).filter((f) => f.endsWith('.map')).map((f) => path.join(dir, f));
/** Walks `s` with a daemon of its own, which then stops. The one map it leaves. */
async function walked(dir, s, env) {
  const lib = start(dir, env);
  await graph(lib, s);
  await lib.mapsKept();
  lib.keepMapsIn(null);
  return mapsOf(dir)[0];
}
/** The answer of a daemon that starts now, held to a walk from the start; what it read. */
async function afterRestart(dir, s, env) {
  const lib = start(dir, env);
  const w = watchReads(s.files);
  let got;
  try { got = await graph(lib, s); } finally { w.restore(); }
  await lib.mapsKept();
  lib.keepMapsIn(null);
  assert.deepStrictEqual(JSON.parse(JSON.stringify(got)), await lone(s));
  return w.of();
}

test('after a restart only what is new is read, of the transcript and of every agent', async (t) => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 3 * MB, [1 * MB, 1 * MB]);
  const p = await walked(dir, s);
  assert.strictEqual(fs.statSync(p).mode & 0o777, 0o600);
  assert.ok(await afterRestart(dir, s) <= 2 * KB, 'nothing new: only a look at the last bytes');
  const more = lines('p1', 60 * KB, { from: 9001 });
  const agent = lines('g1x1', 60 * KB, { from: 9001 });
  fs.appendFileSync(s.file, more);
  fs.appendFileSync(s.agentFiles[1], agent);
  const read = await afterRestart(dir, s);
  t.diagnostic(`${s.size()} bytes of transcripts, ${fs.statSync(p).size} bytes kept, ${read} read for ${Buffer.byteLength(more + agent)} new`);
  assert.ok(read <= Buffer.byteLength(more + agent) + 8 * KB);
});

test('played with a restart again and again, at every place of a turn: the map is the one of a walk from the start', { timeout: 120_000 }, async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 1, [1]);
  const agent = s.agentFiles[0];
  const about = agent.replace('.jsonl', '.meta.json');
  fs.writeFileSync(s.file, '');
  fs.unlinkSync(about);      // it comes later than the agent's first words, as it does
  let n = 0;
  const T = Date.parse('2026-12-09T10:00:00Z');
  const put = (f, o) => fs.appendFileSync(f, `${JSON.stringify({ uuid: `x${++n}`, timestamp: new Date(T + n * 9000).toISOString(), ...o })}\n`);
  const say = (f, content, requestId) => put(f, { type: 'assistant', requestId, effort: 'high', message: { role: 'assistant', model: n % 3 ? 'claude-opus-5-5' : 'claude-sonnet-5', content, usage: { input_tokens: n, output_tokens: 2, cache_read_input_tokens: 5, cache_creation_input_tokens: 9, cache_creation: { ephemeral_1h_input_tokens: 4 } } } });
  const steps = [
    (i) => put(s.file, { type: 'user', message: { role: 'user', content: `Ask ${i} \ud83e with half a letter` } }),
    (i) => say(s.file, [{ type: 'text', text: `Now ${i}` }], `r${i}`),
    (i) => say(s.file, [{ type: 'tool_use', id: `t${i}`, name: 'Agent', input: { description: `part ${i}` } }], `r${i - 1}`),   // the same call, told in a second record
    (i) => { fs.writeFileSync(about, JSON.stringify({ toolUseId: 't2', agentType: 'Explore' })); say(agent, [{ type: 'tool_use', id: `a${i}`, name: 'Read', input: {} }], `ar${i}`); },
    (i) => say(s.file, [{ type: 'tool_use', id: `e${i}`, name: 'Edit', input: { file_path: `/w/${i % 9}` } }, { type: 'tool_use', id: `m${i}`, name: 'SendMessage', input: {} }], `r${i}`),
    (i) => put(s.file, { type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `t${i - 3}`, is_error: i % 2 === 0, content: 'x' }] } }),
    (i) => say(s.file, [{ type: 'tool_use', id: `w${i}`, name: 'Workflow', input: {} }], `r${i}`),
    (i) => put(s.file, { type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `w${i - 1}`, content: `wf_${i}` }] } }),
    () => put(s.file, { type: 'queue-operation', operation: 'enqueue', content: '<cross-session-message from="x">' }),
    (i) => say(s.file, [{ type: 'text', text: `Done ${i}.` }], `r${i}`),
    () => put(s.file, { type: 'system', subtype: 'compact_boundary', compactMetadata: { preTokens: 9, postTokens: 1 } }),
    (i) => say(s.file, [{ type: 'tool_use', id: `q${i}`, name: 'AskUserQuestion', input: {} }], `r${i}`),
    () => put(agent, { type: 'user', message: { role: 'user', content: 'And once more, after a rest' } }),
    (i) => put(s.file, { type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: `q${i - 2}`, content: 'yes' }] } }),
  ];
  for (let i = 0; i < 90; i++) {
    steps[i % steps.length](i);
    const lib = start(dir);
    const got = JSON.parse(JSON.stringify(await graph(lib, s)));
    lib.keepMapsIn(null);
    assert.deepStrictEqual(got, await lone(s), `after record ${i}`);
    await lib.mapsKept();
  }
  assert.strictEqual(mapsOf(dir).length, 1);
});

test('a restart in the middle of a long reading goes on from there', { timeout: 60_000 }, async (t) => {
  const dir = tmp('kept');
  const cold = { HUGINN_APPD_COLDWALK_MIN: MB, HUGINN_APPD_COLDWALK_BPS: 20 * MB, HUGINN_APPD_COLDWALK_KEEP_MS: 300 };
  const s = store(tmp('sess'), 1, 24 * MB, [2 * MB, 2 * MB]);
  const lib = start(dir, cold);
  const w = watchReads(s.files);
  while (w.of() <= 2 * MB) await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 50 });      // a step takes as long as the machine is busy
  await sleep(50);           // what was read is parsed, and is being written
  await lib.mapsKept();
  const before = w.of();     // the daemon is killed now; what it reads on is its own
  assert.ok(before > 2 * MB && before < s.size() / 2, String(before));
  const kept = tmp('killed');
  for (const f of mapsOf(dir)) fs.copyFileSync(f, path.join(kept, path.basename(f)));
  await sleep(700);
  w.restore();
  lib.keepMapsIn(null);
  const read = await afterRestart(kept, s, cold);
  t.diagnostic(`${s.size()} bytes; ${before} before the restart, ${read} after it`);
  assert.ok(read < s.size() - before / 3, 'it does not begin again');
  assert.ok(before + read < 1.35 * s.size());
});

test('a kept map that is cut, empty, rubbish, of another version or of another session is thrown away: read anew, and right', { timeout: 60_000 }, async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 1 * MB, [200 * KB]);
  const p = await walked(dir, s);
  const good = fs.readFileSync(p);
  const nl = good.indexOf(10);
  const head = JSON.parse(good.toString('utf8', 0, nl));
  const text = zlib.gunzipSync(good.subarray(nl + 1)).toString();
  const made = (h, body) => { const z = Buffer.isBuffer(body) ? body : zlib.gzipSync(body); return Buffer.concat([Buffer.from(`${JSON.stringify({ ...head, ...h, packed: z.length })}\n`), z]); };
  const flipped = Buffer.from(good);
  flipped[good.length - 200] ^= 0xff;
  const bad = {
    'cut in half': good.subarray(0, good.length / 2),
    'cut in its first line': good.subarray(0, 20),
    empty: Buffer.alloc(0),
    rubbish: crypto.randomBytes(9000),
    'a byte turned': flipped,
    'another version': made({ v: 99 }, text),
    'counted another way': made({ walk: '0.x' }, text),
    'another session': made({ sessionId: 'x' }, text),
    'another transcript': made({ file: '/w/x.jsonl' }, text),
    'without its end': made({}, text.slice(0, text.lastIndexOf('{"end"'))),
    'JSON of something else': made({}, '[1,2]\n{"state":7}\n{"end":true}\n'),
    'null lines': made({}, 'null\n{"end":true}\n'),
    'not JSON': made({}, '{{{\n'),
    'a cursor past the end': made({}, text.replace(/"parsedBytes":\d+/, `"parsedBytes":${10 * MB}`)),
    'a cursor in the middle': made({}, text.replace(/"parsedBytes":\d+/, '"parsedBytes":70000')),
  };
  for (const [what, bytes] of Object.entries(bad)) {
    fs.writeFileSync(p, bytes);
    const read = await afterRestart(dir, s);
    assert.ok(read >= s.size(), `${what}: read from the start (${read})`);
    assert.ok(await afterRestart(dir, s) <= 2 * KB, `${what}: and kept again`);
  }
  fs.unlinkSync(p);
  fs.mkdirSync(p);          // not even a file
  assert.ok(await afterRestart(dir, s) >= s.size());
});

test('a transcript that was replaced, shortened, or shortened and written on in place is another one', { timeout: 60_000 }, async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 1 * MB, [200 * KB]);
  const other = (tag, bytes) => lines(tag, bytes, { each: 9 * KB });
  const cases = {
    'a longer one renamed over it': () => { fs.writeFileSync(`${s.file}.n`, other('q', 2 * MB)); fs.renameSync(`${s.file}.n`, s.file); },
    shortened: () => fs.truncateSync(s.file, 300 * KB),
    'shortened and written on': () => { const { ino } = fs.statSync(s.file); fs.writeFileSync(s.file, other('r', 3 * MB)); assert.strictEqual(fs.statSync(s.file).ino, ino); },
    emptied: () => fs.writeFileSync(s.file, ''),
    'grown again': () => fs.writeFileSync(s.file, other('t', 1 * MB)),
    'an agent written anew in place': () => fs.writeFileSync(s.agentFiles[0], other('u', 400 * KB)),
    'an agent shortened': () => fs.truncateSync(s.agentFiles[0], 100 * KB),
    'an agent gone': () => fs.unlinkSync(s.agentFiles[0]),
    'the agents\' folder gone': () => fs.rmSync(s.sub, { recursive: true }),
  };
  for (const [what, change] of Object.entries(cases)) {
    await afterRestart(dir, s);
    change();
    await assert.doesNotReject(afterRestart(dir, s), what);
  }
});

test('a transcript replaced while the daemon runs is read anew too', async () => {
  const s = store(tmp('sess'), 1, 200 * KB);
  const lib = freshLib();
  await graph(lib, s);
  fs.writeFileSync(`${s.file}.n`, lines('q', 400 * KB));
  fs.renameSync(`${s.file}.n`, s.file);
  assert.deepStrictEqual(JSON.parse(JSON.stringify(await graph(lib, s))), await lone(s));
});

test('ten at once after a restart: one look at the disk, one reading, the same answer', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 2 * MB, [300 * KB]);
  await walked(dir, s);
  const more = lines('p1', 100 * KB, { from: 9001 });
  fs.appendFileSync(s.file, more);
  const lib = start(dir);
  const w = watchReads(s.files);
  const got = await Promise.all(Array.from({ length: 10 }, (_, i) => (i % 2 ? graph(lib, s) : lib.sessionReadyAsync(s.file, s.sid).then(() => graph(lib, s)))));
  w.restore();
  const want = await lone(s);
  for (const g of got) assert.deepStrictEqual(JSON.parse(JSON.stringify(g)), want);
  assert.ok(w.of() <= Buffer.byteLength(more) + 8 * KB, String(w.of()));
});

test('what an agent is said to be is looked at once after a restart, and read again only when it changed', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 20 * KB, [10 * KB, 10 * KB, 10 * KB], { each: 2 * KB });
  const about = s.agentFiles.map((f) => f.replace('.jsonl', '.meta.json'));
  fs.unlinkSync(about[2]);
  const first = start(dir);
  await graph(first, s);
  await first.mapsKept();
  first.keepMapsIn(null);
  fs.writeFileSync(about[1], JSON.stringify({ agentType: 'Plan', spawnDepth: 3 }));
  fs.writeFileSync(about[2], JSON.stringify({ agentType: 'Late' }));
  require('../lib/agents').resetAgentCaches();
  const read = [];
  const real = fs.promises.readFile;
  fs.promises.readFile = (p, ...a) => { read.push(String(p)); return real.call(fs.promises, p, ...a); };
  let got;
  const w = watchReads(s.files);
  try { got = JSON.parse(JSON.stringify(await graph(start(dir), s))); } finally { fs.promises.readFile = real; w.restore(); }
  assert.deepStrictEqual(got.agents.map((a) => [a.agentType, a.depth]), [['Explore', 1], ['Plan', 3], ['Late', 1]]);
  assert.deepStrictEqual(read.sort(), about.slice(1).sort(), 'the one that did not change is not read');
  assert.ok(w.of(s.agentFiles) === 0);
  fs.unlinkSync(about[0]);
  require('../lib/agents').resetAgentCaches();
  assert.strictEqual(JSON.parse(JSON.stringify(await graph(start(dir), s))).agents.find((a) => a.id === path.basename(s.agentFiles[0]).slice(6, -6)).agentType, null, 'gone: as a walk from the start says it');
});

test('ten at once about a session of which nothing is kept yet: one reading, whether they ask for the map or how far it is', async () => {
  const s = store(tmp('sess'), 1, 3 * MB, [2 * MB]);
  const lib = start(tmp('kept'), { HUGINN_APPD_COLDWALK_MIN: MB, HUGINN_APPD_COLDWALK_BPS: 1024 * MB });
  const w = watchReads(s.files);
  await Promise.all(Array.from({ length: 10 }, async (_, i) => { if (i % 2) await graph(lib, s); else await lib.sessionReadyAsync(s.file, s.sid, { waitMs: 9000 }); }));
  w.restore();
  assert.ok(w.of() < 1.1 * s.size(), `${w.of()} bytes read of ${s.size()}`);
});

test('it is written seldom: not for every record, and again once enough is new', async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 1 * MB);
  const lib = start(dir, { HUGINN_APPD_MAPS_KEEP_FROM: 200 * KB });
  await graph(lib, s);
  await lib.mapsKept();
  const at = () => fs.statSync(mapsOf(dir)[0]).ino;
  const first = at();
  for (let i = 0; i < 12; i++) { fs.appendFileSync(s.file, lines(`x${i}`, 50 * KB, { from: 9001 })); await graph(lib, s); }
  await lib.mapsKept();
  assert.strictEqual(at(), first, '600 KB later it is still the first');
  fs.appendFileSync(s.file, lines('y', 400 * KB, { from: 9001 }));
  await graph(lib, s);
  await lib.mapsKept();
  assert.notStrictEqual(at(), first);
  const small = store(tmp('sess'), 2, 100 * KB);
  await graph(lib, small);
  await lib.mapsKept();
  assert.strictEqual(mapsOf(dir).length, 1, 'a small one is not worth it');
});

test('the folder has its limits: transcripts that are gone, leftovers and the oldest go; what is not ours stays', async () => {
  const dir = path.join(tmp('kept'), 'maps');
  const src = tmp('sess');
  const all = [1, 2, 3, 4, 5].map((n) => store(src, n, 100 * KB));
  const lib = start(dir);
  for (const s of all) await graph(lib, s);
  await lib.mapsKept();
  lib.keepMapsIn(null);
  assert.strictEqual(fs.statSync(dir).mode & 0o777, 0o700);
  const open = (more) => keptMaps.open({ dir, walk: JSON.parse(fs.readFileSync(mapsOf(dir)[0], 'utf8').split('\n')[0]).walk, ...more });
  const its = (s) => open().at(s.file, s.sid);
  all.forEach((s, i) => fs.utimesSync(its(s), 1000 + i, 1000 + i));
  fs.unlinkSync(all[4].file);
  fs.writeFileSync(path.join(dir, 'old.tmp'), 'x');
  fs.utimesSync(path.join(dir, 'old.tmp'), 1000, 1000);
  fs.writeFileSync(path.join(dir, 'now.tmp'), 'x');
  fs.writeFileSync(path.join(dir, 'broken.map'), 'x');
  fs.writeFileSync(path.join(dir, 'README'), 'x');
  await open().sweep();
  assert.deepStrictEqual(fs.readdirSync(dir).sort(), [...all.slice(0, 4).map((s) => path.basename(its(s))), 'README', 'now.tmp'].sort());
  await open().load(all[0].file, all[0].sid);     // read just now: no longer the oldest
  await open({ maxFiles: 3 }).sweep();
  assert.deepStrictEqual([0, 1, 2, 3].map((i) => fs.existsSync(its(all[i]))), [true, false, true, true]);
  await open({ maxBytes: fs.statSync(its(all[0])).size + 10 }).sweep();
  assert.deepStrictEqual([0, 2, 3].map((i) => fs.existsSync(its(all[i]))), [true, false, false]);
  await open({ dir: path.join(dir, 'none') }).sweep();
});

test('a folder that cannot be written costs no answer, and is said once', async () => {
  const file = path.join(tmp('kept'), 'a-file');
  fs.writeFileSync(file, '');
  const said = [];
  const lib = start(path.join(file, 'maps'), {}, { log: (m) => said.push(m) });
  for (const n of [1, 2, 3]) { const s = store(tmp('sess'), n, 100 * KB); assert.deepStrictEqual(JSON.parse(JSON.stringify(await graph(lib, s))), await lone(s)); }
  await lib.mapsKept();
  assert.strictEqual(said.length, 1, said.join('\n'));
  assert.match(said[0], /could not be kept/);
});

test('kept maps are told by the text of everything that counts: with any of it changed, each is read anew', { timeout: 60_000 }, async () => {
  const dir = tmp('kept');
  const s = store(tmp('sess'), 1, 300 * KB, [100 * KB]);
  const LIB = path.join(__dirname, '..', 'lib');
  // Another version of the daemon: the same files but for one rule.
  const version = (name, from, to) => {
    const at = path.join(tmp('version'), 'lib');
    fs.cpSync(LIB, at, { recursive: true });
    if (name) {
      const text = fs.readFileSync(path.join(at, name), 'utf8');
      assert.ok(text.includes(from), `${name} has no ${from} any more: take another rule of it`);
      fs.writeFileSync(path.join(at, name), text.replace(from, to));
    }
    process.env.HUGINN_APPD_MAPS_KEEP_FROM = '4';
    try { const lib = require(path.join(at, 'sessiongraph.js')); libs.push(lib); return lib; } finally { delete process.env.HUGINN_APPD_MAPS_KEEP_FROM; }
  };
  const reads = async (lib) => {
    lib.keepMapsIn(dir);
    const w = watchReads(s.files);
    try { await graph(lib, s); } finally { w.restore(); }
    await lib.mapsKept();
    lib.keepMapsIn(null);
    return w.of();
  };
  for (const [name, from, to] of [
    ['sessiongraph.js', "'NotebookEdit', 'MultiEdit'", "'NotebookEdit'"],
    ['agents.js', '.slice(0, 160)', '.slice(0, 150)'],
    ['pricing.js', 'function bucketKey(model, ts) {', 'function bucketKey(model, ts) { if (model === 0) return ts;'],
    ['pasted.js', '<pasted_content', '<pasted_text'],
  ]) {
    await walked(dir, s);
    assert.ok(await reads(version()) <= 4 * KB, 'the same version: taken up');
    assert.ok(await reads(version(name, from, to)) >= s.size(), `${name}: read from the start`);
  }
});

test('a module that the walks come to use has to be among what kept maps are told by, or be named here with a reason', () => {
  const { WALK_PARTS } = require('../lib/sessiongraph');
  const no = {
    agentdir: 'which agents there are; looked up anew in every walk',
    keptmaps: 'where it is written; its files have a version of their own',
    mapnews: 'what is new for a client; begins anew with every start',
    daypicture: 'how what was walked is drawn; nothing of it is kept',
    transcript: 'an agent\'s last line (lib/agents.js); not kept',
  };
  const seen = new Set();
  const look = (name) => {
    if (seen.has(name) || no[name]) return;
    seen.add(name);
    const text = fs.readFileSync(path.join(__dirname, '..', 'lib', `${name}.js`), 'utf8');
    assert.ok(WALK_PARTS.some((p) => String(p) === text), `lib/${name}.js`);
    for (const m of text.matchAll(/require\('\.\/([\w/-]+)'\)/g)) look(m[1]);
  };
  look('sessiongraph');
  assert.deepStrictEqual([...seen].sort(), ['agents', 'pasted', 'pricing', 'sessiongraph']);
});
