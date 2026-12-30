'use strict';
// A name is not a session. Somebody is asked "Kill session orchard?", it ends by itself meanwhile and another one of the same name begins: the
// yes was for the first. `?createdAt=` says which one was meant, and nothing is done to any other. And an Interrupt with `unlessAsking` presses
// nothing at a question that came up since: Esc says no to it.
//
// SAFETY: a scratch daemon on a free port, a private tmux socket, scratch HUGINN_APPD_* dirs, ccusage off. The panes run `cat`, no Claude Code.
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./retry-fetch');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { stopDaemon } = require('./stop-daemon');

const PFX = `meant_${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
let tmp, token, daemon, port;
let said = '';

const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim();
const idOf = (name) => { try { return sh(['display-message', '-p', '-t', `=${name}:`, '#{session_id}']) || null; } catch { return null; } };
const bornOf = (name) => Number(sh(['display-message', '-p', '-t', `=${name}:`, '#{session_created}']));
const stateOf = (name) => path.join(tmp, 'state', name);
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });

/** A session with a pane that shows what is typed into it. */
function begins(name, state = 'running') {
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', 'cat -v']);
  fs.writeFileSync(stateOf(name), JSON.stringify({ state, sessionId: crypto.randomUUID(), cwd: tmp, ts: Math.floor(Date.now() / 1000) + 1 }));
  return bornOf(name);
}
async function api(method, pathname, body) {
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    method, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, ...(body && { body: JSON.stringify(body) }),
  });
  return { status: res.status, body: await res.json().catch(() => null) };
}
const all = (name) => [
  ['DELETE', `/v1/sessions/${name}`], ['POST', `/v1/sessions/${name}/keys`, { keys: ['Escape'] }], ['POST', `/v1/sessions/${name}/compact`, {}],
  ['POST', `/v1/sessions/${name}/soft-end`, {}], ['POST', `/v1/sessions/${name}/archive`, { mode: 'now' }], ['POST', `/v1/sessions/${name}/restart`, {}],
  ['POST', `/v1/sessions/${name}/rename`, { name: `${name}_two` }], ['POST', `/v1/sessions/${name}/fast`, { on: true }],
];

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-meant-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude/projects']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  sh(['new-session', '-d', '-s', `${PFX}_stays`, 'cat']);
  port = await freePortInBlock(27940, 27940 + (process.pid % 20));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_TELEGRAM_SCRIPT: '',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  await ownDaemon(daemon, () => said, port);
});

after(async () => {
  if (daemon) await stopDaemon(daemon);
  try { sh(['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('nothing is done to another session that has the name now', async () => {
  const name = `${PFX}_orchard`;
  const born = begins(name);
  const was = [idOf(name), fs.readFileSync(stateOf(name), 'utf8')];
  for (const [method, route, body] of all(name)) {
    const r = await api(method, `${route}?createdAt=${born - 60}`, body);
    assert.deepStrictEqual([r.status, r.body && r.body.reason], [409, 'replaced'], `${method} ${route}: ${JSON.stringify(r)}`);
    assert.match(r.body.error, new RegExp(`'${name}' has ended`));
  }
  await wait(300);
  assert.deepStrictEqual([idOf(name), fs.readFileSync(stateOf(name), 'utf8')], was, 'it is there as it was');
  assert.strictEqual(sh(['capture-pane', '-p', '-t', `=${name}:`]).trim(), '', 'and nothing was typed into it');
});

test('the one that was meant is reached, and so is any without the time, as before', async () => {
  const name = `${PFX}_pears`;
  const born = begins(name);
  assert.strictEqual((await api('GET', '/v1/sessions')).body.sessions.find((s) => s.name === name).createdAt, born, 'it is what the row says');
  assert.strictEqual((await api('POST', `/v1/sessions/${name}/keys?createdAt=${born}`, { keys: ['Escape'] })).status, 200);
  const to = await api('POST', `/v1/sessions/${name}/rename?createdAt=${born}`, { name: `${name}_two` });
  assert.deepStrictEqual([to.status, to.body.name], [200, `${name}_two`]);
  assert.strictEqual((await api('DELETE', `/v1/sessions/${name}_two?createdAt=${born}`)).status, 200);
  assert.strictEqual(idOf(`${name}_two`), null);
  assert.ok(!fs.existsSync(stateOf(`${name}_two`)), 'and what was kept of it is gone, too');
  assert.strictEqual((await api('DELETE', `/v1/sessions/${name}_two?createdAt=${born}`)).status, 404);
  begins(name);
  assert.strictEqual((await api('DELETE', `/v1/sessions/${name}`)).status, 200);
});

test('a time that is none is refused, and a question asks for none', async () => {
  const name = `${PFX}_odd`;
  const born = begins(name);
  for (const bad of ['', '0', '-5', '1.5', 'yesterday', '1e400']) assert.strictEqual((await api('DELETE', `/v1/sessions/${name}?createdAt=${bad}`)).status, 400, bad);
  assert.ok(idOf(name));
  assert.strictEqual((await api('GET', `/v1/sessions/${name}/typing?createdAt=${born - 60}`)).status, 200);
  assert.strictEqual((await api('DELETE', `/v1/sessions/..%2Fx?createdAt=${born}`)).status, 404);
});

test('sessions that end and begin again under one name while they are ended: only those that were meant', async () => {
  const name = `${PFX}_again`;
  let born = begins(name);
  for (let i = 0; i < 4; i++) {
    const id = idOf(name);
    const kills = [api('DELETE', `/v1/sessions/${name}?createdAt=${born}`), api('DELETE', `/v1/sessions/${name}?createdAt=${born}`)];
    if (i % 2) { try { sh(['kill-session', '-t', id]); } catch { /* one of those was first */ } }
    const codes = (await Promise.all(kills)).map((r) => r.status);
    assert.ok(codes.every((c) => c === 200 || c === 404), `${codes}`);
    assert.notStrictEqual(idOf(name), id);
    while (Math.floor(Date.now() / 1000) <= born) await wait(50);
    const next = begins(name);
    const other = idOf(name);
    assert.strictEqual((await api('DELETE', `/v1/sessions/${name}?createdAt=${born}`)).status, 409);
    assert.strictEqual(idOf(name), other);
    assert.ok(fs.existsSync(stateOf(name)), 'what is kept of the new one stays');
    born = next;
  }
});

test('an Interrupt by somebody who sees no question presses nothing at one', async () => {
  const name = `${PFX}_asks`;
  begins(name, 'attention');
  const no = await api('POST', `/v1/sessions/${name}/keys`, { keys: ['Escape'], unlessAsking: true });
  assert.deepStrictEqual([no.status, no.body.reason], [409, 'asking'], JSON.stringify(no));
  assert.strictEqual(sh(['capture-pane', '-p', '-t', `=${name}:`]).trim(), '');
  // Whoever sees it presses it as before, and so does an older app.
  assert.strictEqual((await api('POST', `/v1/sessions/${name}/keys`, { keys: ['Escape'] })).status, 200);
  const runs = `${PFX}_runs`;
  begins(runs);
  assert.strictEqual((await api('POST', `/v1/sessions/${runs}/keys`, { keys: ['Escape'], unlessAsking: true })).status, 200);
  await wait(200);
  assert.match(sh(['capture-pane', '-p', '-t', `=${runs}:`]), /\^\[/);
  // The state says nothing of a dialog; the screen does.
  sh(['send-keys', '-t', `=${runs}:`, 'C-u']);
  const asks = `${PFX}_dialog`;
  const dialog = ['Do you want to proceed?', '❯ 1. Yes', '  2. No, and tell Claude what to do differently (esc)', '', 'Esc to cancel'].join('\n');
  fs.writeFileSync(path.join(tmp, 'dialog.txt'), dialog);
  sh(['new-session', '-d', '-s', asks, '-c', tmp, '-x', '80', '-y', '24', `cat ${path.join(tmp, 'dialog.txt')}; sleep 60`]);
  fs.writeFileSync(stateOf(asks), JSON.stringify({ state: 'running', sessionId: crypto.randomUUID(), cwd: tmp, ts: Math.floor(Date.now() / 1000) + 1 }));
  await wait(300);
  const seen = await api('POST', `/v1/sessions/${asks}/keys`, { keys: ['Escape'], unlessAsking: true });
  assert.deepStrictEqual([seen.status, seen.body.reason], [409, 'asking'], sh(['capture-pane', '-p', '-t', `=${asks}:`]));
});

test('a role that was given again: its member is another session, and is not asked to wrap up for the one before', async () => {
  const name = `${PFX}_site-pears`;
  const born = begins(name);
  const id = crypto.randomUUID();
  const now = Math.floor(Date.now() / 1000);
  const of = (role, n) => ({ role, name: n, claudeName: `site/${role}`, sessionId: crypto.randomUUID(), cwd: tmp, spawnedAt: now, endedAt: null });
  const file = path.join(tmp, 'data', 'projects', `${id}.json`);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, JSON.stringify({
    id, name: 'Site', slug: 'site', kind: 'infra', status: 'active', brief: 'a record', cwd: tmp, lead: of('lead', `${PFX}_site-lead`), members: [of('pears', name)],
    manifest: { tag: 'seeded', rev: 1, receivedAt: now, type: 'cluster', scope: '', summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1 },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  }));
  const at = `/v1/projects/${id}/members/pears`;
  for (const [method, q, body] of [['DELETE', 'end=1&', {}], ['DELETE', '', {}], ['PATCH', '', { description: 'Water them' }], ['PATCH', '', { label: 'Pears' }]]) {
    const r = await api(method, `${at}?${q}createdAt=${born - 60}`, body);
    assert.deepStrictEqual([r.status, r.body.reason], [409, 'replaced'], `${method} ${q} ${JSON.stringify(r)}`);
  }
  const kept = JSON.parse(fs.readFileSync(file, 'utf8')).members;
  assert.deepStrictEqual(kept.map((x) => [x.role, x.endedAt, x.label ?? null]), [['pears', null, null]]);
  const r = await api('PATCH', `${at}?createdAt=${born}`, { label: 'Pears' });
  assert.deepStrictEqual([r.status, r.body.member && r.body.member.label], [200, 'Pears'], JSON.stringify(r));
});
