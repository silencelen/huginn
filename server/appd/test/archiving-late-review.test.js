'use strict';
// The last review of archiving (each test says what should be). The scenes that archiving*.test.js leave out: a second device's
// "now" that comes to one being copied and cannot be done either, what is said twice, what a start says again, a clock set back.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { wait, OLD } = require('./final-review-rig');
const { world } = require('./archiving-rig');

const scene = (what, label, fn, opts = {}) => test(what, opts, async () => {
  const w = world(label);
  // A clock that a file sets: seconds to add.
  fs.writeFileSync(w.at('clock.js'), `const fs = require('node:fs'); const now = Date.now; let add = 0;
setInterval(() => { try { add = Number(fs.readFileSync(${JSON.stringify(w.at('clock'))}, 'utf8')) * 1000 || 0; } catch { add = 0; } }, 50).unref();
Date.now = () => now() + add;`);
  w.env.NODE_OPTIONS += ` --require ${w.at('clock.js')}`;
  try { await w.start(); await fn(w, w.r); } finally { for (const f of ['keep', 'refuse', 'nocard']) w.take(f); w.put('go'); await w.r.end(); }
});
const tail = (r) => r.log.split('\n').slice(-14).join('\n');

scene('wrapped up and being copied, then "now" from a second device, and the disk is full: the answer says that it goes on, and it does', 'lra', async (w, r) => {
  const s = await w.session();
  await w.copies(s);
  w.put('nocard', 'ENOSPC');
  const now = r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
  await wait(400);
  w.go(s);
  const a = await now;
  assert.deepEqual([a.status, /The session goes on/.test(a.body.error)], [507, true], a.text);
  // A state file that anybody writes has the wind-downs looked at.
  const other = await w.session();
  for (let i = 0; i < 30 && w.lives(s); i++) { other.word(i % 2 ? 'idle' : 'running'); await wait(200); }
  assert.deepEqual([w.lives(s), await w.card(s)], [true, null], tail(r));
});

scene('the same, and tmux does not end it at the first try', 'lrb', async (w, r) => {
  const s = await w.session();
  await w.copies(s);
  w.put('refuse');
  const now = r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
  await wait(400);
  w.go(s);
  const a = await now;
  assert.equal(a.status, 500, a.text);
  await r.until('the card to go', async () => !(await w.card(s)));
  w.take('refuse');
  const other = await w.session();
  for (let i = 0; i < 60 && w.lives(s); i++) { other.word(i % 2 ? 'idle' : 'running'); await wait(200); }
  assert.deepEqual([w.lives(s), await w.card(s)], [true, null], tail(r));
});

scene('tmux does not end one that has wrapped up: its person is told once, and with what was so', 'lrc', async (w, r) => {
  const s = await w.session();
  w.put('refuse'); w.go(s);
  await w.wraps(s);
  await r.until('that it is told', () => w.told(s).length > 0);
  await r.until('the card to go', async () => !(await w.card(s)));
  await wait(2000);
  const told = w.told(s);
  assert.deepEqual([told.length, told.some((t) => /huginn was stopped/.test(t))], [1, false], told.join('\n---\n'));
});

scene('stopped in the copy of one that was in the archive before: its person is told that it goes on', 'lrd', async (w, r) => {
  const sid = crypto.randomUUID();
  const dir = path.join(r.tmp, 'data', 'archive', sid);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'record.json'), JSON.stringify({ id: sid, claudeSessionId: sid, tmuxName: 'long-ago', title: 'The first time', cwd: r.tmp, archivedAt: 1_700_000_000, endedAt: 1_700_000_001, revivedAt: 1_700_000_500, revivedAs: 'x' }));
  const s = await w.session({ sid });
  await w.copies(s);
  await r.stop();
  await w.start();
  await wait(5000);
  assert.deepEqual([w.lives(s), w.told(s).length], [true, 1], tail(r));
});

scene('a conversation outside of the projects folder, cut off in its copy: it is told once, not at every start', 'lre', async (w, r) => {
  const sid = crypto.randomUUID();
  const file = path.join(r.tmp, 'elsewhere', `${sid}.jsonl`);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, `${JSON.stringify({ type: 'user', uuid: crypto.randomUUID(), sessionId: sid, timestamp: new Date().toISOString(), message: { role: 'user', content: 'one' } })}\n`);
  const s = await w.session({ sid, transcript: file });
  fs.rmSync(s.file);   // the one the rig makes in the projects folder
  await w.copies(s);
  const dir = path.join(r.tmp, 'data', 'archive', sid);
  await r.kill();
  // Its copy was whole, and its card not yet written.
  fs.mkdirSync(dir, { recursive: true });
  fs.copyFileSync(file, path.join(dir, 'transcript.jsonl'));
  for (let i = 0; i < 3; i++) { await w.start(); await wait(3500); await r.kill(); }
  await w.start(); await wait(3500);
  const said = r.log.split('\n').filter((l) => l.includes('was being archived when the daemon ended'));
  assert.deepEqual([w.lives(s), w.told(s).length, said.length], [true, 1, 1], tail(r));
});

for (const old of OLD ? [true, false] : [false]) scene(`the clock is set back an hour while it wraps up: it is archived all the same, now and not in an hour (${old ? '3.32.0' : 'this one'})`, old ? 'lro' : 'lrf', async (w, r) => {
  if (old) { await r.stop(); r.use(OLD); await w.start(); }
  // An hour ahead at first, so that the session is older than the step.
  w.put('clock', '3600'); await wait(300);
  const ahead = () => ({ ts: Date.now() + 3_600_000 });
  const s = await w.session();
  s.word('idle', ahead());
  w.go(s);
  const a = await r.post(`/v1/sessions/${s.name}/archive`, {});
  assert.equal(a.status, 202, a.text);
  await wait(300); s.word('running', ahead()); await wait(1500);
  w.put('clock', '0'); await wait(300);
  s.word('running'); await wait(700); s.word('idle');
  await r.until('its end', () => !w.lives(s), 45_000);
});

scene('the card has no end yet since the disk is full: the answer to "now" holds nothing of the daemon\'s own', 'lrg', async (w, r) => {
  const s = await w.session();
  w.go(s); w.put('keep');
  const now = r.post(`/v1/sessions/${s.name}/archive`, { mode: 'now' });
  await r.until('its kill', () => w.has('killing'));
  w.put('nocard', 'ENOSPC'); w.take('keep');
  const a = await now;
  assert.deepEqual([a.status, w.lives(s)], [202, false], a.text);
  assert.ok(!('before' in a.body.archive), a.text);
  w.take('nocard');
  await w.archived(s);
});
