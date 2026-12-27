'use strict';
// The talker is the only place a buddy reaches a model. These pin that a plan call
// runs sealed, in a folder of its own that is gone afterwards, with the message on
// stdin and an allow-listed environment; that an unsealed run's reply is thrown
// away; that the API route never falls back to the plan; and that nothing the
// model wrote leaves uncleaned.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const F = require('../lib/buddy/feed');
const { createTalker, CALL_PREFIX } = require('../lib/buddy/talker');
const { create: createChildren } = require('../lib/children');
const { cleanLine } = require('../lib/buddy/text');
const SE = require('../lib/buddy/sealed');
const S = require('../lib/buddy/state');
const MIND = require('../lib/buddy/mind');
const AGAIN = require('../lib/buddy/again');
const WORLD = require('../lib/buddy/world');

const NOW = Date.UTC(2026, 11, 22, 9, 0);
const SNAP = F.summarize([{ kind: 'usage.room', at: NOW - 60_000, window: 'five_hour', percent: 64 }], NOW);
const SOUL = '# Pim\n\nI am Pim, the first of my line.\n';
/** Where it is (world.js). */
const HERE = WORLD.nowOf({ season: 'winter', hour: 9 });
/** What it is told of a day that is over (mind.js). */
const DAY = MIND.factsOf({ day: { day: '2026-12-21', bed: 1, kind: null, turns: 30, visits: 2 }, member: S.living(S.hatch(S.freshState({ now: NOW }), { client: 'desktop', now: NOW }).state), may: { ask: true }, seed: 'ab'.repeat(32) });
const CLEAN_INIT = { type: 'system', subtype: 'init', tools: [], mcp_servers: [], slash_commands: [], skills: [], plugins: [], apiKeySource: 'none' };

const roots = [];
function tmpRoot() { roots.push(fs.mkdtempSync(path.join(os.tmpdir(), 'buddy-talker-'))); return roots[roots.length - 1]; }
after(() => { for (const r of roots) fs.rmSync(r, { recursive: true, force: true }); });
function stream(reply, init = CLEAN_INIT, usage = { input_tokens: 700, output_tokens: 30 }) {
  return [JSON.stringify(init), JSON.stringify({ type: 'result', subtype: 'success', is_error: false, result: reply, usage })].join('\n');
}

test('a plan call runs sealed in its own empty folder, which is gone afterwards', async () => {
  const root = tmpRoot();
  const seen = [];
  const exec = async (cmd, args, opts) => {
    const sys = args[args.indexOf('--system-prompt-file') + 1];
    seen.push({ cmd, args, opts, sysText: fs.readFileSync(sys, 'utf8'), listing: fs.readdirSync(opts.cwd) });
    return { err: null, stdout: stream('Rain on the roof. Nice.'), stderr: '' };
  };
  const env = { HOME: '/home/alex', PATH: '/usr/bin', ANTHROPIC_API_KEY: 'sk-test', HUGINN_API_KEY_FILE: '/etc/k' };
  const t = createTalker({ exec, tmpRoot: root, env, bin: '/opt/fake/claude' });
  const r = await t.say({ soul: SOUL, memory: ['I hatched.'], now: HERE, snapshot: SNAP, task: 'line' });
  assert.deepStrictEqual(r, { ok: true, text: 'Rain on the roof. Nice.', usage: { inputTokens: 700, outputTokens: 30, thinkingTokens: 0 }, route: 'plan', task: 'line' });
  const [call] = seen;
  assert.strictEqual(call.cmd, '/opt/fake/claude');
  assert.strictEqual(call.args[call.args.indexOf('--effort') + 1], 'low');
  assert.strictEqual(call.args[call.args.indexOf('--model') + 1], 'haiku');
  assert.deepStrictEqual(call.listing, ['system.md'], 'the folder holds its own system prompt and nothing else');
  assert.strictEqual(call.sysText, SOUL);
  assert.match(call.opts.input, /## What I remember\n- I hatched\.\n/);
  assert.ok(!call.args.some((a) => a.includes('I hatched')), 'the message is on stdin, never in argv');
  assert.strictEqual(path.dirname(call.opts.cwd), root);
  assert.ok(path.basename(call.opts.cwd).startsWith(CALL_PREFIX));
  assert.deepStrictEqual(call.opts.env, SE.sealedEnv(env, { maxTokens: SE.TASKS.line.maxTokens }));
  assert.ok(!Object.keys(call.opts.env).some((n) => /API_KEY/.test(n)));
  assert.strictEqual(call.opts.timeout, SE.TASKS.line.timeoutMs);
  assert.deepStrictEqual(fs.readdirSync(root), [], 'the call folder is removed');
});

test('a run that was not sealed is thrown away, whatever it said', async () => {
  const root = tmpRoot();
  const logs = [];
  const exec = async () => ({ err: null, stdout: stream('I read your files.', { ...CLEAN_INIT, tools: ['Read'] }), stderr: '' });
  const t = createTalker({ exec, tmpRoot: root, log: (l) => logs.push(l) });
  const r = await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
  assert.strictEqual(r.ok, false);
  assert.strictEqual(r.error, 'it was not sealed');
  assert.ok(!('text' in r));
  assert.match(logs.join('\n'), /not sealed \(tools not empty\)/);
  assert.deepStrictEqual(fs.readdirSync(root), []);
});

test('a failed or timed-out run is a quiet failure, and the folder still goes', async () => {
  const root = tmpRoot();
  const logs = [];
  const t = createTalker({ exec: async () => ({ err: Object.assign(new Error('x'), { killed: true }), stdout: '', stderr: '' }), tmpRoot: root, log: (l) => logs.push(l) });
  const r = await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
  assert.deepStrictEqual([r.ok, r.error], [false, 'it took too long']);
  assert.deepStrictEqual(logs, [], 'a run that said nothing did not break its seal, so the log does not say so');
  const limit = JSON.stringify({ type: 'result', subtype: 'success', is_error: true, result: 'Not logged in. Please run /login' });
  for (const [err, stdout, stderr, told, logged] of [
    [{ code: 1 }, '', 'error: unknown option\n  --effort', 'the call was cut off', 'buddy: a call came to nothing (1: error: unknown option --effort)'],
    [{ code: 1 }, `${JSON.stringify(CLEAN_INIT)}\n${limit}`, '', 'Claude did not answer, which can be a usage limit', 'buddy: a call came to nothing (1: Not logged in. Please run /login)'],
  ]) {
    logs.length = 0;
    const why = await createTalker({ exec: async () => ({ err: Object.assign(new Error('x'), err), stdout, stderr }), tmpRoot: root, log: (l) => logs.push(l) }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
    assert.deepStrictEqual([why.error, logs], [told, [logged]], 'a client hears our words, the log the CLI\'s');
  }
  assert.deepStrictEqual(fs.readdirSync(root), []);
  const throwing = createTalker({ exec: async () => { throw new Error(`EACCES: permission denied, open '${root}/x'`); }, tmpRoot: root, log: (l) => logs.push(l) });
  const r2 = await throwing.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
  assert.deepStrictEqual([r2.ok, r2.error], [false, 'the call could not be made'], 'a folder of the server\'s is for the log, not for a client');
  assert.match(logs.join('\n'), /EACCES/);
  assert.deepStrictEqual(fs.readdirSync(root), []);
});

test('what a run cut short had still to say is not known, so nothing it said is used', async () => {
  const good = stream('I said this.');
  for (const [err, why] of [[{ killed: true, code: 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER' }, 'it said far too much'], [{ killed: true, code: null, signal: 'SIGTERM' }, 'it took too long']]) {
    const t = createTalker({ exec: async () => ({ err: Object.assign(new Error('x'), err), stdout: good, stderr: '' }), tmpRoot: tmpRoot() });
    assert.deepStrictEqual(await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' }).then((r) => [r.ok, r.error]), [false, why]);
  }
  let most = 0;
  const t = createTalker({ exec: async (cmd, args, opts) => { most = opts.maxBuffer; return { err: null, stdout: good, stderr: '' }; }, tmpRoot: tmpRoot() });
  await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:feast' });
  assert.strictEqual(most, 1024 * 1024);
});

test('a reply that holds this server\'s folder or the account\'s address is thrown away whole', async () => {
  const root = tmpRoot();
  const logs = [];
  const say = async (reply, task = 'line') => {
    const exec = async (cmd, args, opts) => ({ err: null, stdout: stream(typeof reply === 'function' ? reply(opts.cwd) : reply), stderr: '' });
    const r = await createTalker({ exec, tmpRoot: root, addresses: () => [null, 'Pim.Owner@example.net'], log: (l) => logs.push(l) }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task });
    return r.ok ? r.text || r.work.title : r.error;
  };
  const no = 'it said something that was not its to say';
  assert.strictEqual(await say((cwd) => `My nest is ${path.basename(cwd)}.`), no, 'the folder\'s own name is enough');
  assert.strictEqual(await say((cwd) => `I live in ${path.dirname(cwd)}`), no);
  assert.strictEqual(await say('Hello PIM.owner@Example.net!'), no);
  for (const at of [0xff20, 0xfe6b]) assert.strictEqual(await say(`Hello pim.owner${String.fromCharCode(at)}example.net!`), no, 'the sign drawn wide, or small');
  assert.strictEqual(await say((cwd) => JSON.stringify({ kind: 'text', title: 'Home', body: cwd }).replace(/\//g, '\\/'), 'treat:snack'), no, 'JSON may write its slashes another way');
  assert.strictEqual(await say('Hello there, Pim.'), 'Hello there, Pim.');
  assert.ok(logs.length === 6 && !logs.join().includes(root) && !/example/i.test(logs.join()), 'the log does not repeat it');
  const noAddress = createTalker({ exec: async () => ({ err: null, stdout: stream('Hi.'), stderr: '' }), tmpRoot: root });
  assert.strictEqual((await noAddress.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' })).text, 'Hi.', 'none known, none looked for');
});

test('with a real child: an answer, a run over its time, no such command, and a stop', async () => {
  const root = tmpRoot();
  const dir = tmpRoot();
  const kids = createChildren({ file: path.join(dir, 'children.json'), graceMs: 300, pollMs: 10, log: () => { } });
  const script = (name, lines) => { const f = path.join(dir, name); fs.writeFileSync(f, ['#!/bin/sh', ...lines].join('\n'), { mode: 0o755 }); return f; };
  // Every task's time is a minute or more, so a run is given a short one here, but for the one that is stopped.
  const exec = (cmd, args, opts) => kids.exec(cmd, args, { ...opts, what: 'buddy', timeout: cmd.endsWith('stopped') ? 60_000 : 400 });
  const say = (bin, more = {}) => createTalker({ exec, tmpRoot: root, bin, env: { PATH: process.env.PATH }, ...more }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
  const clean = () => assert.deepStrictEqual(fs.readdirSync(root), [], 'its folder is gone');

  const good = script('good', ['cat > /dev/null', ...stream('Hello from a child.').split('\n').map((l) => `printf '%s\\n' '${l}'`)]);
  assert.strictEqual((await say(good)).text, 'Hello from a child.');
  clean();
  assert.strictEqual((await say(script('slow', ['cat > /dev/null', 'sleep 30']))).error, 'it took too long');
  clean();
  assert.strictEqual((await say(path.join(dir, 'none'))).error, 'Claude Code was not found');
  clean();
  const out = say(script('stopped', ['cat > /dev/null', 'sleep 30']));
  await new Promise((ok) => setTimeout(ok, 50));
  const t0 = Date.now();
  await kids.stopAll('test');
  assert.strictEqual((await out).ok, false);
  assert.ok(Date.now() - t0 < 20_000, 'the stop ended it, not its own time');
  clean();
});

test('a helper that got away and holds the output open does not keep it busy for ever', async () => {
  const t = createTalker({ exec: () => new Promise(() => { }), tmpRoot: tmpRoot(), stuckMs: -SE.TASKS.line.timeoutMs + 50 });
  assert.strictEqual((await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' })).error, 'it took too long');
  assert.strictEqual(t.busy(), false);
});

test('once the daemon is stopping no call starts', async () => {
  let calls = 0;
  const t = createTalker({ exec: async () => { calls++; return { err: null, stdout: stream('Hi.'), stderr: '' }; }, tmpRoot: tmpRoot() });
  t.stop();
  assert.deepStrictEqual(await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' }), { ok: false, error: 'stopping', route: 'plan', task: 'line' });
  assert.strictEqual(calls, 0);
});

test('what it says is cleaned: no address, no link, no path, capped', async () => {
  const reply = 'Hi alex@example.net! See https://example.net and /home/alex/notes.md ' + 'la '.repeat(80);
  const t = createTalker({ exec: async () => ({ err: null, stdout: stream(reply), stderr: '' }), tmpRoot: tmpRoot() });
  const r = await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
  assert.strictEqual(r.ok, true);
  assert.strictEqual(r.text, cleanLine(reply, 110));
  assert.doesNotMatch(r.text, /@|https?:|\/home/);
  assert.ok(r.text.length > 90 && r.text.length <= 110, 'a speech bubble has room for that');
});

test('one call at a time: a second one while the first runs is refused, not queued', async () => {
  let release;
  const gate = new Promise((ok) => { release = ok; });
  const exec = async () => { await gate; return { err: null, stdout: stream('Done.'), stderr: '' }; };
  const t = createTalker({ exec, tmpRoot: tmpRoot() });
  const first = t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
  assert.strictEqual(t.busy(), true);
  assert.deepStrictEqual(await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' }), { ok: false, error: 'busy', route: 'plan', task: 'line' });
  release();
  assert.strictEqual((await first).ok, true);
  assert.strictEqual(t.busy(), false);
});

test('a forged snapshot or an unknown task never reaches a model', async () => {
  let calls = 0;
  const t = createTalker({ exec: async () => { calls++; return { err: null, stdout: '', stderr: '' }; }, tmpRoot: tmpRoot() });
  const forged = await t.say({ soul: SOUL, now: HERE, snapshot: { usage: { fiveHour: 5 } }, task: 'line' });
  assert.strictEqual(forged.ok, false);
  assert.match(forged.error, /^bad prompt/);
  const unknown = await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'read my files' });
  assert.match(unknown.error, /unknown task/);
  assert.strictEqual(calls, 0);
});

test('a treat comes back as a checked work, or not at all', async () => {
  const good = JSON.stringify({ kind: 'text', title: 'Puddles', body: 'One puddle, then two.' });
  const t = createTalker({ exec: async () => ({ err: null, stdout: stream(`Here it is:\n${good}`), stderr: '' }), tmpRoot: tmpRoot() });
  const r = await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:snack' });
  assert.strictEqual(r.ok, true);
  assert.deepStrictEqual([r.work.kind, r.work.building, r.work.title, r.work.size], ['text', 'library', 'Puddles', 'snack']);
  const bad = createTalker({ exec: async () => ({ err: null, stdout: stream('{"kind":"spell","title":"x"}'), stderr: '' }), tmpRoot: tmpRoot() });
  const r2 = await bad.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:meal' });
  assert.deepStrictEqual([r2.ok, r2.error], [false, 'work refused: unknown kind']);
});

test('from a journey comes a postcard, and nothing else', async () => {
  const says = (work) => createTalker({ exec: async () => ({ err: null, stdout: stream(JSON.stringify(work)), stderr: '' }), tmpRoot: tmpRoot() }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'trip:snack' });
  const card = await says({ kind: 'postcard', title: 'The bay', scene: 'sea', tale: 'It was windy.' });
  assert.deepStrictEqual([card.ok, card.work.building, card.work.size], [true, 'travel-museum', 'snack']);
  const text = await says({ kind: 'text', title: 'Puddles', body: 'One puddle, then two.' });
  assert.deepStrictEqual([text.ok, text.error], [false, 'work refused: unknown kind']);
});

test('what it thinks of its day comes back as the few things it may decide, or not at all', async () => {
  const says = (reply) => createTalker({ exec: async () => ({ err: null, stdout: stream(reply), stderr: '' }), tmpRoot: tmpRoot() }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'day', day: DAY });
  const r = await says(`My day:\n${JSON.stringify({ diary: 'I counted the clouds.', mind: ['moon'], spot: 'beside the silo', secret: 'x' })}`);
  assert.deepStrictEqual([r.ok, r.task, r.thoughts], [true, 'day', { diary: 'I counted the clouds.', mind: ['moon'], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null }]);
  assert.deepStrictEqual([(await says('It was nice.')).error, (await says('{"spot":"tree"}')).error], ['nothing left after cleaning', 'nothing left after cleaning']);
  // As for all it says: with this server's own folder in it, it is thrown away whole.
  const root = tmpRoot();
  const t = createTalker({ exec: async () => ({ err: null, stdout: stream(JSON.stringify({ diary: `I live in ${root}`, mind: ['moon'] })), stderr: '' }), tmpRoot: root });
  assert.strictEqual((await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'day', day: DAY })).ok, false);
  assert.match((await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'day' })).error, /^bad prompt/);
});

test('what it does now comes back as one of the things it was offered, or not at all', async () => {
  const offers = AGAIN.offersOf({ why: 'rain', houses: ['library'], rains: true });
  const says = (reply, root = tmpRoot()) => createTalker({ exec: async () => ({ err: null, stdout: stream(reply), stderr: '' }), tmpRoot: root }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'again', offers });
  const r = await says(`So:\n${JSON.stringify({ do: offers.does.painting, where: 'in the library', say: 'Rain would blur my colours.', secret: 'x' })}`);
  assert.deepStrictEqual([r.ok, r.task, r.turn, r.usage.inputTokens], [true, 'again', { does: 'painting', spot: null, house: 'library', says: 'Rain would blur my colours.' }, 700]);
  for (const none of ['I paint.', '{"do":"flying"}']) { const { ok, error, turn } = await says(none); assert.deepStrictEqual([ok, error, turn], [false, 'it did not say what it does', undefined], none); }
  const root = tmpRoot();
  assert.strictEqual((await says(JSON.stringify({ do: offers.does.painting, say: `I live in ${root}` }), root)).ok, false);
  assert.match((await createTalker({ exec: async () => assert.fail('nothing goes out'), tmpRoot: root }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'again' })).error, /^bad prompt/);
});

test('the account\'s address, which every run is told, gives nobody a name', async () => {
  const been = Array.from({ length: 6 }, (_, i) => ({ day: `2026-12-${15 + i}`, bed: 1, kind: 'calm', visits: 1 }));
  const old = S.living(S.hatch(S.freshState({ now: NOW }), { client: 'desktop', now: NOW }).state);
  old.book.stage = 'elder';
  const day = MIND.factsOf({ day: { day: '2026-12-21', bed: 1, kind: null, turns: 30, visits: 2 }, before: been, member: old, may: { letter: true, name: true }, seed: 'ab'.repeat(32) });
  /** [then]: what is known of it when the answer comes. */
  const says = async (call, name, address, then = address) => {
    let known = address;
    const exec = async () => { known = then; return { err: null, stdout: stream(JSON.stringify({ diary: 'x', mind: ['moon'], call, name })), stderr: '' }; };
    const { thoughts } = await createTalker({ exec, tmpRoot: tmpRoot(), addresses: () => [known, undefined] }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'day', day });
    return [thoughts.calls, thoughts.name];
  };
  assert.deepStrictEqual(await says('Dear Pim', 'Pima', 'Pim.Owner@example.net'), [null, null]);
  assert.deepStrictEqual(await says('Night Owl', 'Tovi', 'Pim.Owner@example.net'), ['Night Owl', 'Tovi']);
  // However an address spells it.
  for (const address of ['juergen.soerensen@example.net', 'jurgen.sorensen@example.net']) assert.deepStrictEqual(await says('J\u00fcrgen', 'S\u00f8rensen', address), [null, null], address);
  assert.deepStrictEqual(await says('Dear Pim', 'Pima', null), [null, null], 'while nobody knows who they are it finds no name');
  assert.deepStrictEqual(await says('Night Owl', 'Tovi', null), [null, null]);
  const broken = createTalker({ exec: async () => ({ err: null, stdout: stream('Hello.'), stderr: '' }), tmpRoot: tmpRoot(), addresses: () => { throw new Error('no such folder'); } });
  assert.strictEqual((await broken.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' })).text, 'Hello.');
  // Another account is the active one by the time the answer is there, or the first reading came meanwhile.
  assert.deepStrictEqual(await says('Dear Pim', 'Pima', 'Pim.Owner@example.net', 'somebody@example.net'), [null, null]);
  assert.deepStrictEqual(await says('Dear Pim', 'Pima', null, 'Pim.Owner@example.net'), [null, null]);
});

test('nor does it call anybody by it: a line with their name out of it is not said', async () => {
  /** What becomes of a [reply] for that [task], for whoever has that [address]. */
  const says = async (address, reply, task = 'line', more = {}) => {
    const r = await createTalker({ exec: async () => ({ err: null, stdout: stream(typeof reply === 'string' ? reply : JSON.stringify(reply)), stderr: '' }), tmpRoot: tmpRoot(), addresses: () => [address] }).say({ soul: SOUL, now: HERE, snapshot: SNAP, task, ...more });
    return r.ok ? r.text || r.work || r.thoughts || r.turn : r.error;
  };
  const NOBODY = 'it called its person by a name that nobody told it';
  for (const [address, lines] of Object.entries({
    'jane.doe@example.net': ['Good morning, Jane Doe. The snow is deep.', 'Jane, look at the snow!', 'Look: Jane is here.', 'The pond is JANE\u2019S now.', 'Jane is back.', 'And here is J\u00e1ne.'],
    'janedoe@example.net': ['Good morning, Jane.', 'Jane, look at the snow!', 'Jane Doe is back.', 'Look who is here, it is Doe.', '\u201cJane!\u201d', 'Jane is back from the rain.'],
    'post@janedoe.example': ['Good morning, Jane.'],
    'juergen.mueller@example.net': ['Good morning, J\u00fcrgen.', 'M\u00fcller is here.', 'And there is Jurgen.'],
    'bjorn@example.net': ['Good evening, Bj\u00f8rn.'], 'bjoern@example.net': ['Good evening, Bj\u00f8rn.'],
    // A word like any other is a name where somebody is called with it.
    'will.green@example.net': ['Good morning, Green.', 'Will, look at the snow!', 'Look who is here, it is Will.', 'Will Green is back.', 'Green! You came.'],
    // And one that is somebody's more often than anything else is a name wherever it stands.
    'mark.miller@example.net': ['Mark came late today, and we counted drops.', 'Mark is here.'], 'heather.k@example.net': ['Heather sat with me.'],
  })) for (const line of lines) assert.strictEqual(await says(address, line), NOBODY, `${address}: ${line}`);
  // What is said there anyway is nobody's name, and nobody is called what a box is.
  for (const [address, lines] of Object.entries({
    'jane.doe@example.net': ['The does are out in the meadow, and so am I.', 'Does the pond ever sleep?', 'I like January.', 'A small lantern for the dark.'],
    'rose.green@example.net': ['The rose at the silo has green leaves.', 'Roses need rain, too.', 'Greener than yesterday!', 'Green is all I see.'],
    'will.snow@example.net': ['Will you throw the ball?', 'Snow on the silo!', 'Good. Now, this one is mine.'],
    'k.young@example.net': ['You came back.', 'You, there! Look.'],
    'ian.wright@example.net': ['Right. One more stitch.'], 'tina.turner@example.net': ['Turn the page, snail.'], 'duncan@example.net': ['Can you hear it, too?'],
    'm.walker@example.net': ['Walk with me?'], 'p.singh@example.net': ['Sing with me, frog!'], 'marshall@example.net': ['Shall I paint it?'],
    'dos.santos@example.net': ['Does the pond ever sleep?'], 'clare@example.net': ['Are the bees back?'], 'sandra@example.net': ['Sand in my shoes!'],
    'silversmith@example.net': ['Silver light on the pond.', 'My person is at the window.'],
    'pimlico@example.net': ['Pim the great has counted three clouds.', 'I am Pim, and this is my rain.'],
    'huginn@example.net': ['I hear Huginn on the roof.'],
    'hello@studio.example': ['Hello! Is this the whole sky?'], 'info.office@example.net': ['Info, said the snail.'],
    'jd@example.net': ['Good morning, J.'],
    '': ['Good morning, Jane.'],
  })) for (const line of lines) assert.strictEqual(await says(address, line), line, `${address}: ${line}`);
  // Nor what it makes, writes down or says as it begins with something: a title has a capital for every word.
  const text = (title, body) => ({ kind: 'text', title, body });
  for (const [address, ...works] of [
    ['jane.doe@example.net', ['For Jane', 'One puddle, then two.'], ['Puddles', 'One puddle, then two.\nJane counted them.'], ['Jane Doe In The Rain', 'x']],
    ['janedoe@example.net', ['For Jane', 'x'], ['Dear Jane', 'x'], ['Rain', 'This is for Jane,\nwho likes the rain.'], ['Jane Doe In The Rain', 'x']],
    ['will.green@example.net', ['For Green', 'x'], ['A Song For Will', 'x'], ['Will Green In The Rain', 'x']],
  ]) for (const [title, body] of works) assert.strictEqual(await says(address, text(title, body), 'treat:snack'), `work refused: ${NOBODY}`, `${address}: ${title}`);
  assert.strictEqual(await says('jane.doe@example.net', { kind: 'postcard', title: 'The bay', scene: 'sea', tale: 'It was windy, and Jane was not there.' }, 'trip:snack'), `work refused: ${NOBODY}`);
  // What goes with a postcard is said to them, like any line.
  for (const tale of ['The sea is loud here, Mark.', 'Mark, the sea is loud here. I found a shell.', 'Hello Mark! The sea is loud here.', 'The sea is loud here, Miller.']) {
    assert.strictEqual(await says('mark.miller@example.net', { kind: 'postcard', title: 'The bay', scene: 'sea', tale }, 'trip:snack'), `work refused: ${NOBODY}`, tale);
  }
  assert.strictEqual((await says('kate.green@example.net', { kind: 'postcard', title: 'The Green Bay', scene: 'sea', tale: 'Green hills, and then the sea.' }, 'trip:snack')).title, 'The Green Bay');
  for (const [address, title, body] of [
    ['silversmith@example.net', 'The Silver Pond', 'Silver, and the snow comes down.\nThe bell is still.'],
    ['will.green@example.net', 'The Green Umbrella', 'Green, then greener.\nWill you stay?'], ['will.green@example.net', 'For Green Hills', 'x'],
    ['anna.stone@example.net', 'The Stone That Waited', 'x'], ['daisy@example.net', 'The Daisy That Waited', 'x'], ['k.winter@example.net', 'A Winter Song', 'x'], ['ben.rain@example.net', 'Rain on the Lid', 'Rain, rain.'],
  ]) assert.strictEqual((await says(address, text(title, body), 'treat:snack')).title, title, `${address}: ${title}`);
  const thoughts = await says('jane.doe@example.net', { diary: 'Jane was here.', mind: ['moon'], wish: { kind: 'text', about: 'a song for Jane' } }, 'day', { day: DAY });
  assert.deepStrictEqual([thoughts.diary, thoughts.mind, thoughts.wish], [null, ['moon'], null]);
  const offers = AGAIN.offersOf({ why: 'rain', houses: ['library'], rains: true });
  assert.deepStrictEqual(await says('jane.doe@example.net', { do: offers.does.painting, where: 'in the library', say: 'Jane, come in!' }, 'again', { offers }), { does: 'painting', spot: null, house: 'library', says: null });
  // What it has written itself is nothing that it was told: a name that had got in there once would be allowed for good.
  const soul = (heading) => `${SOUL}\n## ${heading}\n\n- When Jane comes, the snow is deep.\n\n## Where I live\n\nI live in a garden, and my parent is Ember.\n`;
  for (const more of [{ memory: ['On Wednesday I wrote in my diary: I waited for Jane.'] }, { soul: soul('What I have learned') }, { soul: soul('The letter my parent wrote to me') }, { soul: soul('What we say in my family') },
    { soul: `${SOUL}\n## My ways\n\n${MIND.waysOf({ ways: {}, wish: { kind: 'text', about: 'Jane at the window' } }, null, {}).map((l) => `- ${l}`).join('\n')}\n` }]) {
    assert.strictEqual(await says('jane.doe@example.net', 'Good morning, Jane.', 'line', more), NOBODY, JSON.stringify(more).slice(0, 60));
  }
  assert.strictEqual(await says('ember@example.net', 'I like Ember.', 'line', { soul: soul('What I have learned') }), 'I like Ember.', 'that name it has from us');
});

test('the api route sends the two texts to the API lane and never falls back to the plan', async () => {
  let execCalls = 0;
  const exec = async () => { execCalls++; return { err: null, stdout: stream('plan words'), stderr: '' }; };
  const sent = [];
  const lane = {
    call: async (user, opts) => {
      sent.push({ user, opts });
      return { text: 'Quiet morning.', usage: { input_tokens: 900, output_tokens: 12 }, model: opts.model, stopReason: 'end_turn' };
    },
  };
  const t = createTalker({ exec, apiLane: lane, tmpRoot: tmpRoot() });
  const r = await t.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line', route: 'api' });
  assert.deepStrictEqual([r.ok, r.text, r.route], [true, 'Quiet morning.', 'api']);
  assert.deepStrictEqual(r.usage, { inputTokens: 900, outputTokens: 12, thinkingTokens: 0 });
  assert.ok(sent[0].opts.system.endsWith(SOUL));
  assert.match(sent[0].user, /^## Now\n- It is a winter morning\./);
  assert.strictEqual(sent[0].opts.model, 'claude-haiku-5-5');

  const logs = [];
  const down = createTalker({ exec, apiLane: { call: async (user, opts) => { opts.onFail('HTTP 529'); return null; } }, tmpRoot: tmpRoot(), log: (l) => logs.push(l) });
  const r2 = await down.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:feast', route: 'api' });
  assert.deepStrictEqual([r2.ok, r2.error], [false, 'the api lane gave no answer']);
  assert.deepStrictEqual(logs, ['buddy: the API lane gave no answer (HTTP 529)']);
  const refused = createTalker({ exec, apiLane: { call: async () => ({ text: '', usage: {}, stopReason: 'refusal' }) }, tmpRoot: tmpRoot() });
  assert.strictEqual((await refused.say({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line', route: 'api' })).error, 'refused');
  assert.strictEqual(execCalls, 0, 'the plan is never spent for the API route');
});

test('the most a treat can cost is what the API lane would book for that very request', () => {
  const asked = [];
  const t = createTalker({ exec: async () => ({}), apiLane: { call: async () => null, mostUsd: (user, opts) => { asked.push([user, opts]); return 0.7; } }, tmpRoot: tmpRoot() });
  assert.strictEqual(t.mostUsd({ soul: SOUL, memory: ['I hatched.'], now: HERE, snapshot: SNAP, task: 'treat:feast' }), 0.7);
  const prompt = SE.buildPrompt({ soul: SOUL, memory: ['I hatched.'], now: HERE, snapshot: SNAP, task: 'treat:feast' });
  assert.deepStrictEqual(asked, [[prompt.user, SE.apiRequest(prompt)]]);
  assert.strictEqual(createTalker({ exec: async () => ({}), tmpRoot: tmpRoot() }).mostUsd({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' }), null);
});

test('sweep removes only the call folders a crash left behind', () => {
  const root = tmpRoot();
  fs.mkdirSync(path.join(root, `${CALL_PREFIX}abc123`));
  fs.writeFileSync(path.join(root, `${CALL_PREFIX}abc123`, 'system.md'), 'x');
  fs.writeFileSync(path.join(root, 'keep.json'), '{}');
  const t = createTalker({ exec: async () => ({}), tmpRoot: root });
  assert.strictEqual(t.sweep(), 1);
  assert.deepStrictEqual(fs.readdirSync(root), ['keep.json']);
  assert.throws(() => createTalker({ exec: async () => ({}), tmpRoot: 'relative' }), /absolute/);
});
