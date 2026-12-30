'use strict';
// A plan longer than a card is sent says so, and can be read whole: nobody says yes to a plan they could not read.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const q = require('../lib/questions');
const { parsePlanSidecar } = require('../lib/ask');
const { rig, RULE } = require('./asks-rig');

const NOW = 1_800_000_000_000;
const TS = Math.floor(NOW / 1000) - 5;
const long = (n, end = 'the last step') => `# A plan\n${'one step more. '.repeat(Math.ceil(n / 15)).slice(0, n - 9 - end.length)}${end}`;
const noteOf = (plan, whole) => parsePlanSidecar({ v: 1, tool: 'ExitPlanMode', ts: TS, input: { plan, planFilePath: '/p.md' } }, { whole });
const hook = (plan, more = {}) => ({ id: '1800000000000000001-1', pid: 1, sessionId: 's', tool: 'ExitPlanMode', input: { plan, planFilePath: '/p.md' }, ts: NOW - 4000, pane: true, ...more });
const asked = (plan, reqs = []) => q.buildQuestions({ requests: reqs, plan: noteOf(plan, true), now: NOW })[0];

test('a plan that is cut says so and how long it is; one that fits says neither', () => {
  const p = long(23_456);
  const it = asked(p);
  assert.equal(it.input.plan, p.slice(0, 8000), 'an app of today gets what it always got');
  assert.deepEqual([it.planCut, it.planLength], [true, 23_456]);
  assert.deepEqual([noteOf(p).planCut, noteOf(p).planLength], [true, 23_456], 'on the screen\'s own word of a plan, too');
  for (const n of [40, 7_999, 8_000]) {
    const fits = asked(long(n));
    assert.equal(fits.input.plan.length, n);
    assert.ok(!('planCut' in fits) && !('planLength' in fits) && !('planCut' in noteOf(long(n))), `${n} characters`);
  }
  assert.equal(asked(long(8_001)).planCut, true);
  assert.ok(!JSON.stringify(q.publicQuestion(it)).includes('the last step'), 'the rest does not ride every look');
});

test('two plans that differ after the cut are two questions', () => {
  const [a, b] = [asked(long(9_000, 'keep the backup')), asked(long(9_000, 'drop the backup'))];
  assert.equal(a.input.plan, b.input.plan);
  assert.notEqual(a.fingerprint, b.fingerprint, 'a yes to the one is no yes to the other');
  const was = q.askedNow([a], null);
  assert.equal(q.anotherAsked(was, q.askedNow([b], null, [], was)), true, 'and the second is told of');
  assert.equal(asked('# P').fingerprint, q.fingerprintFor('plan', 'ExitPlanMode', { plan: '# P', planFilePath: '/p.md' }), 'a short one is known as before');
});

test('a long plan still rides its request: what should change goes to it', () => {
  const p = long(12_000);
  const it = asked(p, [hook(p)]);
  assert.equal(it.id, '1800000000000000001-1');
  assert.equal(it.hookId, it.id);
  assert.equal(asked(p, [hook(long(12_000, 'another end'))]).hookId, null, 'not that of another plan with the same start');
});

test('the whole of it is bounded, and cuts no letter in two', () => {
  assert.deepEqual(q.wholePlan(asked(long(23_456))), { plan: long(23_456), planLength: 23_456, planCut: false });
  const huge = long(250_000);
  assert.deepEqual(q.wholePlan(asked(huge)), { plan: huge.slice(0, 200_000), planLength: 250_000, planCut: true });
  const faces = `${'a'.repeat(199_999)}${'😀'.repeat(10)}`;
  assert.equal(q.wholePlan(asked(faces)).plan, 'a'.repeat(199_999));
  assert.equal(q.wholePlan({ kind: 'permission', input: {} }), null);
});

let R;
before(async () => { R = rig('plan'); await R.start(); });
after(() => R.end());
const PLAN_DIALOG = [RULE, ' Ready to code?', '', ' ❯ 1. Yes, and use auto mode', '   2. Yes, manually approve edits', '   3. Tell Claude what to change', ''];

test('over HTTP: the card says it is cut, and the whole is one request away, as long as it waits', async () => {
  const s = await R.session(PLAN_DIALOG);
  const p = `${long(30_000)}\n\u202Eturned\u001b[31m red`;
  R.note('plan', s, { plan: p });
  const req = R.park(s, { tool: 'ExitPlanMode', input: { plan: p }, agentId: 'a1', agentType: 'Plan' });   // a helper's
  const { body: { questions: [it] } } = await R.api(`/v1/sessions/${s.name}/questions`);
  assert.deepEqual([it.id, it.kind, it.planCut, it.planLength, it.input.plan.length], [req.id, 'plan', true, p.length, 8000]);
  const scr = await R.api(`/v1/sessions/${s.name}/screen`);
  assert.deepEqual([scr.body.planPending.planCut, scr.body.planPending.planLength], [true, p.length]);
  assert.ok(!scr.text.includes('the last step'), 'no look at the screen carries the rest');

  const whole = await R.api(`/v1/sessions/${s.name}/questions/${it.id}/plan`);
  assert.deepEqual(whole, { status: 200, text: whole.text, body: { id: it.id, fingerprint: it.fingerprint, plan: p, planLength: p.length, planCut: false } });

  const over = await R.api(`/v1/sessions/${s.name}/questions/plan-1/plan`);
  assert.deepEqual([over.status, over.body.reason], [404, 'gone']);
  const none = await R.api(`/v1/sessions/nobody-here/questions/${it.id}/plan`);
  assert.equal(none.status, 404);
  assert.ok(!R.log.includes('the last step'), 'nothing of it in the journal');
});

test('over HTTP: what is no plan has none, and a plan that ends between the look and the asking is gone', async () => {
  const s = await R.session(PLAN_DIALOG);
  const perm = R.park(s, { tool: 'Edit', input: { file_path: '/srv/x/a', old_string: 'a', new_string: 'b' } });
  assert.equal((await R.api(`/v1/sessions/${s.name}/questions/${perm.id}/plan`)).status, 404);
  R.note('plan', s, { plan: long(9_000) });
  const it = (await R.api(`/v1/sessions/${s.name}/questions`)).body.questions.find((x) => x.kind === 'plan');
  require('node:fs').rmSync(require('node:path').join(R.state, '.plan', s.name));
  const r = await R.api(`/v1/sessions/${s.name}/questions/${it.id}/plan`);
  assert.deepEqual([r.status, r.body.reason], [404, 'gone']);
});
