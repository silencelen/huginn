'use strict';
// Two helpers may want the very same command in two folders, one after the other. A notice's Yes has a fingerprint and no more: it counts
// for the question it was shown with, also when the same was asked elsewhere a moment ago, and for no other.
//
// Why it cannot land on another's: the fingerprint of a permission has the agent and its folder in it, so an answer says itself for
// whom it is. Nothing is told by how long ago something ended, and nothing has to be remembered. A fingerprint without that (the
// daemon before the update sent them) counts only for what was asked before this daemon began: no newer question was shown with one.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { rig, wait, bashDialog } = require('./final-review-rig');
const { fingerprintFor } = require('../lib/questions');

const r = rig('whom');
before(() => r.start());
after(() => r.end());

const COMMAND = 'make test';
/** Whether the hook of `q` was given an answer: this process stands for it, and takes none. */
const given = (q) => fs.readdirSync(q.dir).some((f) => f.startsWith(q.id) && f.endsWith('.ans'));
const ask = (s, cwd, more = {}) => r.park(s, { tool: 'Bash', input: { command: COMMAND }, cwd, ...more });
const cards = async (s) => (await r.api(`/v1/sessions/${s.name}/questions`)).body.questions;
const yes = (s, fingerprint) => r.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint });
/** The hook of `q` takes what it is given, as Claude Code's does. */
const taking = (q) => { const t = setInterval(() => { try { fs.renameSync(`${q.dir}/${q.id}.ans`, `${q.dir}/${q.id}.taken`); q.end(); clearInterval(t); } catch { /* not yet */ } }, 20); return t; };

for (const [what, first, second] of [
  ['one agent in two folders', ['/srv/a'], ['/srv/b']],
  ['two helpers in one folder', ['/srv/a', { agentId: 'a1' }], ['/srv/a', { agentId: 'b1' }]],
]) {
  test(`${what}: each notice's Yes counts for its own question, and a late one for the first does nothing to the second`, async () => {
    const s = await r.session(bashDialog(COMMAND));
    const one = ask(s, ...first);
    const [a] = await cards(s);
    let hook = taking(one);
    assert.equal((await yes(s, a.fingerprint)).status, 200);
    clearInterval(hook);
    const two = ask(s, ...second);
    const [b] = await cards(s);
    assert.notEqual(a.fingerprint, b.fingerprint);
    // The first one's notice stands on another phone still, and is pressed now, in the same second or an hour later.
    const late = await yes(s, a.fingerprint);
    assert.deepEqual([late.status, late.body.reason, given(two), s.typed(), s.other()], [409, 'changed', false, [], []], late.text);
    assert.match(late.body.error, /asked twice.*Open the session/);
    hook = taking(two);
    const now = await yes(s, b.fingerprint);
    clearInterval(hook);
    assert.deepEqual([now.status, s.other()], [200, []], now.text);
  });
}

test('while both wait each is known by its own, and its card answers it', async () => {
  const s = await r.session(bashDialog(COMMAND));
  const one = ask(s, '/srv/a'); await wait(5);
  const two = ask(s, '/srv/b');
  const list = await cards(s);
  assert.equal(new Set(list.map((q) => q.fingerprint)).size, 2);
  const hook = taking(two);
  const by = await r.post(`/v1/sessions/${s.name}/questions/${two.id}`, { behavior: 'allow', fingerprint: list.find((q) => q.id === two.id).fingerprint });
  clearInterval(hook);
  assert.deepEqual([by.status, given(one)], [200, false], by.text);
  one.end();
});

test('a fingerprint from before the update: what was asked then is answered, what is newer is not', async () => {
  const s = await r.session(bashDialog(COMMAND));
  const old = ask(s, '/srv/a', { ts: Date.now() - 3600_000 / 2 });
  const plain = fingerprintFor('permission', 'Bash', { command: COMMAND });
  const hook = taking(old);
  assert.equal((await yes(s, plain)).status, 200);
  clearInterval(hook);
  const fresh = ask(s, '/srv/b');
  const late = await yes(s, plain);
  assert.deepEqual([late.status, given(fresh), s.other()], [409, false, []], late.text);
  fresh.end();
});
