'use strict';
// The messages the server holds while a session asks something: every client sees which they are, and can take one back, by its
// id, exactly once. None is lost, sent twice or put in another order by that.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const queueEdit = require('../lib/queueedit');
const { rig, bashDialog, BOX } = require('./asks-rig');

const entry = (id, text, more = {}) => ({ id, text, at: 1_800_000_000_000, run: null, automated: false, submit: true, settle: () => {}, ...more });
const ask = bashDialog('touch probe.txt');

test('the list: what a person sent, in its order, with what can be done with it', () => {
  const q = { entries: [
    entry('a', 'first'),
    entry('b', 'look [Attached image at /srv/up/1.png — view it with the Read tool.] and [Attached file at /srv/up/a.zip — a binary; inspect it]'),
    entry('job', null, { run: async () => {}, submit: false }), entry('own', 'a line of the server\'s own', { automated: true }),
    entry('keys', 'half a wo', { submit: false }), entry('sh', 'ls', { shell: true }), entry('box', 'typed already', { typedInBox: true }),
  ], inFlight: null };
  assert.deepEqual(queueEdit.heldList(q), { held: [
    { id: 'a', text: 'first', textLength: 5, sentAt: 1_800_000_000_000, attachments: 0, canChange: true },
    { id: 'b', text: q.entries[1].text, textLength: q.entries[1].text.length, sentAt: 1_800_000_000_000, attachments: 2, canChange: true },
    { id: 'sh', text: 'ls', textLength: 2, sentAt: 1_800_000_000_000, attachments: 0, canChange: false },
    { id: 'box', text: 'typed already', textLength: 13, sentAt: 1_800_000_000_000, attachments: 0, canChange: false },
  ] });
  for (const e of queueEdit.heldList(q).held) {
    assert.equal(e.canChange, queueEdit.editHeld({ entries: [...q.entries] }, e.id, { action: 'delete' }).ok, `${e.id}: what it says is what a take-back finds`);
  }
  for (const none of [null, undefined, {}, { entries: [] }]) assert.deepEqual(queueEdit.heldList(none), { held: [] });
});

test('one that is being typed now is still there, and cannot be changed; one that never waited is not', () => {
  assert.deepEqual(queueEdit.heldList({ entries: [], inFlight: entry('a', 'x', { waited: true }) }).held.map((e) => [e.id, e.typing, e.canChange]), [['a', true, false]]);
  assert.deepEqual(queueEdit.heldList({ entries: [], inFlight: entry('a', 'x') }).held, []);
});

test('long texts are cut and say so; 200 long ones stay a small answer, and none is left out', () => {
  const [one] = queueEdit.heldList({ entries: [entry('a', `${'x'.repeat(3_999)}😀 and so on`)] }).held;
  assert.deepEqual([one.text, one.textCut, one.textLength], ['x'.repeat(3_999), true, 4_011], 'no letter is cut in two');
  const many = queueEdit.heldList({ entries: Array.from({ length: 200 }, (_, i) => entry(String(i), `${i} ${'y'.repeat(100_000 - String(i).length - 1)}`)) });
  assert.equal(many.held.length, 200);
  assert.ok(many.held.every((e, i) => e.id === String(i) && e.text.length >= 200 && e.textCut && e.textLength === 100_000 && e.text.startsWith(`${i} `)));
  assert.ok(JSON.stringify(many).length < 160_000, String(JSON.stringify(many).length));
  const more = queueEdit.heldList({ entries: Array.from({ length: 1_005 }, (_, i) => entry(String(i), 'z')) });
  assert.deepEqual([more.held.length, more.heldMore], [500, 505]);
});

let R;
before(async () => { R = rig('held'); await R.start(); });
after(() => R.end());
const send = async (s, text) => {
  const r = await R.post(`/v1/sessions/${s.name}/keys`, { text, keys: ['Enter'] });
  assert.deepEqual([r.status, r.body.delivered], [200, false], r.text);
  return r.body.sendId;
};
const held = async (name) => (await R.api(`/v1/sessions/${name}/typing`)).body.held;
const take = (name, id, headers) => R.api(`/v1/sessions/${name}/queued/${id}/delete`, { method: 'POST', body: '{}', headers });

test('sent on one device, seen and taken back on another: the text comes with it, exactly once, and the rest goes in order', async () => {
  const s = await R.session(ask);
  const odd = 'red \u001b[31m and \u202Eturned\u202C\n  two rows “and quotes”';
  const ids = [await send(s, 'number one'), await send(s, odd), await send(s, 'number three'), await send(s, 'number four')];
  const list = await held(s.name);
  assert.deepEqual(list.map((e) => [e.id, e.text, e.canChange]), [[ids[0], 'number one', true], [ids[1], odd, true], [ids[2], 'number three', true], [ids[3], 'number four', true]]);
  assert.ok(Math.abs(Date.now() - list[0].sentAt) < 60_000);

  // Two devices at once.
  const both = await Promise.all([take(s.name, ids[1], { 'x-huginn-client': 'phone' }), take(s.name, ids[1], { 'x-huginn-client': 'desk' })]);
  const won = both.filter((r) => r.body.ok);
  assert.deepEqual(won.map((r) => [r.body.result, r.body.text]), [['deleted', odd]], 'one of them has it');
  const lost = both.find((r) => !r.body.ok).body;
  assert.deepEqual([lost.result, lost.reason, lost.text], ['unknown', 'taken-back', undefined], 'an app of today knows the word');
  assert.match(lost.error, /already taken back/);
  assert.deepEqual((await take(s.name, ids[1])).body.reason, 'taken-back', 'and later, too');
  assert.deepEqual((await held(s.name)).map((e) => e.id), [ids[0], ids[2], ids[3]], 'the ids stay');

  s.draw(BOX); s.word('idle');
  await R.until('three messages', () => s.typed().length >= 3);
  assert.deepEqual(s.typed(), ['number one', 'number three', 'number four']);
  await R.until('an empty list', async () => (await held(s.name)).length === 0);
  const late = (await take(s.name, ids[0])).body;
  assert.deepEqual([late.ok, late.result], [false, 'already_delivered'], 'gone to the session: it says so');
  assert.ok(!/number (one|two|three)|turned/.test(R.log), 'no text in the journal');
});

test('reworded on one device while another rewords it: who saw the older words is told, and nothing is written over', async () => {
  const s = await R.session(ask);
  const id = await send(s, 'as it was');
  const edit = (text, was) => R.post(`/v1/sessions/${s.name}/queued/${id}/edit`, { text, ...(was === undefined ? {} : { was }) });
  assert.equal((await edit('by the phone', 'as it was')).body.result, 'edited');
  const r = (await edit('by the desk', 'as it was')).body;
  assert.deepEqual([r.ok, r.result, r.text], [false, 'changed', 'by the phone']);
  assert.deepEqual((await held(s.name)).map((e) => [e.id, e.text]), [[id, 'by the phone']], 'the same id');
  assert.equal((await edit('as an older app does it')).body.result, 'edited', 'without `was` it is as ever');
  assert.equal((await take(s.name, id)).body.text, 'as an older app does it', 'what is taken back is what stood there last');
  assert.equal((await edit('too late', 'x')).body.reason, 'taken-back');
});

test('a long one can be read whole before it is changed; a megabyte is refused at the door', async () => {
  const s = await R.session(ask);
  const long = `start ${'w'.repeat(90_000)} end`;
  const id = await send(s, long);
  const [e] = await held(s.name);
  assert.deepEqual([e.textCut, e.textLength, e.text.length], [true, long.length, 4_000]);
  const whole = await R.api(`/v1/sessions/${s.name}/queued/${id}`);
  assert.deepEqual([whole.status, whole.body.id, whole.body.text === long, whole.body.canChange, whole.body.textCut], [200, id, true, true, undefined]);
  assert.equal((await R.post(`/v1/sessions/${s.name}/keys`, { text: 'x'.repeat(1_000_000), keys: ['Enter'] })).status, 413);
  assert.equal((await take(s.name, id)).body.text, long);
  const gone = await R.api(`/v1/sessions/${s.name}/queued/${id}`);
  assert.deepEqual([gone.status, gone.body.result, gone.body.reason], [404, 'unknown', 'taken-back']);
  assert.deepEqual((await R.api(`/v1/sessions/${s.name}/queued/0123456789ab`)).status, 404);
});

test('200 held messages: all are there, one from the middle comes out, the rest keeps its order', async () => {
  const s = await R.session(ask);
  const ids = [];
  for (let i = 0; i < 200; i++) ids.push(await send(s, `message number ${i}`));
  assert.deepEqual((await held(s.name)).map((e) => e.text), ids.map((_, i) => `message number ${i}`));
  assert.equal((await take(s.name, ids[100])).body.text, 'message number 100');
  assert.deepEqual((await held(s.name)).map((e) => e.id), ids.filter((_, i) => i !== 100));
});

test('a new name keeps them, with what is known of those that are gone; an ended session does not, nor does the next of its name', async () => {
  const s = await R.session(ask);
  const [a, b] = [await send(s, 'stays'), await send(s, 'goes back')];
  assert.equal((await take(s.name, b)).body.ok, true);
  const to = `${s.name}-new`;
  assert.equal((await R.post(`/v1/sessions/${s.name}/rename`, { name: to })).status, 200);
  assert.deepEqual((await held(to)).map((e) => [e.id, e.text]), [[a, 'stays']]);
  assert.equal((await take(to, b)).body.reason, 'taken-back');
  assert.equal((await R.api(`/v1/sessions/${s.name}/typing`)).status, 404);

  // Without a restart a session is told from the next of its name by the second it was made in.
  const born = Number(R.tmux('display-message', '-p', '-t', `=${to}:`, '#{session_created}'));
  await R.until('the next second', () => Date.now() / 1000 >= born + 1);
  R.tmux('kill-session', '-t', `=${to}`);
  const again = await R.session(ask, { name: to });
  await R.until('the queue of the ended one to be let go', async () => (await held(to)).length === 0);
  assert.equal((await take(to, a)).body.ok, false);
  again.draw(BOX); again.word('idle');
  await new Promise((r) => setTimeout(r, 1500));
  assert.deepEqual(again.typed(), [], 'nothing of it reaches another session');
});
