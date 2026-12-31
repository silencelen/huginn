'use strict';
// After a restart of the server a message that waited is typed into Claude Code's own prompt box, of the conversation it was sent to,
// once, or it stays in the list and says why. What may stand in the pane by then: a sign-in, a shell, a shell behind another program,
// words of somebody's, the message itself. And what may be wrong with the file: its version, its folder, its age, the clock.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { store, conversation, upMs } = require('../lib/heldsends');
const { heldList, editHeld } = require('../lib/queueedit');
const { rig, wait, bashDialog, BOX, RULE } = require('./asks-rig');

const user = (text) => `${JSON.stringify({ type: 'user', message: { content: text } })}\n`;
const queue = (operation, content) => `${JSON.stringify({ type: 'queue-operation', operation, ...(content === undefined ? {} : { content }) })}\n`;

test('in the conversation: one record for one message, and none that belongs to one sent before it', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'held-said-'));
  const look = async (name, before, behind, texts) => {
    const file = path.join(dir, name);
    fs.writeFileSync(file, before.join('') + behind.join(''));
    const from = Buffer.byteLength(before.join(''));
    const c = conversation(file, from);
    await c.more();
    return [...c.has(texts.map((t, i) => ({ id: String(i), ...(typeof t === 'string' ? { text: t } : t), from }))).values()];
  };
  assert.deepEqual(await look('once', [], [user('go on')], ['go on', 'go on']), [true, false], 'sent twice, there once');
  assert.deepEqual(await look('twice', [], [user('go on'), user('go on')], ['go on', 'go on']), [true, true]);
  assert.deepEqual(await look('queued', [queue('enqueue', 'go on')], [queue('dequeue'), user('go on')], ['go on']), [false], 'that was the one before');
  assert.deepEqual(await look('both', [queue('enqueue', 'go on')], [queue('enqueue', 'go on'), queue('dequeue'), user('go on')], ['go on']), [true]);
  assert.deepEqual(await look('taken', [queue('enqueue', 'go on'), queue('remove', 'go on')], [user('go on')], ['go on']), [true], 'that one had gone already');
  assert.deepEqual(await look('one', [], [queue('enqueue', 'go on'), queue('dequeue'), user('go on')], ['go on', 'go on']), [true, false], 'queued and sent is one');
  assert.deepEqual(await look('odd', [], [user('two rows'), user('<bash-input>ls</bash-input>')], ['two\r\n\u200brows', { text: 'ls', shell: true }, 'ls']), [true, true, false]);
  assert.deepEqual(await look('big', [user('x'.repeat(3_000_000))], [user('ä'.repeat(2_500_000)), user('here')], ['here', 'there']), [true, false], 'over the ends of the pieces');
  const of = async (file, from) => { const c = conversation(file, from); await c.more(); return c.has([{ id: 'a', text: 'x', from }]).get('a'); };
  assert.deepEqual([await of(path.join(dir, 'none'), 0), await of(path.join(dir, 'none'), 9), await of(path.join(dir, 'once'), 9_999), await of(dir, 0)], [false, null, null, null],
    'no conversation yet; and three of which nothing is known');
  const file = path.join(dir, 'more');
  fs.writeFileSync(file, user('one'));
  const c = conversation(file, 0);
  const has = (text) => c.has([{ id: text, text, from: 0 }]).get(text);
  await c.more();
  fs.appendFileSync(file, user('two').slice(0, 20));
  await c.more();
  assert.deepEqual([has('one'), has('two')], [true, false], 'half a line');
  fs.appendFileSync(file, user('two').slice(20));
  await c.more();
  assert.equal(has('two'), true);
  fs.rmSync(dir, { recursive: true });
});

test('a folder that can be neither written nor cleared: the newer list is kept beside it, and that one counts', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'held-beside-'));
  let ok = true;
  const deny = (fn) => (f, ...a) => { if (!ok && !String(f).includes('spare')) throw Object.assign(new Error('EROFS'), { code: 'EROFS' }); return fs[fn](f, ...a); };
  const files = { ...fs, writeFileSync: deny('writeFileSync'), unlinkSync: deny('unlinkSync'), renameSync: deny('renameSync') };
  const said = [];
  const mk = (more = {}) => store({ stateDir: dir, spare: path.join(dir, 'spare'), valid: () => true, log: (l) => said.push(l), fs: files, ...more });
  const m = (id) => ({ id: id.repeat(12), text: `words of ${id}`, at: 1 });
  const read = () => [...mk().read()].map(([n, { list }]) => [n, list.map((x) => x.id[0])]);
  const s = mk();
  s.save('one', [m('a'), m('b')]);
  s.save('two', [m('c')]);
  ok = false;
  assert.equal(s.save('one', [m('b')]), true);
  assert.equal(s.save('two', []), true, 'sent, all of it');
  assert.deepEqual([read(), s.stuck('one'), said.length], [[['one', ['b']]], false, 1]);
  ok = true;
  assert.deepEqual(read(), [['one', ['b']]], 'the old one is there still, and is not taken');
  assert.equal(s.save('one', [m('b'), m('d')]), true);
  assert.deepEqual([read(), fs.readdirSync(path.join(dir, 'spare'))], [[['one', ['b', 'd']]], []]);
  ok = false;
  const none = store({ stateDir: dir, valid: () => true, fs: files });
  assert.deepEqual([none.save('one', [m('d')]), none.stuck('one')], [false, true]);
  fs.rmSync(dir, { recursive: true });
});

test('how long no server was there is told by the machine\'s clock, whatever the other one says', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'held-away-'));
  const s = (now) => store({ stateDir: dir, valid: (n) => n !== '~alive', now: () => now });
  s(1_000).save('one', [{ id: 'a'.repeat(12), text: 'x', at: 1 }]);
  assert.equal(s(61_000).read().get('one').awayMs, 60_000);
  s(50_000).alive();
  assert.equal(s(61_000).read().get('one').awayMs, 11_000);
  assert.equal(s(10_000).read().get('one').awayMs, null, 'from before the machine was started: not known');
  fs.rmSync(dir, { recursive: true });
});

test('an app that writes its rows another way can change a message all the same; what a restart loses says so', () => {
  const e = { id: 'a', text: 'one\ntwo', at: 1, waits: true, kept: false, settle: () => {} };
  const q = { entries: [e] };
  assert.equal(heldList(q).held[0].kept, false);
  assert.equal(editHeld(q, 'a', { action: 'edit', newText: 'x', was: 'one\r\ntwo' }).result, 'edited');
  e.text = 'one\r\ntwo';
  assert.equal(editHeld(q, 'a', { action: 'edit', newText: 'y', was: 'one\ntwo' }).result, 'edited');
  assert.equal(editHeld(q, 'a', { action: 'edit', newText: 'z', was: 'one\ntwo' }).result, 'changed');
  e.kept = true;
  assert.ok(!('kept' in heldList(q).held[0]));
});

let R;
let clock;
before(async () => {
  R = rig('again', { HUGINN_APPD_STARTUP_GRACE_MS: '0', NODE_OPTIONS: `--require ${path.join(__dirname, 'fixtures', 'moved-clock.js')}` });
  clock = path.join(R.tmp, 'clock');
  process.env.MOVED_CLOCK = clock;
  await R.start();
});
after(async () => { delete process.env.MOVED_CLOCK; await R.end(); });
const ask = bashDialog('touch probe.txt');
const fixture = (f) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', f), 'utf8').replace(/\u001b\[[0-9;]*m/g, '').replace(/\n+$/, '').split('\n').filter((l, i, all) => l.trim() || all.slice(0, i).some((x) => x.trim()));
const typing = async (s) => (await R.api(`/v1/sessions/${s.name}/typing`)).body;
const held = async (s) => (await typing(s)).held;
const send = async (s, text) => {
  const r = await R.post(`/v1/sessions/${s.name}/keys`, { text, keys: ['Enter'] });
  assert.deepEqual([r.status, r.body.delivered], [200, false], r.text);
  return r.body.sendId;
};
const take = async (s, id) => (await R.post(`/v1/sessions/${s.name}/queued/${id}/delete`)).body;
const answered = (s, box = BOX) => { s.draw(box); s.word('idle'); };
const fileOf = (s) => path.join(R.state, '.held', s.name);
const again = async () => { await R.kill(); await R.start(); };
const keep = (s, list, more = {}) => fs.writeFileSync(fileOf(s), JSON.stringify({ v: 1, seen: upMs(), ...more, list }));

test('a shell behind another program: nothing is typed at its prompt, and once Claude Code is back there it goes, once', async () => {
  const old = [RULE, '❯ ', RULE, '  ? for shortcuts'];
  const ends = ['', 'Resume this session with:', '  claude --resume 0b6c', ''];
  const wrong = [];
  const all = [];
  for (const [what, screen] of [
    ['a caret', ['❯ ']], ['a caret under its last lines', [...ends, '❯ ']], ['a caret under an old box', [...old, ...ends, '❯ ']],
    ['a prompt under an old box', [...old, 'alex@host:~$ ']], ['one of its own under an old box', [...old, '➜  ~ ']], ['one that is indented', [...old, '  ~ % ']], ['a sign-in', ['  Login', '', '  Paste code here if prompted', '  >', '', '  esc to go back']],
  ]) {
    for (const seen of [true, false]) {
      const s = await R.session(seen ? fixture('account-dialog-80.txt') : ask, { title: 'ssh' });
      await send(s, `for ${what}`);
      await wait(100);
      all.push({ what, seen, s, screen });
    }
  }
  await wait(1_000);                             // it is known by now who read the pane and what it was asked
  await R.kill();
  for (const { s, screen } of all) { s.draw(screen); s.word('idle'); }
  await wait(300);
  await R.start();
  await wait(4_500);
  for (const { what, seen, s } of all) { const t = await held(s); if (s.other().length || s.typed().length || t.length !== 1) wrong.push([what, seen, s.other(), s.typed(), t]); }
  assert.deepEqual(wrong, []);
  for (const { s } of all) s.draw(['  Welcome', ...BOX]);
  for (const { what, seen, s } of all) {
    await R.until(`${what} ${seen}`, async () => !(await held(s)).length);
    assert.deepEqual([s.typed(), s.other(), await held(s)], [[`for ${what}`], [], []], `${what} ${seen}`);
  }
});

test('a shell that is left alone in the pane runs nothing of it: the message stays in the list and says why', async () => {
  const s = await R.session(ask, { title: 'claude', then: 'exec bash --norc --noprofile -i' });
  const id = await send(s, `touch ${R.tmp}/ran`);
  await R.kill();
  s.draw(['#exit']);
  await wait(700);
  await R.start();
  const e = await R.until('it to be given up', async () => (await held(s)).find((x) => x.unsure));
  assert.deepEqual([e.canChange, e.why, (await typing(s)).queued], [false, 'Claude Code is not running in this session any more, so this message was not sent.', 0]);
  assert.match((await R.post(`/v1/sessions/${s.name}/queued/${id}/edit`, { text: 'x' })).body.error, /not running in this session any more.*Take it back/);
  await wait(500);
  assert.ok(!fs.existsSync(path.join(R.tmp, 'ran')));
  await again();
  assert.equal((await held(s))[0].why, e.why, 'after one more restart, too');
  const back = await take(s, id);
  assert.deepEqual([back.ok, back.text], [true, `touch ${R.tmp}/ran`]);
  assert.deepEqual((await typing(s)).lastError, null);
});

test('killed before its Enter, and once more before that was given: it is sent from the box, once, and then the next', async () => {
  const s = await R.session(BOX, { state: 'idle', title: 'claude' });
  await R.kill();
  R.tmux('send-keys', '-t', `=${s.name}:`, '-l', 'it stands in the box');
  keep(s, [{ id: 'aaaaaaaaaaaa', text: 'it stands in the box', at: Date.now(), typing: { from: null } }, { id: 'bbbbbbbbbbbb', text: 'and the next', at: Date.now() }]);
  await R.start();
  await R.kill();
  await R.start();
  await R.until('both', async () => s.typed().length > 1 && !(await held(s)).length);
  assert.deepEqual(s.typed(), ['it stands in the box', 'and the next']);
});

test('one that waited and cannot be sent is not gone: it stays in the list, says why, and comes back with its text', async () => {
  const s = await R.session(ask, { title: 'ssh' });
  const [a, b] = [await send(s, 'the first'), await send(s, 'the second')];
  s.draw([RULE, '❯ ', RULE, '  ? for shortcuts', 'alex@host:~$ ']); s.word('idle');
  const both = await R.until('both to be refused', async () => { const h = await held(s); return h.length === 2 && h.every((e) => e.unsure) && h; });
  const y = await typing(s);
  assert.deepEqual([both.map((e) => e.id), y.queued, y.lastError, s.typed(), s.other()], [[a, b], 0, both[1].why, [], []]);
  assert.match(both[0].why, /shell/);
  answered(s);
  await wait(300);
  assert.equal((await R.post(`/v1/sessions/${s.name}/keys`, { text: 'a new one', keys: ['Enter'] })).body.delivered, true);
  assert.deepEqual([(await typing(s)).lastError, (await held(s)).length], [null, 2], 'said once, and in the list still');
  await again();
  assert.deepEqual((await held(s)).map((e) => [e.id, e.why]), both.map((e) => [e.id, e.why]));
  assert.deepEqual([(await take(s, a)).text, (await take(s, b)).text, await held(s), s.typed()], ['the first', 'the second', [], ['a new one']]);
});

test('one that stands in the box among other words: nothing is typed behind it, and it is not said to be taken back', async () => {
  const s = await R.session(BOX, { state: 'idle' });
  await R.kill();
  R.tmux('send-keys', '-t', `=${s.name}:`, '-l', 'restart the server, please');
  keep(s, [{ id: 'aaaaaaaaaaaa', text: 'restart the server', at: Date.now(), typing: { from: null } }, { id: 'bbbbbbbbbbbb', text: 'only tomorrow', at: Date.now() }]);
  await R.start();
  await wait(3_500);
  const more = await send(s, 'and this');
  const y = await typing(s);
  assert.deepEqual([y.blockedBy, y.held.map((e) => [e.text, !!e.unsure, !!e.inBox])], ['draft', [['restart the server', true, true], ['only tomorrow', false, false], ['and this', false, false]]]);
  const back = await take(s, 'aaaaaaaaaaaa');
  assert.deepEqual([back.ok, back.result], [false, 'not_editable']);
  assert.match(back.error, /stands in the session's message box and was not sent/);
  assert.deepEqual(s.typed(), []);
  // Somebody clears the box, in the Screen tab.
  await R.post(`/v1/sessions/${s.name}/keys`, { keys: ['C-u'] });
  // Its text is there a moment before the server has taken it off its list.
  await R.until('the other two', async () => s.typed().length >= 2 && (await held(s)).length < 2);
  assert.deepEqual(s.typed(), ['only tomorrow', 'and this']);
  assert.deepEqual((await held(s)).map((e) => [e.id, e.inBox]), [['aaaaaaaaaaaa', undefined]]);
  assert.deepEqual([(await take(s, 'aaaaaaaaaaaa')).ok, (await take(s, more)).result], [true, 'already_delivered']);
});

test('a pane that had not read the message yet when the server ended: the two are never sent as one', async () => {
  const transcript = path.join(R.tmp, 'hung.jsonl');
  fs.writeFileSync(transcript, '');
  const s = await R.session(BOX, { state: 'idle', title: 'claude', transcript, writes: true });
  await R.kill();
  fs.writeFileSync(`${s.frame}.hang`, '');
  await wait(200);
  R.tmux('send-keys', '-t', `=${s.name}:`, '-l', 'the first');       // on its way, and nothing of it is to be seen
  keep(s, [{ id: 'aaaaaaaaaaaa', text: 'the first', at: Date.now(), transcript, typing: { from: 0 } }, { id: 'bbbbbbbbbbbb', text: 'the second', at: Date.now(), transcript }]);
  await R.start();
  await R.until('the second to be typed', () => /pasted|typed|composer|box|dropped/i.test(R.log.split('\n').filter((l) => l.includes(s.name)).slice(1).join('\n')), 12_000).catch(() => {});
  await wait(1_500);
  fs.rmSync(`${s.frame}.hang`);
  await wait(3_000);
  const got = s.typed();
  assert.ok(!got.some((t) => t.includes('first') && t.includes('second')), JSON.stringify(got));
  const list = (await held(s)).map((e) => e.text);
  for (const t of ['the first', 'the second']) assert.equal(got.filter((x) => x === t).length + (list.includes(t) ? 1 : 0), 1, `${t}: ${JSON.stringify([got, list])}`);
});

test('another conversation in the same session is not given it', async () => {
  const [a, b] = ['one', 'two'].map((n) => { const f = path.join(R.tmp, `${n}.jsonl`); fs.writeFileSync(f, ''); return f; });
  const s = await R.session(ask, { title: 'claude', transcript: a });
  await send(s, 'and the tests, too');
  await R.kill();
  s.draw(BOX); s.word('idle', { transcript: b, sessionId: 'another' });
  await R.start();
  const [e] = await R.until('it to be given up', async () => { const h = await held(s); return h[0].unsure && h; });
  assert.match(e.why, /^Another conversation is open/);
  assert.deepEqual([s.typed(), (await take(s, e.id)).text], [[], 'and the tests, too']);
});

test('after a long time without a server nothing is sent by itself; after a clock that was set it is', async () => {
  const [late, fwd, back] = [await R.session(ask), await R.session(ask), await R.session(ask)];
  for (const s of [late, fwd, back]) await send(s, `for ${s.name}`);
  await wait(1_000);
  await R.kill();
  const o = JSON.parse(fs.readFileSync(fileOf(late), 'utf8'));
  fs.writeFileSync(fileOf(late), JSON.stringify({ ...o, seen: o.seen - 3_600_000 }));
  fs.rmSync(path.join(R.state, '.held', '~alive'), { force: true });
  fs.writeFileSync(clock, '3600000');
  await R.start();
  assert.match((await held(late))[0].why, /was away for a while/);
  answered(late); answered(fwd);
  await R.until('that of a clock an hour ahead', () => fwd.typed().length);
  fs.writeFileSync(clock, '-3600000');           // and two back, in one step, with a daemon that runs
  answered(back);
  await R.until('that of a clock set back', () => back.typed().length);
  await R.kill();
  await R.start();
  await wait(1_000);
  fs.writeFileSync(clock, '0');
  assert.deepEqual([late.typed(), fwd.typed(), back.typed()], [[], [`for ${fwd.name}`], [`for ${back.name}`]]);
});

test('names that were changed for each other: each message to its own session', async () => {
  const [a, b] = [await R.session(ask), await R.session(ask)];
  await send(a, 'for the first');
  await send(b, 'for the second');
  await R.kill();
  R.tmux('rename-session', '-t', `=${a.name}`, 'between');
  R.tmux('rename-session', '-t', `=${b.name}`, a.name);
  R.tmux('rename-session', '-t', '=between', b.name);
  await R.start();
  assert.deepEqual([(await held(a)).map((e) => e.text), (await held(b)).map((e) => e.text)], [['for the second'], ['for the first']]);
  await again();
  assert.deepEqual([(await held(a)).map((e) => e.text), (await held(b)).map((e) => e.text)], [['for the second'], ['for the first']]);
});

test('a file of another version stays as it is, also when something new waits; and the session says so', async () => {
  const s = await R.session(ask);
  await R.kill();
  const theirs = JSON.stringify({ v: 2, list: [{ id: 'aaaaaaaaaaaa', text: 'words', at: Date.now() }] });
  fs.writeFileSync(fileOf(s), theirs);
  await R.start();
  assert.match((await typing(s)).lastError, /another version of huginn/);
  assert.equal(fs.readFileSync(fileOf(s), 'utf8'), theirs);
  await send(s, 'new');
  assert.deepEqual([fs.readFileSync(`${fileOf(s)}~v2`, 'utf8'), JSON.parse(fs.readFileSync(fileOf(s), 'utf8')).list.map((m) => m.text)], [theirs, ['new']]);
});

test('past the room there is they say that a restart loses them, and no more once there is room', async () => {
  const s = await R.session(ask);
  const ids = [];
  for (let i = 0; i < 42; i++) ids.push(await send(s, `${i} ${'w'.repeat(99_990)}`));
  assert.deepEqual((await held(s)).filter((e) => e.kept === false).map((e) => e.id), ids.slice(40));
  assert.equal((await take(s, ids[3])).ok, true);
  assert.deepEqual((await held(s)).filter((e) => e.kept === false).map((e) => e.id), ids.slice(41));
});

// Needs the right to mount: HG_MOUNTS=1, and a small file system of its own in memory.
test('a folder that is read only, and one that is full', { skip: process.env.HG_MOUNTS !== '1' }, async () => {
  const dir = path.join(R.state, '.held');
  const sh = (...a) => execFileSync(a[0], a.slice(1));
  await R.kill();
  fs.rmSync(dir, { recursive: true, force: true });
  fs.mkdirSync(dir);
  sh('mount', '-t', 'tmpfs', '-o', 'size=64k,mode=700', 'tmpfs', dir);
  try {
    await R.start();
    const [a, b, c] = [await R.session(ask), await R.session(ask), await R.session(ask)];
    const ids = [await send(a, 'a first'), await send(a, 'a second'), await send(a, 'a third')];
    await send(b, 'b first');
    sh('mount', '-o', 'remount,bind,ro', dir);
    assert.equal((await take(a, ids[1])).ok, true);
    answered(b);
    // Typed, and known to be: killed a moment before, it is one of which nobody knows.
    await R.until('that of b', async () => b.typed().length && !(await held(b)).length);
    await again();
    assert.deepEqual([(await held(a)).map((e) => [e.text, e.kept]), await held(b)], [[['a first', undefined], ['a third', undefined]], []], 'nothing out of the old lists');
    answered(a);
    await R.until('both', () => a.typed().length >= 2);
    await again();
    await wait(2_500);
    assert.deepEqual([a.typed(), b.typed()], [['a first', 'a third'], ['b first']]);
    sh('mount', '-o', 'remount,bind,rw', dir);
    const big = 'x'.repeat(50_000);
    await send(c, 'c first');
    fs.writeFileSync(path.join(dir, 'filler~'), Buffer.alloc(40_000));
    await send(c, big);
    answered(c);
    await R.until('the first', () => c.typed().length);
    await again();
    await R.until('all of c', async () => (await typing(c)).queued === 0);
    // The first may be typed and listed both: killed at that moment, it is not known. The long one is the one or the other, once.
    const list = await held(c);
    assert.deepEqual([c.typed().filter((t) => t === 'c first').length, c.typed().filter((t) => t === big).length + list.filter((e) => e.textLength === big.length).length], [1, 1],
      JSON.stringify([c.typed().map((t) => t.slice(0, 9)), list.map((e) => [e.text.slice(0, 9), e.why])]));
  } finally {
    await R.stop();
    sh('umount', dir);
    await R.start();
  }
});
