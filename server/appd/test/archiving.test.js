'use strict';
// A session on its way into the archive. The copy of its conversation is made off the event loop and takes as long as the disk does,
// and here as long as each scene wants: what may happen meanwhile, and that it is never ended without a card, nor cut off in its work.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { wait, bashDialog } = require('./final-review-rig');
const { world, real } = require('./archiving-rig');

const w = world('arcg');
const { r } = w;
before(() => w.start());
after(() => r.end());
const send = (s, text) => r.post(`/v1/sessions/${s.name}/keys`, { text, keys: ['Enter'] });

test('a message while it is copied: it is taken and answered, the session goes on and its person is told; archived again it has both', async () => {
  const s = await w.session();
  await w.copies(s);
  const a = await send(s, 'one more thing');
  assert.deepEqual([a.status, a.body.delivered, s.typed().at(-1)], [200, true, 'one more thing'], a.text);
  w.go(s);
  await w.goesOn(s);
  const told = w.told(s);
  assert.equal(told.length, 1);
  assert.match(told[0], /A message came while its conversation was being saved, so the session goes on\. Archive it again/);
  s.word('running'); await r.until('it to work', async () => (await w.word(s)) === 'running');
  s.word('idle'); await wait(4000);
  assert.ok(w.lives(s), 'the wish is gone with the message');
  await w.wraps(s);
  assert.equal((await w.archived(s)).tmuxName, s.name);
});

test('it runs again by itself: it is not ended; it asks something: neither, and the question tells of itself', async () => {
  const [s, q] = [await w.session(), await w.session()];
  await w.copies(s); await w.copies(q);
  s.word('running');
  q.draw(bashDialog('make')); q.word('attention');
  await r.until('that it was called off', () => new RegExp(`${s.name} is not archived, it goes on \\(running\\)`).test(r.log) && new RegExp(`${q.name} is not archived, it goes on \\(attention\\)`).test(r.log));
  // Idle once more before the copy is there: it has been called off, and stays so.
  s.word('idle'); q.word('idle');
  w.go(s); w.go(q);
  await w.goesOn(s); await w.goesOn(q);
  assert.match(w.told(s).join(), /It went on working/);
  assert.deepEqual(w.told(q), []);
});

test('a full disk: it goes on, once and in words, and nothing is tried again by itself; at once says 507', async () => {
  const s = await w.session();
  await w.copies(s);
  w.put('nocard', 'ENOSPC');
  try {
    w.go(s);
    await w.goesOn(s);
    const other = await w.session();
    for (let i = 0; i < 20; i++) { other.word(i % 2 ? 'idle' : 'running'); await wait(200); }
    assert.equal(fs.readFileSync(w.at(`copying-${s.sid}`), 'utf8'), 'x', 'one copy, not one with every state file');
    assert.deepEqual(w.told(s).map((t) => /disk is full.*Make room/.test(t)), [true]);
    const now = await r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
    assert.deepEqual([now.status, /disk is full/.test(now.body.error)], [507, true], now.text);
    await w.goesOn(s);
  } finally { w.take('nocard'); }
  const now = await r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
  assert.deepEqual([now.status, now.body.archived], [202, true], now.text);
  await w.archived(s);
});

test('pressed again while it is copied: one phrase, one card; "now" then waits for that one', async () => {
  const s = await w.session();
  await w.copies(s);
  const typed = s.typed().length;
  const again = await r.post(`/v1/sessions/${s.name}/archive`, {});
  assert.deepEqual([again.status, again.body.pending, s.typed().length], [202, true, typed], again.text);
  const now = r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
  await wait(300);
  w.go(s);
  const a = await now;
  assert.deepEqual([a.status, a.body.archived, a.body.archive.id], [202, true, s.sid], a.text);
  await w.archived(s);
  assert.equal(fs.readFileSync(w.at(`copying-${s.sid}`), 'utf8').length < 3, true);
});

test('another end while it is copied: a wind-down is refused, and one that ends it at once leaves the card all the same', async () => {
  const [s, d, k] = [await w.session(), await w.session(), await w.session()];
  for (const x of [s, d, k]) await w.copies(x);
  const soft = await r.post(`/v1/sessions/${s.name}/soft-end`, {});
  assert.deepEqual([soft.status >= 400, w.lives(s)], [true, true], soft.text);
  assert.match(soft.body.error, /being archived already/);
  assert.ok((await r.api(`/v1/sessions/${d.name}`, { method: 'DELETE' })).status < 300);
  real(r, 'kill-session', '-t', `=${k.name}`);
  for (const x of [s, d, k]) { w.go(x); await w.archived(x); }
});

test('to one that is archived at once nothing is sent, and it says so', async () => {
  const s = await w.session();
  const now = r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
  await r.until('its copy', () => w.has(`copying-${s.sid}`));
  const a = await send(s, 'are you there?');
  assert.deepEqual([a.status, a.body.reason, s.typed()], [409, 'archiving', []], a.text);
  assert.match(a.body.error || a.body.message, /being archived, so nothing was sent/);
  w.go(s);
  assert.equal((await now).status, 202);
  await w.archived(s);
});

test('renamed while it is copied: the card has its new name, and nothing stays under either', async () => {
  const s = await w.session();
  await w.copies(s);
  const to = `${s.name}-new`;
  const named = await r.post(`/v1/sessions/${s.name}/rename`, { to, name: to });
  assert.equal(named.status, 200, named.text);
  w.go(s);
  const c = await w.archived(s);
  assert.equal(c.tmuxName, to);
  await r.until('its state files to go', () => ![s.name, to].some((n) => fs.existsSync(path.join(r.state, n))));
  assert.deepEqual((await r.api('/v1/sessions')).body.sessions.filter((x) => x.name.startsWith(s.name)), []);
});

test('its name is another session\'s by then: the card is of the old one, and the new one is left alone', async () => {
  const s = await w.session();
  await w.copies(s);
  real(r, 'kill-session', '-t', `=${s.name}`);
  const next = await w.session({ name: s.name });
  w.go(s);
  assert.equal((await w.archived(s)).id, s.sid);
  await wait(1200);
  assert.deepEqual([w.lives(next), await w.card(next)], [true, null]);
  assert.ok(fs.existsSync(path.join(r.state, next.name)), 'the new one keeps its state file');
});

test('another conversation was opened in it: it is not ended', async () => {
  const s = await w.session();
  await w.copies(s);
  s.word('idle', { sessionId: crypto.randomUUID() });
  w.go(s);
  await w.goesOn(s);
  assert.match(w.told(s).join(), /Another conversation was opened/);
});

test('two that have settled at once are both archived', async () => {
  const [a, b] = [await w.session(), await w.session()];
  await Promise.all([w.wraps(a), w.wraps(b)]);
  w.go(a); w.go(b);
  await w.archived(a); await w.archived(b);
});
