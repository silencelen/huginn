'use strict';
// A map that is polled is sent once, and after that only what is new on it
// (lib/mapnews.js, sessionMapAsync). A session is played here record by record and
// followed by clients that ask at different times; each joins what it gets to what
// it holds, by the rule of docs/reference/api.md, and must hold the map that a walk
// from the start gives.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sg = require('../lib/sessiongraph');
const { stamp, newsOf } = require('../lib/mapnews');

/** Another instance: its answers are those of a daemon that never saw this session. */
const LIB = require.resolve('../lib/sessiongraph');
function another() {
  const kept = require.cache[LIB];
  delete require.cache[LIB];
  try { return require(LIB); } finally { require.cache[LIB] = kept; }
}
const lone = another();

const scratch = [];
after(() => { for (const d of scratch) fs.rmSync(d, { recursive: true, force: true }); });
const tmp = () => { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'mapnews-')); scratch.push(d); return d; };

const NOW = Date.now();
const bytes = (x) => Buffer.byteLength(JSON.stringify(x));

/** The client's side, as the reference tells it. Null when it has to ask for the whole. */
function join(held, d) {
  if (!d.delta) return d;
  if (!held || held.rev !== d.since) return null;
  const nodes = held.nodes.slice();
  for (const n of d.nodes) nodes[Number(n.id.slice(1))] = n;
  nodes.length = d.counts.nodes;
  const byId = (old, fresh) => [...new Map([...old, ...fresh].map((x) => [x.id, x])).values()];
  const agents = byId(held.agents, d.agents).sort((a, b) => (a.spawnTs || 0) - (b.spawnTs || 0) || (a.id < b.id ? -1 : 1));
  const workflows = byId(held.workflows, d.workflows);
  if (nodes.includes(undefined) || agents.length !== d.counts.agents || workflows.length !== d.counts.workflows) return null;
  const { delta, since, counts, ...rest } = d;
  return { ...rest, nodes, agents, workflows };
}
/** A map as it is compared: without its revision, its runs in the order of their ids (theirs means nothing). */
const plain = (g) => { const { rev, ...m } = JSON.parse(JSON.stringify(g)); m.workflows.sort((a, b) => (a.id < b.id ? -1 : 1)); return m; };

/** A session that is played: every call writes what Claude Code would. */
function play(dir) {
  const sid = '5e551000-0000-4000-8000-000000000001';
  const file = path.join(dir, `${sid}.jsonl`);
  const sub = path.join(dir, sid, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  fs.writeFileSync(file, '');
  let s = 0;
  let k = 0;
  const T0 = NOW - 40_000_000;
  const ts = () => new Date(T0 + (s += 3) * 1000).toISOString();
  const put = (f, o) => fs.appendFileSync(f, `${JSON.stringify(o)}\n`);
  const usage = () => ({ input_tokens: 3 + (s % 11), output_tokens: 7 + (s % 5), cache_read_input_tokens: s * 3, cache_creation_input_tokens: 4 });
  const say = (f, content, x = {}) => put(f, { type: 'assistant', uuid: `u${++k}`, requestId: `r${k}`, timestamp: ts(), message: { role: 'assistant', model: 'claude-opus-5-5', content, usage: usage() }, ...x });
  const p = {
    sid, file, sub,
    user: (text) => put(file, { type: 'user', uuid: `u${++k}`, timestamp: ts(), message: { role: 'user', content: text } }),
    text: (t) => say(file, [{ type: 'text', text: t }]),
    tool: (name = 'Bash', input = {}) => { say(file, [{ type: 'tool_use', id: `t${++k}`, name, input }]); return `t${k - 1}`; },
    result: (id, text = 'ok', bad = false) => put(file, { type: 'user', uuid: `u${++k}`, timestamp: ts(), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content: text, is_error: bad }] } }),
    compact: () => put(file, { type: 'system', subtype: 'compact_boundary', uuid: `u${++k}`, timestamp: ts(), compactMetadata: { trigger: 'auto', preTokens: 1000 + s, postTokens: 10 } }),
    noise: () => put(file, { type: 'attachment', uuid: `u${++k}`, timestamp: ts() }),
    agent(id, { run = null, tool = null, meta = true } = {}) {
      const d = run ? path.join(sub, 'workflows', run) : sub;
      fs.mkdirSync(d, { recursive: true });
      const f = path.join(d, `agent-${id}.jsonl`);
      put(f, { type: 'user', isSidechain: true, uuid: `u${++k}`, timestamp: ts(), message: { role: 'user', content: `Look at ${id}` } });
      const about = () => fs.writeFileSync(path.join(d, `agent-${id}.meta.json`), JSON.stringify({ agentType: run ? 'workflow-subagent' : 'Explore', spawnDepth: 1, ...(tool && { toolUseId: tool }) }));
      if (meta) about();
      return { f, about, works: () => say(f, [{ type: 'tool_use', id: `t${++k}`, name: 'Read', input: {} }]) };
    },
  };
  return p;
}

test('played record by record: whoever joins what is new holds the whole map, however seldom it asks', { timeout: 120_000 }, async (t) => {
  const p = play(tmp());
  let seed = 11;
  const dice = (n) => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed % n; };
  const clients = [1, 3, 17].map((every) => ({ every, held: null, got: 0, deltas: 0, wholes: 0 }));
  const open = [];
  const agents = [];
  let whole = 0;
  p.user('Begin');
  for (let i = 0; i < 260; i++) {
    const d = dice(20);
    if (d < 5) open.push(p.tool('Bash'));
    else if (d < 8) p.text(`Now for number ${i}.`);
    else if (d < 11 && open.length) p.result(open.shift(), 'ok', d === 10);
    else if (d < 12) p.user(`And then ${i}?`);
    else if (d < 13) p.compact();
    else if (d < 14) p.noise();
    else if (d < 16) { const id = p.tool('Agent', { description: `Part ${i}`, subagent_type: 'Explore' }); agents.push(p.agent(`a${i.toString(16).padStart(6, '0')}`, { tool: id, meta: d === 14 })); open.push(id); }
    else if (d < 17) { const id = p.tool('Workflow'); const run = `wf_${i}`; p.result(id, `started ${run}`); agents.push(p.agent(`b${i.toString(16).padStart(6, '0')}`, { run })); }
    else if (agents.length) { const a = agents[dice(agents.length)]; a.works(); a.about(); }
    for (const c of clients) {
      if (i % c.every) continue;
      const g = await sg.sessionMapAsync(p.file, p.sid, { since: c.held && c.held.rev, now: NOW });
      if (g.delta) c.deltas += 1; else c.wholes += 1;
      c.got += bytes(g);
      c.held = join(c.held, g);
      assert.ok(c.held, `step ${i}: joined`);
      const full = await lone.sessionGraphAsync(p.file, p.sid, { now: NOW });
      if (c.every === 1) whole += bytes(full);
      assert.deepStrictEqual(plain(c.held), plain(full), `step ${i}, a client that asks every ${c.every}`);
    }
  }
  for (const c of clients) assert.strictEqual(c.wholes, 1, 'the whole map once');
  assert.ok(clients[0].held.agents.length > 20 && clients[0].held.workflows.length > 3 && clients[0].held.nodes.length > 60, 'the play had something of everything');
  t.diagnostic(`asked every step: ${clients[0].got} bytes with what is new only, ${whole} bytes with the whole each time`);
  assert.ok(clients[0].got < whole / 5);
});

test('a block that was last goes again when work resumes, and the client drops it', async () => {
  const p = play(tmp());
  p.user('Begin');
  p.tool();
  p.text('Done.');
  const a = await sg.sessionMapAsync(p.file, p.sid);
  assert.deepStrictEqual(a.nodes.map((n) => n.kind), ['user', 'action', 'response']);
  p.tool();
  const b = await sg.sessionMapAsync(p.file, p.sid, { since: a.rev });
  assert.strictEqual(b.delta, true);
  assert.deepStrictEqual([b.counts.nodes, b.nodes.map((n) => n.id)], [2, ['n1']], 'n0 is not sent again; n2 is gone');
  const held = join(a, b);
  assert.deepStrictEqual(held.nodes.map((n) => n.kind), ['user', 'action']);
  const c = await sg.sessionMapAsync(p.file, p.sid, { since: b.rev });
  assert.deepStrictEqual([c.delta, c.rev, c.nodes, c.agents, c.workflows], [true, b.rev, [], [], []], 'nothing new is nothing');
});

test('who names nothing, or something else, gets the whole: another epoch, a revision to come, rubbish', async () => {
  const p = play(tmp());
  p.user('Begin');
  p.text('Yes.');
  const a = await sg.sessionMapAsync(p.file, p.sid);
  const [epoch, n] = a.rev.split('-');
  for (const since of [null, undefined, '', 'x', '0', `${epoch}-${Number(n) + 1}`, `${epoch}-`, `${epoch}--1`, `${'0'.repeat(12)}-1`, `${epoch}-1e3`, `${a.rev} `, 'a'.repeat(5000)]) {
    const g = await sg.sessionMapAsync(p.file, p.sid, { since });
    assert.deepStrictEqual([g.delta, g.nodes.length, g.rev], [undefined, 2, a.rev], String(since).slice(0, 30));
  }
  sg.resetCache();   // what a restart does to the memory
  const b = await sg.sessionMapAsync(p.file, p.sid, { since: a.rev });
  assert.strictEqual(b.delta, undefined);
  assert.notStrictEqual(b.rev, a.rev);
});

test('an agent that is gone, or two of one name: the whole, never a delta that cannot say it', async () => {
  const p = play(tmp());
  p.user('Begin');
  const x = p.agent('a1', { tool: p.tool('Agent', { description: 'one' }) });
  p.agent('a2', { tool: p.tool('Agent', { description: 'two' }) });
  const a = await sg.sessionMapAsync(p.file, p.sid, { now: NOW });
  fs.unlinkSync(x.f);
  const b = await sg.sessionMapAsync(p.file, p.sid, { since: a.rev, now: NOW });
  assert.deepStrictEqual([b.delta, b.agents.map((g) => g.id)], [undefined, ['a2']]);
  const wire = { nodes: [], agents: [{ id: 'a' }, { id: 'a' }], workflows: [], totals: {}, rate: {}, cursor: {} };
  assert.strictEqual(stamp(null, wire, 0), null);
  assert.strictEqual(newsOf(null, wire, 'x'), wire);
});

test('a transcript with another in its place, or a shorter one: the whole of the new one', async () => {
  const p = play(tmp());
  p.user('Begin');
  p.text('Yes.');
  const a = await sg.sessionMapAsync(p.file, p.sid);
  const other = `${p.file}.new`;
  fs.writeFileSync(other, fs.readFileSync(p.file, 'utf8').replaceAll('Begin', 'Other') + fs.readFileSync(p.file, 'utf8'));
  fs.renameSync(other, p.file);
  const b = await sg.sessionMapAsync(p.file, p.sid, { since: a.rev });
  assert.deepStrictEqual([b.delta, b.nodes[0].label], [undefined, 'Other']);
  fs.writeFileSync(p.file, '');
  const c = await sg.sessionMapAsync(p.file, p.sid, { since: b.rev });
  assert.deepStrictEqual([c.delta, c.nodes], [undefined, []]);
});
