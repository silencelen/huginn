'use strict';
// Attacks on the messages that wait over a restart: what the person was told beside what the session got. Real daemons on folders
// of their own, ended by a kill; the panes are stand-ins.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { rig, wait, bashDialog, BOX } = require('./asks-rig');

let R;
before(async () => { R = rig('review', { HUGINN_APPD_STARTUP_GRACE_MS: '0' }); await R.start(); });
after(() => R.end());

const ask = bashDialog('touch probe.txt');
const fileOf = (name) => path.join(R.state, '.held', name);
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const typing = async (name) => (await R.api(`/v1/sessions/${name}/typing`)).body;
const send = async (name, text) => {
  const r = await R.post(`/v1/sessions/${name}/keys`, { text, keys: ['Enter'] });
  assert.deepEqual([r.status, r.body.delivered], [200, false], r.text);
  return r.body.sendId;
};
const answered = (s) => { s.draw(BOX); s.word('idle'); };
const user = (text) => `${JSON.stringify({ type: 'user', message: { content: text } })}\n`;
const keep = (name, list, v = 1) => {
  fs.mkdirSync(path.join(R.state, '.held'), { recursive: true });
  fs.writeFileSync(fileOf(name), JSON.stringify({ v, list }));
};

test('a sign-in that waits for its code is not given the message after a restart either', async () => {
  const name = `review-signin-${process.pid}`;
  const [code, got] = [path.join(R.tmp, 'code'), path.join(R.tmp, 'got')];
  R.tmux('new-session', '-d', '-s', name, '-c', R.tmp, '-x', '80', '-y', '24',
    `env HG_FAKE_ACCOUNT_OUT=${R.tmp}/taken HG_FAKE_CLAUDE_OUT=${got} HG_FAKE_ACCOUNT_CODE=${code} ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-account-dialog.js')}`);
  const pane = () => R.tmux('capture-pane', '-p', '-t', `=${name}:`);
  await R.until('the question', () => pane().includes('enter to confirm'));
  const text = 'and what about the other two files?';
  await send(name, text);
  const { prompt } = (await R.api(`/v1/sessions/${name}/screen`)).body;
  await R.post(`/v1/sessions/${name}/answer`, { option: 2, fingerprint: prompt.fingerprint });
  await R.until('the sign-in', () => pane().includes('Paste code here'));
  await wait(1_500);
  assert.deepEqual([readOr(code), (await typing(name)).blockedBy], ['', 'modal'], 'it waits before the restart');
  await R.kill();
  await R.start();
  await wait(4_000);
  const now = await typing(name);
  assert.deepEqual({ code: readOr(code), waits: now.held.map((e) => e.text) }, { code: '', waits: [text] });
});

test('a message that waits for somebody\'s half-typed words is not sent together with them after a restart', async () => {
  const s = await R.session(BOX, { state: 'idle' });
  await R.post(`/v1/sessions/${s.name}/keys`, { text: 'delete everything except' });
  await wait(300);
  await send(s.name, 'the tests are green');
  assert.equal((await typing(s.name)).blockedBy, 'draft', 'it waits before the restart');
  await R.kill();
  await R.start();
  await wait(4_000);
  assert.deepEqual(s.typed().filter((t) => t.includes('delete everything except')), [], 'the person has not sent that');
});

test('one that stood in the box at the kill is not said to be taken back once the next one\'s Enter has sent it', async () => {
  const s = await R.session(BOX, { state: 'idle' });
  await R.kill();
  R.tmux('send-keys', '-t', `=${s.name}:`, '-l', 'restart the server');     // pasted, and killed before its Enter
  await wait(200);
  keep(s.name, [{ id: 'aaaaaaaaaaaa', text: 'restart the server', at: Date.now(), typing: { from: null } }, { id: 'bbbbbbbbbbbb', text: 'only tomorrow', at: Date.now() }]);
  await R.start();
  await R.until('the next one', () => s.typed().length);
  const got = s.typed();
  const back = (await R.post(`/v1/sessions/${s.name}/queued/aaaaaaaaaaaa/delete`)).body;
  const sent = got.some((t) => t.includes('restart the server'));
  assert.ok(!(sent && back.ok), `the session got ${JSON.stringify(got)}, and the person was told ${JSON.stringify([back.ok, back.result])}`);
});

test('one of which it was not known whether it went is known of when the conversation shows it a moment later', async () => {
  const transcript = path.join(R.tmp, 'late.jsonl');
  fs.writeFileSync(transcript, user('an old one'));
  const from = fs.statSync(transcript).size;
  const s = await R.session(BOX, { state: 'idle', transcript });
  await R.kill();
  keep(s.name, [{ id: 'aaaaaaaaaaaa', text: 'deploy it now', at: Date.now(), transcript, typing: { from } }]);
  await R.start();
  assert.equal((await typing(s.name)).held.length, 1);
  fs.appendFileSync(transcript, user('deploy it now'));     // Claude Code writes it down after the daemon has looked
  await wait(1_500);
  const { held } = await typing(s.name);
  const back = (await R.post(`/v1/sessions/${s.name}/queued/aaaaaaaaaaaa/delete`)).body;
  assert.deepEqual({ held, back: back.ok }, { held: [], back: false }, `told: ${JSON.stringify([back.ok, back.result])}`);
});

test('a file from before an older version ran is not typed again where the conversation has the message since', async () => {
  const transcript = path.join(R.tmp, 'since.jsonl');
  fs.writeFileSync(transcript, user('an old one'));
  const transcriptAt = fs.statSync(transcript).size;
  const s = await R.session(ask, { transcript });
  await send(s.name, 'deploy it to the live server');
  await R.kill();
  assert.ok(fs.existsSync(fileOf(s.name)));
  // The version before this one runs for two days: it knows nothing of the file, so the person sends the message again, and it goes.
  const had = JSON.parse(readOr(fileOf(s.name)));
  assert.equal(had.list[0].transcriptAt, transcriptAt, 'where the conversation ended then is in the file');
  keep(s.name, had.list.map((m) => ({ ...m, at: m.at - 2 * 86_400_000 })));
  fs.appendFileSync(transcript, user('deploy it to the live server'));
  answered(s);
  await R.start();
  await wait(2_500);
  assert.deepEqual(s.typed(), [], 'typed a second time, two days later');
});

test('messages in a file of a newer version are not thrown away without a word', async () => {
  const s = await R.session(BOX, { state: 'idle' });
  await R.kill();
  keep(s.name, [{ id: 'aaaaaaaaaaaa', text: 'words', at: Date.now() }], 2);
  const from = R.log.length;
  await R.start();
  const { held, lastError } = await typing(s.name);
  assert.ok(fs.existsSync(fileOf(s.name)) || held.length || lastError || R.log.slice(from).includes(s.name), 'the file is gone, and nobody was told');
});

test('a session that took another\'s name while the server was away keeps its messages', async () => {
  const [a, b] = [await R.session(ask), await R.session(ask)];
  await send(a.name, 'for the first');
  await send(b.name, 'for the second');
  await R.kill();
  R.tmux('kill-session', '-t', `=${b.name}`);
  R.tmux('rename-session', '-t', `=${a.name}`, b.name);
  fs.renameSync(path.join(R.state, a.name), path.join(R.state, b.name));
  await R.start();
  await wait(1_500);
  const { held, lastError } = await typing(b.name);
  assert.deepEqual(held.map((e) => e.text), ['for the first'], `lastError: ${lastError}`);
});

test('one that is taken back, reworded or sent while the question is answered: what was said is what the session got', async () => {
  const wrong = [];
  for (let i = 0; i < 14; i++) {
    const s = await R.session(ask);
    const ids = [];
    for (const k of [0, 1, 2]) ids.push(await send(s.name, `round ${i} message ${k}`));
    answered(s);
    await wait(i * 70);
    const [del, twice, edit] = await Promise.all([
      R.post(`/v1/sessions/${s.name}/queued/${ids[i % 3]}/delete`), R.post(`/v1/sessions/${s.name}/queued/${ids[i % 3]}/delete`),
      R.post(`/v1/sessions/${s.name}/queued/${ids[(i + 1) % 3]}/edit`, { text: `round ${i} reworded`, was: `round ${i} message ${(i + 1) % 3}` }),
    ]);
    await R.until('the rest', async () => (await typing(s.name)).queued === 0 && !(await typing(s.name)).delivering);
    await wait(150);
    const got = s.typed().join('\n');
    const n = (t) => got.split(t).length - 1;
    const oks = [del, twice].filter((r) => r.body.ok).length;
    const all = { i, del: del.body.result, twice: twice.body.result, edit: edit.body.result, got };
    if (oks > 1 || n(`round ${i} message ${i % 3}`) !== 1 - oks) wrong.push(all);
    if (edit.body.ok ? n(`round ${i} reworded`) !== 1 || n(`round ${i} message ${(i + 1) % 3}`) : n(`round ${i} message ${(i + 1) % 3}`) !== 1) wrong.push(all);
    if (n(`round ${i} message ${(i + 2) % 3}`) !== 1) wrong.push(all);
  }
  assert.deepEqual(wrong, []);
});

test('killed at any moment of sending, taking back and rewording: what was said before the kill holds after it', async () => {
  const wrong = [];
  const met = {};
  for (let i = 0; i < 24; i++) {
    const transcript = path.join(R.tmp, `k${i}.jsonl`);
    fs.writeFileSync(transcript, '');
    const s = await R.session(ask, { transcript });
    const t = (k) => `kill ${i} message ${k}`;
    const ids = [];
    for (const k of [0, 1, 2]) ids.push(await send(s.name, t(k)));
    const told = {};
    const note = (k, p) => p.then((r) => { told[k] = r.body; }, () => { });
    const at = i % 4;
    if (at !== 3) answered(s);
    const ops = [
      wait((i * 37) % 500).then(() => note('del', R.post(`/v1/sessions/${s.name}/queued/${ids[1]}/delete`))),
      wait((i * 53) % 500).then(() => note('edit', R.post(`/v1/sessions/${s.name}/queued/${ids[2]}/edit`, { text: `kill ${i} reworded` }))),
      wait((i * 71) % 500).then(() => note('more', R.post(`/v1/sessions/${s.name}/keys`, { text: `kill ${i} one more`, keys: ['Enter'] }))),
    ];
    await wait((i * 97) % 700);
    if (i % 5 === 4) await R.stop(); else await R.kill();
    await Promise.allSettled(ops);
    await R.start();
    if (at === 3) answered(s);
    await R.until('the rest', async () => { const y = await typing(s.name); return y.queued === 0 && !y.delivering; });
    await wait(200);
    const unsure = (await typing(s.name)).held.filter((e) => e.unsure).map((e) => e.text);
    const got = s.typed().join('\n');
    const n = (x) => got.split(x).length - 1;
    const all = { i, told, unsure, got };
    const r = `kill ${i} reworded`;
    for (const x of [t(0), t(1), t(2), r, `kill ${i} one more`]) if (n(x) > 1) wrong.push({ twice: x, ...all });
    if (n(t(0)) + unsure.filter((x) => x === t(0)).length < 1) wrong.push({ lost: t(0), ...all });
    if (told.del && told.del.ok && (n(t(1)) || unsure.includes(t(1)))) wrong.push({ takenBackButSent: t(1), ...all });
    if (told.del && !told.del.ok && !n(t(1)) && !unsure.includes(t(1))) wrong.push({ lost: t(1), ...all });
    if (told.edit && told.edit.ok && (n(t(2)) || !(n(r) || unsure.includes(r)))) wrong.push({ rewordedButNot: t(2), ...all });
    if (n(t(2)) && n(r)) wrong.push({ both: t(2), ...all });
    if (!n(t(2)) && !n(r) && !unsure.includes(t(2)) && !unsure.includes(r)) wrong.push({ lost: t(2), ...all });
    if (told.more && told.more.ok && !n(`kill ${i} one more`) && !unsure.includes(`kill ${i} one more`)) wrong.push({ lost: 'one more', ...all });
    for (const k of Object.keys(told)) met[`${k}:${told[k].result || told[k].delivered}`] = (met[`${k}:${told[k].result || told[k].delivered}`] || 0) + 1;
    met.unsure = (met.unsure || 0) + unsure.length;
  }
  console.log(`# met: ${JSON.stringify(met)}`);
  assert.deepEqual(wrong, []);
});

test('another question, a plan or a permission, on the screen when the server comes back: nothing is typed under it', async () => {
  const fixture = (f) => readOr(path.join(__dirname, 'fixtures', 'prompts', f)).replace(/\u001b\[[0-9;]*m/g, '').replace(/\n+$/, '').split('\n').filter((l, i, all) => l.trim() || all.slice(0, i).some((x) => x.trim()));
  const wrong = [];
  const all = [];
  for (const f of ['ask-simple-80.txt', 'ask-multi-80.txt', 'ask-3q-preview-80.txt', 'plan-approval-v3-80.txt', 'bash-permission-80.txt', 'bash-permission-multiline-80.txt', 'trust-dialog-v3-80.txt', 'model-picker-v3-80.txt', 'exit-worktree-80.txt', 'account-dialog-80.txt']) {
    const s = await R.session(ask, { state: 'attention' });
    await send(s.name, 'y');
    all.push([f, s]);
  }
  await R.kill();
  for (const [f, s] of all) { s.draw(fixture(f)); s.word('idle'); }       // and the note of the title hook is lost, too
  await wait(500);
  await R.start();
  await wait(4_000);
  for (const [f, s] of all) { const y = await typing(s.name); if (y.held.length !== 1 || y.lastError) wrong.push([f, y.held.length, y.lastError]); }
  assert.deepEqual(wrong, []);
});
