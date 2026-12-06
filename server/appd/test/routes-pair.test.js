'use strict';
// `POST /v1/pair/code` and `POST /v1/pair/redeem` — QR pairing (docs/dev/protocol-tls.md,
// "Pairing a phone").
//
// THE EXPOSURE. Redeem is the second route answered WITHOUT a token, and what it
// answers with is the token. This file attacks it against throwaway daemons:
// a code works once, every wrong answer is the same 404, plain HTTP never gets a
// token, guesses are rate-limited without burning a live code, the mint route
// stays behind the token and refuses anything but https origins, neither the
// code nor the token reaches the log, and the owner hears about each pairing
// exactly once.
//
// SAFETY: scratch data dirs, private tmux sockets, throwaway tokens, a relay
// stand-in that writes to a file in the scratch dir. No session is created.
require('./no-owner-contact'); // before any daemon is spawned
const { test, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const http = require('node:http');
const https = require('node:https');
const path = require('node:path');
const crypto = require('node:crypto');

const pair = require('../lib/paircodes');

const daemons = [];
after(async () => {
  for (const d of daemons) {
    if (d.proc.exitCode === null) {
      await new Promise((resolve) => {
        const hard = setTimeout(() => { try { d.proc.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
        const giveUp = setTimeout(resolve, 10_000);
        d.proc.once('exit', () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); });
        try { d.proc.kill('SIGTERM'); } catch { resolve(); }
      });
    }
    fs.rmSync(d.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
  }
});
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

/** A port the kernel just handed out (see routes-tls.test.js for why not a computed one). */
function freePort() {
  return new Promise((resolve, reject) => {
    const srv = require('node:net').createServer();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)); });
  });
}

async function startDaemon() {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pair-'));
  for (const d of ['state', 'data', 'claude']) fs.mkdirSync(path.join(tmp, d));
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  // The alert relay stand-in: every message it is handed becomes one line here.
  const relayOut = path.join(tmp, 'relay.out');
  const relay = path.join(tmp, 'relay.sh');
  fs.writeFileSync(relay, `printf '%s\\n' "$2" | tr '\\n' ' ' >> '${relayOut}'; printf '\\n' >> '${relayOut}'\n`, { mode: 0o700 });
  const port = await freePort();
  const proc = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_TMUX_SOCKET: `huginn-test-pair-${process.pid}-${port}`,
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TELEGRAM_SCRIPT: relay,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let out = '';
  const watchers = new Set();
  const onData = (c) => { out += c; for (const w of [...watchers]) w(); };
  proc.stdout.on('data', onData);
  proc.stderr.on('data', onData);
  // Resolves when every pattern has appeared in the daemon's output (a pipe the
  // test drains: the lines arrive as events, later than the effects they log).
  const waitLog = (patterns, ms = 20_000) => new Promise((resolve, reject) => {
    const res = [].concat(patterns);
    const done = () => res.every((re) => re.test(out));
    if (done()) { resolve(out); return; }
    const check = () => { if (done()) { clearTimeout(t); watchers.delete(check); resolve(out); } };
    const t = setTimeout(() => { watchers.delete(check); reject(new Error(`log never showed ${res.filter((re) => !re.test(out))}: ${out}`)); }, ms);
    watchers.add(check);
  });
  const d = { proc, tmp, token, port, relayOut, log: () => out, waitLog };
  daemons.push(d);
  for (let i = 0; i < 300; i++) {
    if (proc.exitCode !== null) throw new Error(`daemon exited: ${out}`);
    try {
      const r = await call(d, { method: 'GET', path: '/v1/ping' });
      if (r.status === 200) break;
      if (r.status === 401) throw new Error(`port ${port} is held by another huginn-appd`);
    } catch (e) { if (/held by another/.test(e.message)) throw e; }
    await wait(100);
  }
  d.fp = new crypto.X509Certificate(fs.readFileSync(path.join(tmp, 'data', 'tls', 'cert.pem')))
    .fingerprint256.replace(/:/g, '').toLowerCase();
  return d;
}

/**
 * One request on a fresh connection. `from` picks the client's source address
 * inside 127/8 — the limiter is per address, and Linux routes the whole block
 * over loopback, so each test can be "a different phone".
 */
function call(d, { method = 'POST', path: p, body, auth = true, secure = true, from = '127.0.0.1', raw }) {
  const mod = secure ? https : http;
  const payload = raw !== undefined ? raw : (body === undefined ? '' : JSON.stringify(body));
  return new Promise((resolve, reject) => {
    // Pin the daemon's own certificate (the PEM it wrote to its data dir) instead of
    // switching validation off: it is the only CA, and the handshake must present
    // exactly that certificate. The certificate carries no 127.0.0.1 name, so the
    // hostname check is replaced by a fingerprint comparison.
    let tlsOpts = {};
    if (secure) {
      let pem;
      try { pem = fs.readFileSync(path.join(d.tmp, 'data', 'tls', 'cert.pem')); } catch (e) { reject(e); return; }
      const want = new crypto.X509Certificate(pem).fingerprint256;
      tlsOpts = {
        ca: pem,
        checkServerIdentity: (_host, peer) => (peer.fingerprint256 === want
          ? undefined : new Error('daemon presented a certificate other than its own')),
      };
    }
    const r = mod.request({
      host: '127.0.0.1', port: d.port, path: p, method, agent: false, ...tlsOpts,
      localAddress: from,
      headers: {
        ...(auth ? { authorization: `Bearer ${d.token}` } : {}),
        ...(payload ? { 'content-type': 'application/json', 'content-length': Buffer.byteLength(payload) } : {}),
      },
    }, (res) => {
      let b = ''; res.on('data', (c) => { b += c; });
      res.on('end', () => {
        let json = null; try { json = JSON.parse(b); } catch { /* none */ }
        resolve({ status: res.statusCode, body: json, text: b });
      });
    });
    r.on('error', reject);
    r.setTimeout(10_000, () => r.destroy(new Error('timeout')));
    r.end(payload || undefined);
  });
}
const mint = (d, body = { routes: ['https://192.0.2.10:8787'] }, opts = {}) =>
  call(d, { path: '/v1/pair/code', body, ...opts });
const redeem = (d, code, opts = {}) =>
  call(d, { path: '/v1/pair/redeem', body: { code }, auth: false, ...opts });
const relayLines = (d) => (fs.existsSync(d.relayOut)
  ? fs.readFileSync(d.relayOut, 'utf8').split('\n').filter(Boolean) : []);
// Returns the moment the count is reached, so a long bound costs nothing when the box is quiet; the
// notice is a spawned script, which a loaded box can hold for many seconds.
async function relayCount(d, atLeast, ms = 30_000) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms && relayLines(d).length < atLeast) await wait(50);
  return relayLines(d).length;
}

let main;
async function mainDaemon() { if (!main) main = await startDaemon(); return main; }

test('minting needs the token; without it the normal 401', async () => {
  const d = await mainDaemon();
  const r = await mint(d, {}, { auth: false });
  assert.equal(r.status, 401);
  assert.equal(r.body.code, undefined);
});

test('mint refuses any route that is not a plain https origin', async () => {
  const d = await mainDaemon();
  const long = `https://${'a'.repeat(60)}.${'b'.repeat(60)}.${'c'.repeat(60)}.${'d'.repeat(60)}.example.com`;
  assert.ok(long.length > 200);
  for (const routes of [
    ['http://192.0.2.10:8787'], ['javascript:alert(1)'], ['https://a:b@192.0.2.10'],
    Array.from({ length: 5 }, (_, i) => `https://192.0.2.${i + 1}`), [long],
    'https://192.0.2.10', [42], [null], ['https://192.0.2.10/x'], {},
  ]) {
    const r = await mint(d, { routes });
    assert.equal(r.status, 400, `400 for ${JSON.stringify(routes).slice(0, 60)}`);
    assert.equal(typeof r.body.error, 'string');
    assert.equal(r.body.code, undefined, 'and nothing was minted');
  }
  const nonJson = await call(d, { path: '/v1/pair/code', raw: 'not json' });
  assert.equal(nonJson.status, 400);
});

test('a minted code redeems once over TLS for {token, fp}; used again it is the same 404', async () => {
  const d = await mainDaemon();
  const routes = ['https://192.0.2.10:8787', 'https://[2001:db8::1]:8787', 'https://huginn.example.com'];
  const m = await mint(d, { routes });
  assert.equal(m.status, 200, m.text);
  assert.match(m.body.code, /^[0-9ABCDEFGHJKMNPQRSTVWXYZ]{24}$/);
  assert.equal(m.body.fp, d.fp, 'the daemon\'s own leaf certificate, as tls.fp reports it');
  const now = Math.floor(Date.now() / 1000);
  assert.ok(m.body.expiresAt >= now + 590 && m.body.expiresAt <= now + 610, 'epoch seconds, 10 min out');
  const link = pair.parseLink(m.body.link);
  assert.equal(link.ok, true, link.error);
  assert.deepEqual({ code: link.code, fp: link.fp, urls: link.urls }, { code: m.body.code, fp: d.fp, urls: routes });

  const r = await redeem(d, m.body.code, { from: '127.0.0.2' });
  assert.equal(r.status, 200, r.text);
  assert.deepEqual(r.body, { token: d.token, fp: d.fp });

  const again = await redeem(d, m.body.code, { from: '127.0.0.2' });
  assert.equal(again.status, 404);
  assert.deepEqual(again.body, { error: 'invalid_code' });
});

test('grouped lower case is accepted; one character off is the same 404 and burns nothing', async () => {
  const d = await mainDaemon();
  const m = await mint(d);
  const c = m.body.code;
  const near = c.slice(0, 23) + (c[23] === '0' ? '1' : '0');
  const miss = await redeem(d, near, { from: '127.0.0.3' });
  assert.equal(miss.status, 404);
  assert.deepEqual(miss.body, { error: 'invalid_code' });
  const ok = await redeem(d, pair.formatCode(c).toLowerCase(), { from: '127.0.0.3' });
  assert.equal(ok.status, 200, ok.text);
  assert.equal(ok.body.token, d.token);
});

test('unknown, malformed and junk bodies: the same 404, or 400 for non-JSON, never 500, never a token', async () => {
  const d = await mainDaemon();
  const live = (await mint(d)).body.code;
  const tries = [
    { raw: JSON.stringify({ code: 'ZZZZZZZZZZZZZZZZZZZZZZZZ' }), from: '127.0.0.4' },
    { raw: JSON.stringify({}), from: '127.0.0.4' },
    { raw: '', from: '127.0.0.4' },
    { raw: JSON.stringify({ code: 12345 }), from: '127.0.0.4' },
    { raw: JSON.stringify([live]), from: '127.0.0.4' },
    { raw: 'null', from: '127.0.0.5' },
    { raw: JSON.stringify({ code: 'x'.repeat(5000) }), from: '127.0.0.5', huge: true },
    { raw: JSON.stringify({ code: [live] }), from: '127.0.0.5' },
    { raw: JSON.stringify({ code: { $ne: '' } }), from: '127.0.0.5' },
    { raw: 'not json at all', from: '127.0.0.5', nonJson: true },
    { raw: `{"code":"${'A'.repeat(300_000)}"}`, from: '127.0.0.6', huge: true },
  ];
  for (const t of tries) {
    const r = await call(d, { path: '/v1/pair/redeem', raw: t.raw, auth: false, from: t.from });
    assert.notEqual(r.status, 500, t.raw.slice(0, 40));
    assert.equal(r.text.includes(d.token), false, 'no token');
    if (t.nonJson || t.huge) assert.ok(r.status === 400 || r.status === 404, `${r.status} for ${t.raw.slice(0, 20)}`);
    else {
      assert.equal(r.status, 404, `404 for ${t.raw.slice(0, 40)}`);
      assert.deepEqual(r.body, { error: 'invalid_code' });
    }
  }
  const ok = await redeem(d, live, { from: '127.0.0.6' });
  assert.equal(ok.status, 200, 'none of that touched the live code');
});

test('a fourth mint drops the oldest outstanding code', async () => {
  const d = await mainDaemon();
  const codes = [];
  for (let i = 0; i < 4; i++) codes.push((await mint(d)).body.code);
  const first = await redeem(d, codes[0], { from: '127.0.0.7' });
  assert.equal(first.status, 404);
  assert.deepEqual(first.body, { error: 'invalid_code' });
  for (const c of codes.slice(1)) assert.equal((await redeem(d, c, { from: '127.0.0.7' })).status, 200);
});

test('over plain HTTP (loopback) redeem is 403 and carries no token, and the code survives', async () => {
  const d = await mainDaemon();
  const m = await mint(d, undefined, { secure: false });
  assert.equal(m.status, 200, 'minting is authenticated and loopback-plain is allowed for it');
  const r = await redeem(d, m.body.code, { secure: false, from: '127.0.0.8' });
  assert.equal(r.status, 403);
  assert.equal(r.text.includes(d.token), false);
  assert.equal(r.body.token, undefined);
  const ok = await redeem(d, m.body.code, { from: '127.0.0.8' });
  assert.equal(ok.status, 200, 'the plaintext attempt did not consume it');
});

test('the owner hears of each pairing exactly once, and of no failed one', async () => {
  const d = await startDaemon();
  const m = await mint(d);
  for (const c of ['ZZZZZZZZZZZZZZZZZZZZZZZZ', '', 'not-a-code']) {
    assert.equal((await redeem(d, c, { from: '127.0.3.1' })).status, 404);
  }
  await wait(1_000);
  assert.equal(relayLines(d).length, 0, 'failures are not announced');

  assert.equal((await redeem(d, m.body.code, { from: '127.0.3.1' })).status, 200);
  assert.equal(await relayCount(d, 1), 1, 'one success, one notice');
  assert.match(relayLines(d)[0], /A new device paired with Huginn/);
  assert.match(relayLines(d)[0], /127\.0\.3\.1/, 'and it says where from');

  assert.equal((await redeem(d, m.body.code, { from: '127.0.3.1' })).status, 404, 'the replay');
  await wait(1_000);
  assert.equal(relayLines(d).length, 1, 'a replay is not a second pairing');

  const m2 = await mint(d);
  assert.equal((await redeem(d, m2.body.code, { from: '127.0.3.2' })).status, 200);
  await relayCount(d, 2);
  await wait(500);
  assert.equal(relayLines(d).length, 2, 'the next pairing is announced on its own');
});

test('neither a code nor the token ever reaches the log', async () => {
  const d = await mainDaemon();
  const m = await mint(d);
  assert.equal((await redeem(d, m.body.code, { from: '127.0.0.10' })).status, 200);
  await relayCount(d, 1);
  const log = await d.waitLog([/pair: code minted \(expires /, /pair: phone paired from 127\.0\.0\.10/]);
  assert.equal(log.includes(d.token), false, 'no token');
  assert.equal(log.includes(m.body.code), false, 'no code');
  assert.equal(log.includes(pair.formatCode(m.body.code)), false, 'no grouped code');
  assert.equal(log.includes(m.body.link), false, 'no link');
  assert.match(log, /pair: code minted \(expires /);
  assert.match(log, /pair: phone paired from 127\.0\.0\.10/);
  for (const l of relayLines(d)) {
    assert.equal(l.includes(d.token), false);
    assert.equal(l.includes(m.body.code), false);
  }
});

test('the sixth redeem a minute from one address is 429 and does not consume a live code', async () => {
  const d = await startDaemon();
  const live = (await mint(d)).body.code;
  for (let i = 0; i < 5; i++) {
    assert.equal((await redeem(d, 'ZZZZZZZZZZZZZZZZZZZZZZZZ', { from: '127.0.1.1' })).status, 404, `guess ${i + 1}`);
  }
  const limited = await redeem(d, live, { from: '127.0.1.1' });
  assert.equal(limited.status, 429, 'the sixth, even with the right code');
  assert.equal(limited.text.includes(d.token), false);
  const ok = await redeem(d, live, { from: '127.0.1.2' });
  assert.equal(ok.status, 200, 'the code survived the 429');
});

test('thirty redeems a minute overall, from any number of addresses; the 31st is 429', async () => {
  const d = await startDaemon();
  for (let i = 0; i < 30; i++) {
    const from = `127.0.2.${1 + Math.floor(i / 5)}`;
    assert.equal((await redeem(d, 'ZZZZZZZZZZZZZZZZZZZZZZZZ', { from })).status, 404, `guess ${i + 1} from ${from}`);
  }
  const live = (await mint(d)).body.code;
  const r = await redeem(d, live, { from: '127.0.2.50' });
  assert.equal(r.status, 429, 'a fresh address is still refused');
  assert.equal(r.text.includes(d.token), false);
  assert.equal(relayLines(d).length, 0, 'nothing was paired, nothing announced');
});
