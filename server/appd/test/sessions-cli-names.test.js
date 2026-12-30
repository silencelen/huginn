'use strict';
// bin/huginn-sessions with names that have capitals: Huginn makes small ones, tmux by hand takes any. The name counts as it was typed,
// and where there is no such session the same one in small letters.
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const { execFile, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const { rig, bashDialog, BOX } = require('./final-review-rig');

const r = rig('caps');
let tool, env;
before(async () => {
  await r.start();
  // The tool with this daemon's token, never the machine's own.
  const bin = path.join(__dirname, '..', '..', 'bin');
  tool = path.join(r.tmp, 'tools', 'huginn-sessions');
  fs.mkdirSync(path.dirname(tool));
  const src = fs.readFileSync(path.join(bin, 'huginn-sessions'), 'utf8');
  assert.ok(src.includes("'/etc/huginn-appd/token'"));
  fs.writeFileSync(tool, src.replace("'/etc/huginn-appd/token'", JSON.stringify(path.join(r.tmp, 'token'))), { mode: 0o755 });
  fs.symlinkSync(path.join(bin, '..', 'lib'), path.join(r.tmp, 'lib'));
  env = { PATH: process.env.PATH, HOME: r.tmp, LANG: 'C.UTF-8', HUGINN_APPD_URL: r.base.replace('http:', 'https:'), HUGINN_APPD_DATA: path.join(r.tmp, 'data') };
});
after(() => r.end());
const run = (args, input = '') => new Promise((resolve) => {
  const p = execFile(tool, args, { env }, (e, out, err) => resolve({ code: e ? e.code : 0, out, err }));
  p.stdin.end(input);
});

test('Work is reached as Work, by all four verbs', async () => {
  const s = await r.session(bashDialog('make'), { name: 'Work', title: 'claude' });
  const q = r.park(s, { tool: 'Bash', input: { command: 'make' } });
  await r.until('it in the list', async () => (await r.api('/v1/sessions')).body.sessions.some((x) => x.name === 'Work' && x.state === 'attention'));
  assert.equal((await run(['wait', 'Work', '--for', 'needs-you', '--timeout', '30s'])).code, 0);
  const show = await run(['show', 'Work', '--json']);
  assert.equal(show.code, 0, show.err);
  const [card] = JSON.parse(show.out).questions;
  const hook = setInterval(() => { try { fs.renameSync(path.join(q.dir, `${q.id}.ans`), path.join(q.dir, `${q.id}.taken`)); q.end(); } catch { /* not yet */ } }, 20);
  const yes = await run(['answer', 'Work', '1', '--yes', '--fingerprint', card.fingerprint]);
  clearInterval(hook);
  assert.match(yes.out, /^answered Work: 1/, yes.err);
  s.shows(BOX); s.word('idle');
  await r.until('it to wait', async () => (await r.api('/v1/sessions')).body.sessions.some((x) => x.name === 'Work' && x.state === 'idle'));
  const sent = await run(['send', 'Work'], 'go on');
  assert.deepEqual([sent.code, s.typed()], [0, ['go on']], sent.err);
});

test('work is not Work, and where both are there each is its own', async () => {
  const none = await run(['show', 'work']);
  assert.match(none.err, /no such session: work\b/);
  await r.session([...BOX, 'the small one'], { name: 'work', state: 'idle', title: 'claude' });
  assert.deepEqual(['work', 'Work'].map((n) => JSON.parse(execFileSync(tool, ['show', n, '--json'], { env, encoding: 'utf8' })).name), ['work', 'Work']);
});

test('a capital that slipped in finds the small one, and where there is neither it says the name as typed', async () => {
  await r.session(BOX, { name: 'garden', state: 'idle', title: 'claude' });
  const it = await run(['show', 'Garden', '--json']);
  assert.equal(JSON.parse(it.out || '{}').name, 'garden', it.err);
  assert.match((await run(['show', 'Nobody'])).err, /no such session: Nobody\b/);
  assert.match((await run(['wait', 'Garden', 'Nobody'])).err, /no such session: Nobody\b/);
});
