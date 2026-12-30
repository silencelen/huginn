'use strict';
// A long random life of a few sessions, followed by clients that keep to the rules of
// docs/reference/api.md ("The map of a run"): whatever happens to the files, to the
// daemon and to what it keeps on disk, what a client holds is the map that a walk from
// the start gives, by a library that knows nothing.
//
// MAPFUZZ_STEPS and MAPFUZZ_SEED choose another life; the seed is told on a failure.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const LIBS = path.join(__dirname, '..', 'lib') + path.sep;
const STEPS = Number(process.env.MAPFUZZ_STEPS) || 250;
const SEED = Number(process.env.MAPFUZZ_SEED) || 20261228;
/** With MAPFUZZ_COLD=1 the lines are long, a walk of a megabyte is a cold one, and it stops soon after its last question. */
const COLD = process.env.MAPFUZZ_COLD === '1';
const PAD = COLD ? 120_000 : 3000;
const KNOBS = { HUGINN_APPD_MAPS_KEEP_FROM: 4, ...(COLD && { HUGINN_APPD_COLDWALK_MIN: 1024 * 1024, HUGINN_APPD_COLDWALK_BPS: 1024 * 1024 * 1024, HUGINN_APPD_COLDWALK_KEEP_MS: 10 }) };

/** The library with every module under it anew: no cache of an earlier life is in it. */
function tree(env = {}) {
  const saved = {};
  for (const [k, v] of Object.entries(env)) { saved[k] = process.env[k]; process.env[k] = String(v); }
  const kept = Object.keys(require.cache).filter((k) => k.startsWith(LIBS)).map((k) => [k, require.cache[k]]);
  for (const [k] of kept) delete require.cache[k];
  try { return require('../lib/sessiongraph'); } finally {
    for (const k of Object.keys(require.cache)) if (k.startsWith(LIBS)) delete require.cache[k];
    for (const [k, m] of kept) require.cache[k] = m;
    for (const [k, v] of Object.entries(saved)) { if (v === undefined) delete process.env[k]; else process.env[k] = v; }
  }
}
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'mapfuzz-'));
const lives = new Set();
after(() => { for (const l of lives) { l.keepMapsIn(null); l.resetCache(); } fs.rmSync(root, { recursive: true, force: true }); });

let seed = SEED >>> 0;
const rnd = () => { seed = (seed + 0x6D2B79F5) >>> 0; let t = seed; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
const dice = (n) => Math.floor(rnd() * n);
const pick = (a) => a[dice(a.length)];
const turns = () => new Promise((r) => { setImmediate(() => setImmediate(() => setImmediate(r))); });

/** The client's side. Null when it has to ask for the whole. */
function join(held, d) {
  if (!d.delta) return d;
  if (!held || held.rev !== d.since) return null;
  const nodes = held.nodes.slice();
  for (const n of d.nodes) { const i = Number(n.id.slice(1)); if (i > nodes.length) return null; nodes[i] = n; }
  if (nodes.length < d.counts.nodes) return null;
  nodes.length = d.counts.nodes;
  const byId = (old, fresh) => [...new Map([...old, ...fresh].map((x) => [x.id, x])).values()];
  const agents = byId(held.agents, d.agents).sort((a, b) => (a.spawnTs || 0) - (b.spawnTs || 0) || (a.id < b.id ? -1 : 1));
  const workflows = byId(held.workflows, d.workflows);
  if (agents.length !== d.counts.agents || workflows.length !== d.counts.workflows) return null;
  const { delta, since, counts, ...rest } = d;
  return { ...rest, nodes, agents, workflows };
}
/** As compared: no revision, the runs by id; [still]: nothing that the clock, an agent's meta or a journal changes, which "unchanged" does not see (the cursor is of the transcripts only). */
function plain(g, still) {
  const { rev, generatedAt, ...m } = JSON.parse(JSON.stringify(g));
  m.workflows.sort((a, b) => (a.id < b.id ? -1 : 1));
  if (still) { delete m.rate.activeRecently; delete m.totals.activeAgents; delete m.agents; delete m.workflows; for (const x of m.nodes) delete x.agents; }
  return m;
}

let k = 0;
let sessions = 0;
function session(where) {
  const sid = `5e551000-0000-4000-8000-${String(++sessions).padStart(12, '0')}`;
  const s = { sid, file: path.join(where, `${sid}.jsonl`), agents: [], runs: [], tools: [], half: null, clock: 1_790_000_000 + dice(5000) };
  fs.mkdirSync(where, { recursive: true });
  fs.writeFileSync(s.file, '');
  return s;
}
const subOf = (s) => path.join(path.dirname(s.file), s.sid, 'subagents');
const stampOf = (s) => { s.clock += dice(40) ? dice(9) : -dice(4000); return new Date(s.clock * 1000).toISOString(); };
function line(f, o) { fs.appendFileSync(f, `${JSON.stringify(o)}\n`); }
const usage = () => ({ input_tokens: dice(900), output_tokens: dice(900), cache_read_input_tokens: dice(9000), cache_creation_input_tokens: 90, cache_creation: { ephemeral_1h_input_tokens: dice(90) } });
const ask = (s, text) => ({ type: 'user', uuid: `u${++k}`, timestamp: stampOf(s), message: { role: 'user', content: text } });
const say = (s, content, req = `r${++k}`) => ({ type: 'assistant', uuid: `u${++k}`, requestId: req, timestamp: stampOf(s), effort: pick(['high', 'max']), message: { role: 'assistant', model: pick(['claude-opus-5-5', 'claude-sonnet-5', '<synthetic>']), content, usage: usage() } });

/** What Claude Code writes: one thing of many. */
function written(s) {
  if (s.half !== null) { const h = s.half; s.half = null; fs.appendFileSync(s.file, h); return 'the rest of a line'; }
  const d = dice(100);
  if (d < 14) { line(s.file, ask(s, pick([`Ask ${k} ä€🦫`, '<system-reminder>x', `long ${'x'.repeat(dice(PAD))}`]))); return 'user'; }
  if (d < 30) { line(s.file, say(s, [{ type: 'text', text: `Now ${k} ä€🦫\nmore` }])); return 'text'; }
  if (d < 46) { const id = `t${++k}`; s.tools.push(id); const r = `r${++k}`; line(s.file, say(s, [{ type: 'tool_use', id, name: pick(['Bash', 'Edit', 'Read', 'SendMessage']), input: { file_path: `/w/${dice(9)}` } }], r)); if (dice(2)) line(s.file, say(s, [{ type: 'text', text: 'same call' }], r)); return 'tool'; }
  if (d < 58 && s.tools.length) { const id = s.tools.splice(dice(s.tools.length), 1)[0]; line(s.file, { type: 'user', uuid: `u${++k}`, timestamp: stampOf(s), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, is_error: !dice(3), content: 'x' }] } }); return 'result'; }
  if (d < 62) { line(s.file, { type: 'system', subtype: pick(['compact_boundary', 'turn_duration']), uuid: `u${++k}`, timestamp: stampOf(s), compactMetadata: { trigger: 'auto', preTokens: 900, postTokens: 9 } }); return 'compact'; }
  if (d < 64) { line(s.file, { type: 'queue-operation', operation: 'enqueue', timestamp: stampOf(s), content: '<cross-session-message from="x">' }); return 'message'; }
  if (d < 68) { const l = `${JSON.stringify(ask(s, `Half ${k}`))}\n`; const at = dice(l.length); fs.appendFileSync(s.file, l.slice(0, at)); s.half = l.slice(at); return 'half a line'; }
  if (d < 76) {                                      // an agent; its file or its meta may come later
    const id = `a${(++k).toString(16).padStart(8, '0')}`;
    const tool = `t${++k}`;
    line(s.file, say(s, [{ type: 'tool_use', id: tool, name: 'Agent', input: { description: `Part ${k}`, subagent_type: 'Explore' } }]));
    s.tools.push(tool);
    s.agents.push({ id, tool, run: null, made: false, told: false });
    return 'agent';
  }
  if (d < 79) { const id = `t${++k}`; const run = `wf_${k}`; line(s.file, say(s, [{ type: 'tool_use', id, name: 'Workflow', input: {} }])); line(s.file, { type: 'user', uuid: `u${++k}`, timestamp: stampOf(s), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content: `started ${run}` }] } }); s.runs.push(run); return 'run'; }
  if (d < 82 && s.runs.length) { s.agents.push({ id: `b${(++k).toString(16).padStart(8, '0')}`, tool: null, run: pick(s.runs), made: false, told: false }); return 'member'; }
  if (!s.agents.length) return 'nothing';
  const a = pick(s.agents);
  const dir = a.run ? path.join(subOf(s), 'workflows', a.run) : subOf(s);
  const f = path.join(dir, `agent-${a.id}.jsonl`);
  fs.mkdirSync(dir, { recursive: true });
  if (!a.made) { a.made = true; line(f, ask(s, `Look at ${a.id}`)); return 'an agent\'s file'; }
  if (!a.told && dice(2)) { a.told = true; fs.writeFileSync(path.join(dir, `agent-${a.id}.meta.json`), JSON.stringify({ agentType: 'Explore', spawnDepth: 1, ...(a.tool && { toolUseId: a.tool }) })); return 'an agent\'s meta'; }
  const e = dice(30);
  if (e === 0) { fs.unlinkSync(f); s.agents.splice(s.agents.indexOf(a), 1); return 'an agent gone'; }
  if (e === 1) { fs.writeFileSync(`${f}.n`, `${JSON.stringify(ask(s, `Another ${k}`))}\n${JSON.stringify(say(s, [{ type: 'text', text: 'x' }]))}\n`); fs.renameSync(`${f}.n`, f); return 'an agent replaced'; }
  if (e === 2) { fs.truncateSync(f, dice(fs.statSync(f).size)); return 'an agent cut'; }
  if (e === 7) { takenBack(f, () => say(s, [{ type: 'text', text: 'x' }])); return 'an agent shortened and written on in place'; }
  if (e === 3 && a.run) { line(path.join(dir, 'journal.jsonl'), { type: 'result', agentId: a.id, result: `sum ${k}` }); return 'a journal'; }
  if (e < 7) { line(f, say(s, [{ type: 'tool_use', id: `t${++k}`, name: 'Read', input: {} }])); fs.utimesSync(f, 1_700_000_000, 1_700_000_000); return 'an agent, of long ago'; }
  line(f, say(s, [{ type: 'tool_use', id: `t${++k}`, name: 'Read', input: {} }]));
  return 'an agent works';
}

/** Takes some of the last lines of `f` back in place and writes on, until it is longer than it was. */
function takenBack(f, more) {
  const all = fs.readFileSync(f);
  let at = all.length;
  for (let i = 1 + dice(4); i > 0 && at > 0; i--) at = all.lastIndexOf(10, at - 2) + 1;
  fs.truncateSync(f, at);
  do line(f, more()); while (fs.statSync(f).size <= all.length);
}

/** What befalls a transcript as a whole. */
function befalls(s) {
  const e = dice(7);
  const all = fs.readFileSync(s.file);
  s.half = null;
  if (e === 0) { fs.truncateSync(s.file, dice(all.length + 1)); return 'cut'; }
  if (e === 1) { fs.writeFileSync(`${s.file}.n`, all.subarray(all.indexOf(10) + 1)); fs.renameSync(`${s.file}.n`, s.file); return 'replaced by one without its first line'; }
  if (e === 2) { fs.writeFileSync(`${s.file}.n`, Buffer.concat([all.subarray(0, all.lastIndexOf(10) + 1), all.subarray(0, all.indexOf(10) + 1)])); fs.renameSync(`${s.file}.n`, s.file); return 'replaced by a longer one'; }
  if (e === 3) {                                       // under another login's folder: the same session, another path
    const to = path.join(root, `p${dice(3)}`, path.basename(s.file));
    if (to === s.file || fs.existsSync(to) || fs.existsSync(path.join(path.dirname(to), s.sid))) return 'nothing';
    fs.mkdirSync(path.dirname(to), { recursive: true });
    if (fs.existsSync(path.join(path.dirname(s.file), s.sid))) fs.cpSync(path.join(path.dirname(s.file), s.sid), path.join(path.dirname(to), s.sid), { recursive: true });
    fs.copyFileSync(s.file, to);
    s.file = to;
    return 'moved to another folder';
  }
  if (e > 4) { takenBack(s.file, () => (dice(3) ? say(s, [{ type: 'text', text: `Other ${k}` }]) : ask(s, `Again ${k}`))); return 'shortened and written on in place'; }
  fs.writeFileSync(s.file, '');
  return 'emptied';
}

test('a long random life: what a client holds is what a walk from the start gives', { timeout: 3_000_000 }, async (t) => {
  const maps = path.join(root, 'maps');
  const life = (dir = maps) => { const l = tree(KNOBS); l.keepMapsIn(dir); lives.add(l); return l; };
  const end = (l) => { l.keepMapsIn(null); l.resetCache(); lives.delete(l); };
  let lib = life();
  let other = null;                                  // a second daemon in the same folder
  const all = [session(path.join(root, 'p0')), session(path.join(root, 'p0')), session(path.join(root, 'p1'))];
  const names = { alex: all[0], bo: all[1] };        // a name is another session's now and then
  const clients = Array.from({ length: 6 }, (_, i) => ({ name: i % 2 ? 'bo' : 'alex', every: [1, 1, 3, 9, 40, 150][i], held: null, stale: false }));
  let now = 1_790_100_000_000;
  const n = { delta: 0, whole: 0, unchanged: 0, misfit: 0, restarts: 0, pending: 0 };
  const log = [];
  for (let i = 0; i < STEPS; i++) {
    const s = names[pick(['alex', 'bo'])];
    const e = dice(400);
    let what;
    if (e < 6) what = befalls(s);
    else if (e < 12) { await (dice(2) ? lib.mapsKept() : null); end(lib); lib = life(); n.restarts++; what = 'restart'; }
    else if (e < 15) { names[pick(['alex', 'bo'])] = pick(all); if (names.alex === names.bo) names.bo = all.find((x) => x !== names.alex); what = 'a name goes to another session'; }
    else if (e < 18) { now += pick([-3_600_000, 200_000, 7_200_000]); what = 'the clock is set'; }
    else if (e < 21) { if (other) end(other); other = other ? null : life(); what = 'a second daemon comes or goes'; }
    else if (e < 24) {
      await lib.mapsKept();
      const f = fs.existsSync(maps) ? fs.readdirSync(maps).filter((x) => x.endsWith('.map')) : [];
      if (f.length) { const p = path.join(maps, pick(f)); const b = fs.readFileSync(p); if (b.length) { if (dice(2)) fs.truncateSync(p, dice(b.length)); else { b[dice(b.length)] ^= 1 << dice(8); fs.writeFileSync(p, b); } } }
      what = 'a kept map is damaged';
    } else if (e < 26) { const old = fs.existsSync(maps) ? fs.readdirSync(maps) : []; await lib.mapsKept(); if (old.length && dice(2)) { const p = path.join(maps, pick(old)); if (fs.existsSync(p)) { const b = fs.readFileSync(p); for (let j = 0; j < 12; j++) written(s); await lib.sessionGraphAsync(s.file, s.sid, { now }); await lib.mapsKept(); fs.writeFileSync(p, b); } } what = 'an older kept map comes back'; }
    else { const many = dice(12) ? 1 : 1 + dice(25); for (let j = 0; j < many; j++) what = written(s); }
    log.push(what);
    await turns();
    if (other && !dice(3)) await other.sessionGraphAsync(names.alex.file, names.alex.sid, { now });
    const due = clients.filter((c) => i % c.every === 0);
    const want = new Map();
    await Promise.all(due.map(async (c) => {
      const x = names[c.name];
      const h = c.held;
      const { file, sid } = x;
      const cur = await lib.sessionCursorAsync(file, sid, { now });
      let still = false;
      const wasOther = h && h.sessionId !== sid;
      if (h && cur.size === h.cursor.size && cur.agentBytes === h.cursor.agentBytes) { n.unchanged++; still = true; } else {
        // As the route: told how far it is while it is counted, and asked again.
        let far = null;
        while ((far = await lib.sessionReadyAsync(file, sid, { waitMs: dice(20) }))) { n.pending++; assert.ok(far.readBytes >= 0 && far.readBytes <= far.totalBytes); }
        let g = await lib.sessionMapAsync(file, sid, { since: h && h.rev, now });
        if (g.delta) n.delta++; else n.whole++;
        g = JSON.parse(JSON.stringify(g));
        c.held = join(h, g);
        if (!c.held) { n.misfit++; c.held = JSON.parse(JSON.stringify(await lib.sessionMapAsync(file, sid, { now }))); }
        c.stale = false;
      }
      c.stale = c.stale || still;
      if (!want.has(sid)) want.set(sid, (async () => { const l = tree(); const g = await l.sessionGraphAsync(file, sid, { now }); l.resetCache(); return JSON.parse(JSON.stringify(g)); })());
      const full = await want.get(sid);
      const say2 = () => `step ${i} of seed ${SEED}, ${c.name} every ${c.every}${still ? ', told "unchanged"' : ''}${wasOther ? ', another session than before' : ''}; just now: ${log.slice(-6).join(' | ')}`;
      try { assert.deepStrictEqual(plain(c.held, still), plain(full, still)); } catch (err) { err.message = `${say2()}\n${err.message.slice(0, 1500)}`; throw err; }
    }));
  }
  t.diagnostic(`${STEPS} steps: ${JSON.stringify(n)}; ${all.map((s) => fs.statSync(s.file).size).join(' ')} bytes`);
  assert.strictEqual(n.misfit, 0, 'a delta always fitted');
});
