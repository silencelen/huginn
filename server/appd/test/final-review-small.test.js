'use strict';
// The final review: two small things by themselves.
const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { rig, wait, bashDialog, BOX, OLD, NEW } = require('./final-review-rig');

for (const [label, bin] of [['this one', NEW], ...(OLD ? [['the released one', OLD]] : [])]) {
  test(`one question at a time, the same command in two folders: the second one's notice is answered: ${label}`, async (t) => {
    const r = rig(bin === NEW ? 'frsman' : 'frsmao', {}, { bin });
    try {
      await r.start();
      const s = await r.session(bashDialog('make test'));
      const cards = async () => (await r.api(`/v1/sessions/${s.name}/questions`)).body.questions;
      const one = r.park(s, { tool: 'Bash', input: { command: 'make test' }, cwd: '/srv/a' });
      const a = (await cards())[0];
      const first = await r.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint: a.fingerprint });
      one.end();
      await wait(1500);
      const two = r.park(s, { tool: 'Bash', input: { command: 'make test' }, cwd: '/srv/b' });
      const b = (await cards())[0];
      const second = await r.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint: b.fingerprint });
      two.end();
      t.diagnostic(JSON.stringify([first.status, second.status, second.body]));
      assert.deepEqual([first.status, second.status], [200, 200]);
    } finally { await r.end(); }
  });
}

test('huginn-sessions finds a session whose name has a capital letter', async (t) => {
  const r = rig('frcaps', {}, { bin: NEW });
  try {
    await r.start();
    const s = await r.session(BOX, { state: 'idle', title: 'claude' });
    r.tmux('rename-session', '-t', `=${s.name}`, 'Work');
    await wait(1200);
    const list = (await r.api('/v1/sessions')).body.sessions.map((x) => x.name);
    // The tool asks for the name in small letters, whatever was typed (bin/huginn-sessions nameOf).
    const src = require('node:fs').readFileSync(path.join(__dirname, '..', '..', 'bin', 'huginn-sessions'), 'utf8');
    const asked = /function nameOf[\s\S]{0,300}toLowerCase/.test(src) ? 'work' : 'Work';
    const said = [(await r.api(`/v1/sessions/${asked}/questions`)).status, (await r.api('/v1/sessions/Work/questions')).status];
    t.diagnostic(JSON.stringify({ list, asked, said }));
    assert.deepEqual([list.includes('Work'), said[0]], [true, 200]);
  } finally { await r.end(); }
});
