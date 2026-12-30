'use strict';
// The last review of messages that were not sent: such a one is there to be read. It never comes back by itself, not twice, not into
// another conversation or session, over restarts and names that change hands; and two that ask the very same are told apart.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, bashDialog, BOX } = require('./asks-rig');

let R;
before(async () => { R = rig('lrheld', { HUGINN_APPD_STARTUP_GRACE_MS: '0' }); await R.start(); });
after(() => R.end());
const ask = bashDialog('touch probe.txt');
const typing = async (name) => (await R.api(`/v1/sessions/${name}/typing`)).body;
const send = async (name, text) => (await R.post(`/v1/sessions/${name}/keys`, { text, keys: ['Enter'] })).body;
/** The same box, emptied: the stand-in drops what is in it when it draws another screen. */
const FREE = [...BOX, '  '];
const answered = (s) => { s.draw(BOX); s.word('idle'); };
const heldFile = (name) => path.join(R.state, '.held', name);
/** A session with one message that waited, was typed and did not go. */
const unsent = async (n, text = 'do the migration, please') => {
  const transcript = path.join(R.tmp, `${n}.jsonl`); fs.writeFileSync(transcript, '');
  const s = await R.session(ask, { title: 'claude', transcript });
  s.stuck('never'); await send(s.name, text); answered(s);
  const y = await R.until('it to be told', async () => { const now = await typing(s.name); return now.held.some((e) => e.unsure) && now.queued === 0 && now; });
  return { s, transcript, id: y.held[0].id };
};
const again = async () => { await R.kill(); await R.start(); };

test('three restarts one after the other: once in the list, and never typed again though its box is free', async () => {
  const { s, id } = await unsent('three');
  s.stuck(null); s.draw(BOX);
  const was = s.typed().length;
  for (let i = 0; i < 3; i++) await again();
  await wait(4000);
  assert.deepEqual([(await typing(s.name)).held.map((e) => e.id), s.typed().length, (await typing(s.name)).queued], [[id], was, 0]);
});

test('its session is ended and another begins under the name: nothing of it is there, nor typed, nor after a restart', async () => {
  const { s } = await unsent('ended');
  await R.api(`/v1/sessions/${s.name}`, { method: 'DELETE' });
  const b = await R.session(BOX, { name: s.name, state: 'idle', title: 'claude' });
  await wait(1500);
  assert.deepEqual([(await typing(b.name)).held, b.typed(), fs.existsSync(heldFile(b.name))], [[], [], false]);
  await again(); await wait(1500);
  assert.deepEqual([(await typing(b.name)).held, b.typed()], [[], []]);
});

test('ended and begun again under the name while the daemon is away: the new one does not get it', async () => {
  const { s } = await unsent('away');
  await R.kill();
  R.tmux('kill-session', '-t', `=${s.name}`);
  const b = await R.session(BOX, { name: s.name, state: 'idle', title: 'claude' });
  await R.start(); await wait(2500);
  assert.deepEqual([(await typing(b.name)).held, b.typed()], [[], []]);
});

test('two sessions change their names at the terminal while the daemon is away: each keeps its own', async () => {
  const [a, b] = [await unsent('swapa', 'the words for the first one'), await unsent('swapb', 'and those for the second one')];
  await R.kill();
  R.tmux('rename-session', '-t', `=${a.s.name}`, 'lrheld-between');
  R.tmux('rename-session', '-t', `=${b.s.name}`, a.s.name);
  R.tmux('rename-session', '-t', '=lrheld-between', b.s.name);
  await R.start(); await wait(1500);
  assert.deepEqual([(await typing(b.s.name)).held.map((e) => e.text), (await typing(a.s.name)).held.map((e) => e.text)],
    [['the words for the first one'], ['and those for the second one']]);
});

test('another conversation is open in it by now: it is not typed there, and the next message goes alone', async () => {
  const { s } = await unsent('moved');
  const other = path.join(R.tmp, 'moved-other.jsonl'); fs.writeFileSync(other, '');
  s.stuck(null); s.draw(FREE); s.word('idle', { sessionId: crypto.randomUUID(), transcript: other });
  await again(); await wait(1500);
  const was = s.typed().length;
  await send(s.name, 'for the new one');
  await R.until('it to go', () => s.typed().length > was);
  await wait(1000);
  assert.deepEqual(s.typed().slice(was), ['for the new one']);
});

test('taken back while a dialog covers the box it stands in, after a restart: its sender has it again, so it does not go with the next one', async () => {
  const { s, id } = await unsent('under');
  s.stuck(null); s.draw(ask); s.word('attention');
  await again();
  const back = (await R.post(`/v1/sessions/${s.name}/queued/${id}/delete`)).body;
  // The dialog is answered, and Claude Code's box shows again what was in it.
  s.draw(FREE); await wait(200); R.tmux('send-keys', '-t', `=${s.name}:`, '-l', 'do the migration, please'); s.word('idle');
  await wait(300);
  const was = s.typed().length;
  await send(s.name, 'only look at the logs');
  await R.until('it to go', async () => s.typed().length > was || (await typing(s.name)).blockedBy);
  assert.ok(!back.ok || !s.typed().join().includes('do the migration'), JSON.stringify({ back, typed: s.typed() }));
});

test('sixty that were not sent: the list still answers at once, and no message is typed twice', async (t) => {
  const { s } = await unsent('many', 'number 0 of them, to be done');
  for (let i = 1; i < 60; i++) {
    s.draw(ask); s.word('attention');
    await send(s.name, `number ${i} of them, to be done`);
    answered(s);
    await R.until('the queue to be empty', async () => { const y = await typing(s.name); return y.queued === 0 && !y.delivering; });
  }
  const at = Date.now(); const y = await typing(s.name); const ms = Date.now() - at;
  t.diagnostic(`${y.held.length} in the list, ${ms} ms, the file has ${fs.existsSync(heldFile(s.name)) ? fs.statSync(heldFile(s.name)).size : 0} bytes`);
  assert.equal(new Set(y.held.map((e) => e.id)).size, y.held.length);
  assert.ok(ms < 3000, `${ms} ms`);
});

test('two helpers ask the very same at once, in two folders: the Yes of a notice, which names one of them, counts for that one', async () => {
  const s = await R.session(bashDialog('make test'));
  const input = { command: 'make test' };
  const one = R.park(s, { tool: 'Bash', input, cwd: '/srv/a' }); await wait(5);
  const two = R.park(s, { tool: 'Bash', input, cwd: '/srv/b' });
  const list = (await R.api(`/v1/sessions/${s.name}/questions`)).body.questions;
  assert.equal(new Set(list.map((q) => q.fingerprint)).size, 2, JSON.stringify(list));
  const print = list.find((q) => q.id === two.id).fingerprint;
  const timer = setInterval(() => { try { fs.renameSync(`${two.dir}/${two.id}.ans`, `${two.dir}/${two.id}.taken`); two.end(); clearInterval(timer); } catch { /* not yet */ } }, 20);
  const r = await R.post(`/v1/sessions/${s.name}/answer`, { option: 1, fingerprint: print });
  clearInterval(timer);
  const given = (q) => fs.readdirSync(q.dir).some((f) => f.startsWith(q.id) && /\.(ans|taken)$/.test(f));
  one.end(); two.end();
  assert.deepEqual([r.status, given(one), s.other()], [200, false, []], r.text);
});
