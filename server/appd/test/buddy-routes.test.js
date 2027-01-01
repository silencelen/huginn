'use strict';
// The buddy inside a real daemon: its routes behind the token, the watch digest
// untouched until it hatches and carrying its field after, and its words coming
// from the Claude Code command the daemon was given (here a stand-in that prints
// a sealed run's stream, so no model is ever reached). HUGINN_BUDDY=0 is off.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');

let PORT = 25200 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');

const TOKEN = 'buddy-routes-test-token-0123456789abcdef';   // the daemon refuses a token under 32 characters
let tmp;
let daemon;
let fake;
let fakeLog;
let lane;   // stands in for the API lane's own address, and for the plan's usage endpoint
const usageAsked = [];
const PROJECT = '0f9d7f34-52a1-4c7b-8a0e-3f1f5a2f6b10';
/** What was asked about towns and their weather. */
const townAsked = [];

const api = (p, { method = 'GET', body, headers = {} } = {}) => fetch(BASE + p, {
  method,
  headers: { Authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json', ...headers },
  body: body === undefined ? undefined : JSON.stringify(body),
});
const json = async (p, o) => { const r = await api(p, o); return { status: r.status, body: await r.json() }; };
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'buddy-routes-'));
  for (const d of ['claude', 'data', 'state']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  fs.writeFileSync(path.join(tmp, 'token'), `${TOKEN}\n`, { mode: 0o600 });
  // A project of theirs, whose one member has done its part.
  fs.mkdirSync(path.join(tmp, 'data', 'projects'));
  fs.writeFileSync(path.join(tmp, 'data', 'projects', `${PROJECT}.json`), JSON.stringify({
    id: PROJECT, name: 'A shed', slug: 'shed', kind: 'software', status: 'paused', brief: 'a shed', cwd: tmp, lead: null, members: [], manifest: null, endedReason: null, endedAt: null, createdAt: 1_700_000_000, updatedAt: 1_700_000_000, rev: 5,
    formerMembers: [{ role: 'roof', name: 'shed-roof', claudeName: 'shed/roof', sessionId: '6a4e6f0e-6c1d-4f0b-9a50-0d6d1c1b7a11', cwd: tmp, model: 'sonnet', effort: 'low', mode: null, firstPrompt: 'the roof', spawnedAt: 1_700_000_000, endedAt: 1_700_000_100, droppedAt: 1_700_000_100, reason: 'gone' }],
  }));
  // A plan's login, or it would not speak. Nothing it says is worth anything, and nobody is there to be told it.
  fs.writeFileSync(path.join(tmp, 'claude', '.credentials.json'), JSON.stringify({ claudeAiOauth: { accessToken: 'at-stand-in', refreshToken: 'rt-stand-in', expiresAt: Date.now() + 3600_000 } }), { mode: 0o600 });
  // The stand-in for Claude Code: notes its argv, cwd and the env names it was given, and
  // answers as a sealed run would.
  fakeLog = path.join(tmp, 'fake-claude.log');
  fake = path.join(tmp, 'fake-claude');
  fs.writeFileSync(fake, [
    '#!/bin/sh',
    `printf '%s\\n' "AT $(date +%s%3N)" "ARGS $*" "CWD $(pwd)" "ENV $(env | cut -d= -f1 | sort | tr '\\n' ' ')" >> '${fakeLog}'`,
    'cat > /dev/null',
    `while [ -e '${path.join(tmp, 'hold')}' ]; do sleep 0.1; done`,
    `printf '%s\\n' '{"type":"system","subtype":"init","tools":[],"mcp_servers":[],"slash_commands":[],"skills":[],"plugins":[],"apiKeySource":"none"}'`,
    `printf '%s\\n' '{"type":"result","subtype":"success","is_error":false,"result":"A quiet hello.","usage":{"input_tokens":700,"output_tokens":12}}'`,
  ].join('\n'), { mode: 0o755 });

  fs.writeFileSync(path.join(tmp, 'key'), 'sk-stand-in\n', { mode: 0o600 });
  lane = http.createServer((req, res) => {
    if (req.url === '/usage') { usageAsked.push(Date.now()); res.writeHead(500); res.end(); return; }
    if (req.url.startsWith('/town')) {
      townAsked.push(req.url);
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify(req.url.startsWith('/towns') ? { results: [{ name: 'Oslo', latitude: 59.91273, longitude: 10.74609, timezone: 'Europe/Oslo', country: 'Norway', admin1: 'Oslo' }] } : { current: { weather_code: 73, cloud_cover: 100, wind_speed_10m: 5, snow_depth: 0.2 } }));
      return;
    }
    let asked = '';
    req.on('data', (b) => { asked += b; });
    req.on('end', () => {
      const { model } = JSON.parse(asked);
      const line = model.includes('haiku');
      const text = line ? 'A quiet hello.' : JSON.stringify({ kind: 'text', title: 'Puddles', body: 'One puddle, then two.' });
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ model, stop_reason: 'end_turn', usage: { input_tokens: 1500, output_tokens: line ? 12 : 14000 }, content: [{ type: 'text', text }] }));
    });
  });
  await new Promise((ok) => lane.listen(0, '127.0.0.1', ok));
  await start();
});

/** A time zone in which it is noon now. Its buddy would sleep by night, and be glad while there are fireworks, whatever else there is. */
const noon = () => { const ahead = 12 - new Date().getUTCHours(); return `Etc/GMT${ahead ? `${ahead > 0 ? '-' : '+'}${Math.abs(ahead)}` : ''}`; };

const launch = () => spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
  env: {
    ...process.env,
    TZ: noon(),
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: path.join(tmp, 'data'),
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_TMUX_SOCKET: path.join(tmp, 'tmux.sock'),
    HUGINN_APPD_USAGE_URL: `http://127.0.0.1:${lane.address().port}/usage`,
    HUGINN_APPD_OAUTH_ACCOUNT_URL: 'http://127.0.0.1:9/account',
    HUGINN_APPD_OAUTH_TOKEN_URL: 'http://127.0.0.1:9/token',
    HUGINN_APPD_MODELS_API_URL: 'http://127.0.0.1:9/models',
    HUGINN_BUDDY_CLAUDE: fake,
    HUGINN_BUDDY_TOWNS_URL: `http://127.0.0.1:${lane.address().port}/towns`,
    HUGINN_BUDDY_WEATHER_URL: `http://127.0.0.1:${lane.address().port}/town-weather`,
    HUGINN_BUDDY_TICK_MS: '1000',
    HUGINN_API_KEY_FILE: path.join(tmp, 'key'),
    HUGINN_API_KEY_VAR: '',
    HUGINN_API_BASE: `http://127.0.0.1:${lane.address().port}`,
    HUGINN_API_MONTHLY_USD: '1',
  },
  stdio: ['ignore', 'pipe', 'pipe'],
});

async function start() {
  PORT = await freePortInBlock(25200, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = launch();
  let said = '';
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => said, PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/buddy');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd (an earlier run's?): ss -ltnp | grep ${PORT}`);
}

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (lane) { lane.closeAllConnections(); lane.close(); }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('the buddy routes need the token like every other route', async () => {
  const r = await fetch(`${BASE}/v1/buddy`);
  assert.strictEqual(r.status, 401);
  const g = await fetch(`${BASE}/v1/garden`);
  assert.strictEqual(g.status, 401);
});

test('before the hatch the watch digest carries no buddy; after it, a line arrives in it', async () => {
  const w0 = await json('/v1/watch');
  assert.strictEqual(w0.status, 200);
  assert.ok(!('buddy' in w0.body), 'no buddy field before one hatches');
  const v0 = await json('/v1/buddy');
  assert.deepStrictEqual([v0.body.hatched, v0.body.canHatch], [false, true]);
  const egg = await json('/v1/buddy/sheet?of=egg');
  assert.deepStrictEqual([egg.status, egg.body.key, egg.body.size], [200, v0.body.sheets.egg, 32]);
  const came = await json('/v1/buddy/came', { method: 'POST' });
  assert.deepStrictEqual([v0.body.comes, came.status, came.body.comes, 'buddy' in (await json('/v1/watch')).body], [{ seq: 1 }, 200, null, false], 'nor for the raven that brings its egg');

  const h = await json('/v1/buddy/hatch', { method: 'POST', body: { client: 'desktop' } });
  assert.strictEqual(h.status, 200);
  const name = h.body.buddy.name;
  assert.ok(name);

  let field = null;
  for (let i = 0; i < 300 && !(field && field.line); i++) {
    await wait(100);
    field = (await json('/v1/watch')).body.buddy || null;
  }
  assert.ok(field && field.line, 'its first words reach the watch digest');
  assert.deepStrictEqual([field.name, field.line.text, field.generation], [name, 'A quiet hello.', 1]);
  const sheet = await json('/v1/buddy/sheet');
  assert.strictEqual(sheet.status, 200);
  assert.match(field.sheet, /^[0-9a-f]{16}$/);
  assert.ok(sheet.body.frames.length > 5 && sheet.body.clips.now.length > 1);

  const calls = fs.readFileSync(fakeLog, 'utf8');
  // Until the plan has answered, with a refusal here, nobody knows what room its account has.
  assert.ok(usageAsked.length && Number(/AT (\d+)/.exec(calls)[1]) >= usageAsked[0], 'not before the plan was asked');
  assert.match(calls, /ARGS -p --model haiku --effort low --system-prompt-file /);
  assert.match(calls, /--strict-mcp-config --tools {2}--disable-slash-commands --no-session-persistence --max-turns 1/);
  assert.match(calls, / --include-hook-events( |$)/m);
  const env = /ENV (.*)/.exec(calls)[1].trim().split(/\s+/);
  assert.ok(!env.some((n) => /^HUGINN_|^ANTHROPIC_|_KEY$|_TOKEN$/.test(n)), `the call inherited ${env.join(' ')}`);
  const cwd = /CWD (.*)/.exec(calls)[1];
  assert.ok(cwd.startsWith(path.join(tmp, 'data', 'buddy', 'calls')), cwd);
  assert.strictEqual(fs.existsSync(cwd), false, 'the call folder is gone');
});

test('touch, settings and the garden answer through the daemon', async () => {
  const pet = await json('/v1/buddy/pet', { method: 'POST' });
  assert.strictEqual(pet.status, 200);
  const s = await json('/v1/buddy/settings', { method: 'POST', body: { tz: 'Europe/London' } });
  assert.strictEqual(s.body.settings.tz, 'Europe/London');
  const bad = await json('/v1/buddy/settings', { method: 'POST', body: { route: 'cloud' } });
  assert.strictEqual(bad.status, 400);
  const g = await json('/v1/garden');
  assert.strictEqual(g.status, 200);
  assert.strictEqual(g.body.family.length, 1);
  assert.deepStrictEqual(Object.keys(g.body.buildings).sort(), ['art-museum', 'library', 'music-hall', 'travel-museum']);
  assert.strictEqual((await json('/v1/buddy/nonsense', { method: 'POST' })).status, 404);
  const text = JSON.stringify([pet.body, s.body, g.body]);
  assert.ok(!/"seed"|"learned"|"personality"|Where I live/.test(text), 'nothing of the soul reaches a client');
});

test('a project that its person puts away is over, and that is something to light a rocket for', async () => {
  const kept = path.join(tmp, 'data', 'projects', `${PROJECT}.json`);
  assert.ok(JSON.parse(fs.readFileSync(kept, 'utf8')).status === 'paused');
  assert.strictEqual((await json('/v1/garden')).body.rockets, null);
  await wait(1_100);   // a project is dated to the second, and the buddy has hatched in this one
  const { status, body } = await json(`/v1/projects/${PROJECT}`, { method: 'PATCH', body: { rev: 5, status: 'archived' } });
  assert.deepStrictEqual([status, body.status], [200, 'archived']);
  assert.ok(Math.abs(body.archivedAt - Date.now() / 1000) < 60, `${body.archivedAt}`);
  let g = null;
  for (let i = 0; i < 100 && !(g && g.rockets); i++) { g = (await json('/v1/garden')).body; await wait(100); }
  assert.deepStrictEqual([g.rockets.why, g.rockets.day, g.days.at(-1).projects], ['project', g.days.at(-1).day, 1]);
});

test('on the API lane a person is told what is left of the month as it is just then', async () => {
  const feast = 'This feast is paid from the API lane: $0.00 of $1.00 used this month.';
  assert.strictEqual((await json('/v1/buddy/settings', { method: 'POST', body: { route: 'api' } })).body.warnings.feast, feast);
  const treat = (body) => json('/v1/buddy/treat', { method: 'POST', body: { size: 'feast', ...body } });
  let given = await treat({ confirm: true });
  for (let i = 0; i < 50 && /busy/.test(given.body.error); i++) { await wait(100); given = await treat({ confirm: true }); }
  assert.strictEqual(given.status, 202, JSON.stringify(given.body));
  let v = null;
  for (let i = 0; i < 100 && !(v && v.treat && v.treat.state !== 'cooking' && !v.speaking); i++) { await wait(50); v = (await json('/v1/buddy')).body; }
  assert.strictEqual(v.treat.state, 'done');
  const less = 'This feast could cost more than the API lane has left: $0.29 of $1.00 used this month.';
  assert.strictEqual(v.warnings.feast, less);
  assert.deepStrictEqual(await treat({ confirm: true }), { status: 409, body: { error: less } });
});

test('a town is found by its name and set, and what it is like there comes with the buddy', async () => {
  assert.deepStrictEqual(townAsked, [], 'nobody had set one');
  assert.strictEqual((await fetch(`${BASE}/v1/buddy/places?name=oslo`)).status, 401);
  const found = await json('/v1/buddy/places?name=oslo');
  const [place] = found.body.places;
  assert.deepStrictEqual([found.status, place], [200, { name: 'Oslo', area: 'Oslo', country: 'Norway', north: 59.91, east: 10.75, tz: 'Europe/Oslo' }]);
  const set = await json('/v1/buddy/settings', { method: 'POST', body: { place } });
  assert.deepStrictEqual([set.status, set.body.settings.zone, set.body.town.credit.length, found.body.credit.length], [200, 'Europe/Oslo', 3, 2]);
  let town = null;
  for (let i = 0; i < 100 && !(town && town.weather); i++) { ({ town } = (await json('/v1/buddy')).body); await wait(50); }
  assert.deepStrictEqual(town.weather, { falls: 'snow', much: 1, thunder: false, fog: false, clouds: 3, wind: 0, lies: true });
  assert.deepStrictEqual(townAsked, ['/towns?name=oslo&count=20&language=en&format=json', '/town-weather?latitude=59.9&longitude=10.8&current=weather_code%2Ccloud_cover%2Cwind_speed_10m%2Csnow_depth%2Ctemperature_2m&minutely_15=rain%2Cshowers&past_minutely_15=4&forecast_minutely_15=1']);
  assert.strictEqual((await json('/v1/buddy/settings', { method: 'POST', body: { place: null } })).body.town, null);
});

test('its state is on disk under the data folder, owner-only', async () => {
  const file = path.join(tmp, 'data', 'buddy', 'state.json');
  let st = null;
  for (let i = 0; i < 50 && !(st && st.hatch); i++) {
    try { st = JSON.parse(fs.readFileSync(file, 'utf8')); } catch { /* being written */ }
    if (!(st && st.hatch)) await wait(100);
  }
  assert.ok(st && st.hatch, 'the hatched state was saved');
  assert.strictEqual(fs.statSync(file).mode & 0o777, 0o600);
  assert.strictEqual(fs.statSync(path.join(tmp, 'data', 'buddy')).mode & 0o777, 0o700);
});

test('a second daemon started by mistake ends at the port, and leaves the call that is out alone', async () => {
  await json('/v1/buddy/settings', { method: 'POST', body: { route: 'plan' } });
  const hold = path.join(tmp, 'hold');
  fs.writeFileSync(hold, '');
  const calls = path.join(tmp, 'data', 'buddy', 'calls');
  let second;
  try {
    for (let i = 0; i < 100 && !fs.readdirSync(calls).length; i++) {
      await json('/v1/buddy/poke', { method: 'POST' });
      await wait(100);
    }
    const [folder] = fs.readdirSync(calls);
    assert.ok(folder, 'a call is out');
    second = launch();
    const code = await new Promise((ok) => { second.on('exit', ok); });
    assert.notStrictEqual(code, 0);
    assert.deepStrictEqual(fs.readdirSync(calls), [folder]);
  } finally {
    fs.rmSync(hold, { force: true });
    if (second && second.exitCode === null) await stopDaemon(second);
  }
  for (let i = 0; i < 100 && fs.readdirSync(calls).length; i++) await wait(100);
  assert.deepStrictEqual(fs.readdirSync(calls), [], 'and it ends as it should');
});

test('from the first moment after a restart it knows of a spent account, by what the daemon kept', async () => {
  await stopDaemon(daemon);
  const kept = path.join(tmp, 'data', 'headroom.json');
  const st = JSON.parse(fs.readFileSync(kept, 'utf8'));
  const window = (kind, percent) => ({ kind, percent, resetsAt: new Date(Date.now() + 3600_000).toISOString(), severity: 'normal', label: '' });
  const readAt = Date.now() - 5 * 60_000;
  const [login] = fs.readdirSync(path.join(tmp, 'data', 'accounts')).map((f) => path.basename(f, '.json'));
  st.lastReading = { of: login, limits: [window('session', 100), null, window('weekly_all', 20)], readAt };
  // As a look leaves it that brought no reading.
  st.accounts = { 'some-login': { email: null, readAt: Date.now(), live: true, windows: { session: null, weekly_all: null, weekly_fable: null }, red: {} } };
  fs.writeFileSync(kept, JSON.stringify(st));
  const asked = usageAsked.length;
  const calls = fs.readFileSync(fakeLog, 'utf8');
  await start();
  const seen = async () => { const { mood } = (await json('/v1/buddy')).body.buddy; return [mood.pose, mood.energy, (await json('/v1/watch')).body.buddy.pose]; };
  assert.deepStrictEqual(await seen(), ['asleep', 0, 'asleep']);
  // Nor does it forget that because the first reading of this run is refused: some ticks later it is the same.
  for (let i = 0; i < 300 && usageAsked.length === asked; i++) await wait(100);
  assert.ok(usageAsked.length > asked, 'the daemon has asked for a reading of its own');
  await wait(2500);
  assert.deepStrictEqual(await seen(), ['asleep', 0, 'asleep']);
  // Nor after one more restart, and it is still known how old that reading is.
  assert.strictEqual(JSON.parse(fs.readFileSync(kept, 'utf8')).lastReading.readAt, readAt);
  await stopDaemon(daemon);
  await start();
  assert.deepStrictEqual(await seen(), ['asleep', 0, 'asleep']);
  assert.strictEqual(fs.readFileSync(fakeLog, 'utf8'), calls, 'and nothing was asked of Claude Code');

  // Somebody signed in to another account while the daemon was down: that reading says nothing of it.
  await stopDaemon(daemon);
  fs.writeFileSync(path.join(tmp, 'claude', '.credentials.json'), JSON.stringify({ claudeAiOauth: { accessToken: 'at-another', refreshToken: 'rt-another', expiresAt: Date.now() + 3600_000 } }), { mode: 0o600 });
  await start();
  assert.strictEqual((await seen())[1], null);
});
