'use strict';
// The final review: a session that gets another name while the copy for its archive is made (slowed to 4 s).
const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, BOX } = require('./final-review-rig');

test('renamed while it is archived: nothing of it stays behind under the new name', async (t) => {
  const r = rig('frren');
  try {
    const slow = path.join(r.tmp, 'slow.js');
    fs.writeFileSync(slow, `const M = require('node:module'); const load = M._load; let done = null;
M._load = function (what, ...more) { const it = load.call(this, what, ...more);
  if (typeof what !== 'string' || !what.endsWith('archive-copy')) return it;
  done ||= { ...it, keepCopy: async (...a) => { await new Promise((ok) => setTimeout(ok, 4000)); return it.keepCopy(...a); } }; return done; };`);
    await r.start({ NODE_OPTIONS: `--require ${slow}` });
    const sid = crypto.randomUUID();
    const file = path.join(r.tmp, 'claude', 'projects', '-srv-x', `${sid}.jsonl`);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, `${JSON.stringify({ type: 'user', uuid: crypto.randomUUID(), sessionId: sid, timestamp: new Date().toISOString(), message: { role: 'user', content: 'one' } })}\n`);
    const s = await r.session(BOX, { state: 'idle', title: 'claude', sid, transcript: file });
    const list = async () => (await r.api('/v1/sessions')).body.sessions.map((x) => x.name);
    await r.until('it in the list', async () => (await list()).includes(s.name));
    const going = r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
    await wait(1000);
    const named = await r.post(`/v1/sessions/${s.name}/rename`, { to: 'renamed', name: 'renamed' });
    const done = await going;
    await wait(500);
    const left = fs.existsSync(path.join(r.state, 'renamed'));
    const rows = fs.readdirSync(path.join(r.tmp, 'data'), { recursive: true }).filter((f) => f.endsWith('.json') && /regist|sessions/.test(f) && fs.readFileSync(path.join(r.tmp, 'data', f), 'utf8').includes('"renamed"'));
    t.diagnostic(JSON.stringify({ named: [named.status, named.body], done: [done.status, done.body && done.body.error], list: await list(), left, rows, data: fs.readdirSync(path.join(r.tmp, 'data')).join(' ') }));
    assert.deepEqual([named.status, left, rows], [200, false, []]);
  } finally { await r.end(); }
});
