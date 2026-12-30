'use strict';
// A session played against the real map library, and what each client that polls it was
// answered: `node map-recording.js <seed> <steps>` writes one line of JSON for each question.
// The app's own test joins those answers and compares with `whole`, a walk from the start by a
// library that never saw the session (mobile/core/src/jvmTest, SessionMapRecordedTest).
//
// Each question carries what this file expects the app to hold (`asks`), so that a client that
// lost its place shows as that and not as a wrong map. The route's own order is kept: a cursor
// that matches is "unchanged" before anything is looked at. Time is the play's own: files are
// stamped with it, so that work rests and stalls when it says so.
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const LIB = path.dirname(require.resolve('../lib/sessiongraph'));
/** The library as a daemon that has just begun has it: nothing of what its parts remember is left. */
const fresh = () => { for (const f of Object.keys(require.cache)) if (path.dirname(f) === LIB) delete require.cache[f]; return require('../lib/sessiongraph'); };

async function record(seed, steps, put) {
  let sg = fresh();
  let state = seed >>> 0;
  const dice = (n) => { state = (Math.imul(state, 1103515245) + 12345) >>> 0; return (state >>> 8) % n; };
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'map-recording-'));
  const sid = '5e551000-0000-4000-8000-000000000001';
  const file = path.join(root, `${sid}.jsonl`);
  const sub = path.join(root, sid, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  let clock = Math.floor(Date.now() / 1000) - 40 * 86_400;
  let k = 0;
  const stampFile = (f) => fs.utimesSync(f, clock, clock);
  const line = (f, o) => { clock += dice(4); fs.appendFileSync(f, `${JSON.stringify({ ...o, uuid: `u${++k}`, timestamp: new Date(clock * 1000).toISOString() })}\n`); stampFile(f); };
  const usage = () => ({ input_tokens: 3 + dice(11), output_tokens: 7 + dice(500), cache_read_input_tokens: dice(9000), cache_creation_input_tokens: dice(40) });
  const models = ['claude-opus-5-5', 'claude-fable-5-1'];
  const say = (f, content) => line(f, { type: 'assistant', requestId: `r${k}`, message: { role: 'assistant', model: models[dice(9) ? 0 : 1], content, usage: usage() } });
  const user = (text) => line(file, { type: 'user', message: { role: 'user', content: text } });
  const tool = (name, input = {}) => { const id = `t${++k}`; say(file, [{ type: 'tool_use', id, name, input }]); return id; };
  const result = (id, text, bad = false) => line(file, { type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content: text, is_error: bad }] } });
  const agents = [];
  const agent = (id, { run = null, use = null } = {}) => {
    const d = run ? path.join(sub, 'workflows', run) : sub;
    fs.mkdirSync(d, { recursive: true });
    const f = path.join(d, `agent-${id}.jsonl`);
    line(f, { type: 'user', isSidechain: true, message: { role: 'user', content: `Look at ${id}` } });
    fs.writeFileSync(path.join(d, `agent-${id}.meta.json`), JSON.stringify({ agentType: run ? 'workflow-subagent' : 'Explore', spawnDepth: 1 + dice(3), ...(use && { toolUseId: use }) }));
    agents.push({ id, f, d, run });
  };
  const open = [];
  const clients = [1, 2, 7, 23].map((every) => ({ every, held: null }));
  user('Begin');
  try {
    for (let i = 0; i < steps; i++) {
      const d = dice(100);
      let what = 'grows';
      if (d < 22) open.push(tool('Bash', { command: `step ${i}` }));
      else if (d < 34) say(file, [{ type: 'text', text: `Now for number ${i}.` }]);
      else if (d < 50 && open.length) result(open.splice(dice(open.length), 1)[0], 'ok', d < 38);
      else if (d < 57) user(`And then ${i}?`);
      else if (d < 60) line(file, { type: 'system', subtype: 'compact_boundary', compactMetadata: { trigger: 'auto', preTokens: 1000 + i, postTokens: 10 } });
      // Several in one breath share a second: their order is by id then.
      else if (d < 68) for (let n = 1 + dice(5); n > 0; n--) { const use = tool('Agent', { description: `Part ${i}-${n}`, subagent_type: 'Explore' }); agent(`a${(dice(1 << 24) * 16 + n).toString(16).padStart(8, '0')}`, { use }); open.push(use); }
      else if (d < 72) { const run = `wf_${i}`; result(tool('Workflow'), `started ${run}`); for (let n = dice(4); n >= 0; n--) agent(`b${i.toString(16)}${n}`, { run }); }
      else if (d < 84 && agents.length) say(agents[dice(agents.length)].f, [{ type: 'tool_use', id: `t${++k}`, name: 'Read', input: {} }]);
      else if (d < 87 && agents.length) { const a = agents.filter((x) => x.run)[0]; if (a) { const j = path.join(a.d, 'journal.jsonl'); fs.appendFileSync(j, `${JSON.stringify({ type: 'result', agentId: a.id, result: 'Found it' })}\n`); stampFile(j); say(a.f, [{ type: 'text', text: 'end' }]); what = 'a run member ends'; } }
      else if (d < 90) { clock += 60 + dice(7200); what = 'it rests'; }
      else if (d < 91 && agents.length) { const [a] = agents.splice(dice(agents.length), 1); fs.unlinkSync(a.f); what = 'an agent is gone'; }
      else if (d < 92) {
        // A message is taken back: shorter in place, and written on at once or not.
        const all = fs.readFileSync(file, 'utf8').split('\n').slice(0, -1);
        const keep = Math.max(1, all.length - 1 - dice(6));
        fs.writeFileSync(file, `${all.slice(0, keep).join('\n')}\n`); stampFile(file);
        if (dice(2)) for (let n = dice(20); n >= 0; n--) say(file, [{ type: 'text', text: `Again ${i}-${n}` }]);
        what = 'taken back';
      } else if (d < 94) { sg = fresh(); what = 'a restart'; }
      else say(file, [{ type: 'thinking', thinking: 'hm' }]);
      const now = clock * 1000;
      const whole = await fresh().sessionGraphAsync(file, sid, { now });
      for (const c of clients) {
        if (i % c.every) continue;
        const asks = c.held && { size: c.held.cursor.size, agentBytes: c.held.cursor.agentBytes, since: c.held.rev };
        let answer;
        const where = c.held ? await sg.sessionCursorAsync(file, sid, { now }) : null;
        // After a restart a long session is counted first: the numbers of it can be less than before.
        if (what === 'a restart' && c.held && dice(2)) answer = { name: 'alex', claudeSessionId: sid, sessionId: sid, pending: true, readBytes: dice(1000), totalBytes: 1000 };
        else if (where && where.size === asks.size && where.agentBytes === asks.agentBytes) answer = { unchanged: true, cursor: where };
        else answer = { name: 'alex', ...await sg.sessionMapAsync(file, sid, { since: asks && asks.since, now }) };
        if (answer.rev) c.held = { rev: answer.rev, cursor: answer.cursor };
        put({ step: i, what, every: c.every, now, asks, answer: { ...answer, meta: { goals: `g${i}`, notes: '' } }, whole });
      }
    }
  } finally { fs.rmSync(root, { recursive: true, force: true }); }
}

if (require.main === module) {
  const [seed, steps] = process.argv.slice(2).map(Number);
  record(seed, steps, (o) => fs.writeSync(1, `${JSON.stringify(o)}\n`)).catch((e) => { console.error(e); process.exit(1); });
}
module.exports = { record };
