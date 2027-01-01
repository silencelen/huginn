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
after(() => r.end());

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
