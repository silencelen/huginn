'use strict';
// The final review: an answer lands on no other question than the one that was shown, by both daemons; and what a card of the
// daemon before the update is worth after it.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { rig, wait, bashDialog, BOX, RULE, OLD, NEW } = require('./final-review-rig');

const pick = (q, rows) => [RULE, ' ☐ Pick', '', q, '', ...rows.map((r, i) => `${i ? ' ' : '❯'} ${i + 1}. ${r}`), '', 'Enter to select · ↑/↓ to navigate · Esc to cancel'];
const plan = [RULE, ' Ready to code?', '', ' Would you like to proceed?', ' ❯ 1. Yes, and bypass permissions', '   2. Yes, manually approve edits', '   3. No, keep planning', '', ' ctrl+g to edit in vim'];
const rigs = [];
const both = [['this one', NEW, 'fransn'], ...(OLD ? [['the released one', OLD, 'franso']] : [])];
before(async () => { for (const [label, bin, sock] of both) { const r = rig(sock, {}, { bin }); rigs.push([label, r]); await r.start(); } });
after(async () => { for (const [, r] of rigs) await r.end(); });
const each = (name, fn) => test(name, async (t) => { for (const [label, r] of rigs) await t.test(label, () => fn(r, label)); });

const prompt = async (r, s) => r.until('the question', async () => ((await r.api(`/v1/sessions/${s.name}/screen`)).body || {}).prompt);
const cards = async (r, s) => (await r.api(`/v1/sessions/${s.name}/questions`)).body.questions;
const said = (a) => [a.status, (a.body || {}).reason || (a.body || {}).ok || a.text];

each('the first question is over at the keyboard, the second is up: a Yes for the first types nothing', async (r) => {
  const s = await r.session(bashDialog('make clean'));
  const one = r.park(s, { tool: 'Bash', input: { command: 'make clean' } });
  const p = await prompt(r, s);
  const [c] = await cards(r, s);
  one.end();
  s.shows(bashDialog('rm -r /srv/x/data'));
  const two = r.park(s, { tool: 'Bash', input: { command: 'rm -r /srv/x/data' } });
  const a = await r.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint: p.fingerprint });
  const b = await r.post(`/v1/sessions/${s.name}/questions/${c.id}`, { behavior: 'allow', fingerprint: c.fingerprint });
  await wait(500);
  assert.deepEqual([said(a)[0], said(b)[0], s.typed(), s.other()], [409, 409, [], []], `${a.text} ${b.text}`);
  two.end();
});

each('a plan, then a question: the plan\'s yes does not pick the question\'s first row', async (r) => {
  const s = await r.session(plan);
  r.note('plan', s, { plan: 'Take it all down', planFilePath: '/srv/x/plan.md' });
  const p = await prompt(r, s);
  const c = (await cards(r, s)).find((q) => q.kind === 'plan');
  s.shows(pick('Which one goes first?', ['the database', 'the backup']));
  const a = await r.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint: p.fingerprint });
  const b = c && await r.post(`/v1/sessions/${s.name}/questions/${c.id}`, { decision: 'approve', option: 1, fingerprint: c.fingerprint });
  await wait(500);
  assert.deepEqual([a.status, b && b.status !== 200, s.typed(), s.other()], [409, true, [], []], `${a.text} ${b && b.text}`);
});

each('answered at the keyboard meanwhile: nothing goes into the box', async (r) => {
  const s = await r.session(bashDialog('make all'));
  const one = r.park(s, { tool: 'Bash', input: { command: 'make all' } });
  const p = await prompt(r, s);
  const [c] = await cards(r, s);
  one.end(); s.shows(BOX); s.word('running');
  const a = await r.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint: p.fingerprint });
  const b = await r.post(`/v1/sessions/${s.name}/questions/${c.id}`, { behavior: 'allow', fingerprint: c.fingerprint });
  await wait(500);
  assert.deepEqual([a.status, b.status, s.typed(), s.other()], [409, 409, [], []], `${a.text} ${b.text}`);
});

each('two apps answer in the same moment, one Yes and one No: one counts, the other is told', async (r) => {
  const s = await r.session(pick('Shall it go?', ['Yes', 'No']));
  const p = await prompt(r, s);
  const [a, b] = await Promise.all([1, 2].map((option) => r.post(`/v1/sessions/${s.name}/answer`, { option, fingerprint: p.fingerprint })));
  await wait(800);
  const keys = s.other().join('').replace(/[\r\n]/g, '');
  assert.deepEqual([[a.status, b.status].sort(), keys.replace(/[^12]/g, '').length], [[200, 409], 1], `${a.text} ${b.text} ${JSON.stringify(s.other())}`);
});

each('a plan that was written anew under the same dialog is not approved by the old card', async (r) => {
  const s = await r.session(plan);
  r.note('plan', s, { plan: 'First', planFilePath: '/srv/x/plan.md' });
  await prompt(r, s);
  const c = (await cards(r, s)).find((q) => q.kind === 'plan');
  r.note('plan', s, { plan: 'Second, another one', planFilePath: '/srv/x/plan.md' });
  const b = await r.post(`/v1/sessions/${s.name}/questions/${c.id}`, { decision: 'approve', option: 1, fingerprint: c.fingerprint });
  await wait(500);
  assert.deepEqual([b.status, s.other()], [409, []], b.text);
});

test('a card and a notice of the daemon before the update answer the same question after it, or bring it anew', { skip: !OLD && 'the released daemon is not there' }, async () => {
  const r = rig('frup2', {}, { bin: OLD });
  try {
    await r.start();
    const s = await r.session(bashDialog('make clean'));
    const one = r.park(s, { tool: 'Bash', input: { command: 'make clean' } });
    const s2 = await r.session(pick('Shall it go?', ['Yes', 'No']));
    const [c] = await cards(r, s);
    const p2 = await prompt(r, s2);
    await r.stop(); r.use(NEW); await r.start();
    const both = async (card, shown) => [await r.post(`/v1/sessions/${s.name}/questions/${card.id}`, { behavior: 'allow', fingerprint: card.fingerprint }),
      await r.post(`/v1/sessions/${s2.name}/answer`, { option: 2, fingerprint: shown.fingerprint })];
    let [a, b] = await both(c, p2);
    const [now] = await cards(r, s);
    if (now.fingerprint.length !== c.fingerprint.length) {
      // From 3.33.1 on they are made another way: nothing is pressed, and whoever asked is given the question as it is now.
      await wait(500);
      assert.deepEqual([a.status, b.status, a.body.question.fingerprint, s2.other()], [409, 409, now.fingerprint, []], `${a.text} ${b.text}`);
      [a, b] = await both(now, await prompt(r, s2));
    }
    await wait(500);
    assert.deepEqual([a.status, b.status, s2.other().join('').includes('2')], [200, 200, true], `${a.text} ${b.text}`);
    one.end();
  } finally { await r.end(); }
});
