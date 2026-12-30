'use strict';
// "The session goes on" is true, whichever way it was to be archived and whatever came in between: nothing ends it afterwards. Not the
// wind-down that the archiving began as, nor one that was still running when somebody asked for it at once. And the times that a
// wind-down goes by are of a clock that nobody sets.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { wait } = require('./final-review-rig');
const { world, real } = require('./archiving-rig');

const scene = (what, label, fn) => test(what, async () => {
  const w = world(label);
  // A clock that a file sets: seconds to add.
  fs.writeFileSync(w.at('clock.js'), `const fs = require('node:fs'); const now = Date.now; let add = 0;
setInterval(() => { try { add = Number(fs.readFileSync(${JSON.stringify(w.at('clock'))}, 'utf8')) * 1000 || 0; } catch { add = 0; } }, 20).unref();
Date.now = () => now() + add;`);
  w.env.NODE_OPTIONS += ` --require ${w.at('clock.js')}`;
  try { await w.start(); w.other = await w.session(); await fn(w, w.r); } finally { for (const f of ['keep', 'refuse', 'nocard']) w.take(f); w.put('go'); await w.r.end(); }
});
const tail = (r) => r.log.split('\n').slice(-14).join('\n');
/** Every state file that is written has the wind-downs looked at: for longer than any of them waits, it lives and has no card. */
const stays = async (w, s, ms = 6000) => {
  for (let i = 0, by = Date.now() + ms; Date.now() < by; i++) {
    assert.ok(w.lives(s), `it was ended\n${tail(w.r)}`);
    w.other.word(i % 2 ? 'idle' : 'running');
    await wait(150);
  }
  assert.deepEqual([w.lives(s), await w.card(s)], [true, null], tail(w.r));
};
const archive = (r, s, body = {}) => r.post(`/v1/sessions/${s.name}/archive`, body);
/** It has wrapped up and is being copied, and a second device asks for it at once. */
const joined = async (w, r) => {
  const s = await w.session();
  await w.copies(s);
  const now = archive(r, s, { mode: 'now' });
  await wait(400);
  return { s, now };
};

scene('at once from a second device, and another conversation is opened in it meanwhile', 'ago', async (w, r) => {
  const { s, now } = await joined(w, r);
  s.word('idle', { sessionId: crypto.randomUUID() });
  w.go(s);
  const a = await now;
  assert.deepEqual([a.status, /Another conversation/.test(a.body.error)], [409, true], a.text);
  await stays(w, s);
  assert.deepEqual(w.told(s), [], 'the answer has said it');
});

scene('at once from a second device, and its card cannot be written, for no reason of the disk\'s; archived again it is', 'agc', async (w, r) => {
  const { s, now } = await joined(w, r);
  w.put('nocard', 'EIO'); w.go(s);
  const a = await now;
  assert.deepEqual([a.status, /The session goes on/.test(a.body.error)], [500, true], a.text);
  await stays(w, s);
  w.take('nocard');
  assert.equal((await archive(r, s, { mode: 'now' })).status, 202);
  await w.archived(s);
});

scene('tmux ends it neither at the first "now" nor at the second', 'agt', async (w, r) => {
  const { s, now } = await joined(w, r);
  w.put('refuse'); w.go(s);
  assert.equal((await now).status, 500);
  assert.equal((await archive(r, s, { mode: 'now' })).status, 500);
  w.take('refuse');
  await r.until('the card to go', async () => !(await w.card(s)));
  await stays(w, s);
  assert.deepEqual(w.told(s), []);
});

scene('it gets another name while it is copied for a second device\'s "now", and the disk is full', 'agr', async (w, r) => {
  const { s, now } = await joined(w, r);
  const name = `${s.name}-new`;
  const a = await r.post(`/v1/sessions/${s.name}/rename`, { name });
  assert.equal(a.status, 200, a.text);
  w.put('nocard', 'ENOSPC'); w.go(s);
  assert.equal((await now).status, 507);
  fs.renameSync(path.join(r.state, name), path.join(r.state, `${name}.was`)); fs.renameSync(path.join(r.state, `${name}.was`), path.join(r.state, name));
  await stays(w, s);
});

scene('the daemon is stopped in the copy that a second device has joined: it lives, and its person is told once at the next start', 'ags', async (w, r) => {
  const { s, now } = await joined(w, r);
  const asked = now.catch(() => null);
  const gone = r.stop();
  // It waits 5 s for the copy; then nothing is ended any more, and the copy comes.
  for (let i = 0; i < 26; i++) { w.other.word(i % 2 ? 'idle' : 'running'); await wait(200); }
  w.go(s);
  await gone; await asked;
  assert.equal(w.lives(s), true, tail(r));
  await w.start();
  await r.until('that it is told', () => w.told(s).length > 0);
  await stays(w, s, 3000);
  assert.deepEqual([w.told(s).length, /huginn was stopped/.test(w.told(s)[0])], [1, true]);
  await r.stop(); await w.start(); await wait(3000);
  assert.equal(w.told(s).length, 1, 'and not again');
});

scene('an archived conversation that was opened again by hand, and the daemon is killed in the copy of it: its person is told, and its card of before stays', 'agh', async (w, r) => {
  const sid = crypto.randomUUID();
  const dir = path.join(r.tmp, 'data', 'archive', sid);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'record.json'), JSON.stringify({ id: sid, claudeSessionId: sid, tmuxName: 'long-ago', title: 'The first time', cwd: r.tmp, archivedAt: 1_700_000_000, endedAt: 1_700_000_001 }));
  const s = await w.session({ sid });
  await w.copies(s);
  await r.kill();
  await w.start();
  await r.until('that it is told', () => w.told(s).length > 0);
  await wait(3000);
  assert.deepEqual([w.lives(s), w.told(s).length, (await w.card(s)).title, fs.readdirSync(path.join(r.tmp, 'data', 'archiving'))], [true, 1, 'The first time', []]);
});

for (const how of ['archive', 'soft-end']) scene(`it still wraps up (${how}), somebody asks for the archive at once, and the disk is full: it goes on when it has wrapped up, too`, how === 'archive' ? 'agw' : 'age', async (w, r) => {
  const s = await w.session();
  w.go(s);
  const a = await r.post(`/v1/sessions/${s.name}/${how}`, {});
  assert.ok(a.status < 300, a.text);
  s.word('running');
  await r.until('that it winds down', async () => ((await r.api('/v1/sessions')).body.sessions.find((x) => x.name === s.name) || {}).softEnding);
  await wait(700);
  w.put('nocard', 'ENOSPC');
  const b = await archive(r, s, { mode: 'now' });
  assert.deepEqual([b.status, /The session goes on/.test(b.body.error)], [507, true], b.text);
  w.take('nocard');
  s.word('idle');
  await stays(w, s);
  // What is asked for after that is done.
  w.take('copying-' + s.sid);
  await w.wraps(s);
  await w.archived(s);
});

scene('a name it got at the terminal does not keep it from being archived at once, and otherwise it is told what to do', 'agn', async (w, r) => {
  const { s, now } = await joined(w, r);
  real(r, 'rename-session', '-t', `=${s.name}`, `${s.name}-hand`);
  w.go(s);
  assert.equal((await now).status, 202);
  assert.equal((await w.archived(s)).tmuxName, `${s.name}-hand`);
  const b = await w.session();
  await w.copies(b);
  real(r, 'rename-session', '-t', `=${b.name}`, `${b.name}-hand`);
  w.go(b);
  await r.until('that it is told', () => w.told(b).length > 0);
  assert.match(w.told(b)[0], /It got another name while its conversation was being saved, so it was not ended\. Archive it again under that name\./);
  await stays(w, b, 3000);
});

scene('the clock is set back an hour while it winds down: it is ended all the same, now and not in an hour', 'agb', async (w, r) => {
  const s = await w.session();
  const a = await r.post(`/v1/sessions/${s.name}/soft-end`, {});
  assert.ok(a.status < 300, a.text);
  await r.until('the phrase', () => s.typed().length > 0);
  s.word('running'); await wait(1500);
  w.put('clock', '-3600'); await wait(300);
  s.word('running'); await wait(700); s.word('idle');
  await r.until('its end', () => { w.other.word('idle'); return !w.lives(s); }, 45_000);
});

scene('the clock is set an hour forward between two turns: that is no hour in which it stood still', 'agf', async (w, r) => {
  for (let n = 0; ; n++) {
    w.put('clock', '0');
    const s = await w.session();
    assert.ok((await r.post(`/v1/sessions/${s.name}/soft-end`, {})).status < 300);
    await r.until('the phrase', () => s.typed().length > 0);
    s.word('running'); await wait(1500);
    const at = Date.now();
    s.word('idle'); await wait(500);
    w.put('clock', '3600'); await wait(200);
    for (let i = 0; i < 5; i++) { w.other.word(i % 2 ? 'idle' : 'running'); await wait(150); }
    const lives = w.lives(s);
    s.word('running');
    // On a machine that was busy for longer than the three seconds a session has to stand still, this says nothing.
    if (Date.now() - at > 2700 && !lives && n < 5) continue;
    assert.ok(lives, tail(r));
    return;
  }
});
