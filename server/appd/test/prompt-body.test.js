'use strict';
// What a question on the pane is about, in words (`/screen?body=1`): the command, the plan, the folder. It is for a client that
// shows the question somewhere else than on the session's screen, and may offer a Yes only beside what that is a Yes to.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { askGoesOn, parseAskSidecar } = require('../lib/ask');
const { detectPrompt, promptFingerprint } = require('../lib/pane');
const { untilDrawn } = require('./until-drawn');

const file = (f) => path.join(__dirname, 'fixtures', 'prompts', f);
const load = (f) => fs.readFileSync(file(f), 'utf8').split('\n');
const body = (lines) => { const p = detectPrompt(lines, { body: true }); return [p.body, p.bodyCut]; };
const RULE = '─'.repeat(80);
const DASHES = '╌'.repeat(80);
/** A Bash dialog as Claude Code draws it, about these rows. */
const bash = (...rows) => bashOver([' ❯ 1. Yes', '   2. No'], ...rows);
const bashOver = (options, ...rows) => [RULE, ' Bash command', ' Look at it', DASHES, ...rows.map((r) => ` ${r}`), DASHES, ' Do you want to proceed?', ...options, '', ' Esc to cancel'];

test('nobody gets the words who has not asked for them, and they change nothing about which question it is', () => {
  for (const f of ['bash-permission-80.txt', 'plan-approval-80.txt', 'trust-dialog-80.txt', 'trust-dialog-v3-80.txt', 'account-dialog-80.txt', 'ask-simple-v2-80.txt']) {
    const plain = detectPrompt(load(f));
    const said = detectPrompt(load(f), { body: true });
    assert.ok(!('body' in plain) && !('bodyCut' in plain), f);
    assert.ok(said.body, f);
    assert.equal(promptFingerprint(said), promptFingerprint(plain), f);
    const { body: _b, bodyCut: _c, ...rest } = said;
    assert.deepEqual(rest, plain, f);
  }
});

test('a command is there with what Claude says of it, and without what Claude Code advertises over it', () => {
  assert.deepEqual(body(load('bash-permission-80.txt')), ['Bash command\nCreate empty file probe.txt\n\ntouch probe.txt\n\nDo you want to proceed?', undefined]);
  // More than one row of it has a margin that is not part of the command.
  assert.deepEqual(body(load('bash-permission-multiline-80.txt'))[0].split('\n\n')[1],
    "printf 'hi\\n' > plan-e2e.txt && test -f plan-e2e.txt && grep -qx 'hi'\nplan-e2e.txt && echo \"check: plan-e2e.txt exists and contains hi\" && cat\nplan-e2e.txt");
});

test('a command that says the same as that advertisement is there all the same', () => {
  const says = 'Tip: auto mode handles these prompts for you — choose "switch to auto mode" below';
  assert.deepEqual(body(bash(`echo ok; # ${says}`, says, 'rm -rf ~')), [`Bash command\nLook at it\n\necho ok; # ${says}\n${says}\nrm -rf ~\n\nDo you want to proceed?`, undefined]);
});

test('a plan, a folder and an account are said whole', () => {
  const [plan, cut] = body(load('plan-approval-v2-80.txt'));
  assert.equal(cut, undefined);
  assert.match(plan, /^Ready to code\?\n\nHere is Claude's plan:\n\n1\. Create plan\.txt/);
  assert.deepEqual(body(load('trust-dialog-v3-80.txt')), ['Trust this folder?\n\n/tmp/fixcap355\n\nFiles here can run code without asking. Learn more', undefined]);
  assert.match(body(load('account-dialog-80.txt'))[0], /^This session belongs to another account\n\nStarted as/);
});

test('a question in two rows is said in one, and what each answer means with it', () => {
  assert.deepEqual(body(load('ask-wrapped-desc-46.txt')), [[
    'Which deployment strategy should we use for the staging rollout this weekend?', '',
    '1. Blue-green with an automated smoke-test', '   gate before cutting traffic over to the', '   new pods', '   Safest but slowest; needs double capacity', '   during the switch.',
    '2. Rolling update', '   Fast, no extra capacity, brief', '   mixed-version window.', '3. Recreate', '   Brief downtime while pods restart.',
  ].join('\n'), undefined]);
  // Which of them are ticked is no part of that: it changes under whoever ticks them.
  const [ticked, said] = ['ask-multi-toggled-80.txt', 'ask-multi-80.txt'].map((f) => body(load(f))[0]);
  assert.equal(ticked, said);
  assert.match(said, /\n\n1\. Prometheus exporter\n   Node metrics scraped every 15s\.\n2\. Loki/);
  assert.deepEqual(body(load('ask-simple-v2-80.txt')), ['Which color?\n\n1. Red\n   Pick red\n2. Blue\n   Pick blue', undefined]);
});

test('an answer in two rows is said to its end, and one in a row is not said again', () => {
  const rows = ["   2. Yes, and don't ask again for: npm run test:* and rm -rf commands in", '      /root and everything under it'];
  const asks = 'Bash command\nLook at it\n\nnpm run test\n\nDo you want to proceed?';
  assert.deepEqual(body(bashOver([' ❯ 1. Yes', ...rows, '   3. No'], 'npm run test')), [`${asks}\n\n2. Yes, and don't ask again for: npm run test:* and rm -rf commands in\n   /root and everything under it`, undefined]);
  // The last one, too. What is under it otherwise are the keys.
  assert.deepEqual(body(bashOver(['   1. Yes', ' ❯ 2. No, and tell Claude', '      what to do differently', '      shift+tab to approve with this feedback'], 'npm run test')), [`${asks}\n\n2. No, and tell Claude\n   what to do differently`, undefined]);
  assert.deepEqual(body(bash('npm run test')), [asks, undefined]);
});

test('a row with a box to tick is part of a plan, and part of which question it is', () => {
  const plan = (last) => [RULE, ' Ready to code?', '', " Here is Claude's plan:", DASHES, ' Clean up', '', ' ☑ look at the list', ` ☐ ${last}`, '', ' ← and back again', DASHES, RULE,
    ' Claude has written up a plan and is ready to execute. Would you like to proceed?', ' ❯ 1. Yes, and use auto mode', '   2. Tell Claude what to change', '', ' ctrl-g to edit in Vim'];
  const [says, cut] = body(plan('rm -rf /srv/old'));
  assert.equal(cut, undefined);
  assert.match(says, /\n\n☑ look at the list\n☐ rm -rf \/srv\/old\n\n← and back again\n\n/);
  const [one, other] = ['/srv/old', '/srv'].map((at) => promptFingerprint(detectPrompt(plan(`rm -rf ${at}`))));
  assert.notEqual(one, other);
  // The strip over several questions is not: its boxes say which of them have been answered.
  const tabs = load('ask-2q-tab1-80.txt');
  assert.doesNotMatch(body(tabs)[0], /[☐☑☒←]/);
  // Nor is that over one. A question that begins with a box itself is.
  const asks = (...top) => body([RULE, ...top, '', '❯ 1. Yes', '  2. No', RULE, '  3. Chat about this', '', 'Enter to select · ↑/↓ to navigate · Esc to cancel']);
  assert.deepEqual(asks(' ☐ Clean up ', '', '☐ Everything under /srv, too?'), ['☐ Everything under /srv, too?', undefined]);
  assert.deepEqual(asks(' ☐ /srv', ' ☐ /home', 'Is that all of it?'), [' ☐ /srv\n ☐ /home\nIs that all of it?', undefined]);
});

test('it says so where there is more to it than that, or may be', () => {
  // Its beginning is not on the pane.
  const tall = bash('rm -rf ~', 'echo done');
  assert.deepEqual(body(tall.slice(5))[1], true);
  // Claude Code itself draws less than there is.
  for (const more of ['… +12 lines (ctrl+o to expand)', '… 3 more lines', '... +1 line']) assert.equal(body(bash('echo a', more))[1], true, more);
  // More rows, or more letters, than anybody reads in passing.
  const rows = body(bash(...Array.from({ length: 60 }, (_, n) => `echo ${n}`)));
  assert.equal(rows[1], true);
  assert.equal(rows[0].split('\n').length, 40);
  const letters = body(bash(...Array.from({ length: 30 }, () => 'x'.repeat(300))));
  assert.equal(letters[1], true);
  assert.equal(letters[0].length, 4000);
  // And where it is drawn in another order than it is in.
  assert.equal(body(bash('echo \u202egpj.exe'))[1], true);
  for (const turns of ['\u061c', '\u200e', '\u200f']) assert.equal(body(bash(`echo a${turns} && b`))[1], true, escape(turns));
  assert.equal(body(bashOver([' ❯ 1. Yes', "   2. Yes, and don't ask again for: \u202etxt.x", '   3. No'], 'echo a'))[1], true);
  assert.equal(body(bash('echo a… 3 lines'))[1], undefined);
  // Also beside the margin that a command of more than one row has.
  assert.deepEqual(body(bash('│ echo a', '│ … +12 lines (ctrl+o to expand)')), ['Bash command\nLook at it\n\necho a\n… +12 lines (ctrl+o to expand)\n\nDo you want to proceed?', true]);
  // And in what an answer means.
  assert.equal(body(bashOver([' ❯ 1. Yes', '   … 3 more lines', '   2. No'], 'echo a'))[1], true);
});

test('the same goes for a question that the hook has in full', () => {
  const asked = (input) => parseAskSidecar({ v: 1, tool: 'AskUserQuestion', ts: 1, input: { questions: [{ question: 'Which one?', options: [{ label: 'Red' }, { label: 'Blue' }], ...input }] } });
  assert.equal(askGoesOn(asked({}), 0), false);
  assert.equal(askGoesOn(asked({ options: [{ label: 'Red', description: 'Like a rose' }, { label: 'Blue' }] }), 0), false);
  // What an answer looks like is beside it on the session's screen, and nowhere else.
  assert.equal(askGoesOn(asked({ options: [{ label: 'Red' }, { label: 'Blue', preview: 'body { color: blue }' }] }), 0), true);
  for (const input of [{ question: 'Is \u202egpj.exe fine?' }, { options: [{ label: 'a\u200f' }, { label: 'b' }] }, { options: [{ label: 'a', description: '\u2066b' }, { label: 'b' }] }]) {
    assert.equal(askGoesOn(asked(input), 0), true, escape(JSON.stringify(input)));
  }
});

// ---- the route -----------------------------------------------------------------

const TMUX_SOCK = `huginn-body-${process.pid}`;
const NAME = `body-${process.pid}`;
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
let tmp, daemon, base, token;

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-body-'));
  for (const d of ['state', 'data', 'claude', 'scratch']) fs.mkdirSync(path.join(tmp, d));
  tmux(['new-session', '-d', '-s', NAME, '-c', tmp, '-x', '80', '-y', '60', `sh -c 'stty -echo; cat "${file('bash-permission-80.txt')}"; exec cat'`]);
  untilDrawn(TMUX_SOCK, NAME, /Tab to amend/);
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const port = await new Promise((resolve, reject) => {
    const s = net.createServer();
    s.once('error', reject);
    s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
  });
  base = `http://127.0.0.1:${port}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_APPD_|TMUX)/.test(k)));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
    },
    stdio: 'ignore',
  });
  for (let i = 0; i < 300; i++) {
    try { if ((await fetch(`${base}/v1/ping`)).status) break; } catch { /* not up */ }
    await new Promise((r) => setTimeout(r, 100));
  }
});

after(async () => {
  try { tmux(['kill-server']); } catch { /* none left */ }
  if (daemon && daemon.exitCode === null) {
    const gone = new Promise((r) => daemon.once('exit', r));
    daemon.kill('SIGTERM');
    await Promise.race([gone, new Promise((r) => setTimeout(r, 5_000))]);
  }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('the screen carries those words where they were asked for, and only there', async () => {
  const get = async (q, name = NAME) => {
    const r = await fetch(`${base}/v1/sessions/${name}/screen${q}`, { headers: { authorization: `Bearer ${token}` } });
    assert.equal(r.status, 200);
    return (await r.json()).prompt;
  };
  const [plain, said] = [await get(''), await get('?body=1')];
  assert.ok(!('body' in plain) && !('bodyCut' in plain));
  assert.equal(said.body, 'Bash command\nCreate empty file probe.txt\n\ntouch probe.txt\n\nDo you want to proceed?');
  assert.ok(!('bodyCut' in said));
  assert.equal(said.fingerprint, plain.fingerprint);
  const labelled = (list) => list.map((o, n) => ({ label: o.label, ...(n ? {} : { preview: 'like this' }) }));
  const known = (name, options) => {
    const sidecar = path.join(tmp, 'state', '.ask', name);
    fs.mkdirSync(path.dirname(sidecar), { recursive: true });
    fs.writeFileSync(sidecar, JSON.stringify({ v: 1, tool: 'AskUserQuestion', ts: Math.floor(Date.now() / 1000), input: { questions: [{ question: 'Which one?', options }] } }));
  };
  // The hook has a question with these very answers, but what stands there is a command's dialog: it stays that.
  known(NAME, labelled(said.options));
  const still = await get('?body=1');
  assert.deepEqual([still.source, still.body, still.fingerprint], [said.source, said.body, said.fingerprint]);
  // One that is a question, of whose answers one shows something on the session's screen.
  const ASKED = `${NAME}-asked`;
  tmux(['new-session', '-d', '-s', ASKED, '-c', tmp, '-x', '80', '-y', '60', `sh -c 'stty -echo; cat "${file('ask-simple-v2-80.txt')}"; exec cat'`]);
  untilDrawn(TMUX_SOCK, ASKED, /Type something/);
  known(ASKED, labelled((await get('', ASKED)).options.filter((o) => !/^(Type something|Chat about)/.test(o.label))));
  const [bare, more] = [await get('', ASKED), await get('?body=1', ASKED)];
  assert.deepEqual([more.source, more.bodyCut, 'bodyCut' in bare], ['hook', true, false]);
  assert.equal(more.fingerprint, bare.fingerprint);
});
