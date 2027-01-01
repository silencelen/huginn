'use strict';
// A session without a state file whose shell takes a while to start Claude. The list is read before that, and found no Claude there: the row
// had no id, no transcript and no state for a minute.

const { test, after } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { rig } = require('./asks-rig');

const r = rig('starts');
const many = rig('looks');
after(() => r.end());
after(() => many.end());

test('a session is looked at again soon where its shell had not started Claude yet', async () => {
  const id = crypto.randomUUID();
  const dir = path.join(r.tmp, 'claude', 'projects', r.tmp.replace(/[^A-Za-z0-9]/g, '-'));
  fs.mkdirSync(dir, { recursive: true });
  const at = new Date().toISOString();
  fs.writeFileSync(path.join(dir, `${id}.jsonl`), [
    { type: 'user', message: { role: 'user', content: 'hello' }, sessionId: id, cwd: r.tmp, timestamp: at },
    { type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: id, cwd: r.tmp, timestamp: at },
  ].map((l) => `${JSON.stringify(l)}\n`).join(''));
  const claude = path.join(r.tmp, 'claude-bin', 'claude');
  fs.mkdirSync(path.dirname(claude));
  fs.writeFileSync(claude, `#!${process.execPath}\nrequire('fs').writeFileSync('${r.tmp}/began', '');\nsetInterval(() => {}, 1000);\n`, { mode: 0o755 });
  await r.start();
  r.tmux('new-session', '-d', '-s', 'orchard', '-c', r.tmp, `bash -c "read -t 4 _; '${claude}' --resume ${id}; true"`);
  const row = async () => (await r.api('/v1/sessions')).body.sessions.find((s) => s.name === 'orchard');
  const first = await r.until('the row', row);
  assert.deepEqual([fs.existsSync(path.join(r.tmp, 'began')), first.claudeSessionId], [false, null], 'it was read before Claude was there');
  await r.until('Claude', () => fs.existsSync(path.join(r.tmp, 'began')));
  const known = await r.until('the id', async () => { const s = await row(); return s.claudeSessionId && s; }, 30_000);
  assert.deepEqual([known.claudeSessionId, known.hasTranscript, known.state], [id, true, 'idle']);
});

test('the sessions of a list share one look at the processes', async () => {
  const looks = path.join(many.tmp, 'looks');
  const counts = path.join(many.tmp, 'counts.js');
  fs.writeFileSync(looks, '');
  fs.writeFileSync(counts, `const fs = require('fs'), was = fs.readdirSync;\n`
    + `fs.readdirSync = (p, ...a) => { if (p === '/proc') fs.appendFileSync(${JSON.stringify(looks)}, 'x'); return was(p, ...a); };\n`);
  await many.start({ NODE_OPTIONS: `--require ${counts}` });
  for (let i = 0; i < 60; i++) many.tmux('new-session', '-d', '-s', `plum-${i}`, 'cat');
  const before = fs.statSync(looks).size;
  const began = Date.now();
  for (let i = 0; i < 3; i++) assert.equal((await many.api('/v1/sessions')).body.sessions.length, 60);
  const took = fs.statSync(looks).size - before;
  const seconds = (Date.now() - began) / 1000;
  assert.ok(took >= 1, 'somebody looked');
  assert.ok(took <= seconds + 3, `${took} looks in ${seconds} s for 60 sessions`);
});
