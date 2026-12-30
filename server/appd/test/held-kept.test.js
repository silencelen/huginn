'use strict';
// What the server holds for a session is still held after the server was restarted, whichever way it ended and at whatever moment:
// never lost, never typed twice, never in another session. Real processes, ended for real.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { store } = require('../lib/heldsends');
const { rig, wait, bashDialog, BOX } = require('./asks-rig');

test('a full disk and one that is read only: no old list is left that would type something again, if that can be helped', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'held-store-'));
  const said = [];
  let [room, writable] = [true, true];
  const err = (code) => Object.assign(new Error(code), { code });
  const files = { ...fs,
    writeFileSync: (f, ...a) => { if (!writable) throw err('EROFS'); if (!room) { fs.writeFileSync(f, 'half'); throw err('ENOSPC'); } fs.writeFileSync(f, ...a); },
    unlinkSync: (f) => { if (!writable) throw err('EROFS'); fs.unlinkSync(f); if (room === null && !f.endsWith('.tmp')) room = true; } };
  const s = store({ stateDir: dir, valid: () => true, log: (l) => said.push(l), fs: files });
  const m = (id) => ({ id: id.repeat(12), text: `words of ${id}`, at: 1 });
  const kept = () => fs.readdirSync(path.join(dir, '.held')).map((f) => JSON.parse(fs.readFileSync(path.join(dir, '.held', f), 'utf8')).list.map((x) => x.text));
  assert.equal(s.save('a', [m('a'), m('b')]), true);
  room = null;                               // no room until the old list is gone
  assert.equal(s.save('a', [m('b')]), true);
  assert.deepEqual(kept(), [['words of b']]);
  room = false;
  assert.equal(s.save('a', [m('b'), m('c')]), false);
  assert.equal(s.save('a', [m('c')]), false);
  assert.deepEqual([kept(), said.length], [[], 1], 'nothing half written, nothing old, said once');
  room = true;
  assert.equal(s.save('a', [m('c')]), true);
  writable = false;
  assert.equal(s.save('a', []), false);
  assert.equal(s.save('a', [m('c'), m('d')]), false);
  assert.equal(said.length, 2);
  assert.ok(said.every((l) => !l.includes('words of')));
  fs.rmSync(dir, { recursive: true });
});

let R;
before(async () => { R = rig('kept', { HUGINN_APPD_STARTUP_GRACE_MS: '0' }); await R.start(); });
after(() => R.end());
const ask = bashDialog('touch probe.txt');
const send = async (s, text) => {
  const r = await R.post(`/v1/sessions/${s.name}/keys`, { text, keys: ['Enter'] });
  assert.deepEqual([r.status, r.body.delivered], [200, false], r.text);
  return r.body.sendId;
};
const held = async (name) => (await R.api(`/v1/sessions/${name}/typing`)).body.held;
const take = (name, id) => R.post(`/v1/sessions/${name}/queued/${id}/delete`);
const fileOf = (name) => path.join(R.state, '.held', name);
const answered = (s) => { s.draw(BOX); s.word('idle'); };

for (const [how, end] of [['a stop', () => R.stop()], ['a kill', () => R.kill()]]) {
  test(`over ${how}: the same messages, ids and order; changed ones as they were changed; typed once when the question is answered`, async () => {
    const s = await R.session(ask);
    const odd = 'two\n rows \u202Eturned\u202C \u001b[31mred "quoted"';
    const ids = [await send(s, `first of ${how}`), await send(s, 'taken back'), await send(s, odd), await send(s, 'to be reworded')];
    assert.equal((await take(s.name, ids[1])).body.ok, true);
    assert.equal((await R.post(`/v1/sessions/${s.name}/queued/${ids[3]}/edit`, { text: 'reworded' })).body.ok, true);
    assert.equal(fs.statSync(fileOf(s.name)).mode & 0o777, 0o600);
    assert.equal(fs.statSync(path.join(R.state, '.held')).mode & 0o777, 0o700);
    const had = await held(s.name);
    await end();
    await R.start();
    assert.deepEqual(await held(s.name), had);
    assert.deepEqual(had.map((e) => [e.id, e.text]), [[ids[0], `first of ${how}`], [ids[2], odd], [ids[3], 'reworded']]);
    const more = await send(s, 'sent after it');
    assert.deepEqual((await held(s.name)).map((e) => e.id), [ids[0], ids[2], ids[3], more]);
    answered(s);
    await R.until('all four', () => s.typed().length >= 4).catch((e) => { throw new Error(`typed so far: ${JSON.stringify(s.typed())}\n${e.message}`); });
    await wait(700);
    const seen = s.typed();
    assert.deepEqual([seen.length, seen[0], seen[2], seen[3]], [4, `first of ${how}`, 'reworded', 'sent after it']);
    await R.until('no file', () => !fs.existsSync(fileOf(s.name)));
    await end();
    await R.start();
    await wait(1200);
    assert.deepEqual(s.typed(), seen, 'and not once more after the next restart');
  });
}

test('killed at any moment while it types: each message at most once, and one that is not known of is told, with its text', async () => {
  let told = 0;
  for (let i = 0; i < 12; i++) {
    const s = await R.session(ask, { transcript: path.join(R.tmp, `t${i}.jsonl`) });
    fs.writeFileSync(path.join(R.tmp, `t${i}.jsonl`), '');
    const texts = [0, 1, 2].map((k) => `round ${i} message ${k}`);
    for (const t of texts) await send(s, t);
    answered(s);
    // From before the first paste to after the last one.
    await R.until('the first look', () => i % 3 || s.typed().length >= 1, 8_000);
    await wait(i * 90);
    // One more from another device while one is typed: the file is written anew, and the one on its way must stay in it.
    if (i % 2) { const more = `round ${i} from elsewhere`; const r = await R.post(`/v1/sessions/${s.name}/keys?wait=0`, { text: more, keys: ['Enter'] }); if (r.body.delivered === false) texts.push(more); }
    await R.kill();
    const before = s.typed();
    await R.start();
    const first = (await held(s.name)).filter((e) => e.unsure);
    assert.ok(first.length <= 1, JSON.stringify(first));
    // One that was in the box when it ended is sent from there: what it was owed is the Enter.
    await R.until('the rest', async () => (await held(s.name)).every((e) => e.unsure && !e.inBox));
    await wait(300);
    const typed = s.typed();
    const unsure = (await held(s.name)).filter((e) => e.unsure);
    assert.ok(unsure.every((e) => first.some((f) => f.id === e.id)), JSON.stringify({ first, unsure }));
    for (const t of texts) {
      const n = typed.filter((x) => x.includes(t)).length;
      assert.equal(typed.filter((x) => x !== t && x.includes(t)).length, 0, `${t} went as one with another: ${JSON.stringify(typed)}`);
      assert.ok(n <= 1, `${t}: ${n} times: ${JSON.stringify(typed)}`);
      assert.ok(n === 1 || unsure.some((e) => e.text === t), `${t} is lost: ${JSON.stringify({ before, typed, unsure })}`);
    }
    for (const e of unsure) {
      told++;
      assert.equal(e.canChange, false);
      assert.match((await R.post(`/v1/sessions/${s.name}/queued/${e.id}/edit`, { text: 'x' })).body.error, /not known whether/);
      const back = (await take(s.name, e.id)).body;
      assert.deepEqual([back.ok, back.result, back.text], [true, 'deleted', e.text]);
      assert.deepEqual((await held(s.name)).filter((x) => x.unsure), []);
    }
  }
  console.log(`# ${told} of 12 kills fell into the typing of a message`);
});

test('one that was being typed is gone from the list where the conversation shows it', async () => {
  const s = await R.session(BOX, { state: 'idle' });
  const transcript = path.join(R.tmp, 'shown.jsonl');
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'user', message: { content: 'an old one' } })}\n`);
  const from = fs.statSync(transcript).size;
  await R.kill();
  const mk = (id, text, more) => ({ id, text, at: Date.now(), transcript, ...more });
  fs.appendFileSync(transcript, `${JSON.stringify({ type: 'user', message: { content: [{ type: 'text', text: 'it went' }] } })}\n${JSON.stringify({ type: 'user', message: { content: 'half a' } })}`);
  fs.mkdirSync(path.join(R.state, '.held'), { recursive: true });
  fs.writeFileSync(fileOf(s.name), JSON.stringify({ v: 1, list: [mk('aaaaaaaaaaaa', 'it went', { typing: { from } }), mk('bbbbbbbbbbbb', 'an old one', { typing: { from } })] }));
  await R.start();
  assert.deepEqual((await held(s.name)).map((e) => [e.id, e.text, e.unsure]), [['bbbbbbbbbbbb', 'an old one', true]], 'what was said before is not this one');
  assert.match((await R.api(`/v1/sessions/${s.name}/typing`)).body.lastError, /does not know whether/);
  await wait(900);
  assert.deepEqual(s.typed(), []);
  assert.ok(!R.log.includes('an old one'), 'no text in the journal');
});

test('dropped with its session: ended, made again, or ended while the server was away; a new name takes it along', async () => {
  const [gone, again, named] = [await R.session(ask), await R.session(ask), await R.session(ask)];
  for (const s of [gone, again, named]) await send(s, `for ${s.name}`);
  const to = `${named.name}-new`;
  assert.equal((await R.post(`/v1/sessions/${named.name}/rename`, { name: to })).status, 200);
  assert.ok(fs.existsSync(fileOf(to)) && !fs.existsSync(fileOf(named.name)));
  R.tmux('kill-session', '-t', `=${gone.name}`);
  await R.until('the file of the ended one to go', () => !fs.existsSync(fileOf(gone.name)));

  await R.kill();
  R.tmux('kill-session', '-t', `=${again.name}`);
  const next = await R.session(BOX, { name: again.name, state: 'idle' });
  const last = `${to}-er`;                 // and a name given at a terminal meanwhile
  R.tmux('rename-session', '-t', `=${to}`, last);
  fs.renameSync(path.join(R.state, to), path.join(R.state, last));
  await R.start();
  assert.deepEqual((await held(last)).map((e) => e.text), [`for ${named.name}`]);
  await R.until('the file of the other to go', () => !fs.existsSync(fileOf(again.name)));
  await wait(900);
  assert.deepEqual([next.typed(), await held(again.name)], [[], []], 'not for the next of its name');
  answered(named);
  await R.until('it', () => named.typed().length);
  assert.deepEqual(named.typed(), [`for ${named.name}`]);
});

test('a session that ended while the server was away leaves nothing behind, not even one that is not known of', async () => {
  const s = await R.session(BOX, { state: 'idle' });
  await R.kill();
  fs.writeFileSync(fileOf(s.name), JSON.stringify({ v: 1, list: [{ id: 'aaaaaaaaaaaa', text: 'x', at: Date.now(), typing: { from: null } }] }));
  R.tmux('kill-session', '-t', `=${s.name}`);
  await R.start();
  assert.ok(!fs.existsSync(fileOf(s.name)));
});

test('more than there is room for in one session waits in memory alone, and says so', async () => {
  const s = await R.session(ask);
  const big = (i) => `${i} ${'w'.repeat(99_990)}`;
  for (let i = 0; i < 45; i++) await send(s, big(i));
  assert.equal((await held(s.name)).length, 45);
  assert.ok(fs.statSync(fileOf(s.name)).size < 4_300_000);
  assert.match(R.log, new RegExp(`${s.name}: .*waits in memory`));
  await R.kill();
  await R.start();
  assert.deepEqual((await held(s.name)).map((e) => e.text.slice(0, 3)), Array.from({ length: 40 }, (_, i) => big(i).slice(0, 3)));
});

test('broken files, links and strangers in that folder start nothing', async () => {
  const s = await R.session(BOX, { state: 'idle' });
  await R.kill();
  const dir = path.join(R.state, '.held');
  fs.writeFileSync(fileOf(s.name), '{"v":1,"list":[{"id":"aaaaaaaaaaaa","text":"half');
  fs.writeFileSync(path.join(dir, `${s.name}.1.tmp`), '{"v":1,"list":[{"id":"aaaaaaaaaaaa","text":"a leftover","at":1}]}');
  fs.writeFileSync(path.join(dir, 'other'), JSON.stringify({ v: 1, list: [null, 7, { id: '../x', text: 'a', at: 1 }, { id: 'aaaaaaaaaaaa', text: 5, at: 1 }, { id: 'aaaaaaaaaaaa', text: 'no session', at: 1 }] }));
  await R.start();
  await wait(900);
  assert.deepEqual([s.typed(), await held(s.name)], [[], []]);
  assert.ok(!fs.existsSync(path.join(dir, `${s.name}.1.tmp`)));
  await R.until('that of no session to go', () => !fs.existsSync(path.join(dir, 'other')));
});

test('no room, or a folder that cannot be written: the message is held and sent as ever, and never twice', async () => {
  const s = await R.session(ask);
  await send(s, 'kept before');
  // As a full disk and a folder that is read only are: nothing can be written there, and nothing taken away.
  const dir = path.join(R.state, '.held');
  fs.renameSync(dir, `${dir}-was`);
  fs.writeFileSync(dir, 'not a folder');
  await send(s, 'kept nowhere');
  assert.deepEqual((await held(s.name)).map((e) => e.text), ['kept before', 'kept nowhere']);
  answered(s);
  await R.until('both', () => s.typed().length >= 2);
  assert.deepEqual(s.typed(), ['kept before', 'kept nowhere']);
  assert.equal(R.log.split('\n').filter((l) => l.includes(s.name) && /could not be kept/.test(l)).length, 1, 'said once');
  fs.rmSync(dir);
  fs.renameSync(`${dir}-was`, dir);
  const t = await R.session(ask);
  await send(t, 'kept again');
  assert.ok(fs.existsSync(fileOf(t.name)));
});
