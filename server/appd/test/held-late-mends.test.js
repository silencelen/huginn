'use strict';
// Messages that were not sent: taken back only where it is known that they do not stand in a box that is covered, no more of them than
// can be read, and never at the cost of one that waits.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, bashDialog, BOX } = require('./asks-rig');

let R;
before(async () => { R = rig('heldlm', { HUGINN_APPD_STARTUP_GRACE_MS: '0' }); await R.start(); });
after(() => R.end());
const ask = bashDialog('touch probe.txt');
const FREE = [...BOX, '  '];
const typing = async (name) => (await R.api(`/v1/sessions/${name}/typing`)).body;
const send = async (name, text) => (await R.post(`/v1/sessions/${name}/keys`, { text, keys: ['Enter'] })).body;
const heldFile = (name) => path.join(R.state, '.held', name);
/** A session with one message that waited, was typed and did not go. */
const unsent = async (n, text = 'do the migration, please', more = {}) => {
  const transcript = path.join(R.tmp, `${n}.jsonl`); fs.writeFileSync(transcript, '');
  const s = await R.session(ask, { title: 'claude', transcript, ...more });
  s.stuck('never'); await send(s.name, text); s.draw(BOX); s.word('idle');
  const y = await R.until('it to be told', async () => { const now = await typing(s.name); return now.held.some((e) => e.unsure) && now.queued === 0 && now; });
  return { s, id: y.held[0].id };
};
const back = async (s, id) => (await R.post(`/v1/sessions/${s.name}/queued/${id}/delete`)).body;

test('covered by a question it is not taken back, and says what to do; what somebody sends meanwhile waits for nothing but that question; then it is', async () => {
  const { s, id } = await unsent('covered');
  s.stuck(null); s.draw(ask); s.word('attention');
  await R.kill(); await R.start();
  const a = await back(s, id);
  assert.deepEqual([a.ok, a.result, /cannot be seen now.*Answer or close what is open/.test(a.error), 'text' in a], [false, 'not_editable', true, false], JSON.stringify(a));
  assert.deepEqual((await typing(s.name)).held.map((e) => e.id), [id], 'it is there still');
  await send(s.name, 'only look at the logs');
  s.draw(FREE); s.word('idle');
  await R.until('that one to go', () => s.typed().includes('only look at the logs'));
  const b = await back(s, id);
  assert.deepEqual([b.ok, b.result, b.text], [true, 'deleted', 'do the migration, please'], JSON.stringify(b));
  assert.deepEqual((await typing(s.name)).held, []);
});

test('where Claude Code has ended its box is gone too, and it can be taken back; where it may only be stopped it cannot', async () => {
  const { s, id } = await unsent('ended', 'and this one', { then: 'exec sh' });
  // The stand-in ends, and a shell reads there: with the state file it may be one that Ctrl+Z has stopped.
  const pid = Number(R.tmux('list-panes', '-t', `=${s.name}:`, '-F', '#{pane_pid}').trim());
  const kids = () => fs.readFileSync(`/proc/${pid}/task/${pid}/children`, 'utf8').trim().split(' ').filter(Boolean).map(Number);
  await R.kill(); await R.start();
  for (const k of kids()) process.kill(k, 'SIGKILL');
  await R.until('the shell', () => /[$#] *$/.test(R.tmux('capture-pane', '-p', '-t', `=${s.name}:`).trimEnd()));
  assert.equal((await back(s, id)).ok, false);
  fs.rmSync(path.join(R.state, s.name));   // its hook takes that away when it ends
  const b = await back(s, id);
  assert.deepEqual([b.ok, b.text], [true, 'and this one'], JSON.stringify(b));
});

test('no more than the last fifty are kept, and they take no room from one that waits', async () => {
  const { s } = await unsent('room');
  await R.kill();
  const f = heldFile(s.name);
  const was = JSON.parse(fs.readFileSync(f, 'utf8'));
  const one = was.list.find((m) => m.told);
  assert.ok(one, JSON.stringify(was).slice(0, 300));
  // Sixty of them, of 90,000 letters each: more than is kept for a restart in all.
  const ids = Array.from({ length: 60 }, () => crypto.randomBytes(6).toString('hex'));
  fs.writeFileSync(f, JSON.stringify({ ...was, list: ids.map((id, i) => ({ ...one, id, text: `${i} ${'long '.repeat(18_000)}` })) }));
  s.stuck(null); s.draw(ask); s.word('attention');
  await R.start(); await wait(500);
  assert.deepEqual((await typing(s.name)).held.map((e) => e.id), ids.slice(-50));
  await send(s.name, 'this one waits');
  const list = (await typing(s.name)).held;
  const kept = list.filter((e) => e.kept !== false).map((e) => e.id);
  assert.deepEqual([list.at(-1).text, kept.includes(list.at(-1).id)], ['this one waits', true]);
  assert.ok(kept.includes(ids[59]) && !kept.includes(ids[10]), 'of the others the latest');
  await R.kill(); await R.start(); await wait(500);
  assert.equal((await typing(s.name)).held.at(-1).text, 'this one waits', 'a restart has it too');
  s.draw(FREE); s.word('idle');
  await R.until('it to go', () => s.typed().includes('this one waits'));
});
