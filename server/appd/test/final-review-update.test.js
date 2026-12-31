'use strict';
// The final review: one data folder, the released daemon, then this one, then the released one again, then this one.
// What each lists is written to FINAL_REVIEW_OUT where that is set.
const fs = require('node:fs');
const path = require('node:path');
const { test } = require('node:test');
const assert = require('node:assert');
const { rig, wait, bashDialog, BOX, RULE, OLD, NEW } = require('./final-review-rig');

const standIn = (claude, state) => `#!${process.execPath}
const fs = require('node:fs'), path = require('node:path'), crypto = require('node:crypto');
const { execFileSync } = require('node:child_process');
const argv = process.argv.slice(2);
if (argv[0] === '--version') { console.log('2.1.360 (Claude Code)'); process.exit(0); }
const claude = ${JSON.stringify(claude)};
const resumed = argv.includes('--resume') ? argv[argv.indexOf('--resume') + 1] : null;
const id = resumed || crypto.randomUUID();
const dir = path.join(claude, 'projects', process.cwd().replace(/[/.]/g, '-'));
fs.mkdirSync(dir, { recursive: true });
const file = path.join(dir, id + '.jsonl');
const record = (type, text) => fs.appendFileSync(file, JSON.stringify({ type, uuid: crypto.randomUUID(), sessionId: id, timestamp: new Date().toISOString(), cwd: process.cwd(),
  message: { role: type, model: type === 'assistant' ? 'claude-haiku-5-5' : undefined, id: 'msg_' + crypto.randomBytes(8).toString('hex'), stop_reason: 'end_turn', usage: type === 'assistant' ? { input_tokens: 150000, output_tokens: 1000, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 } : undefined, content: type === 'user' ? text : [{ type: 'text', text }] } }) + '\\n');
if (argv.includes('-p')) {
  let text = '';
  process.stdin.on('data', (d) => { text += d; });
  process.stdin.on('end', async () => {
    const say = (o) => process.stdout.write(JSON.stringify({ ...o, session_id: id }) + '\\n');
    say({ type: 'system', subtype: 'init' });
    record('user', text);
    if (text.includes('SLOW')) await new Promise((r) => setTimeout(r, 60000));
    record('assistant', 'Answered: ' + text);
    say({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'Answered: ' + text }] } });
    say({ type: 'result', subtype: 'success', is_error: false, duration_ms: 5, num_turns: 1, result: 'Answered: ' + text });
  });
} else {
  if (!resumed) { record('user', 'hello'); record('assistant', 'the last word'); }
  const name = execFileSync('tmux', ['display-message', '-p', '-t', process.env.TMUX_PANE, '#S'], { encoding: 'utf8' }).trim();
  fs.mkdirSync(path.join(claude, 'sessions'), { recursive: true });
  fs.writeFileSync(path.join(claude, 'sessions', process.pid + '.json'), JSON.stringify({ pid: process.pid, sessionId: id, cwd: process.cwd(), entrypoint: 'cli', startedAt: Date.now() }));
  fs.writeFileSync(path.join(${JSON.stringify(state)}, name), JSON.stringify({ state: 'idle', sessionId: id, transcript: file, cwd: process.cwd(), ts: Date.now() }));
  process.stdout.write('\\u001b[2J\\u001b[H' + ${JSON.stringify(BOX.join('\r\n'))} + '\\u001b[2A\\r\\u001b[2C');
  process.title = 'claude';
  if (process.stdin.isTTY) process.stdin.setRawMode(true);
  process.stdin.resume();
}
`;

const LISTS = ['/v1/sessions', '/v1/chats', '/v1/archive', '/v1/rounds', '/v1/devices', '/v1/scratchpads', '/v1/projects', '/v1/usage'];

/** Every file below [dir] that others than its owner can read, but what the released daemon made as well. */
function open(dir, but = () => false) {
  const out = [];
  for (const e of fs.readdirSync(dir, { withFileTypes: true, recursive: true })) {
    if (!e.isFile()) continue;
    const f = path.join(e.parentPath || e.path, e.name);
    if (fs.statSync(f).mode & 0o077 && !but(path.relative(dir, f))) out.push(path.relative(dir, f));
  }
  return out;
}

test('the released daemon, this one, the released one again and this one on one data folder', { skip: !OLD && 'the released daemon is not there' }, async (t) => {
  const r = rig('frup', {}, { bin: OLD });
  const at = (...p) => path.join(r.tmp, ...p);
  for (const d of ['bin', 'home', 'claude/projects', 'projects', 'work', 'work2']) fs.mkdirSync(at(d), { recursive: true });
  fs.writeFileSync(at('bin', 'claude'), standIn(at('claude'), at('state')), { mode: 0o755 });
  const env = { PATH: `${at('bin')}:${process.env.PATH}`, HOME: at('home'), HUGINN_CLAUDE_BIN: at('bin', 'claude'), HUGINN_APPD_PROJECTS_DIR: at('projects'),
    HUGINN_APPD_WORKDIR: at('work'), HUGINN_CLEANUP: 'off', HUGINN_BUDDY: '0', HUGINN_APPD_RECONCILE_MS: '500', HUGINN_APPD_USAGE_FIRST_MS: '500', HUGINN_CLEANUP_HOME: at('home') };
  const seen = {};
  const next = async (label, bin) => { if (r.daemon) await r.stop(); r.log = ''; r.use(bin); await r.start(env); await wait(4000); return label; };
  const look = async (label, more = {}) => {
    const o = seen[label] = {};
    for (const [k, p] of [...LISTS.map((p) => [p, p]), ...Object.entries(more)]) { const a = await r.api(p); assert.equal(a.status, 200, `${label}: ${p}: ${a.text}`); o[k] = a.body; }
    assert.deepEqual(r.log.split('\n').filter((l) => /unhandled|TypeError|ReferenceError|is not valid JSON/i.test(l)), [], label);
    return o;
  };
  try {
    await next('first', OLD);
    const asker = await r.session(bashDialog('rm -r /srv/x/build'), { name: 'asker', title: 'claude' });
    const req = r.park(asker, { tool: 'Bash', input: { command: 'rm -r /srv/x/build' } });
    const planner = await r.session([RULE, ' Ready to code?', '', ' Would you like to proceed?', ' ❯ 1. Yes, and bypass permissions', '   2. Yes, manually approve edits', '   3. No, keep planning', '', ' ctrl+g to edit in vim'], { name: 'planner', title: 'claude' });
    r.note('plan', planner, { plan: 'A long plan. '.repeat(1200), planFilePath: '/srv/x/plan.md' });
    for (const [name, cwd] of [['worker', 'work'], ['oldone', 'work2']]) assert.equal((await r.post('/v1/sessions', { name, cwd: at(cwd) })).status, 201);
    await r.until('both', () => fs.existsSync(at('state', 'worker')) && fs.existsSync(at('state', 'oldone')));
    const chat = (await r.post('/v1/chats', { mode: 'ask', title: 'a chat' })).body;
    await r.post(`/v1/chats/${chat.id}/messages`, { text: 'the first word' });
    const slow = (await r.post('/v1/chats', { mode: 'ask', title: 'slow' })).body;
    await r.post(`/v1/chats/${slow.id}/messages`, { text: 'SLOW one' });
    await r.post(`/v1/chats/${slow.id}/messages`, { text: 'waits behind the slow one' });
    const round = await r.post('/v1/rounds', { title: 'a round', prompt: 'SLOW look', mode: 'ask', schedule: { kind: 'daily', at: '03:00' } });
    assert.equal(round.status, 201, round.text);
    const ran = await r.post(`/v1/rounds/${round.body.id}/run`);
    assert.ok(ran.status < 300, ran.text);
    assert.equal((await r.post('/v1/devices', { name: 'alex-laptop', platform: 'linux', scope: 'ask', version: '2.24.1' })).status, 201);
    assert.equal((await r.post('/v1/scratchpads', { name: 'Notes', content: 'some words' })).status, 201);
    assert.equal((await r.api('/v1/sessions/oldone', { method: 'DELETE' })).status, 200);
    assert.equal((await r.post('/v1/sessions/asker/keys', { text: 'held in the old one', keys: ['Enter'] })).body.blockedBy, 'modal');
    await wait(3000);
    const IDS = { chat: `/v1/chats/${chat.id}/transcript`, slow: `/v1/chats/${slow.id}/transcript`, asker: '/v1/sessions/asker/questions', planner: '/v1/sessions/planner/questions',
      graph: '/v1/sessions/worker/graph', over: '/v1/sessions/worker/overview', typing: '/v1/sessions/asker/typing', round: `/v1/rounds/${round.body.id}` };
    const one = await look('one', IDS);
    const madeOpen = new Set([...open(at('data')), ...open(at('state'))]);

    await next('update', NEW);
    const two = await look('two', IDS);
    t.diagnostic(`held by the released daemon: ${one.typing.queued}; there after the update: ${two.typing.queued}`);
    const [was, is] = [one.asker.questions[0], two.asker.questions[0]];
    assert.equal(was.id, is.id, 'it is the same question');
    // From 3.33.1 on fingerprints are made another way (final-review-answers.test.js).
    if (was.fingerprint.length === is.fingerprint.length) assert.equal(was.fingerprint, is.fingerprint, 'a card of before is good after');
    assert.ok(JSON.stringify(two.slow).includes('waits behind the slow one'), 'what waited in a chat went on');
    // the new one writes everything
    await r.post('/v1/sessions/asker/keys', { text: 'held in the new one', keys: ['Enter'] });
    assert.equal((await r.post(`/v1/chats/${chat.id}/messages`, { text: 'a word to the new daemon' })).status, 202);
    assert.equal((await r.post('/v1/sessions/worker/rename', { name: 'worker-2' })).status, 200);
    assert.equal((await r.post('/v1/sessions', { name: 'third', cwd: at('work2') })).status, 201);
    await wait(2500);
    await r.post('/v1/sessions/third/archive', { force: true, now: true });
    await wait(3000);
    IDS.graph = '/v1/sessions/worker-2/graph'; IDS.over = '/v1/sessions/worker-2/overview';
    const three = await look('three', IDS);
    const newOpen = [...open(at('data')), ...open(at('state'))].filter((f) => !madeOpen.has(f) && !/^(third|worker-2)$/.test(f));
    t.diagnostic(`files that others can read, made by the new daemon only: ${JSON.stringify(newOpen)}`);
    assert.deepEqual(newOpen.filter((f) => /held|needs|session-maps|week-share|\.perm|archive/.test(f)), []);

    await next('back', OLD);
    const four = await look('four', IDS);
    await next('update again', NEW);
    const five = await look('five', IDS);
    if (process.env.FINAL_REVIEW_OUT) fs.writeFileSync(process.env.FINAL_REVIEW_OUT, JSON.stringify({ one, two, three, four, five }, null, 1));
    const count = (o) => ({ chats: o['/v1/chats'].chats.map((c) => [c.title, c.turns]).sort(), rounds: o['/v1/rounds'].rounds.length, devices: o['/v1/devices'].devices.length,
      archives: o['/v1/archive'].archives.map((a) => a.id), sessions: o['/v1/sessions'].sessions.map((s) => s.name).sort(), chat: o.chat.events.length, slow: o.slow.events.length, q: [o.asker.questions.length, o.planner.questions.length] });
    t.diagnostic(JSON.stringify(count(three)));
    assert.deepEqual(count(four), count(three), 'the released daemon reads all that the new one has written');
    assert.deepEqual(count(five), count(three));
    assert.deepEqual(five.typing.held.map((m) => m.text), ['held in the old one', 'held in the new one'], 'the released daemon keeps them, too, since 3.33.0');
    assert.deepEqual([asker.typed(), asker.other()], [[], []], 'nothing was typed into the question');
    req.end();
  } finally { await r.end(); }
});
