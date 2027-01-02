'use strict';
// A question that ended without a hook event: it ran out, or was refused at the keyboard. The transcript of whoever asked says so,
// and then the request, the session's word and the notice go; a question that stands stays (lib/requestend.js holds the rules).
// And what is said once of a helper's question that nobody answered, or whose refusal stopped the session (#65).
// Throwaway daemon and a private tmux socket, as in routes-agent-requests.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { budget: waitBudget } = require('./load-budget');

let PORT = 10850 + (process.pid % 100); // 10850-10949 (port-blocks.test.js checks for overlaps)
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const TMUX_SOCK = `huginn-test-qo-${process.pid}`;

let tmp, token, daemon, stateDir, projects;
let said = '';
const pane = (name) => path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`);

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, { ...init, headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' } });
  let body = null;
  try { body = await res.json(); } catch { /* none */ }
  return { status: res.status, body };
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(what, fn, ms = waitBudget(15_000)) {
  const by = Date.now() + ms;
  while (Date.now() < by) {
    const last = await fn();
    if (last) return last;
    await wait(150);
  }
  throw new Error(`timed out waiting for ${what}\n${said.split('\n').slice(-12).join('\n')}`);
}

async function start() {
  PORT = await freePortInBlock(10850, PORT, 100);
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT), HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'), HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'), HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK, HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_AGENT_REQ_PASS_MS: '30000', HUGINN_STAND_MS: '1000',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let own = '';
  for (const s of [daemon.stdout, daemon.stderr]) s.on('data', (b) => { own += b; said += b; });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not yet */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => own, PORT);
}
before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-qo-'));
  stateDir = path.join(tmp, 'state');
  projects = path.join(tmp, 'claude', 'projects', '-srv-alex');
  for (const d of [stateDir, path.join(tmp, 'data'), projects]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  await start();
});
const hooks = [];
after(async () => {
  for (const h of hooks) h.kill();
  try { sh('tmux', ['kill-server']); } catch { /* none */ }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

let n = 0;
/** A session whose pane shows `screen` (a file; written again, it is drawn again), all of them in one folder. */
function session(screen, state = 'attention') {
  const name = `qo-${process.pid}-${n++}`;
  const shown = path.join(tmp, `${name}.screen`);
  fs.copyFileSync(screen, shown);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '92', '-y', '40',
    `while :; do s=$(cat ${shown}); [ "$s" = "$l" ] || { l=$s; printf '\\033[2J\\033[H%s' "$s"; }; sleep 0.2; done`]);
  const sid = `${name}-sid`;
  const file = path.join(projects, `${sid}.jsonl`);
  fs.writeFileSync(file, '');
  const s = {
    name, sid, file,
    dir: path.join(stateDir, '.perm', name),
    // As a whole: written in place, it is drawn empty once.
    show: (f) => { fs.copyFileSync(f, `${shown}.next`); fs.renameSync(`${shown}.next`, shown); },
    says: (word, at = Date.now()) => fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: word, sessionId: sid, transcript: file, cwd: tmp, ts: at })),
    write: (r, to = file) => { fs.mkdirSync(path.dirname(to), { recursive: true }); fs.appendFileSync(to, `${JSON.stringify({ timestamp: new Date().toISOString(), ...r })}\n`); },
    helper: (id) => path.join(projects, sid, 'subagents', `agent-${id}.jsonl`),
  };
  s.says(state);
  return s;
}
let m = 0;
/** A tool call: its record, and the request its hook parks for it. The hook is a process that waits, like the real one. */
function ask(s, command, { agentId = null, tool = 'Bash', input = { command }, ago = 0 } = {}) {
  const use = `use${m++}`;
  s.write({ timestamp: new Date(Date.now() - ago).toISOString(), type: 'assistant', message: { id: `m-${use}`, content: [{ type: 'tool_use', id: use, name: tool, input }] } }, agentId ? s.helper(agentId) : s.file);
  const hook = spawn('sleep', ['600'], { stdio: 'ignore' });
  hooks.push(hook);
  const id = `${Date.now()}${String(m).padStart(6, '0')}-${hook.pid}`;
  fs.mkdirSync(s.dir, { recursive: true });
  const r = { v: 1, id, pid: hook.pid, sessionId: s.sid, tool, input, ts: Date.now() - ago, agentId, agentType: agentId ? 'general-purpose' : null, pane: true };
  fs.writeFileSync(path.join(s.dir, `.${id}.tmp`), JSON.stringify(r));
  fs.renameSync(path.join(s.dir, `.${id}.tmp`), path.join(s.dir, `${id}.json`));
  const here = () => fs.existsSync(path.join(stateDir, '.perm', s.name, `${id}.json`));
  const result = (extra) => s.write({ type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: use, is_error: true, content: 'no' }] }, ...extra }, agentId ? s.helper(agentId) : s.file);
  // Claude Code ends the hook of a dialog that is gone, and the hook takes its request away.
  const leaves = () => { hook.kill(); fs.rmSync(path.join(s.dir, `${id}.json`), { force: true }); };
  return { id, use, here, leaves, result, ranOut: () => result({ permissionDecision: { decision: 'reject', source: 'config' } }), refused: () => result({ toolDenialKind: 'user-rejected' }) };
}
const interrupted = (s, to) => s.write({ type: 'user', message: { content: [{ type: 'text', text: '[Request interrupted by user for tool use]' }] } }, to);
const goesOn = (s, to) => s.write({ type: 'assistant', message: { id: `m-on${m++}`, content: [{ type: 'text', text: 'on' }] } }, to);
const row = async (s) => ((await api('/v1/sessions')).body.sessions || []).find((r) => r.name === s.name);
const word = async (s) => (await row(s) || {}).state;
const questions = async (s) => (await api(`/v1/sessions/${s.name}/questions`)).body.questions;
/** Two whole rounds of the daemon's look went by, by what it did with a question asked for that. */
async function rounds() {
  const s = session(COMPOSER);
  for (const k of [1, 2]) {
    const q = ask(s, `echo round ${k}`);
    q.ranOut();
    await until('a round', () => !q.here());
  }
}
const DIALOG = pane('bash-two-minutes-80');
const COMPOSER = pane('statusline-background-80');

test('a question that ran out goes, and the session with it', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'rm x');
  assert.equal((await questions(s)).length, 1);
  await rounds();
  assert.equal(q.here(), true, 'it stands as long as nothing ended it');
  assert.equal(await word(s), 'attention');
  q.ranOut();
  await until('the request to go', () => !q.here());
  assert.deepEqual(await questions(s), []);
  await until('the session to read as running again', async () => (await word(s)) === 'running');
  // And a question that comes after it is one.
  s.says('attention');
  assert.equal(await word(s), 'attention');
});

/** What an answer to it is told, by its id. */
const answerTo = (s, q) => api(`/v1/sessions/${s.name}/questions/${q.id}`, { method: 'POST', body: JSON.stringify({ fingerprint: q.fingerprint, behavior: 'allow' }) });
const screenOf = async (s) => (await api(`/v1/sessions/${s.name}/screen`)).body;

test('how a question ended is said to whoever had it on a card, and only where that is known', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'rm x');
  const [shown] = await questions(s);
  assert.deepEqual((await screenOf(s)).questionsOver, [], 'nothing is over yet, and an app sees that this server would say so');
  q.ranOut();
  await until('the request to go', () => !q.here());
  const late = await answerTo(s, shown);
  assert.deepEqual([late.status, late.body.reason, late.body.ended], [409, 'gone', 'blocked'], JSON.stringify(late.body));
  assert.match(late.body.error, /did not run/);
  const said = await screenOf(s);
  assert.deepEqual(said.questions, []);
  assert.deepEqual(said.questionsOver.map((o) => [o.id, o.how]), [[shown.id, 'blocked']]);
  assert.ok(Math.abs(said.questionsOver[0].at - Date.now()) < 60_000);
  assert.deepEqual((await api(`/v1/sessions/${s.name}/questions`)).body.questionsOver, said.questionsOver);
  const byPrint = await answerBy(s, 1, shown.fingerprint);
  assert.deepEqual([byPrint.status, byPrint.body.ended], [409, 'blocked'], 'a notice has only its fingerprint');

  // Allowed at the keyboard: it ran. And one that was made for the hook, whose call is not found: nothing is said.
  const b = ask(s, 'rm y');
  s.says('attention');
  const second = (await questions(s)).find((x) => x.id === b.id);
  s.write({ type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: b.use, content: 'done' }] } });
  await until('the second to go', () => !b.here());
  const taken = await answerTo(s, second);
  assert.deepEqual([taken.status, taken.body.ended, taken.body.error], [409, 'answered', 'that question has already been answered']);
  const never = await answerTo(s, { id: '1700000000000000000-1', fingerprint: 'f' });
  assert.deepEqual([never.status, never.body.reason, 'ended' in never.body], [409, 'gone', false]);
  assert.deepEqual((await screenOf(session(COMPOSER))).questionsOver, [], 'another session\'s is its own');
});

test('how it ended is known of a question whose hook has gone with it', async () => {
  const s = session(DIALOG);
  const over = async (id) => ((await screenOf(s)).questionsOver || []).find((o) => o.id === id);
  const a = ask(s, 'rm a');
  await until('the first', async () => (await questions(s)).length);
  await rounds();
  a.leaves(); a.ranOut();
  assert.equal((await until('the end of the first', () => over(a.id))).how, 'blocked');

  // The record comes a moment after the hook has gone, and the answer to the question before the next look.
  const b = ask(s, 'rm b');
  s.says('attention');
  const [shown] = await until('the second', async () => { const q = await questions(s); return q.length ? q : null; });
  await rounds();
  b.leaves();
  await rounds();
  assert.equal(await over(b.id), undefined, 'it is gone, and nobody knows how');
  const { hash } = await screenOf(s);
  b.result({ permissionDecision: { decision: 'reject', source: 'config' } });
  const late = await answerTo(s, shown);
  assert.deepEqual([late.status, late.body.reason], [409, 'gone'], JSON.stringify(late.body));
  assert.equal((await until('the end of the second', () => over(b.id))).how, 'blocked');
  assert.notEqual((await screenOf(s)).hash, hash, 'an app that asks for what is new is told nothing');

  const c = ask(s, 'rm c');
  s.says('attention');
  await until('the third', async () => (await questions(s)).length);
  await rounds();
  c.leaves();
  s.write({ type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: c.use, content: 'done' }] } });
  assert.equal((await until('the end of the third', () => over(c.id))).how, 'answered');
});

test('a "No" at the keyboard ends the turn, for which no hook event comes', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'rm x');
  q.refused();
  interrupted(s);
  await until('the request to go', () => !q.here());
  await until('the session to be idle', async () => (await word(s)) === 'idle');
});

test('a helper that works on says nothing of the session\'s question, nor the session of the helper\'s', async () => {
  const s = session(DIALOG);
  const main = ask(s, 'rm x');
  const helper = ask(s, 'rm x', { agentId: 'a1' });
  goesOn(s, s.helper('a2'));
  helper.ranOut();
  goesOn(s, s.helper('a1'));
  await until('the helper\'s request to go', () => !helper.here());
  await rounds();
  assert.equal(main.here(), true);
  assert.equal(await word(s), 'attention', 'the session\'s own still stands');
  assert.equal((await questions(s)).length, 1);
});

test('two sessions in one folder, and the same command asked again at once', async () => {
  const [a, b] = [session(DIALOG), session(DIALOG)];
  const [qa, qb] = [ask(a, 'rm x'), ask(b, 'rm x')];
  qa.ranOut();
  await wait(5);
  const again = ask(a, 'rm x');
  await until('the first to go', () => !qa.here());
  await rounds();
  assert.equal(again.here(), true, 'the second one of the same words stands');
  assert.equal(await word(a), 'attention');
  assert.equal(qb.here(), true, 'the other session\'s is its own');
});

test('a question of the session itself (AskUserQuestion) that was refused goes from the card as well', async () => {
  const s = session(COMPOSER);
  const input = { questions: [{ question: 'Which one?', header: 'Pick', multiSelect: false, options: [{ label: 'One', description: '' }, { label: 'Two', description: '' }] }] };
  fs.mkdirSync(path.join(stateDir, '.ask'), { recursive: true });
  const card = path.join(stateDir, '.ask', s.name);
  fs.writeFileSync(card, JSON.stringify({ sessionId: s.sid, ts: Math.floor(Date.now() / 1000), tool: 'AskUserQuestion', input }));
  const q = ask(s, '', { tool: 'AskUserQuestion', input });
  assert.equal((await questions(s)).length, 1);
  q.refused();
  interrupted(s);
  await until('the request and its card to go', () => !q.here() && !fs.existsSync(card));
  await until('the session to be idle', async () => (await word(s)) === 'idle');
});

test('an answer that comes in the second in which the question ends is told so, and reaches nobody', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'rm x');
  const [seen] = await questions(s);
  q.ranOut();
  const res = await api(`/v1/sessions/${s.name}/questions/${q.id}`, { method: 'POST', body: JSON.stringify({ fingerprint: seen.fingerprint, behavior: 'allow' }) });
  assert.equal(res.status, 409);
  assert.equal(res.body.reason, 'gone');
  assert.equal(fs.existsSync(path.join(s.dir, `${q.id}.ans`)), false);
});

test('a half written request is left alone', async () => {
  const s = session(DIALOG);
  fs.mkdirSync(s.dir, { recursive: true });
  const half = path.join(s.dir, `${Date.now()}000000-1.json`);
  fs.writeFileSync(half, '{"v":1,"id":');
  await rounds();
  assert.equal(fs.existsSync(half), true);
  assert.equal(await word(s), 'attention');
});

test('a renamed session keeps its question, and the hook that waits under the old name gets the answer', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'rm x');
  const old = s.dir;
  const to = `${s.name}-new`;
  const r = await api(`/v1/sessions/${s.name}/rename`, { method: 'POST', body: JSON.stringify({ name: to }) });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  s.name = to;
  const [seen] = await questions(s);
  assert.equal(seen && seen.id, q.id);
  const post = api(`/v1/sessions/${to}/questions/${q.id}`, { method: 'POST', body: JSON.stringify({ fingerprint: seen.fingerprint, behavior: 'allow' }) });
  await until('the answer where the hook looks', () => { try { fs.renameSync(path.join(old, `${q.id}.ans`), path.join(old, `${q.id}.taken`)); return true; } catch { return false; } });
  assert.equal((await post).status, 200);
  q.ranOut();
  await until('it to go', () => !q.here());
  await until('and the way back with it', () => !fs.existsSync(old));
});

test('a helper\'s question that nobody answered makes the session need you, until it is over', async () => {
  const s = session(pane('agents/bash-from-agent-90'), 'running');
  s.show(COMPOSER);
  // Its time is up. The hook takes the file that hands it back, and Claude Code draws the dialog.
  const q = ask(s, 'touch probe.txt', { agentId: 'a1', ago: 31_000 });
  const f = path.join(s.dir, `${q.id}.json`);
  await until('the hand-back', () => { try { fs.unlinkSync(path.join(s.dir, `${q.id}.ans`)); fs.unlinkSync(f); return true; } catch { return false; } });
  s.show(pane('agents/bash-from-agent-90'));
  await until('the session to need you', async () => { s.says('running'); const r = await row(s); return r.state === 'attention' && r.helperAsks === true; });
  await rounds();
  s.says('running');
  assert.equal(await word(s), 'attention', 'whatever other helpers do meanwhile');
  q.result({});
  await until('the end of it', async () => (await word(s)) === 'running');
});

test('a helper\'s refused question that stopped the session: it needs you, over a restart, until it goes on', async () => {
  const s = session(DIALOG, 'running');
  const q = ask(s, 'rm x', { agentId: 'a1' });
  await until('the request to be seen', () => said.includes(`agent-requests: ${s.name}`));
  q.refused();
  interrupted(s, s.helper('a1'));
  s.show(COMPOSER);
  s.says('running');
  await until('the session to need you', async () => { const r = await row(s); return r.state === 'attention' && r.helperStopped === true; });
  assert.deepEqual(await questions(s), []);
  await stopDaemon(daemon);
  await start();
  await until('it to be known after a restart', async () => (await word(s)) === 'attention');
  goesOn(s);
  await until('it to go on', async () => (await word(s)) === 'running');
  assert.equal(fs.existsSync(path.join(s.dir, '.declined')), false);
});

test('one whose session goes on is not said', async () => {
  const s = session(DIALOG, 'running');
  const q = ask(s, 'rm x', { agentId: 'a1' });
  await until('the request to be seen', () => said.includes(`agent-requests: ${s.name}`));
  q.refused();
  goesOn(s, s.helper('a1'));
  s.show(COMPOSER);
  await until('the request to go', () => !q.here());
  goesOn(s);
  await until('the note of it to go', () => !fs.existsSync(path.join(s.dir, '.declined')));
  await rounds();
  assert.equal(await word(s), 'running');
});

const screen = async (s) => (await api(`/v1/sessions/${s.name}/screen?body=1`)).body;
const tick = (s, file, clock) => { const f = path.join(tmp, `${s.name}.next`); fs.writeFileSync(f, fs.readFileSync(file, 'utf8').replace('in 1:56,', `in ${clock},`)); s.show(f); };

test('until when it waits stands in the question and on the screen, and does not move; an answer given a second later counts', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'echo start\nrm -f "$NONE"/home/*\necho end');
  const first = await until('the dialog', async () => { const b = await screen(s); return b.prompt && b.prompt.waitsUntil ? b : null; });
  assert.ok(Math.abs(first.prompt.waitsUntil - Date.now() - 116_000) < 20_000);
  assert.equal('waitsMs' in first.prompt || 'tail' in first.prompt, false);
  const [seen] = await questions(s);
  assert.equal(seen.waitsUntil, first.prompt.waitsUntil);
  assert.equal(seen.removes, true);
  assert.match(first.prompt.body, /^Wants to run a command that deletes files\n[^]*\nIt waits until \d\d:\d\d\.\n\nDo you want to proceed\?$/);
  tick(s, DIALOG, '1:55');
  const next = await until('the clock to go on', async () => { const b = await screen(s); return b.prompt && b.hash !== first.hash ? b : null; });
  assert.equal(next.prompt.fingerprint, first.prompt.fingerprint);
  assert.equal(next.prompt.waitsUntil, first.prompt.waitsUntil);
  const taken = until('the answer', () => { try { fs.renameSync(path.join(s.dir, `${q.id}.ans`), path.join(s.dir, `${q.id}.taken`)); return JSON.parse(fs.readFileSync(path.join(s.dir, `${q.id}.taken`), 'utf8')); } catch { return null; } });
  const res = await api(`/v1/sessions/${s.name}/answer`, { method: 'POST', body: JSON.stringify({ option: 2, fingerprint: seen.fingerprint }) });
  assert.equal(res.status, 200, JSON.stringify(res.body));
  assert.equal((await taken).hookSpecificOutput.decision.behavior, 'deny');
});

test('a command longer than the pane is shown by its start', async () => {
  const s = session(pane('bash-two-minutes-tall-80'));
  ask(s, `cat > "$NONE/job.sh" <<'EOF'\n${Array.from({ length: 60 }, (_, k) => `echo line ${k}`).join('\n')}\nEOF\nrm -f "$NONE"/home/*\necho end`);
  const { prompt } = await until('the dialog', async () => { const b = await screen(s); return b.prompt ? b : null; });
  assert.match(prompt.body, /^Wants to run a command that deletes files\n\$ cat > "\$NONE\/job\.sh" <<'EOF'\n {2}echo line 0…\n/);
  assert.match(prompt.body, /\nToo long to answer here\. Open it\.\n/);
  assert.equal(prompt.bodyCut, true);
});

test('#83, a guard for what held before: 2 was "No" when it was shown and is a lasting yes when it is answered', async () => {
  const draw = (...rows) => {
    const f = path.join(tmp, `dialog-${m++}.txt`);
    fs.writeFileSync(f, ['─'.repeat(60), ' Bash command', '╌'.repeat(60), ' npm test', '╌'.repeat(60), ' Do you want to proceed?', ...rows, '', ' Esc to cancel'].join('\n'));
    return f;
  };
  const s = session(draw(' ❯ 1. Yes', '   2. No'));
  const shown = (await until('the dialog', async () => { const b = await screen(s); return b.prompt ? b : null; })).prompt;
  const q = ask(s, 'npm test');
  const [asked] = await questions(s);
  s.show(draw(' ❯ 1. Yes', "   2. Yes, and don't ask again", '   3. No'));
  await until('the other options', async () => (await screen(s)).prompt?.options.length === 3);
  const answer = (fingerprint) => api(`/v1/sessions/${s.name}/answer`, { method: 'POST', body: JSON.stringify({ option: 2, fingerprint }) });
  const off = await answer(shown.fingerprint);
  assert.deepEqual([off.status, off.body.reason], [409, 'changed']);
  assert.equal(fs.existsSync(path.join(s.dir, `${q.id}.ans`)), false, 'nothing was sent anywhere');
  // By the request's own answers 2 is its "No", and that is what its hook is told.
  const taken = until('the answer', () => { try { fs.renameSync(path.join(s.dir, `${q.id}.ans`), path.join(s.dir, `${q.id}.taken`)); return JSON.parse(fs.readFileSync(path.join(s.dir, `${q.id}.taken`), 'utf8')); } catch { return null; } });
  assert.equal((await answer(asked.fingerprint)).status, 200);
  assert.deepEqual([(await taken).hookSpecificOutput.decision.behavior, 'updatedPermissions' in (await taken).hookSpecificOutput.decision], ['deny', false]);
});

// ---- the answer is for the question that was shown ---------------------------------------------------------------------------

const answerBy = (s, option, fingerprint) => api(`/v1/sessions/${s.name}/answer`, { method: 'POST', body: JSON.stringify({ option, fingerprint }) });
const sent = (s, q) => fs.existsSync(path.join(s.dir, `${q.id}.ans`)) || fs.existsSync(path.join(s.dir, `${q.id}.taken`));
/** A request like `q`'s, from another folder: written over in place, as the hook writes it. */
function from(s, q, cwd) {
  const f = path.join(s.dir, `${q.id}.json`);
  const next = path.join(s.dir, `.${q.id}.tmp`);
  fs.writeFileSync(next, JSON.stringify({ ...JSON.parse(fs.readFileSync(f, 'utf8')), cwd }));
  fs.renameSync(next, f);
}

test('a yes for the first of two questions does not land on the second, which waits behind it', async () => {
  const s = session(COMPOSER);
  s.show(DIALOG);
  const a = ask(s, 'rm a');
  const b = ask(s, 'rm b');
  const [first] = await until('both', async () => { const l = await questions(s); return l.length === 2 ? l : null; });
  assert.equal(first.input.command, 'rm a');
  a.ranOut();
  const late = await answerBy(s, 1, first.fingerprint);
  assert.deepEqual([late.status, sent(s, b)], [409, false], JSON.stringify(late.body));
  const byId = await api(`/v1/sessions/${s.name}/questions/${a.id}`, { method: 'POST', body: JSON.stringify({ behavior: 'allow', fingerprint: first.fingerprint }) });
  assert.deepEqual([byId.status, byId.body.reason, sent(s, b)], [409, 'gone', false]);
  assert.equal(b.here(), true);
});

test('the same command from two helpers in two folders: once one is over, an answer that does not say for which is refused, and one by its card counts', async () => {
  const s = session(COMPOSER);
  s.show(DIALOG);
  const a = ask(s, 'rm -rf build', { agentId: 'a1' });
  from(s, a, '/srv/alex/a');
  const [first] = await questions(s);
  const b = ask(s, 'rm -rf build', { agentId: 'b1' });
  from(s, b, '/srv/alex/b');
  await until('both', async () => (await questions(s)).length === 2);
  const both = await answerBy(s, 1, first.fingerprint);
  assert.deepEqual([both.status, sent(s, a), sent(s, b)], [409, false, false], 'while both wait nobody can say which either');
  a.ranOut();
  await until('the first to go', () => !a.here());
  const late = await answerBy(s, 1, first.fingerprint);
  assert.deepEqual([late.status, late.body.reason, sent(s, b)], [409, 'changed', false], JSON.stringify(late.body));
  assert.match(late.body.error, /asked twice.*Open the session/);
  const taken = until('the answer', () => { try { fs.renameSync(path.join(s.dir, `${b.id}.ans`), path.join(s.dir, `${b.id}.taken`)); return true; } catch { return false; } });
  const byId = await api(`/v1/sessions/${s.name}/questions/${b.id}`, { method: 'POST', body: JSON.stringify({ behavior: 'deny', fingerprint: first.fingerprint }) });
  assert.deepEqual([byId.status, await taken], [200, true]);
});

test('the same command asked again in the same folder is the same question, and is answered', async () => {
  const s = session(COMPOSER);
  s.show(DIALOG);
  const a = ask(s, 'npm test');
  const [first] = await questions(s);
  a.ranOut();
  await until('the first to go', () => !a.here());
  const b = ask(s, 'npm test');
  const taken = until('the answer', () => { try { fs.renameSync(path.join(s.dir, `${b.id}.ans`), path.join(s.dir, `${b.id}.taken`)); return true; } catch { return false; } });
  assert.deepEqual([(await answerBy(s, 2, first.fingerprint)).status, await taken], [200, true]);
});

test('a helper\'s question in a session that is over goes when its transcript says so, also from a workflow', async () => {
  const s = session(COMPOSER, 'running');
  const q = ask(s, 'touch probe2.txt', { agentId: 'w1', ago: 31_000 });
  const deep = path.join(projects, s.sid, 'subagents', 'workflows', 'wf_1', 'agent-w1.jsonl');
  fs.mkdirSync(path.dirname(deep), { recursive: true });
  fs.renameSync(s.helper('w1'), deep);
  await until('the hand-back', () => { try { fs.unlinkSync(path.join(s.dir, `${q.id}.ans`)); fs.unlinkSync(path.join(s.dir, `${q.id}.json`)); return true; } catch { return false; } });
  s.show(pane('agents/bash-from-agent-90'));
  s.says('idle');
  await until('it to need somebody', async () => (await word(s)) === 'attention');
  await rounds();
  assert.equal(await word(s), 'attention', 'it stands');
  s.write({ type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: q.use, content: 'done' }] } }, deep);
  s.show(COMPOSER);
  await until('it to be over', async () => (await word(s)) === 'idle');
});

// ---- answered on the card: the hook takes it, and Claude Code need say nothing after that ------------------------------------

/** A real hook takes the answer, and its request goes with it. */
const takes = (s, q) => until('the answer', () => {
  try { fs.renameSync(path.join(s.dir, `${q.id}.ans`), path.join(s.dir, `${q.id}.taken`)); fs.rmSync(path.join(s.dir, `${q.id}.json`)); return true; } catch { return false; }
});
const said1 = (s, q, more) => api(`/v1/sessions/${s.name}/questions/${q.id}`, { method: 'POST', body: JSON.stringify({ fingerprint: q.fingerprint, ...more }) });

test('a bare No on the card: the session is at rest at once and needs nobody, though no hook event follows', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'npm test');
  const [asked] = await questions(s);
  const taken = takes(s, q);
  assert.equal((await said1(s, asked, { behavior: 'deny' })).status, 200);
  await taken;
  s.show(COMPOSER);
  assert.equal(await word(s), 'idle');
  await rounds();
  assert.equal(await word(s), 'idle');
  // The next question is one.
  await wait(1600);
  s.says('attention');
  assert.equal(await word(s), 'attention');
});

test('a Yes, and the command takes an hour: it works meanwhile. A No with a reason: it goes on', async () => {
  for (const more of [{ behavior: 'allow' }, { behavior: 'deny', message: 'use the other one' }]) {
    const s = session(DIALOG);
    const q = ask(s, 'npm test');
    const [asked] = await questions(s);
    const taken = takes(s, q);
    assert.equal((await said1(s, asked, more)).status, 200, JSON.stringify(more));
    await taken;
    assert.equal(await word(s), 'running', JSON.stringify(more));
  }
});

test('No to one of two: the other still waits for somebody', async () => {
  const s = session(DIALOG);
  const [a] = [ask(s, 'npm test'), ask(s, 'npm run lint')];
  const both = await questions(s);
  assert.equal(both.length, 2);
  const taken = takes(s, a);
  assert.equal((await said1(s, both.find((q) => q.id === a.id), { behavior: 'deny' })).status, 200);
  await taken;
  assert.equal(await word(s), 'attention');
});

test('a helper\'s question answered: a question of the session\'s own on the screen stands', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'touch x', { agentId: 'h1' });
  const asked = (await questions(s)).find((x) => x.id === q.id);
  const taken = takes(s, q);
  assert.equal((await said1(s, asked, { behavior: 'allow' })).status, 200);
  await taken;
  assert.equal(await word(s), 'attention');
});
