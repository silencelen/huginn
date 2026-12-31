'use strict';
// The daemon ends while a session is on its way into the archive, at every place of it: afterwards the session is archived, or it goes
// on and its person is told. Never half, and never brought back by the start though it was archived.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { wait } = require('./final-review-rig');
const { world, real } = require('./archiving-rig');

const scene = (what, label, fn) => test(what, async () => {
  const w = world(label);
  try { await w.start(); await fn(w, w.r); } finally { for (const f of ['keep', 'refuse', 'nocard', 'late']) w.take(f); w.put('go'); await w.r.end(); }
});
const names = async (r) => (await r.api('/v1/sessions')).body.sessions.map((x) => x.name);
/** It stands in the list of those that a start brings back. */
const listed = (r, s) => r.until('it in the restore list', () => {
  const dir = path.join(r.tmp, 'data');
  try { return fs.readdirSync(dir).some((f) => /json$/.test(f) && fs.readFileSync(path.join(dir, f), 'utf8').includes(s.sid)); } catch { return false; }
});

scene('killed in the copy: the session goes on, half a copy is cleared away, and its person is told', 'arcc', async (w, r) => {
  const s = await w.session();
  await w.copies(s);
  // As far as a copy of a long conversation may have come.
  fs.mkdirSync(path.join(r.tmp, 'data', 'archive', s.sid), { recursive: true });
  fs.writeFileSync(path.join(r.tmp, 'data', 'archive', s.sid, 'transcript.jsonl.tmp'), 'half of it');
  await r.kill();
  await w.start();
  await w.goesOn(s);
  assert.match(w.told(s).join(), /huginn was stopped before it was done\. The session goes on/);
});

scene('killed between the card and the end, and it has ended: the card is finished, and the start does not bring it back', 'arce', async (w, r) => {
  const [s, other] = [await w.session(), await w.session()];   // with none left this is a reboot, as in the next scene
  await listed(r, s);
  w.put('keep'); w.go(s);
  await w.wraps(s);
  await r.until('its kill', () => w.has('killing'));
  assert.ok((await w.card(s)) && w.lives(s), 'the card stands before the end');
  await r.kill();
  real(r, 'kill-session', '-t', `=${s.name}`);
  w.put('refuse'); w.take('keep');
  await w.start();
  const c = await w.archived(s);
  assert.equal(c.tmuxName, s.name);
  await wait(2500);
  assert.deepEqual([(await names(r)).includes(s.name), w.lives(other), w.told(s)], [false, true, []]);
});

scene('the same, and the machine went down with it: archived, and the restore after the reboot leaves it out', 'arcb', async (w, r) => {
  const s = await w.session();
  await listed(r, s);
  w.put('keep'); w.go(s);
  await w.wraps(s);
  await r.until('its kill', () => w.has('killing'));
  await r.kill();
  real(r, 'kill-server');
  w.put('refuse'); w.take('keep');
  await w.start();
  await w.archived(s);
  await wait(2500);
  assert.ok(!(await names(r)).includes(s.name), r.log.split('\n').slice(-15).join('\n'));
});

scene('archived, and killed before the list of those to bring back was on the disk: the start leaves it out', 'arcw', async (w, r) => {
  const [s, other] = [await w.session(), await w.session()];
  await listed(r, s); await listed(r, other);
  w.put('late'); w.go(s);
  await w.wraps(s);
  await w.archived(s);
  await r.kill();
  real(r, 'kill-server');
  w.take('late');
  assert.ok(fs.readFileSync(path.join(r.tmp, 'data', 'active-sessions.json'), 'utf8').includes(s.sid), 'the list on the disk has it still');
  await w.start();
  // The other one is brought back, as after every reboot, so the start has been through its list.
  await r.until('the other one', async () => (await names(r)).includes(other.name));
  await wait(1200);
  assert.deepEqual([(await names(r)).includes(s.name), !!(await w.card(s)).endedAt], [false, true], r.log.split('\n').slice(-15).join('\n'));
});

/** The machine starts anew: whoever ran then is on the list of those to bring back. */
const reboot = async (w, r) => { await r.kill(); real(r, 'kill-server'); await w.start(); };

scene('opened again by hand under its name while its last words were still being copied: that one is brought back', 'arhc', async (w, r) => {
  const [s, other] = [await w.session(), await w.session()];
  await listed(r, s); await listed(r, other);
  w.put('keep'); w.go(s);
  await w.wraps(s);
  await r.until('the end of it', () => w.has('killing'));
  w.take(`go-${s.sid}`);
  fs.appendFileSync(s.file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: 'last words' } })}\n`);
  w.take('keep');
  await r.until('its end', () => !w.lives(s));
  await r.until('the second copy', () => fs.readFileSync(w.at(`copying-${s.sid}`), 'utf8').length >= 2);
  const again = await w.session({ sid: s.sid, name: s.name });
  await wait(2500);   // the times are in whole seconds: its end is written well after it was opened
  w.go(s);
  await r.until('its card', async () => ((await w.card(s)) || {}).endedAt);
  again.word('running'); await wait(1500); again.word('idle'); await wait(1500);
  await listed(r, again);
  await reboot(w, r);
  await r.until('the other one', async () => (await names(r)).includes(other.name));
  await wait(1200);
  assert.ok((await names(r)).includes(s.name), r.log.split('\n').slice(-15).join('\n'));
});

scene('an older session has got its name, and the conversation was opened again in there: that one is brought back', 'arho', async (w, r) => {
  const [s, old] = [await w.session(), await w.session()];
  await listed(r, s); await listed(r, old);
  await wait(1100);
  w.go(s);
  await w.wraps(s);
  await w.archived(s);
  assert.equal((await r.api(`/v1/sessions/${old.name}/rename`, { method: 'POST', body: JSON.stringify({ name: s.name }) })).status, 200);
  await wait(1500);
  fs.writeFileSync(path.join(r.state, s.name), JSON.stringify({ state: 'idle', sessionId: s.sid, cwd: r.tmp, ts: Date.now(), transcript: s.file }));
  await listed(r, s);
  await wait(1500);
  await reboot(w, r);
  await r.until('it again', async () => (await names(r)).includes(s.name));
});

scene('the same, and its conversation was opened again by hand under that name since: that one is brought back', 'arch', async (w, r) => {
  const s = await w.session();
  await listed(r, s);
  w.go(s);
  await w.wraps(s);
  await w.archived(s);
  await wait(1100);   // the two times are in whole seconds
  const again = await w.session({ sid: s.sid, name: s.name });
  await r.until('it in the list again', () => {
    try { const row = JSON.parse(fs.readFileSync(path.join(r.tmp, 'data', 'active-sessions.json'), 'utf8')).sessions[s.name]; return row && row.claudeSessionId === s.sid; } catch { return false; }
  });
  await r.kill();
  real(r, 'kill-server');
  await w.start();
  await r.until('it again', async () => (await names(r)).includes(again.name));
});

scene('killed between the card and the end, and it lives: the card is taken back, and what the archive had before is there again', 'arcl', async (w, r) => {
  // It had been in the archive before, and was brought back.
  const sid = crypto.randomUUID();
  const dir = path.join(r.tmp, 'data', 'archive', sid);
  fs.mkdirSync(dir, { recursive: true });
  const was = { id: sid, claudeSessionId: sid, tmuxName: 'long-ago', title: 'The first time', cwd: r.tmp, archivedAt: 1_700_000_000, endedAt: 1_700_000_001, revivedAt: 1_700_000_500, revivedAs: 'x' };
  fs.writeFileSync(path.join(dir, 'record.json'), JSON.stringify(was));
  const [s, n] = [await w.session({ sid }), await w.session()];
  w.put('keep'); w.go(s); w.go(n);
  await w.wraps(s);
  await r.until('its card', async () => ((await w.card(s)) || {}).tmuxName === s.name);
  await w.wraps(n);
  await r.until('the other one\'s', async () => !!(await w.card(n)));
  await r.kill();
  w.put('refuse'); w.take('keep');
  await w.start();
  await r.until('the card to go', async () => !(await w.card(n)));
  await w.goesOn(n);
  const c = await w.card(s);
  assert.deepEqual([w.lives(s), c.title, c.tmuxName, c.endedAt, 'before' in c], [true, 'The first time', 'long-ago', was.endedAt, false]);
  // Once each. On a busy machine tmux's answer may have been given up before the kill: then that was said, and is not said again.
  for (const x of [s, n]) assert.deepEqual([w.told(x).length, /huginn was stopped|terminal server did not answer/.test(w.told(x)[0])], [1, true], w.told(x).join());
  // And it can be archived again.
  w.take('refuse');
  const now = await r.post(`/v1/sessions/${n.name}/archive`, { mode: 'now' });
  assert.equal(now.status, 202, now.text);
  await w.archived(n);
});

scene('stopped in a copy that takes long: the session goes on; in one that is nearly done: it is archived first', 'arcs', async (w, r) => {
  const [long, short] = [await w.session(), await w.session()];
  await w.copies(long); await w.copies(short);
  const at = Date.now();
  const stopped = new Promise((ok) => r.daemon.once('exit', ok));
  r.daemon.kill('SIGTERM');
  await wait(300);
  w.go(short);
  await stopped;
  assert.ok(Date.now() - at < 30_000, 'a stop does not wait for a disk');
  assert.deepEqual([w.lives(long), w.lives(short), fs.existsSync(path.join(r.tmp, 'data', 'archive', long.sid, 'record.json'))], [true, false, false]);
  await w.start();
  await w.goesOn(long);
  assert.match(w.told(long).join(), /huginn was stopped/);
  await w.archived(short);
  assert.deepEqual(w.told(short), []);
});

scene('tmux does not end it: the card is not left to say that it is archived', 'arct', async (w, r) => {
  const s = await w.session();
  w.put('refuse');
  const a = await (w.go(s), r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' }));
  assert.deepEqual([a.status, w.lives(s)], [500, true], a.text);
  await r.until('the card to go', async () => !(await w.card(s)));
  w.take('refuse');
  const b = await r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
  assert.equal(b.status, 202, b.text);
  await w.archived(s);
});

scene('a card of the daemon before this one, of a session that lives: it stays and says "running"', 'arco', async (w, r) => {
  const s = await w.session();
  await r.kill();
  const dir = path.join(r.tmp, 'data', 'archive', s.sid);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'record.json'), JSON.stringify({ id: s.sid, claudeSessionId: s.sid, tmuxName: s.name, cwd: r.tmp, archivedAt: 1_700_000_000 }));
  await w.start();
  const c = await r.until('it to be marked', async () => { const x = await w.card(s); return x && x.revivedAt ? x : null; });
  assert.deepEqual([c.revivedAs, w.lives(s), w.told(s)], [s.name, true, []]);
});
