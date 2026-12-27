'use strict';
// Whoever looks at a session's queue while one of its messages is changed, over HTTP: at no moment does a message that
// still waits look as if it had been delivered. While the daemon has them out of Claude Code's queue and types them back
// it says so (`changing`), and afterwards each has its `first` id, by which a client knows it again.
//
// SAFETY: as routes-queued-edit.test.js: tmux on a private `-L` socket, scratch folders, no HUGINN_* of the calling shell,
// no way out. Claude Code is fixtures/fake-cc-queue.js.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { untilDrawn } = require('./until-drawn');

const SOCK = `huginn-qids-${process.pid}`;
const NAME = `qi-${process.pid}`;
const SID = '00000000-0000-4000-8000-000000000002';
const token = crypto.randomBytes(32).toString('hex');
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
const tmux = (...args) => execFileSync('tmux', ['-L', SOCK, ...args], { encoding: 'utf8' });
let tmp, daemon, base, passing;
/** The stand-in writes its records before it draws. They reach the transcript [late] ms after that. */
let late = 0;
function passOn(from, to) {
  let done = 0;
  return setInterval(() => {
    const all = fs.readFileSync(from);
    if (all.length === done) return;
    const more = all.subarray(done);
    done = all.length;
    setTimeout(() => fs.appendFileSync(to, more), late);
  }, 5);
}

async function api(p, body) {
  const res = await fetch(base + p, { ...(body && { method: 'POST', body: JSON.stringify(body) }), headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' } });
  return { status: res.status, body: await res.json() };
}
const queue = async () => (await api(`/v1/sessions/${NAME}/screen`)).body.ccQueue;

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-qids-'));
  for (const d of ['state', 'data', 'claude', 'scratch']) fs.mkdirSync(path.join(tmp, d));
  const transcript = path.join(tmp, 'cc.jsonl');
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'user', message: { content: 'start working' } })}\n`);
  const records = path.join(tmp, 'cc.records');
  fs.writeFileSync(records, '');
  passing = passOn(records, transcript);
  tmux('new-session', '-d', '-s', NAME, '-c', tmp, '-x', '100', '-y', '30',
    `env HG_CCQ_TRANSCRIPT=${q(records)} HG_CCQ_LOG=${q(path.join(tmp, 'cc.submitted'))} `
    + `HG_CCQ_QUEUED=${q(JSON.stringify(['go on', 'go on', 'three', 'four']))} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'fake-cc-queue.js'))}`);
  untilDrawn(SOCK, NAME, /Press up to edit queued messages/);
  await wait(1100); // a state stamp must be after the session's creation second
  fs.writeFileSync(path.join(tmp, 'state', NAME), JSON.stringify({ state: 'running', sessionId: SID, transcript, cwd: tmp, ts: Date.now() }));
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const port = await new Promise((resolve, reject) => {
    const s = net.createServer().once('error', reject).listen(0, '127.0.0.1', () => { const { port: p } = s.address(); s.close(() => resolve(p)); });
  });
  base = `http://127.0.0.1:${port}`;
  const log = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k))),
      HUGINN_APPD_PORT: String(port), HUGINN_APPD_BIND: '127.0.0.1', HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'), HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'), HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: SOCK, HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'), HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp, HUGINN_APPD_STARTUP_GRACE_MS: '0', HUGINN_CLAUDE_BIN: '/bin/false',
    },
    stdio: ['ignore', log, log],
  });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) return; } catch { /* not up */ }
    await wait(100);
  }
  throw new Error('the daemon did not come up');
});

after(async () => {
  try { tmux('kill-server'); } catch { /* none left */ }
  if (daemon && daemon.exitCode === null) {
    const gone = new Promise((r) => daemon.once('exit', r));
    daemon.kill('SIGTERM');
    await Promise.race([gone, wait(5_000)]);
  }
  clearInterval(passing);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('while one of them is changed no message looks delivered, and each is the one it was', async () => {
  const start = await queue();
  assert.deepStrictEqual([start.changing, start.items.map((i) => i.text)], [undefined, ['go on', 'go on', 'three', 'four']]);
  const ids = start.items.map((i) => i.id);
  const seen = [];
  let done = false;
  const looking = (async () => { while (!done) { seen.push(await queue()); await wait(5); } })();
  const edit = await api(`/v1/sessions/${NAME}/queued/${ids[1]}/edit`, { text: 'go on with this' });
  await wait(50);
  done = true;
  await looking;
  assert.deepStrictEqual([edit.body.result, edit.body.ccQueue.changing], ['edited', undefined], JSON.stringify(edit.body));
  assert.deepStrictEqual(edit.body.ccQueue.items.map((i) => [i.first, i.text]), [[ids[0], 'go on'], [ids[1], 'go on with this'], [ids[2], 'three'], [ids[3], 'four']]);
  assert.ok(edit.body.ccQueue.items.every((i) => !ids.includes(i.id)));
  assert.ok(seen.some((w) => w.changing), 'they were out of it for a moment');
  for (const w of seen) assert.deepStrictEqual([w.count, w.items.map((i) => i.first || i.id)], [4, ids], 'whoever looks then has them all');
  assert.strictEqual(seen.at(-1).changing, undefined);
  // Two people change two of them at once: neither is told that there is no such message.
  const both = await Promise.all([['three, changed', 2, 0], ['four, changed', 3, 120]].map(async ([to, k, later]) => { await wait(later); return (await api(`/v1/sessions/${NAME}/queued/${ids[k]}/edit`, { text: to })).body.result; }));
  assert.deepStrictEqual([both, (await queue()).items.map((i) => [i.first, i.text])], [['edited', 'edited'], [[ids[0], 'go on'], [ids[1], 'go on with this'], [ids[2], 'three, changed'], [ids[3], 'four, changed']]]);
  // An edit that is refused before anything is pressed leaves nothing behind.
  assert.strictEqual((await api(`/v1/sessions/${NAME}/queued/${'0'.repeat(12)}/delete`, {})).body.result, 'unknown');
  assert.strictEqual((await queue()).changing, undefined);
});

test('an app that waits for the next change of the screen hears at once that an edit is over', async () => {
  late = 400;   // the edit ends with a record, and the last of the screen is drawn well before that
  let f = (await api(`/v1/sessions/${NAME}/screen`)).body;
  const ids = f.ccQueue.items.map((i) => i.first || i.id);
  let over = null;
  const edit = api(`/v1/sessions/${NAME}/queued/${ids[0]}/edit`, { text: 'go on, once more' }).then((r) => { over = Date.now(); return r.body.result; });
  // As the apps do: it names the frame that it has, and the server answers when there is another one.
  const said = [];
  let last = f.ccQueue;
  while (over === null || last.changing || last.items[0].text !== 'go on, once more') {
    f = (await api(`/v1/sessions/${NAME}/screen?wait=15000&hash=${f.hash}&qheld=${f.ccQueueHash}`)).body;
    if (f.ccQueue) { last = f.ccQueue; said.push(!!last.changing); }
    if (over !== null && Date.now() - over > 14_000) break;
  }
  const after = Date.now() - over;
  assert.deepStrictEqual([await edit, said.includes(true), last.changing, last.items.map((i) => i.first)], ['edited', true, undefined, ids]);
  assert.ok(after < 3_000, `${after} ms after the edit`);
});

test('Delete, asked for twice, deletes one message, and none that says the same', async () => {
  late = 0;
  const change = async (k, text) => api(`/v1/sessions/${NAME}/queued/${(await queue()).items[k].id}/edit`, { text });
  const list = async () => (await queue()).items.map((i) => i.text);
  await change(3, 'go on, once more');
  const held = (await queue()).items[3].id;   // by an app that has not looked since
  await change(1, 'go on with that');
  assert.deepStrictEqual(await list(), ['go on, once more', 'go on with that', 'three, changed', 'go on, once more']);
  const both = await Promise.all([0, 150].map(async (later) => { await wait(later); return (await api(`/v1/sessions/${NAME}/queued/${held}/delete`, {})).body.result; }));
  assert.deepStrictEqual([both, await list()], [['deleted', 'unknown'], ['go on, once more', 'go on with that', 'three, changed']]);
});

test('they are the ones they were when the session has another name, and when the daemon is stopped while one is changed', async () => {
  const [first, second, third] = (await queue()).items.map((i) => i.first);
  const to = await api(`/v1/sessions/${NAME}/rename`, { name: `${NAME}-b` });
  assert.strictEqual(to.status, 200, JSON.stringify(to.body));
  const screen = `/v1/sessions/${NAME}-b/screen`;
  assert.deepStrictEqual((await api(screen)).body.ccQueue.items.map((i) => i.first), [first, second, third]);
  // It is asked to stop with all of them in the prompt. It types them back first, answers, and is gone.
  const gone = new Promise((r) => daemon.once('exit', r));
  const edit = api(`/v1/sessions/${NAME}-b/queued/${second}/edit`, { text: 'the last word' });
  // The record of what was pulled back is there at once.
  const records = () => fs.readFileSync(path.join(tmp, 'cc.records'), 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l).operation);
  for (let i = 0; i < 800 && !['popAll', 'popOne', 'remove'].includes(records().at(-1)); i++) await wait(5);
  assert.notStrictEqual(records().at(-1), 'enqueue');
  daemon.kill('SIGTERM');
  await wait(20);
  const other = await api(`/v1/sessions/${NAME}-b/queued/${first}/delete`, {});
  assert.deepStrictEqual([(await edit).body.result, other.body.result], ['edited', 'busy']);
  await gone;
  const log = fs.readFileSync(path.join(tmp, 'cc.records'), 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l));
  assert.deepStrictEqual(log.filter((r) => r.operation === 'enqueue').slice(-3).map((r) => r.content), ['go on, once more', 'the last word', 'three, changed']);
  assert.strictEqual(log.at(-1).operation, 'enqueue');
});
