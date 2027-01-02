'use strict';
// A hostile look at the end of questions (lib/requestend.js) and at who is told, in a daemon of its own. The harness is that of
// routes-question-over. `stall` makes every read of one file hang, as a disk that has stopped answering does.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { budget: waitBudget } = require('./load-budget');

let PORT = 29840 + (process.pid % 20); // 29840-29859
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const TMUX_SOCK = `huginn-test-rn-${process.pid}`;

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
  PORT = await freePortInBlock(29840, PORT, 20);
  BASE = `http://127.0.0.1:${PORT}`;
  fs.writeFileSync(path.join(tmp, 'stall.js'), `
const fs = require('fs'); const stuck = (f) => typeof f === 'string' && f.includes('stalled') && f.endsWith('.jsonl') && fs.existsSync(${JSON.stringify(path.join(tmp, 'stall.now'))});
for (const k of ['stat', 'open']) { const was = fs.promises[k]; fs.promises[k] = (f, ...a) => (stuck(f) ? new Promise(() => {}) : was.call(fs.promises, f, ...a)); }`);
  daemon = spawn(process.execPath, ['--require', path.join(tmp, 'stall.js'), path.join(__dirname, '..', 'huginn-appd.js')], {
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-rn-'));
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
  const name = `rn-${process.pid}-${n++}`;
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
  return { id, use, here, result, ranOut: () => result({ permissionDecision: { decision: 'reject', source: 'config' } }), refused: () => result({ toolDenialKind: 'user-rejected' }) };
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
/** A helper's question whose time is up: the hook takes the file that hands it back, and Claude Code draws its dialog. */
async function handedBack(s, command) {
  const q = ask(s, command, { agentId: 'a1', ago: 31_000 });
  await until('the hand-back', () => { try { fs.unlinkSync(path.join(s.dir, `${q.id}.ans`)); fs.unlinkSync(path.join(s.dir, `${q.id}.json`)); return true; } catch { return false; } });
  s.show(pane('agents/bash-from-agent-90'));
  await wait(4000);                      // AGENT_REQ_SETTLE_MS
  return q;
}

test('a helper\'s question on the screen of a session whose own turn is over makes it need you', async () => {
  const s = session(COMPOSER, 'running');
  await handedBack(s, 'touch probe2.txt');
  // The main thread ended its turn in the ten minutes (Stop), or was reminded that it is idle (idle_prompt).
  s.says('idle');
  await rounds();
  assert.equal(fs.readdirSync(s.dir).some((f) => f.endsWith('.back.json')), true, 'the daemon knows that it stands');
  const r = await row(s);
  assert.deepEqual([r.state, r.helperAsks], ['attention', true], `the dialog is up, and the session reads ${r.state}`);
});

test('after a rename, a new session of the old name has its own helpers\' questions', async () => {
  const s = session(DIALOG);
  ask(s, 'rm x');
  const old = s.name;
  const to = `${old}-new`;
  assert.equal((await api(`/v1/sessions/${old}/rename`, { method: 'POST', body: JSON.stringify({ name: to }) })).status, 200);
  s.name = to;
  // By hand, as the terminal client does it: the daemon has no part in it.
  sh('tmux', ['new-session', '-d', '-s', old, '-c', tmp, '-x', '92', '-y', '40', `cat ${COMPOSER}; sleep 600`]);
  const t = { ...s, name: old, sid: `${old}-second`, file: path.join(projects, `${old}-second.jsonl`), dir: path.join(stateDir, '.perm', old) };
  t.helper = (id) => path.join(projects, t.sid, 'subagents', `agent-${id}.jsonl`);
  t.write = (r, f = t.file) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.appendFileSync(f, `${JSON.stringify({ timestamp: new Date().toISOString(), ...r })}\n`); };
  fs.writeFileSync(path.join(stateDir, old), JSON.stringify({ state: 'running', sessionId: t.sid, transcript: t.file, cwd: tmp, ts: Date.now() }));
  ask(t, 'rm of the new session', { agentId: 'b1', ago: 5000 });
  await until('it to be on some row', async () => ((await api('/v1/sessions')).body.sessions || []).some((r) => r.agentRequests));
  const rows = (await api('/v1/sessions')).body.sessions;
  assert.deepEqual(rows.filter((r) => r.agentRequests).map((r) => r.name), [old]);
});

test('a helper\'s question whose Claude Code is gone from the pane does not go on asking', async () => {
  const s = session(COMPOSER, 'running');
  await handedBack(s, 'touch probe2.txt');
  assert.equal(await word(s), 'attention');
  const shell = path.join(tmp, 'shell.txt');
  fs.writeFileSync(shell, 'Killed\nalex@example:/srv/alex$ ');
  s.show(shell);
  await wait(22_000);                    // BACK_SETTLE_MS, and more than STAND_TICKS looks
  assert.equal(await word(s), 'running', 'there is nobody who could take an answer');
});

test('holds: a transcript that is away or replaced never drops a question that stands', async () => {
  const s = session(DIALOG);
  const q = ask(s, 'rm x');
  fs.renameSync(s.file, `${s.file}.away`);
  await rounds();
  assert.equal(q.here(), true);
  // Replaced by a copy with more in it, under the same name: read anew.
  fs.copyFileSync(`${s.file}.away`, s.file);
  goesOn(s, `${s.file}.away`);
  await rounds();
  assert.equal(q.here(), true);
  q.ranOut();
  await until('it to go', () => !q.here());
});

// The last one: from here on the daemon hangs in that read.
test('a session whose transcript cannot be read does not hold up the answer to another', async () => {
  const other = session(DIALOG);
  const q = ask(other, 'rm x');
  const [seen] = await questions(other);
  const s = session(DIALOG);
  s.file = path.join(projects, 'stalled.jsonl');
  fs.writeFileSync(path.join(stateDir, s.name), JSON.stringify({ state: 'attention', sessionId: 'stalled', transcript: s.file, cwd: tmp, ts: Date.now() }));
  s.sid = 'stalled';
  fs.writeFileSync(path.join(tmp, 'stall.now'), '');
  ask(s, 'rm y');
  await wait(4500);                      // a tick is in that read by now
  const took = until('the answer', () => { try { fs.renameSync(path.join(other.dir, `${q.id}.ans`), path.join(other.dir, `${q.id}.taken`)); return true; } catch { return false; } }, 12_000).catch(() => false);
  const res = await Promise.race([
    api(`/v1/sessions/${other.name}/questions/${q.id}`, { method: 'POST', body: JSON.stringify({ fingerprint: seen.fingerprint, behavior: 'deny' }) }),
    wait(12_000).then(() => ({ status: 'no answer in 12 s' })),
  ]);
  assert.equal(res.status, 200);
  assert.equal(await took, true);
});
