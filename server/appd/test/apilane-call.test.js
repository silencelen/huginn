'use strict';
// apilane.call(): the whole answer, and the options a model other than Haiku
// needs. complete() is call() with none of them, and its request is unchanged.

const { test, after } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const dns = require('node:dns');
const fs = require('node:fs');
const http = require('node:http');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { createApiLane, costOf, costOfAnswer, monthOf, FALLBACK_BETA } = require('../lib/apilane');

const dirs = [];
const scratch = () => { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'apilane-call-')); dirs.push(d); return d; };
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });

function setup(answer = {}) {
  const dir = scratch();
  const key = path.join(dir, 'key');
  fs.writeFileSync(key, 'sk-test\n');
  const calls = [];
  const body = {
    model: 'claude-opus-5-6', stop_reason: 'end_turn',
    usage: { input_tokens: 1000, output_tokens: 200 },
    content: [{ type: 'thinking', thinking: '' }, { type: 'text', text: 'made it' }],
    ...answer,
  };
  const fetchImpl = async (url, init) => { calls.push({ url, init }); return { ok: true, status: 200, json: async () => body }; };
  return { dir, calls, lane: createApiLane({ dataDir: dir, env: { HUGINN_API_KEY_FILE: key }, fetchImpl }) };
}

test('complete() sends no field it did not send before', async () => {
  const { calls, lane } = setup({ model: 'claude-haiku-5-5' });
  assert.strictEqual(await lane.complete('hi', { maxTokens: 200 }), 'made it');
  const sent = JSON.parse(calls[0].init.body);
  assert.deepStrictEqual(Object.keys(sent), ['model', 'max_tokens', 'thinking', 'messages']);
  assert.deepStrictEqual(sent.thinking, { type: 'disabled' });
  assert.ok(!('anthropic-beta' in calls[0].init.headers));
});

test('call() with a system prompt, thinking left to the model, effort and the fallback', async () => {
  const { calls, lane } = setup();
  const r = await lane.call('the message', {
    model: 'claude-opus-5-6', maxTokens: 16000, system: 'the soul', thinking: null, effort: 'medium', fallbacks: 'default',
  });
  assert.deepStrictEqual(r, { text: 'made it', usage: { input_tokens: 1000, output_tokens: 200 }, model: 'claude-opus-5-6', stopReason: 'end_turn' });
  const sent = JSON.parse(calls[0].init.body);
  assert.strictEqual(sent.system, 'the soul');
  assert.ok(!('thinking' in sent), 'Opus 5.6 answers thinking disabled with a 400');
  assert.deepStrictEqual(sent.output_config, { effort: 'medium' });
  assert.strictEqual(sent.fallbacks, 'default');
  assert.strictEqual(sent.max_tokens, 16000);
  assert.deepStrictEqual(sent.messages, [{ role: 'user', content: 'the message' }]);
  assert.strictEqual(calls[0].init.headers['anthropic-beta'], FALLBACK_BETA);
});

test('a refusal is an answer with no text: charged, and complete() reads it as null', async () => {
  const { dir, lane } = setup({ stop_reason: 'refusal', content: [] });
  const r = await lane.call('x', { model: 'claude-sonnet-5-6', thinking: null });
  assert.deepStrictEqual([r.text, r.stopReason], ['', 'refusal']);
  assert.strictEqual(await lane.complete('x'), null);
  const ledger = JSON.parse(fs.readFileSync(path.join(dir, 'api-lane-spend.json'), 'utf8'));
  assert.strictEqual(ledger.calls, 2);
});

test('call() is null without a key, over the cap, or on a failed request', async () => {
  const why = [];
  const onFail = (w) => why.push(w);
  const off = createApiLane({ dataDir: scratch(), env: {}, fetchImpl: async () => { throw new Error('no'); } });
  assert.strictEqual(await off.call('x', { onFail }), null);
  const failing = spending({ send: async () => ({ ok: false, status: 400, json: async () => ({}) }) });
  assert.strictEqual(await failing.lane.call('x', { model: 'claude-opus-5-6', onFail }), null);
  assert.deepStrictEqual([failing.lane.status().spentUsd, failing.lane.status().calls], [0, 0], 'a refused request costs nothing');
  assert.strictEqual(await spending({ cap: '0' }).lane.call('x', { onFail }), null);
  assert.deepStrictEqual(why, ['no key', 'HTTP 400', 'it could pass the month\'s ceiling of $0']);
});

/** A lane with this month's spend already at [spent]. A call is answered with [answer], or by [send] with the lane's own status as it is sent. */
function spending({ cap, spent = 0, answer, send = null, now = Date.now, dir = scratch() } = {}) {
  const key = path.join(dir, 'key');
  fs.writeFileSync(key, 'sk-test\n');
  const calls = [];
  const logs = [];
  const fetchImpl = (url, init) => {
    calls.push(init);
    return send ? send(init, lane.status()) : Promise.resolve({ ok: true, status: 200, json: async () => answer });
  };
  const env = { HUGINN_API_KEY_FILE: key, ...(cap === undefined ? {} : { HUGINN_API_MONTHLY_USD: cap }) };
  if (spent) fs.writeFileSync(path.join(dir, 'api-lane-spend.json'), JSON.stringify({ month: monthOf(now()), usd: spent, calls: 1 }));
  const lane = createApiLane({ dataDir: dir, env, now, fetchImpl, log: (l) => logs.push(l) });
  return { dir, file: path.join(dir, 'api-lane-spend.json'), calls, logs, lane };
}
const FEAST = { model: 'claude-opus-5-6', maxTokens: 16000, thinking: null, fallbacks: 'default' };
/** The answer tokens of a feast alone, at both models it may be billed for. */
const FEAST_USD = 16000 * 45 / 1e6;
const hanging = (init) => new Promise((_, no) => init.signal.addEventListener('abort', () => no(new Error('aborted'))));
const close = (a, b) => assert.ok(Math.abs(a - b) < 1e-9, `${a} is not ${b}`);

test('the monthly ceiling holds before a call: one that could go past it is not sent', async () => {
  const answer = { model: 'claude-opus-5-6', usage: { input_tokens: 1000, output_tokens: 16000 }, content: [{ type: 'text', text: 'x' }] };
  const tight = spending({ cap: '0.50', spent: 0.35, answer });
  assert.strictEqual(await tight.lane.call('make something', FEAST), null, 'a feast can cost more than the 15 cents left');
  assert.strictEqual(tight.calls.length, 0);
  assert.ok(await tight.lane.call('one line', { maxTokens: 400 }), 'a line fits');
  const roomy = spending({ cap: '5', spent: 0.35, answer });
  assert.ok(await roomy.lane.call('make something', FEAST));
});

test('a call is in the ledger before it is sent, at the most it can cost, and at its own cost after', async () => {
  let out;
  const usage = { input_tokens: 1000, output_tokens: 2000 };
  const { lane } = spending({ send: async (init, status) => { out = status; return { ok: true, status: 200, json: async () => ({ model: 'claude-opus-5-6', usage, content: [] }) }; } });
  const most = lane.mostUsd('make something', FEAST);
  assert.ok(most > FEAST_USD && most < FEAST_USD + 0.01, `${most}`);
  await lane.call('make something', FEAST);
  assert.deepStrictEqual([out.spentUsd, out.calls], [most, 1]);
  close(lane.status().spentUsd, 0.004 + 0.04);
  assert.strictEqual(lane.status().calls, 1);
});

test('a call nobody can say the cost of stays counted at the most it can have cost', async () => {
  const lost = {
    'its time was up': hanging,
    'the connection was reset': async () => { throw Object.assign(new TypeError('fetch failed'), { cause: { code: 'ECONNRESET' } }); },
    'it was lost halfway through the answer': async () => ({ ok: true, status: 200, json: async () => { throw new TypeError('terminated'); } }),
    'its answer said nothing of the cost': async () => ({ ok: true, status: 200, json: async () => ({ model: 'claude-opus-5-6', content: [] }) }),
    'reading the answer took too long': async () => { throw Object.assign(new TypeError('fetch failed'), { cause: { code: 'ETIMEDOUT', syscall: 'read' } }); },
    'the server failed while it was at work': async () => ({ ok: false, status: 504, json: async () => ({}) }),
  };
  for (const [what, send] of Object.entries(lost)) {
    const { lane } = spending({ send });
    await lane.call('make something', { ...FEAST, timeoutMs: 20 });
    assert.deepStrictEqual([lane.status().spentUsd, lane.status().calls], [lane.mostUsd('make something', FEAST), 1], what);
  }
});

test('a request that never left costs nothing', async () => {
  for (const code of ['ENOTFOUND', 'ECONNREFUSED', 'UND_ERR_CONNECT_TIMEOUT', 'CERT_HAS_EXPIRED']) {
    const { lane } = spending({ send: async () => { throw Object.assign(new TypeError('fetch failed'), { cause: { code } }); } });
    const why = [];
    assert.strictEqual(await lane.call('make something', { ...FEAST, onFail: (w) => why.push(w) }), null);
    assert.deepStrictEqual([lane.status().spentUsd, lane.status().calls, why], [0, 0, [code]]);
  }
  for (const status of [400, 429, 503, 529]) {
    const { lane } = spending({ send: async () => ({ ok: false, status, json: async () => ({}) }) });
    await lane.call('make something', FEAST);
    assert.deepStrictEqual([lane.status().spentUsd, lane.status().calls], [0, 0], `turned away with ${status}`);
  }
});

test('nor does one that found nobody at any address of the name, over a real connection', async (t) => {
  // The first address drops the attempt, as a dead line does: a listener that takes nobody in, its queue full. The second refuses it.
  const deaf = spawn(process.execPath, ['-e', 'const s = require("node:net").createServer(() => { }); s.listen({ host: "127.0.0.1", port: 0, backlog: 1 }, () => console.log(s.address().port)); setTimeout(() => process.exit(0), 60000);'], { stdio: ['ignore', 'pipe', 'inherit'] });
  const waiting = [];
  const lookup = dns.lookup;
  t.after(() => { dns.lookup = lookup; for (const s of waiting) s.destroy(); deaf.kill('SIGKILL'); });
  const port = await new Promise((ok) => deaf.stdout.once('data', (b) => ok(Number(String(b).trim()))));
  deaf.kill('SIGSTOP');
  for (let i = 0; i < 6; i++) { const s = net.connect({ host: '127.0.0.1', port }); s.on('error', () => { }); waiting.push(s); }
  await new Promise((ok) => setTimeout(ok, 300));
  dns.lookup = (host, opts, cb) => (host === 'api.example.net'
    ? process.nextTick(() => cb(null, [{ address: '127.0.0.1', family: 4 }, { address: '::1', family: 6 }]))
    : lookup(host, opts, cb));
  const { lane } = spending({ send: (init) => fetch(`http://api.example.net:${port}`, init) });
  const why = [];
  assert.strictEqual(await lane.call('make something', { ...FEAST, onFail: (w) => why.push(w) }), null);
  assert.deepStrictEqual([why, lane.status().spentUsd, lane.status().calls], [['ETIMEDOUT'], 0, 0]);
});

test('over a real connection: one that is refused, and one that is lost with the answer on its way', async () => {
  const answer = JSON.stringify({ model: 'claude-opus-5-6', usage: { input_tokens: 9, output_tokens: 9 }, content: [{ type: 'text', text: 'z'.repeat(4000) }] });
  const server = http.createServer((req, res) => {
    req.resume();
    req.on('end', () => {
      res.writeHead(200, { 'content-type': 'application/json', 'content-length': answer.length });
      res.write(answer.slice(0, 900), () => setTimeout(() => req.socket.destroy(), 20));
    });
  });
  await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
  const url = `http://127.0.0.1:${server.address().port}`;
  const send = (init) => fetch(url, init);
  const lost = spending({ send });
  assert.strictEqual(await lost.lane.call('make something', FEAST), null);
  assert.strictEqual(lost.lane.status().spentUsd, lost.lane.mostUsd('make something', FEAST));
  server.closeAllConnections();
  await new Promise((ok) => server.close(ok));
  const refused = spending({ send });
  assert.strictEqual(await refused.lane.call('make something', FEAST), null);
  assert.strictEqual(refused.lane.status().spentUsd, 0);
});

test('calls that overlap share one ceiling', async () => {
  const usage = { input_tokens: 2000, output_tokens: 16000 };
  const send = async () => { await new Promise((ok) => setTimeout(ok, 20)); return { ok: true, status: 200, json: async () => ({ model: 'claude-opus-5-6', usage, content: [{ type: 'text', text: 'x' }] }) }; };
  const { calls, lane } = spending({ cap: '1', send });
  const answers = await Promise.all([1, 2, 3, 4].map(() => lane.call('make something', FEAST)));
  assert.deepStrictEqual([calls.length, answers.filter(Boolean).length], [1, 1]);
  assert.ok(lane.status().spentUsd <= 1);
});

const ANSWER = { model: 'claude-opus-5-6', usage: { input_tokens: 2000, output_tokens: 16000 }, content: [{ type: 'text', text: 'x' }] };

test('nothing is sent whose cost cannot be written down first, however often the daemon starts', async () => {
  const dir = scratch();
  const sent = [];
  for (let start = 0; start < 3; start++) {
    const { file, calls, logs, lane } = spending({ dir, spent: start ? 0 : 2, answer: ANSWER });
    if (!start) fs.mkdirSync(`${file}.tmp`);
    const why = [];
    for (let i = 0; i < 2; i++) assert.strictEqual(await lane.call('make something', { ...FEAST, onFail: (w) => why.push(w) }), null);
    assert.deepStrictEqual([why, logs], [Array(2).fill('what it costs could not be saved first'), ['api lane: its spend could not be saved (EISDIR); it sends nothing until it can be']]);
    assert.strictEqual(lane.status().spentUsd, 2);
    sent.push(calls.length);
  }
  assert.deepStrictEqual(sent, [0, 0, 0]);
  fs.rmdirSync(path.join(dir, 'api-lane-spend.json.tmp'));
  const { lane } = spending({ dir, answer: ANSWER });
  assert.ok(await lane.call('make something', FEAST));
  close(lane.status().spentUsd, 2.328);
});

test('what a call did cost cannot be saved: the most it could cost stays counted', async () => {
  const { file, logs, lane } = spending({ send: async () => { fs.mkdirSync(`${file}.tmp`); return { ok: true, status: 200, json: async () => ANSWER }; } });
  assert.ok(await lane.call('make something', FEAST), 'it is paid for, so its answer is used');
  assert.deepStrictEqual([lane.status().spentUsd, lane.status().calls, logs.length], [lane.mostUsd('make something', FEAST), 1, 1]);
});

test('a spend file that cannot be read is not one that says nothing was spent', async () => {
  const { file, calls, lane } = spending({ spent: 4.9, answer: ANSWER });
  const good = fs.readFileSync(file);
  fs.rmSync(file);
  fs.symlinkSync(path.basename(file), file);
  assert.strictEqual(await lane.complete('one line'), null);
  assert.deepStrictEqual([calls.length, lane.status().spentUsd, lane.status().enabled], [0, null, true]);
  assert.ok(fs.lstatSync(file).isSymbolicLink(), 'and nothing is written over it');
  fs.rmSync(file);
  fs.writeFileSync(file, good);
  assert.strictEqual(lane.status().spentUsd, 4.9);
  // One that holds nonsense starts the month over: it will not get better by waiting.
  fs.writeFileSync(file, '{"month":"2026-');
  assert.ok(await lane.complete('one line'));
});

test('a clock that is wrong for a while takes nothing off the month', async () => {
  const december = Date.UTC(2026, 11, 23);
  let t = december;
  let answer = async () => { throw Object.assign(new TypeError('fetch failed'), { cause: { code: 'CERT_NOT_YET_VALID' } }); };
  const { file, lane } = spending({ spent: 4.9, now: () => t, send: () => answer() });
  t = Date.UTC(2000, 0, 1);
  await lane.complete('a server without a clock of its own, as it starts');
  assert.deepStrictEqual([lane.status().month, lane.status().spentUsd], ['2000-01', 0]);
  t = december;
  assert.deepStrictEqual([lane.status().month, lane.status().spentUsd, lane.status().calls], ['2026-12', 4.9, 1]);
  // The file keeps a few months, and no more.
  answer = async () => ({ ok: true, status: 200, json: async () => ANSWER });
  for (let m = 0; m < 12; m++) { t = Date.UTC(2027, m, 2); await lane.complete('one line'); }
  const saved = JSON.parse(fs.readFileSync(file, 'utf8'));
  assert.deepStrictEqual([saved.month, saved.before.map((l) => l.month)], ['2027-12', ['2027-11', '2027-10', '2027-09', '2027-08', '2027-07', '2027-06']]);
});

test('a call that is out when the month turns is counted in the month it ends in, and takes nothing off it', async () => {
  let t = Date.UTC(2026, 11, 31, 23, 59, 59);
  const usage = { input_tokens: 1000, output_tokens: 2000 };
  const { lane } = spending({ spent: 3, now: () => t, send: async () => { t += 5000; return { ok: true, status: 200, json: async () => ({ model: 'claude-opus-5-6', usage, content: [] }) }; } });
  await lane.call('make something', FEAST);
  assert.strictEqual(lane.status().month, '2027-01');
  close(lane.status().spentUsd, 0.044);
});

test('the ceiling is read as a person writes it, and is never lost to a typing mistake', () => {
  const cap = (text) => { const { lane, logs } = spending({ cap: text }); return [lane.status().capUsd, logs.length]; };
  for (const [said, usd] of [['$5', 5], [' 7.50 ', 7.5], ['5$', 5], ['2.50 USD', 2.5], ['0,50', 0.5], ['0', 0], ['-3', 0], ['', 5]]) assert.deepStrictEqual(cap(said), [usd, 0], said);
  for (const junk of ['five', 'Infinity', '1 000', '$']) assert.deepStrictEqual(cap(junk), [5, 1], `${junk}: the default, and the log says so`);
  assert.strictEqual(spending().lane.status().capUsd, 5);
});

test('after a fallback every attempt is charged, each at its own model\'s price', async () => {
  close(costOf('claude-opus-4-8', { input_tokens: 1e6, output_tokens: 1e6 }), 30);
  const usage = {
    input_tokens: 1000, output_tokens: 2000,
    iterations: [{ type: 'message', model: 'claude-opus-5-6', input_tokens: 1000, output_tokens: 0 }, { type: 'fallback_message', model: 'claude-opus-4-8', input_tokens: 1000, output_tokens: 2000 }],
  };
  close(costOfAnswer('claude-opus-4-8', usage), 0.004 + 0.055);
  close(costOfAnswer('claude-opus-4-8', { input_tokens: 1000, output_tokens: 2000 }), 0.055);
  const { lane } = spending({ answer: { model: 'claude-opus-4-8', usage, content: [{ type: 'text', text: 'x' }] } });
  assert.ok(await lane.call('make something', FEAST));
  close(lane.status().spentUsd, 0.004 + 0.055);
});
