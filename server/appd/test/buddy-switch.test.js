'use strict';
// The buddy through a switch of accounts, inside a real daemon with two saved logins: the last look at
// the first one's plan was refused, and the second one has nothing left. Nobody knows that yet just after
// the switch, so the buddy says nothing by itself until the new account's own reading is in. Every login,
// endpoint and Claude Code here is a stand-in.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');

const { test, before, beforeEach, after } = require('node:test');
const assert = require('node:assert');
const { spawn, spawnSync } = require('node:child_process');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const S = require('../lib/buddy/state');

const TOKEN = 'buddy-switch-test-token-0123456789abcdef';
const HOUR = 3600_000;
const A = '11111111-1111-4111-8111-111111111111';
const B = '22222222-2222-4222-8222-222222222222';
let PORT = 25400 + (process.pid % 20);
let tmp;
let daemon;
let stub;
let fakeLog;
/** Whose looks at the plan are refused, as a login's are that the next Claude run has to renew. */
let refused = '';
/** While true, answers about the plan wait here until they are let go. */
let holding = false;
const held = [];

/** How long the daemon waits to hear who a login is, and whether it hears that at all. */
let whoMs = 0;
let nobodyKnows = false;
const SOCK = `huginn-buddy-switch-${process.pid}`;

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const json = async (p, method = 'GET', body) => {
  const r = await fetch(`http://127.0.0.1:${PORT}${p}`, { method, headers: { Authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' }, body: body && JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
};
const calls = () => (fs.existsSync(fakeLog) ? fs.readFileSync(fakeLog, 'utf8').trim().split('\n').length : 0);
const until = async (what, is) => { for (let i = 0; i < 100; i++) { if (await is()) return; await wait(100); } assert.fail(`never: ${what}`); };
const letGo = (who = 'AB') => { for (const h of held.splice(0)) { if (who.includes(h.who)) h.answer(); else held.push(h); } };
/** Has the plan looked at, and comes back while that is on its way: the answer about [who] waits to be let go. */
const lookAt = async (who) => {
  holding = true;
  let look;
  await until(`a look at ${who}`, () => { look = json('/v1/plan'); return held.some((h) => h.who === who); });
  return () => { letGo(who); return look; };
};
const goTo = async (slug) => assert.strictEqual((await json(`/v1/accounts/${slug}/activate`, 'POST')).status, 200);
const mood = async () => { const { buddy, ready } = (await json('/v1/buddy')).body; return [buddy.mood.pose, buddy.mood.energy, ready]; };
/** What a restart would go by until there is a reading of its own. It is written down beside the loop: soon after an answer, and before a stop. */
const kept = () => { try { return JSON.parse(fs.readFileSync(path.join(tmp, 'data', 'headroom.json'), 'utf8')).lastReading; } catch { return undefined; } };
/** A login's credentials; `turn` makes those of a later sign-in to the same account. */
const login = (who, turn = '') => ({ claudeAiOauth: { accessToken: `at-${who}${turn}`, refreshToken: `rt-${who}${turn}`, expiresAt: Date.now() + 8 * HOUR, refreshTokenExpiresAt: Date.now() + 480 * HOUR, scopes: ['user:profile', 'user:inference'], subscriptionType: 'max' } });
const credentials = () => path.join(tmp, 'claude', '.credentials.json');
const signIn = (who, turn) => { fs.writeFileSync(`${credentials()}.new`, JSON.stringify(login(who, turn)), { mode: 0o600 }); fs.renameSync(`${credentials()}.new`, credentials()); };
/** What `/v1/plan` says is used of the five hours, and why it says nothing. */
const used = ({ body }) => [body.limits.map((l) => l.percent), body.error];
/** Whose spent account holds new agents back, or null while nothing does. */
const holds = () => { try { return JSON.parse(fs.readFileSync(path.join(tmp, 'data', 'headroom', 'STOP'), 'utf8')).account; } catch { return null; } };
/** Has the next pass over the accounts made now: a setting that is saved brings one. */
let headsUpPct = 85;
const pass = () => json('/v1/headroom/settings', 'PATCH', { headsUpPct: headsUpPct = headsUpPct === 85 ? 84 : 85 });

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'buddy-switch-'));
  const put = (name, value, mode = 0o600) => fs.writeFileSync(path.join(tmp, name), typeof value === 'string' ? value : JSON.stringify(value), { mode });
  for (const d of ['claude', 'data', 'data/buddy', 'data/accounts', 'state', 'bin']) fs.mkdirSync(path.join(tmp, d), { recursive: true, mode: 0o700 });
  put('token', `${TOKEN}\n`);
  put('claude/.credentials.json', login('A'));
  const now = Math.floor(Date.now() / 1000);
  for (const [slug, who] of [[A, 'A'], [B, 'B']]) {
    put(`data/accounts/${slug}.json`, { slug, email: `${who.toLowerCase()}@example.test`, orgName: null, accountUuid: slug, taggedId: null, firstSeen: now, savedAt: now, lastPlan: null, refresh: null, oauthAccount: null, credentials: login(who) });
  }
  put('bin/claude', '#!/bin/sh\necho "{}"\n', 0o755);
  // It hatched three hours ago and has grown since: that it has something to say is certain. Where its person is it is two in the afternoon.
  const born = Date.now() - 3 * HOUR;
  const east = 14 - new Date().getUTCHours();
  let st = S.hatch(S.freshState({ now: born }), { client: 'desktop', now: born, tz: `Etc/GMT${east > 0 ? '-' : '+'}${Math.abs(east)}` }).state;
  st = S.markMoment(S.addLine(st, { text: 'Hello.', now: born }), 'hatched', '1');
  st = S.markMoment(S.writeLife(st, 60, born + 1000).state, 'low', 'told');
  put('data/buddy/state.json', st);
  fakeLog = path.join(tmp, 'fake-claude.log');
  put('fake-claude', [
    '#!/bin/sh',
    `echo asked >> '${fakeLog}'`,
    'cat > /dev/null',
    `printf '%s\\n' '{"type":"system","subtype":"init","tools":[],"mcp_servers":[],"slash_commands":[],"skills":[],"plugins":[],"apiKeySource":"none"}'`,
    `printf '%s\\n' '{"type":"result","subtype":"success","is_error":false,"result":"I grew.","usage":{"input_tokens":700,"output_tokens":12}}'`,
  ].join('\n'), 0o755);
  stub = http.createServer((req, res) => {
    req.resume();
    const who = /at-([AB])/.exec(req.headers.authorization || '');
    if (who && req.url.startsWith('/account') && nobodyKnows) { res.writeHead(503); res.end(); return; }
    if (who && req.url.startsWith('/account')) {
      setTimeout(() => { res.writeHead(200, { 'content-type': 'application/json' }); res.end(JSON.stringify({ account: { email_address: `${who[1].toLowerCase()}@example.test`, uuid: { A, B }[who[1]] } })); }, whoMs);
      return;
    }
    const plan = !!who && req.url.startsWith('/usage');
    const answer = () => {
      const no = !plan || who[1] === refused;
      res.writeHead(no ? 401 : 200, { 'content-type': 'application/json' });
      // The first has 15% left, too little for it to speak up; the second nothing.
      res.end(no ? '{}' : JSON.stringify({ limits: [{ kind: 'session', percent: who[1] === 'A' ? 85 : 100, resets_at: new Date(Date.now() + HOUR).toISOString() }] }));
    };
    if (plan && holding) held.push({ who: who[1], answer });
    else answer();
  });
  await new Promise((ok) => stub.listen(0, '127.0.0.1', ok));
  await start('1000');
});

/** Starts the daemon, whose buddy looks round every [tick] ms. */
async function start(tick) {
  const url = `http://127.0.0.1:${stub.address().port}`;
  PORT = await freePortInBlock(25400, PORT);
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
      // The hour is its person's here, and not that of the machine this runs on.
      TZ: 'UTC',
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: SOCK,
      HUGINN_APPD_USAGE_URL: `${url}/usage`,
      HUGINN_APPD_OAUTH_ACCOUNT_URL: `${url}/account`,
      HUGINN_APPD_OAUTH_TOKEN_URL: `${url}/token`,
      HUGINN_APPD_MODELS_API_URL: 'http://127.0.0.1:9/models',
      HUGINN_APPD_PLAN_TTL_MS: '500',
      HUGINN_BUDDY_CLAUDE: path.join(tmp, 'fake-claude'),
      HUGINN_BUDDY_TICK_MS: tick,
      HUGINN_API_KEY_FILE: '',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let said = '';
  daemon.stdout.on('data', (b) => { said += b; });
  daemon.stderr.on('data', (b) => { said += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await json('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => said, PORT);
}

after(async () => {
  if (daemon) await stopDaemon(daemon);
  if (stub) { stub.closeAllConnections(); stub.close(); }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

beforeEach(() => { holding = false; refused = ''; whoMs = 0; nobodyKnows = false; letGo(); });

test('just after a switch nobody knows what the new account has left, whatever the last look at the old one said', async () => {
  await until('it knows of the first one', async () => (await mood())[1] === 15);
  assert.deepStrictEqual(await mood(), ['tired', 15, true]);
  await until('that reading is kept', () => { const k = kept(); return k && k.limits[0].percent === 85 && Math.abs(Date.now() - k.readAt) < 60_000; });
  refused = 'A';
  await until('a look at it that is refused', async () => /not up to date/.test((await json('/v1/plan')).body.error || ''));
  assert.strictEqual(calls(), 0);

  holding = true;
  await goTo(B);
  await until('a restart that would not take the one for the other', () => kept() === null);
  await wait(2500);   // some ticks
  assert.strictEqual(calls(), 0, 'it says nothing by itself');
  assert.deepStrictEqual((await mood()).slice(1), [null, true], 'its person can still give it a treat');

  holding = false;
  letGo();
  await until('a reading of the second one', async () => { await json('/v1/plan'); return (await mood())[1] === 0; });
  assert.deepStrictEqual([await mood(), calls()], [['asleep', 0, false], 0]);
});

test('nor does it take an answer for the new account that was still on its way about the old one', async () => {
  refused = '';
  const second = await lookAt('B');
  await goTo(A);
  const whoAsked = second();
  await until('the first one asked instead', () => held.some((h) => h.who === 'A'));
  await wait(2500);   // some ticks
  assert.strictEqual((await mood())[1], null, 'the first one is not spent because the second is');
  holding = false;
  letGo();
  assert.deepStrictEqual(used(await whoAsked), [[85], null], 'whoever waited for the second one is told of the first');
  await until('the buddy knows too', async () => (await mood())[1] === 15);

  // A refusal of the old one is no look at the new one either: it would speak up on an account that has nothing left.
  const first = await lookAt('A');
  await goTo(B);
  refused = 'A';
  const askedAgain = first();
  await until('the second one asked instead', () => held.some((h) => h.who === 'B'));
  await wait(2500);
  assert.deepStrictEqual([(await mood())[1], calls()], [null, 0]);
  holding = false;
  letGo();
  assert.deepStrictEqual(used(await askedAgain), [[100], null]);
});

test('a look that begins while the daemon still asks who the new one is, is a look at the new one', async () => {
  // Credentials it has not asked about yet.
  const saved = path.join(tmp, 'data', 'accounts', `${A}.json`);
  fs.writeFileSync(saved, JSON.stringify({ ...JSON.parse(fs.readFileSync(saved, 'utf8')), credentials: login('A', '-new') }));
  whoMs = 1500;
  holding = true;
  let changed = false;
  const change = goTo(A).then(() => { changed = true; });
  await until('they are in place', () => fs.readFileSync(credentials(), 'utf8').includes('at-A-new'));
  const look = json('/v1/plan');
  await until('a look at the first one', () => held.some((h) => h.who === 'A'));
  assert.strictEqual(changed, false);
  await change;
  holding = false;
  letGo();
  assert.deepStrictEqual(used(await look), [[85], null]);
  await until('the buddy knows', async () => (await mood())[1] === 15);
});

test('new agents are held back all through a switch between two accounts that are nearly spent', async () => {
  await until('a hold for the first one', async () => { await pass(); return holds() === A; });
  holding = true;
  await wait(600);   // so old that the pass looks again
  // A pass that is asked for while the last one is busy is not kept for later.
  await until('a look at the first one', async () => { await pass(); return held.some((h) => h.who === 'A'); });
  await goTo(B);
  holding = false;
  letGo();
  const seen = new Set();
  // Read once each time round: it can become the other one's between two looks at it.
  for (let i = 0, on = holds(); i < 120 && on !== B; i++, on = holds()) { seen.add(on); await wait(25); }
  assert.deepStrictEqual([[...seen], holds()], [[A], B]);
});

test('a login a Claude run has renewed is still the same one while nobody can say whose it is', async () => {
  await goTo(A);
  await until('a hold for it, and its reading kept', async () => { await wait(600); await pass(); return holds() === A && (kept() || {}).of === A; });
  nobodyKnows = true;
  refused = 'A';
  signIn('A', '-renewed');
  await until('a pass that has seen the new token', async () => { await pass(); return fs.readdirSync(path.join(tmp, 'data', 'accounts')).filter((f) => f.endsWith('.json')).length === 3; });
  await wait(600);
  await pass();
  assert.deepStrictEqual(used(await json('/v1/plan')), [[85], 'not up to date: it is renewed the next time Claude runs']);
  assert.deepStrictEqual([holds(), (kept() || {}).of, (await mood())[1]], [A, A, 15]);
  // Its plan can be read again before anybody can say whose it is, and it has its name back when that is refused once more.
  refused = '';
  await until('a reading of a login without a name', async () => { await wait(600); await pass(); return /^[0-9a-f]{16}$/.test((kept() || {}).of); });
  refused = 'A';
  nobodyKnows = false;
  await until('a pass that knows who it is', async () => { await pass(); return (kept() || {}).of === A; });
  await wait(600);
  await pass();
  assert.deepStrictEqual(used(await json('/v1/plan')), [[85], 'not up to date: it is renewed the next time Claude runs']);
  assert.strictEqual(holds(), A);
  // A new token without a name, and it is another one after all.
  nobodyKnows = true;
  signIn('A', '-again');
  refused = '';
  await until('a reading of that', async () => { await wait(600); await pass(); return /^[0-9a-f]{16}$/.test((kept() || {}).of); });
  refused = 'B';
  nobodyKnows = false;
  signIn('B');
  await until('a pass that has seen who it is', async () => { await pass(); return (kept() || {}).of !== A; });
  refused = '';
  await until('the second one is live, under its own name', async () => { await wait(600); await pass(); return (kept() || {}).of === B; });
});

test('signed in to another account, in the app or at a terminal, or signed out: nothing the plan said before counts', async () => {
  const tmux = (...args) => spawnSync('tmux', ['-L', SOCK, '-f', '/dev/null', ...args], { env: { ...process.env, TMUX: '' } });
  assert.strictEqual(tmux('new-session', '-d', '-s', 'login', 'cat > /dev/null').status, 0);
  assert.strictEqual(tmux('new-session', '-d', '-s', 'other', 'cat > /dev/null').status, 0);
  await until('the second one is known to be spent', async () => { await json('/v1/plan'); return (await mood())[1] === 0; });
  refused = 'A';
  const answer = json('/v1/account/login/code', 'POST', { code: 'abcdefgh12345678' });
  await wait(1000);
  signIn('A', '-app');
  const { body } = await answer;
  assert.deepStrictEqual([body.done, body.email], [true, 'a@example.test']);
  await until('nothing of it kept', () => kept() === null);
  await until('the buddy knows nothing of it', async () => (await mood())[1] === null);
  assert.deepStrictEqual(used(await json('/v1/plan')), [[], 'not up to date: it is renewed the next time Claude runs']);

  refused = '';
  await until('the first one is known', async () => { await json('/v1/plan'); return (await mood())[1] === 15; });
  await until('and kept', async () => { await pass(); return (kept() || {}).of === A; });
  refused = 'B';
  signIn('B', '-terminal');
  await until('a pass that has seen who it is', async () => { await pass(); return kept() === null; });
  assert.deepStrictEqual(used(await json('/v1/plan')), [[], 'not up to date: it is renewed the next time Claude runs']);
  await until('nor does the buddy', async () => (await mood())[1] === null);

  refused = '';
  await until('the second one is known', async () => { await json('/v1/plan'); return (await mood())[1] === 0; });
  fs.rmSync(credentials());
  assert.strictEqual((await json('/v1/account/logout', 'POST', { confirm: 'logout' })).status, 200);
  await until('nothing of it kept', () => kept() === null);
  assert.deepStrictEqual(used(await json('/v1/plan')), [[], 'nobody is signed in to Claude on the server']);
});

test('the buddy knows of a switch at once, however seldom it looks round', async () => {
  await stopDaemon(daemon);
  signIn('B');
  await start('600000');
  await until('its first look at the plan tells it of the second one', async () => { await json('/v1/plan'); return (await mood())[1] === 0; });
  assert.deepStrictEqual((await mood())[0], 'asleep');
  holding = true;
  await goTo(A);
  await until('it does not go by the second one any more', async () => (await mood())[1] === null);
  holding = false;
  letGo();
  await until('it knows what the first one has left', async () => { await json('/v1/plan'); return (await mood())[1] === 15; });
});
