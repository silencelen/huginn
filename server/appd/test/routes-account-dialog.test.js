'use strict';
// A session that asks which account it goes on with (Claude Code 2.1.355), against a real daemon:
// a message sent to it waits, and does not press Enter on the highlighted "Exit Claude Code"; the
// question is offered, answered with arrow keys, and the message goes out after it. Where the answer
// ends Claude Code, the login shell is what comes back, and it is never given the message. The folder
// trust question can end it too, and so can the one an `/exit` asks over work in the background.
//
// SAFETY: never touches a real session and never starts a real `claude`. The stand-in is
// fixtures/fake-account-dialog.js, in sessions named `account-<pid>-*` on a PRIVATE `-L` socket.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 29640 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const { relativeBound } = require('./load-budget');
const PFX = `account-${process.pid}`;
const TMUX_SOCK = `huginn-account-${process.pid}`;
const FAKE = path.join(__dirname, 'fixtures', 'fake-account-dialog.js');

/** What tmux is asked for when a look notes who asks, and where. */
const FACTS = '#{alternate_on}\t#{session_created}';
const factsAsked = (name) => readOr(path.join(tmp, 'calls')).split('\n').filter((l) => l.includes(`=${name}: `) && l.includes(FACTS)).length;

const QUESTION = 'This session belongs to another account';
const GO_ON = "Continue, and don't ask again for alex.placeho@example.net →";

let tmp, token, daemon, runsWith;

const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const readOr = (f) => { try { return fs.readFileSync(f, 'utf8'); } catch { return ''; } };
const takenIn = (name) => readOr(path.join(tmp, `${name}.taken`)).split('\n').filter(Boolean);
const submittedIn = (name) => readOr(path.join(tmp, `${name}.submitted`)).split('\n').filter(Boolean).map((l) => JSON.parse(l));
const alive = (name) => { try { sh(['has-session', '-t', `=${name}`]); return true; } catch { return false; } };

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const post = (pathname, body) => api(pathname, { method: 'POST', body: JSON.stringify(body) });

const paneOf = (name) => sh(['capture-pane', '-p', '-t', `=${name}:`]);
const until = async (what, is, ms = 15_000) => {
  for (const by = Date.now() + ms; ;) {
    const v = await is();
    if (v) return v;
    if (Date.now() > by) throw new Error(`never: ${what}`);
    await wait(50);
  }
};

/**
 * A session that shows the question, once it is drawn: [knobs] are the stand-in's, [first] and [then] the shell's
 * before and after it, and [by] is how it is started (its command, wrapped).
 */
async function asking(suffix, { knobs = {}, first = '', then = '', by = (cmd) => cmd } = {}) {
  const name = `${PFX}-${suffix}`;
  const env = {
    HG_FAKE_ACCOUNT_OUT: path.join(tmp, `${name}.taken`), HG_FAKE_CLAUDE_OUT: path.join(tmp, `${name}.submitted`), ...knobs,
  };
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24',
    `${first}${by(`env ${Object.entries(env).map(([k, v]) => `${k}=${v}`).join(' ')} ${process.execPath} ${FAKE}`)}${then}`]);
  for (let i = 0; i < 100; i++) {
    if (paneOf(name).includes('enter to confirm')) return name;
    await wait(100);
  }
  throw new Error('the stand-in drew nothing');
}

/** A session with a [shell] in it whose prompt no reading knows for one, and [line] typed there. */
async function typedIn(suffix, line, shell = 'bash') {
  const name = `${PFX}-${suffix}`;
  const env = { HOME: tmp, PS1: "'➜  orchard '", HG_FAKE_ACCOUNT_OUT: path.join(tmp, `${name}.taken`), HG_FAKE_CLAUDE_OUT: path.join(tmp, `${name}.submitted`) };
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24',
    `exec env ${Object.entries(env).map(([k, v]) => `${k}=${v}`).join(' ')} ${shell} --noprofile --norc`]);
  await until('that prompt', () => paneOf(name).trimEnd().endsWith('➜  orchard'));
  enter(name, line);
  return name;
}
const enter = (name, line) => { sh(['send-keys', '-t', `=${name}:`, '-l', line]); sh(['send-keys', '-t', `=${name}:`, 'Enter']); };
const askedIn = (name) => until(`${name}: the question`, () => paneOf(name).includes('enter to confirm'));
/** The first process that the one a session was started with has started. */
const childOf = (name) => {
  const pid = sh(['display-message', '-p', '-t', `=${name}:`, '#{pane_pid}']).trim();
  return Number(fs.readFileSync(`/proc/${pid}/task/${pid}/children`, 'utf8').split(' ')[0]);
};

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-account-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const d of ['data', 'state', 'bin']) fs.mkdirSync(path.join(tmp, d));
  // tmux as the daemon has it, what it is asked for in `calls`: it gives no picture of any pane while `blind` is
  // there, and what it says of who asks is a second old by the time it is heard while `late` is.
  const real = execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  fs.writeFileSync(path.join(tmp, 'bin', 'tmux'), `#!/bin/sh
echo "$*" >> '${tmp}/calls'
[ -e '${tmp}/blind' ] && case " $* " in *' capture-pane '*) exit 1 ;; esac
[ -e '${tmp}/late' ] && case " $* " in *'${FACTS}'*) '${real}' "$@"; sleep 1; exit ;; esac
exec '${real}' "$@"
`, { mode: 0o755 });
  // A shell under a name that is on no list of shells: while one of those is alone in the pane, nothing waits.
  fs.symlinkSync(execFileSync('sh', ['-c', 'command -v bash'], { encoding: 'utf8' }).trim(), path.join(tmp, 'bin', 'nosh'));
});

/** Ten minutes, and three seconds, everywhere else. */
const SOON = { HUGINN_APPD_PROMPT_BACK_MS: '5000', HUGINN_APPD_PICKER_MOVE_MS: '700' };

/** A daemon with [more] set, for the test that asks: the one that runs, if it has just that. */
async function withDaemon(more = {}) {
  if (runsWith === JSON.stringify(more)) return;
  await stopDaemon(daemon);
  await start(more);
  runsWith = JSON.stringify(more);
}

async function start(more) {
  const logFile = path.join(tmp, 'daemon.log');
  const from = readOr(logFile).length;   // what the one before it has printed is no word of this one's
  const logFd = fs.openSync(logFile, 'a');
  PORT = await freePortInBlock(29640, PORT, 20);
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      PATH: `${path.join(tmp, 'bin')}:${process.env.PATH}`,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
      // The caret row a question leaves on the screen counts as somebody's draft this long after a key.
      HUGINN_APPD_LIVE_KEYS_WINDOW_MS: '2000',
      ...more,
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => readOr(logFile).slice(from), PORT);
}

/** The tmux servers that stand in for a tmux on another machine, one for each session that goes there. */
const others = [];
const elsewhere = (cmd) => {
  others.push(`${TMUX_SOCK}-${others.length}`);
  return `env -u TMUX -u TMUX_PANE tmux -L ${others.at(-1)} -f /dev/null new-session "${cmd}" \\; set -g status off`;
};

/** Another machine as `ssh` shows it: what runs there is no child of the pane's, and has the whole screen of it. */
const machines = [];
function overThere(suffix, cmd) {
  const door = path.join(tmp, `${suffix}.door`);
  machines.push(net.createServer((line) => {
    const it = spawn('script', ['-qfec', `stty cols 80 rows 24; ${cmd}`, '/dev/null'], { stdio: ['pipe', 'pipe', 'ignore'], env: { ...process.env, TERM: 'tmux-256color', OF: `/${TMUX_SOCK}` } });
    line.pipe(it.stdin).on('error', () => { });
    it.stdout.pipe(line).on('error', () => { });
  }).listen(door));
  return `${process.execPath} ${path.join(__dirname, 'fixtures', 'ssh-away.js')} ${door}`;
}

after(async () => {
  for (const s of [TMUX_SOCK, ...others]) {
    try { execFileSync('tmux', ['-L', s, 'kill-server'], { stdio: 'ignore' }); } catch { /* no server */ }
    fs.rmSync(path.join(process.env.TMUX_TMPDIR || '/tmp', `tmux-${process.getuid()}`, s), { force: true });
  }
  for (const m of machines) m.close();
  // `script` outlives its pane, and what it runs with it. All that was started in one has the server's socket in its environment.
  const ours = new RegExp(`/${TMUX_SOCK}(?!\\d)`);
  for (const pid of fs.readdirSync('/proc').filter((p) => /^\d+$/.test(p) && Number(p) !== process.pid && ours.test(readOr(`/proc/${p}/environ`)))) {
    try { process.kill(Number(pid), 'SIGKILL'); } catch { /* gone */ }
  }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('precondition: an Enter on the question as it stands ends the stand-in, as it ends Claude Code', async () => {
  const name = await asking('pre');
  sh(['send-keys', '-t', `=${name}:`, 'Enter']);
  for (let i = 0; i < 50 && alive(name); i++) await wait(100);
  assert.equal(alive(name), false);
  assert.deepEqual(takenIn(name), ['Exit Claude Code']);
});

test('a message waits while the question is up, and goes out once it is answered', async () => {
  await withDaemon();
  const name = await asking('held');
  const text = 'and what about the other two files?';
  const sent = await post(`/v1/sessions/${name}/keys`, { text, keys: ['Enter'] });
  assert.equal(sent.status, 200, JSON.stringify(sent.body));
  assert.equal(sent.body.delivered, false, JSON.stringify(sent.body));
  assert.equal(sent.body.blockedBy, 'modal');

  await wait(2_500);                                   // several looks at the pane
  assert.deepEqual(takenIn(name), [], 'no row was taken');
  assert.equal(alive(name), true);
  assert.ok([1, 2].includes(factsAsked(name)), `who asks is noted once, not at each look: ${factsAsked(name)} times`);
  assert.equal((await api(`/v1/sessions/${name}/typing`)).body.queued, 1, 'the message is waiting, not lost');

  // The question is on the session's screen, whole labels and all.
  const { prompt } = (await api(`/v1/sessions/${name}/screen`)).body;
  assert.equal(prompt.question, QUESTION);
  assert.equal(prompt.options.length, 4);
  assert.equal(prompt.options[3].label, `${GO_ON} sam.placeho@example.org`);

  // A digit does nothing there: the caret is walked to the row, and Enter pressed on that row only.
  const answered = await post(`/v1/sessions/${name}/answer`, { option: 4, fingerprint: prompt.fingerprint });
  assert.equal(answered.status, 200, JSON.stringify(answered.body));
  assert.equal(answered.body.via, 'arrows');
  assert.deepEqual(takenIn(name), [GO_ON]);

  for (let i = 0; i < 100 && !submittedIn(name).length; i++) await wait(100);
  assert.deepEqual(submittedIn(name), [text], 'the waiting message went, once');
  assert.equal(alive(name), true);
});

/** What a shell would do with it: a redirection empties the file before anything else is looked at. */
const HARM = 'please rewrite > notes.txt tomorrow';
const OLD_BOX = path.join(__dirname, 'fixtures', 'slash-menu', 'idle-inline-v355-80x24.txt');

/** A folder with a line of its owner's in it, and the shell that is left there when the program before it has ended. */
function home(label, ps1 = 'root@box:~# ', shell = 'bash') {
  const dir = path.join(tmp, `sh-${label}`);
  fs.mkdirSync(dir);
  fs.writeFileSync(path.join(dir, 'notes.txt'), 'a line of mine\n');
  return { shell: `; cd ${dir}; exec env HOME=${dir} PS1='${ps1}' ${shell} --noprofile --norc`, notes: () => fs.readFileSync(path.join(dir, 'notes.txt'), 'utf8') };
}
const typingOf = async (name) => (await api(`/v1/sessions/${name}/typing`)).body;
/** The queue once nothing waits in it any more. */
const over = (name, ms) => until(`${name}: the send is over`, async () => { const t = await typingOf(name); return t.queued === 0 && t; }, ms);
const answer = async (name, option) => {
  const { prompt } = (await api(`/v1/sessions/${name}/screen`)).body;
  return post(`/v1/sessions/${name}/answer`, { option, fingerprint: prompt.fingerprint });
};
/** How long [act] took, in ms. */
const took = async (act) => { const at = Date.now(); await act(); return Date.now() - at; };
const message = (name, text) => post(`/v1/sessions/${name}/keys`, { text, keys: ['Enter'] });

test('a message that waited is never given to the shell that an "exit" leaves, and its sender is told', async () => {
  await withDaemon();
  // It takes longer to end than a key by hand holds a message by itself: that holds it only meanwhile.
  const slow = { HG_FAKE_ACCOUNT_EXIT_MS: '1500' };
  const slower = { HG_FAKE_ACCOUNT_EXIT_MS: '6500' };
  const full = { ...slow, HG_FAKE_ACCOUNT_FULLSCREEN: '1' };
  const oldBox = `cat ${OLD_BOX}; `;
  await Promise.all(Object.entries({
    inline: [{ knobs: slow }, 1],
    'inline-by-hand': [{ knobs: slower }, 'keys'],
    full: [{ knobs: full }, 1],
    'full-by-hand': [{ knobs: { ...full, ...slower } }, 'keys'],
    'full-no-lines': [{ knobs: { ...full, HG_FAKE_ACCOUNT_LINES: '0' } }, 1],
    'full-old-box': [{ knobs: { ...full, HG_FAKE_ACCOUNT_LINES: '0' }, first: oldBox }, 1],
    'full-old-box-by-hand': [{ knobs: { ...full, ...slower }, first: oldBox }, 'keys'],
    trust: [{ knobs: { ...full, HG_FAKE_ACCOUNT_TRUST: '1' } }, 1],
    'trust-by-hand': [{ knobs: { ...full, ...slower, HG_FAKE_ACCOUNT_TRUST: '1' } }, 'keys'],
    work: [{ knobs: { ...full, HG_FAKE_ACCOUNT_WORK: '1' } }, 1],
    'work-goes-on-elsewhere': [{ knobs: { ...full, HG_FAKE_ACCOUNT_WORK: '1' } }, 2],
    'work-inline': [{ knobs: { ...slow, HG_FAKE_ACCOUNT_WORK: '1' } }, 1],
    'work-by-hand': [{ knobs: { ...full, ...slower, HG_FAKE_ACCOUNT_WORK: '1' } }, 'keys'],
    // Neither row says "exit" here, only the title does.
    worktree: [{ knobs: { ...full, HG_FAKE_ACCOUNT_WORKTREE: '1', HG_FAKE_ACCOUNT_LINES: '0' } }, 1],
    'worktree-removed': [{ knobs: { ...slow, HG_FAKE_ACCOUNT_WORKTREE: '1', HG_FAKE_ACCOUNT_LINES: '0' } }, 2],
  }).map(async ([label, [how, by]]) => {
    const left = home(label);
    const name = await asking(`sh-${label}`, { ...how, then: left.shell });
    const sent = await message(name, HARM);
    assert.match(sent.body.blockedBy, /^(modal|trust)$/, `${label}: ${JSON.stringify(sent.body)}`);
    if (by === 'keys') await post(`/v1/sessions/${name}/keys`, { keys: ['Enter'] });
    else assert.equal((await answer(name, by)).status, 200, label);
    await until(`${label}: the shell`, () => /root@box:~#\s*$/.test(paneOf(name).trimEnd()));
    assert.match((await over(name)).lastError || '', /claude is not running in this session/, label);
    await wait(700);
    assert.equal(left.notes(), 'a line of mine\n', `${label}: the shell ran the message`);
    assert.ok(!paneOf(name).includes('please rewrite'), `${label}: nor was it typed there`);
    assert.match(takenIn(name).join(), /^(Exit Claude Code|No, exit|1\. Exit and stop tasks|2\. Move to background and exit|1\. Keep worktree .*|2\. Remove worktree .*)$/, label);
  }));
});

test('nor to the shell a plain "/exit" leaves, when it was typed while the message waited', async () => {
  await withDaemon();
  const left = home('exit');
  const name = `${PFX}-exit`;
  // A box on the alternate screen, the cursor in it; Enter ends it the way Claude Code ends (slash-menu/README.md).
  const rule = '─'.repeat(78);
  sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24',
    `printf '\\033[?1049h\\033[2J\\033[H%s\\n❯ \\0337\\n%s\\n  ? for shortcuts\\0338' '${rule}' '${rule}'; read -r _; `
    + `printf '\\033[?1049l\\nResume this session with:\\nclaude --resume 0123\\n'; sleep 1.5${left.shell}`]);
  await until('the box', () => paneOf(name).includes('❯'));
  await post(`/v1/sessions/${name}/keys`, { text: '/exit' });
  await until('the draft', () => paneOf(name).includes('❯ /exit'));
  assert.equal((await message(name, HARM)).body.blockedBy, 'draft');
  await post(`/v1/sessions/${name}/keys`, { keys: ['Enter'] });
  assert.match((await over(name)).lastError || '', /claude is not running in this session/);
  await until('the shell', () => /root@box:~#\s*$/.test(paneOf(name).trimEnd()));
  await wait(700);
  assert.deepEqual([left.notes(), paneOf(name).includes('please rewrite')], ['a line of mine\n', false]);
});

test('once that shell is at its prompt, what is started there gets its messages at once, whatever it is called', async () => {
  await withDaemon();
  const name = await asking('prompt', { knobs: { HG_FAKE_ACCOUNT_GONE: '1', HG_FAKE_ACCOUNT_LINES: '0' }, then: home('prompt').shell });
  await message(name, HARM);
  await answer(name, 1);
  assert.match((await over(name)).lastError || '', /claude is not running in this session/);
  enter(name, overThere('prompt', `env HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${name}.submitted`)} ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-claude-bp.js')}`));
  await until('the box there', () => paneOf(name).includes('[fake-bp]'));
  assert.equal((await message(name, 'one')).body.delivered, true);
  await until('the message', () => submittedIn(name).length);
  assert.deepEqual(submittedIn(name), ['one']);
});

test('a message that waited goes out once the folder is trusted, or once Claude Code is told to stay', async () => {
  await withDaemon();
  await Promise.all([['HG_FAKE_ACCOUNT_TRUST', /^Yes, I trust/], ['HG_FAKE_ACCOUNT_WORK', /^Stay$/]].map(async ([asks, row]) => {
    const name = await asking(asks, { knobs: { [asks]: '1' } });
    await message(name, HARM);
    const { prompt } = (await api(`/v1/sessions/${name}/screen`)).body;
    assert.equal((await answer(name, prompt.options.find((o) => row.test(o.label)).number)).status, 200);
    await until('the message', () => submittedIn(name).length);
    assert.deepEqual([submittedIn(name), takenIn(name).length], [[HARM], 1]);
  }));
});

test('where the box cannot be told from a picture at once, the message waits a while longer, and only a shell never gets it', async () => {
  await withDaemon();
  const program = path.join(__dirname, 'fixtures', 'fake-claude-bp.js');
  // An earlier run's box, over a shell whose prompt nothing knows for one, something of its own in the background.
  const overOldBox = async (label, knobs, { shell, ps1 = '➜  orchard ', there } = {}) => {
    const left = home(label, ps1, shell);
    const full = { HG_FAKE_ACCOUNT_FULLSCREEN: '1', HG_FAKE_ACCOUNT_LINES: '0', ...knobs };
    const name = await asking(label, there ? {
      knobs: full, by: (cmd) => { fs.writeFileSync(path.join(tmp, `${label}.sh`), `cat ${OLD_BOX}\n${cmd}${left.shell}\n`); return overThere(label, `sh ${path.join(tmp, `${label}.sh`)}`); },
    } : { first: `cat ${OLD_BOX}; sleep 600 & `, knobs: full, then: left.shell });
    await message(name, HARM);
    await answer(name, 1);
    await until('the old box', () => paneOf(name).includes('auto mode on'));
    return { name, left, at: Date.now() };
  };
  // The same in the inline view, where what it asked goes from under that box as it ends; and `claude` is what something else there is called.
  const namesake = async (label, how) => {
    const left = home(label, '➜  orchard ');
    const name = await asking(label, { ...how, knobs: { HG_FAKE_ACCOUNT_ABOVE: '1', HG_FAKE_ACCOUNT_GONE: '1', HG_FAKE_ACCOUNT_LINES: '0' }, then: left.shell });
    await message(name, HARM);
    await answer(name, 1);
    await until('the old box alone', () => !paneOf(name).includes(QUESTION));
    return { name, left };
  };
  const tidiesUp = (cmd) => { const it = path.join(tmp, 'claude'); fs.writeFileSync(it, `#!/bin/bash\n${cmd}\nsleep 30\n`, { mode: 0o755 }); return it; };
  const [unread, again, gone, going, helper, script, ...shells] = await Promise.all([
    // Its top rule has something in it that no reading knows.
    asking('unread', { knobs: { HG_FAKE_ACCOUNT_LABEL: '備份' } }).then(async (name) => { await message(name, 'one'); await answer(name, 4); return name; }),
    // Asked on the alternate screen; the Claude Code started after it in the same pane draws on the other one.
    asking('again', { knobs: { HG_FAKE_ACCOUNT_FULLSCREEN: '1' }, then: `; HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${PFX}-again.submitted`)} bash -c 'exec -a claude ${process.execPath} ${program}'` })
      .then(async (name) => { await message(name, 'two'); await answer(name, 1); return name; }),
    overOldBox('gone').then(async (it) => {
      await until('that shell', () => paneOf(it.name).trimEnd().endsWith('➜  orchard'));
      assert.ok(paneOf(it.name).includes('❯'), 'the box is still in the picture');
      return it;
    }),
    // It takes its time to end, off its screen already.
    overOldBox('going', { HG_FAKE_ACCOUNT_EXIT_MS: '30000' }),
    // A helper that was left in the background and reads nothing, and somebody's own script, which has something to do after the real one.
    namesake('helper', { first: "bash -c 'exec -a claude sleep 600' & " }),
    namesake('script', { by: tidiesUp }),
    // Shells that this host has no name for, or cannot see, whose prompt is as far in as Claude Code's own rows.
    overOldBox('nosh', {}, { shell: path.join(tmp, 'bin', 'nosh'), ps1: ' root@box  ~/orchard  ' }),
    overOldBox('there', {}, { there: true, ps1: ' root@box  ~/orchard  ' }),
  ]);
  await until('both messages', () => submittedIn(unread).length && submittedIn(again).length, 20_000);
  assert.deepEqual([submittedIn(unread), submittedIn(again)], [['one'], ['two']]);
  await wait(gone.at + 12_000 - Date.now());
  for (const it of shells) assert.ok(paneOf(it.name).includes('root@box  ~/orchard'), `${it.name}: the shell is there`);
  for (const it of [gone, going, helper, script, ...shells]) {
    assert.deepEqual([it.left.notes(), paneOf(it.name).includes('please rewrite')], ['a line of mine\n', false], it.name);
    // A shell that is known by its name is alone in the first and the third: there the sender is told, whatever its prompt.
    const { queued, blockedBy, lastError } = await typingOf(it.name);
    assert.deepEqual([queued, blockedBy, /not running in this session, only a shell/.test(lastError || '')], [gone, helper].includes(it) ? [0, null, true] : [1, 'modal', false], it.name);
  }
});

test('on another machine, an earlier run\'s box above the question says nothing of what was answered', async () => {
  await withDaemon();
  const knobs = { HG_FAKE_ACCOUNT_ABOVE: '1', HG_FAKE_ACCOUNT_GONE: '1', HG_FAKE_ACCOUNT_LINES: '0' };
  const far = async (label, option) => {
    const left = home(label, ' root@box  ~/orchard  ');
    const file = path.join(tmp, `${label}.sh`);
    const name = await asking(label, { knobs, by: (cmd) => { fs.writeFileSync(file, `${cmd}${left.shell}\n`); return overThere(label, `sh ${file}`); } });
    await message(name, HARM);
    assert.equal((await answer(name, option)).status, 200);
    return { name, left };
  };
  const [ended, goesOn] = await Promise.all([far('far-ended', 1), far('far-goes-on', 4)]);
  await until('the shell there', () => paneOf(ended.name).includes('root@box  ~/orchard'));
  assert.ok(paneOf(ended.name).includes('❯'), 'under that box');
  await until('the message', () => submittedIn(goesOn.name).length);
  await wait(3_000);
  assert.deepEqual([submittedIn(goesOn.name), ended.left.notes(), paneOf(ended.name).includes('please rewrite'), (await typingOf(ended.name)).queued],
    [[HARM], 'a line of mine\n', false, 1]);
});

test('whoever has the pane by the time that is looked at is not taken for the one that asked, and one that is known to have asked still is', async () => {
  await withDaemon();
  const left = home('late-facts', ' root@box  ~/orchard  ', path.join(tmp, 'bin', 'nosh'));
  const [name, known] = await Promise.all([
    asking('late-facts', { knobs: { HG_FAKE_ACCOUNT_LINES: '0' }, then: `; clear; cat ${OLD_BOX}${left.shell}` }),
    asking('late-known', { knobs: { HG_FAKE_ACCOUNT_NAME: 'helper' } }),
  ]);
  await api(`/v1/sessions/${known}/screen`);             // who asks there is known by now, and is looked up again later
  const before = await until('that', () => factsAsked(known));
  sh(['send-keys', '-t', `=${known}:`, 'Up']);
  await wait(5_200);
  fs.writeFileSync(path.join(tmp, 'late'), '');
  try {
    const sent = message(name, HARM);                  // the first look at the question, and at who reads that pane a second later
    let seen;
    let next = 0;                                       // the daemon counts its five seconds from the end of its last look
    await until('both looks', () => {
      const looked = factsAsked(known) > before;
      if (!looked && Date.now() >= next) { next = Infinity; seen = api(`/v1/sessions/${known}/screen`).finally(() => { next = Date.now() + 200; }); }
      return factsAsked(name) && looked;
    });
    for (const n of [name, known]) sh(['send-keys', '-t', `=${n}:`, 'Enter']);
    await until('the shell', () => paneOf(name).includes('root@box  ~/orchard'));
    assert.equal((await sent).body.blockedBy, 'modal');
    await seen;
    await wait(1_200);                                 // for a look that nobody waits for
  } finally { fs.unlinkSync(path.join(tmp, 'late')); }
  assert.deepEqual(takenIn(known), [GO_ON]);
  await message(known, 'one');
  await until('the message', () => submittedIn(known).length);
  await wait(2_500);
  assert.deepEqual([left.notes(), paneOf(name).includes('please rewrite'), (await typingOf(name)).queued], ['a line of mine\n', false, 1]);
});

test('asked again at once and on another screen, it is that question the message waits for', async () => {
  await withDaemon();
  const left = home('asks-twice', '➜  orchard ', path.join(tmp, 'bin', 'nosh'));
  // Whether the folder is trusted on the terminal's own screen, under an earlier run's box, and which account it is on the other.
  const name = await asking('asks-twice', { knobs: {
    HG_FAKE_ACCOUNT_TRUST: 'first', HG_FAKE_ACCOUNT_ABOVE: '1', HG_FAKE_ACCOUNT_FULLSCREEN: '1', HG_FAKE_ACCOUNT_LINES: '0', HG_FAKE_ACCOUNT_EXIT_MS: '5000',
  }, then: left.shell });
  assert.equal((await message(name, HARM)).body.blockedBy, 'trust');
  assert.match((await answer(name, 2)).body.label, /^Yes, I trust/);
  await until('the next question', () => paneOf(name).includes(QUESTION));
  assert.equal((await answer(name, 1)).body.label, 'Exit Claude Code');
  await until('that shell', () => paneOf(name).trimEnd().endsWith('➜  orchard'));
  await wait(1_500);
  assert.deepEqual([left.notes(), paneOf(name).includes('please rewrite'), (await typingOf(name)).queued], ['a line of mine\n', false, 1]);
});

test('after the lines it ends with, a program of any name may take the message under a box, and the login shell never', async () => {
  await withDaemon();
  const box = path.join(__dirname, 'fixtures', 'fake-claude-bp.js');
  const lines = "printf '\\nResume this session with:\\nclaude --resume 0123\\n'";
  const nosh = path.join(tmp, 'bin', 'nosh');
  const start = (suffix, cmd) => { const name = `${PFX}-${suffix}`; sh(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', cmd]); return name; };
  // On another machine, where one ended and another is started: the session's own program is the way there.
  const there = start('ended-there', overThere('ended-there', `${lines}; sleep 3; env HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${PFX}-ended-there.submitted`)} ${process.execPath} ${box}`));
  // Here, the login shell has a name that is on no list. While nobody looks, one comes and goes that leaves its box and says nothing.
  const left = home('ended-here', ' root@box  ~/orchard  ', nosh);
  const here = start('ended-here', `${lines}; sleep 3; clear; cat ${OLD_BOX}; export SHELL=${nosh}${left.shell}`);
  await Promise.all([[there, 'one'], [here, HARM]].map(async ([name, text]) => {
    await until('the lines', () => paneOf(name).includes('--resume 0123'));
    assert.equal((await message(name, text)).body.blockedBy, 'modal', name);
  }));
  await until('the message there', () => submittedIn(there).length);
  await until('the shell here', () => paneOf(here).includes('root@box  ~/orchard'));
  await wait(4_000);
  assert.deepEqual([submittedIn(there), left.notes(), paneOf(here).includes('please rewrite'), (await typingOf(here)).queued], [['one'], 'a line of mine\n', false, 1]);
});

test('however Claude Code was started, the message goes out once its prompt is back', async () => {
  await withDaemon();
  const asks = `${process.execPath} ${FAKE}`;
  const box = `${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-claude-bp.js')}`;
  const ways = {
    'with no terminal of its own': (cmd) => `setsid -w ${cmd}`,
    'on one of its own': (cmd) => `script -qec '${cmd}' /dev/null`,
    'where this host cannot see it': elsewhere,
    'under another name': (cmd) => `HG_FAKE_ACCOUNT_NAME=helper ${cmd}`,
  };
  // Started as the apps start it, or in a script, a shell has the pane with it, and only waits.
  const forms = {
    'started with the session, where this host cannot see it': { by: elsewhere },
    'started with the session, under another name': { first: 'sleep 600 & ', knobs: { HG_FAKE_ACCOUNT_NAME: 'helper' } },
    'started with the session, no terminal of its own, and no other program': { by: (cmd) => `setsid ${cmd}` },
    'in a script, on another machine': {
      by: (cmd) => { fs.writeFileSync(path.join(tmp, 'way.sh'), `${overThere('way', cmd)}\necho done\n`); return `bash ${path.join(tmp, 'way.sh')}`; },
    },
  };
  // One right after the other, each asked and answered at once: who asks is looked up for that very one.
  const started = [];
  for (const [how, form] of Object.entries(forms)) {
    const name = await asking(`form-${started.length}`, { ...form, then: home(`form-${started.length}`, '➜  orchard ').shell });
    await message(name, how);
    assert.equal((await answer(name, 4)).status, 200, how);
    started.push([how, name]);
  }
  await Promise.all(started.map(async ([how, name]) => {
    await until(how, () => submittedIn(name).length);
    assert.deepEqual(submittedIn(name), [how]);
  }).concat(Object.entries(ways).flatMap(([how, by], i) => [
    (async () => {
      const name = await typedIn(`way-${i}`, by(asks));
      await askedIn(name);
      await message(name, how);
      assert.equal((await answer(name, 4)).status, 200, how);
      await until(how, () => submittedIn(name).length);
      assert.deepEqual(submittedIn(name), [how]);
    })(),
    // Another one ended there before, and only then is this one started.
    (async () => {
      const name = await typedIn(`way-again-${i}`, "printf '\\nResume this session with:\\nclaude --resume 0123\\n'", path.join(tmp, 'bin', 'nosh'));
      await until('the lines of the one before', () => /--resume 0123\n+➜ {2}orchard$/.test(paneOf(name).trimEnd()));
      assert.equal((await message(name, how)).body.blockedBy, 'modal', how);
      enter(name, by(i < 2 ? `bash -c "exec -a claude ${box}"` : box));
      await until(`${how}, again`, () => submittedIn(name).length);
      assert.deepEqual(submittedIn(name), [how]);
    })(),
  ])));
});

test('what "Change login" opens is not given the message either, and the message goes out once the prompt is back', async () => {
  await withDaemon();
  const code = path.join(tmp, 'code');
  const name = await asking('signin', { knobs: { HG_FAKE_ACCOUNT_CODE: code } });
  const text = 'and what about the other two files?';
  await post(`/v1/sessions/${name}/keys`, { text, keys: ['Enter'] });
  const { prompt } = (await api(`/v1/sessions/${name}/screen`)).body;
  assert.equal((await post(`/v1/sessions/${name}/answer`, { option: 2, fingerprint: prompt.fingerprint })).body.label, 'Change login');
  await until('the sign-in', () => paneOf(name).includes('Paste code here'));
  await wait(1_500);
  assert.equal(readOr(code), '');
  const waiting = (await api(`/v1/sessions/${name}/typing`)).body;
  assert.deepEqual([waiting.queued, waiting.blockedBy], [1, 'modal']);
  // The person's own code goes in from the Screen tab meanwhile, ahead of the message that waits.
  await post(`/v1/sessions/${name}/keys`, { text: 'the-code' });
  await until('the code', () => paneOf(name).includes('>the-code'));
  await post(`/v1/sessions/${name}/keys`, { keys: ['Enter'] });
  await until('it is entered', () => readOr(code) === 'the-code\n');
  await post(`/v1/sessions/${name}/keys`, { keys: ['Enter'] });
  await until('the message', () => submittedIn(name).length);
  assert.deepEqual([submittedIn(name), readOr(code)], [[text], 'the-code\n']);
});

test('an answer takes the row that was chosen, however late the caret moves', async () => {
  await withDaemon();
  const picks = [[2, 'Change login'], [3, 'Copy to sam.placeho@example.org and continue'], [4, GO_ON]];
  await Promise.all([250, 400].flatMap((lag) => picks.map(async ([option, label]) => {
    const name = await asking(`late-${lag}-${option}`, { knobs: { HG_FAKE_ACCOUNT_LAG_MS: String(lag) } });
    const { prompt } = (await api(`/v1/sessions/${name}/screen`)).body;
    const r = await post(`/v1/sessions/${name}/answer`, { option, fingerprint: prompt.fingerprint });
    assert.equal(r.status, 200, JSON.stringify(r.body));
    await until(`${label} after ${lag} ms`, () => takenIn(name).length);
    assert.deepEqual(takenIn(name), [label], `${lag} ms late`);
  })));
});

test('an answer to another question than the one on screen presses nothing', async () => {
  await withDaemon();
  const name = await asking('stale');
  const { status, body } = await post(`/v1/sessions/${name}/answer`, { option: 1, fingerprint: 'deadbeef0000' });
  assert.equal(status, 409);
  assert.equal(body.reason, 'changed');
  await wait(500);
  assert.deepEqual(takenIn(name), []);
});

test('while tmux gives no picture of the pane, what was asked last stands', async () => {
  await withDaemon();
  const name = await asking('blind');
  await message(name, HARM);
  fs.writeFileSync(path.join(tmp, 'blind'), '');
  try { await wait(2_500); } finally { fs.unlinkSync(path.join(tmp, 'blind')); }
  await wait(700);
  assert.deepEqual([takenIn(name), (await typingOf(name)).queued], [[], 1]);
});

const GIVEN_BACK = /has not come back to its prompt .* was not typed/;

test('when the prompt does not come back a message is given back as an error, and nothing that waits is typed after it', async () => {
  await withDaemon(SOON);
  // An earlier prompt box stands above the sign-in, or above the shell that is left, whose own prompt looks like one.
  const code = path.join(tmp, 'code-late');
  const lefts = [];
  const nosh = path.join(tmp, 'bin', 'nosh');
  const leave = (label) => { lefts.push(home(label, '❯ ', nosh)); return lefts.at(-1).shell; };
  const inline = { HG_FAKE_ACCOUNT_LINES: '0' };
  const signIn = await asking('late', { knobs: { HG_FAKE_ACCOUNT_CODE: code, HG_FAKE_ACCOUNT_ABOVE: '1' } });
  const shell = await asking('late-shell', { knobs: { ...inline, HG_FAKE_ACCOUNT_FULLSCREEN: '1' }, first: `cat ${OLD_BOX}; sleep 600 & `, then: leave('late') });
  // The person clears the screen of that shell, which has something of its own in the background, or nothing.
  const cleared = await asking('late-clear', { knobs: inline, first: 'sleep 600 & ', then: leave('late-clear') });
  const alone = await asking('late-alone', { knobs: inline, then: leave('late-alone') });
  // Claude Code goes on, and is stopped before it is seen to: it runs, and the shell it was typed in has the pane.
  const stopped = await typedIn('late-stopped', `${process.execPath} ${FAKE}`, nosh);
  await askedIn(stopped);
  const clear = (name) => enter(name, 'clear');
  const all = [[signIn, 2], [shell, 1], [cleared, 1, clear], [alone, 1, clear], [stopped, 4, (name) => process.kill(childOf(name), 'SIGSTOP')]];
  await Promise.all(all.map(async ([name, row, then = () => { }]) => {
    assert.equal((await message(name, HARM)).body.blockedBy, 'modal');
    await wait(6_000);
    assert.equal((await typingOf(name)).queued, 1, 'while the question itself is up it waits as long as it takes');
    await answer(name, row);
    await wait(500);
    then(name);
    await wait(2_500);
    await message(name, `${HARM}, all of them`);
    const one = await until('the first is given back', async () => { const t = await typingOf(name); return t.lastError && t; });
    assert.match(one.lastError, GIVEN_BACK);
    await wait(1_000);
    const two = await typingOf(name);
    assert.deepEqual([two.queued, two.lastError], [1, one.lastError], 'the second waits its own time, and the error stands');
    await message(name, HARM);                          // sent again, as the error asks
    await until('they are given back too', async () => (await typingOf(name)).queued === 0);
    assert.match((await typingOf(name)).lastError, GIVEN_BACK);
  }));
  assert.deepEqual([readOr(code), ...lefts.map((l) => l.notes())], ['', ...lefts.map(() => 'a line of mine\n')]);
  assert.ok(paneOf(stopped).trimEnd().endsWith('➜  orchard') && !fs.existsSync(path.join(tmp, 'notes.txt')), 'the shell in front of it has run nothing');
  assert.ok(!all.map(([name]) => paneOf(name)).join('').includes('please rewrite'), 'nor is it typed anywhere');
});

test('one sent after that goes in under a box no reading knows, ahead of what waits still, and so do those after a later dialog', async () => {
  await withDaemon(SOON);
  const label = { HG_FAKE_ACCOUNT_LABEL: '備份' };
  await Promise.all([{ knobs: label }, { knobs: label, by: elsewhere }, { knobs: { ...label, HG_FAKE_ACCOUNT_NAME: 'helper' } }].map(async (how, i) => {
    const dialog = path.join(tmp, `unknown-box-${i}.dialog`);
    const name = await asking(`unknown-box-${i}`, { ...how, knobs: { ...how.knobs, HG_FAKE_DIALOG_FILE: dialog, HG_FAKE_DIALOG_OUT: `${dialog}.out` } });
    await message(name, 'one');
    await answer(name, 4);
    await wait(3_400);                                  // its five seconds end well before the ten of the mark, also on a slow host
    await message(name, 'waits its own time');
    await until('the first is given back', async () => GIVEN_BACK.test((await typingOf(name)).lastError || ''));
    await message(name, 'one, again');
    await until('that one', () => submittedIn(name).length);
    assert.equal((await typingOf(name)).queued, 1, `${i}: the other waits still`);
    await until('the other is given back', async () => (await typingOf(name)).queued === 0);
    assert.match((await typingOf(name)).lastError, GIVEN_BACK, 'and its sender is told');
    assert.deepEqual(submittedIn(name), ['one, again']);
    // It asks for a permission, as it does all day.
    fs.writeFileSync(dialog, '');
    await until('the dialog', () => paneOf(name).includes('Do you want to proceed'));
    assert.equal((await message(name, 'two')).body.blockedBy, 'modal');
    await wait(1_000);
    sh(['send-keys', '-t', `=${name}:`, 'Enter']);
    await until(`${i}: what was sent meanwhile, soon after the answer`, () => submittedIn(name).length === 2, 3_500);
    assert.deepEqual(submittedIn(name), ['one, again', 'two']);
  }));
});

test('nor does it go in there while tmux gives no picture: a shell may be what is left', async () => {
  await withDaemon(SOON);
  const left = home('blind-box', '➜  orchard ', path.join(tmp, 'bin', 'nosh'));
  const name = await asking('blind-box', { knobs: { HG_FAKE_ACCOUNT_LABEL: '備份' }, then: left.shell });
  await message(name, 'one');
  await answer(name, 4);
  await until('the first is given back', async () => GIVEN_BACK.test((await typingOf(name)).lastError || ''));
  await api(`/v1/sessions/${name}/screen`);             // a look at that box, under which it may go in
  fs.writeFileSync(path.join(tmp, 'blind'), '');
  try {
    process.kill(childOf(name), 'SIGKILL');
    await until('that shell', () => paneOf(name).trimEnd().endsWith('➜  orchard'));
    await message(name, HARM);
    await wait(2_000);
  } finally { fs.unlinkSync(path.join(tmp, 'blind')); }
  await wait(700);
  assert.deepEqual([left.notes(), paneOf(name).includes('please rewrite'), (await typingOf(name)).queued], ['a line of mine\n', false, 1]);
});

test('a digit typed at the question does not keep what is sent after it waiting for good', async () => {
  await withDaemon(SOON);
  const name = await asking('digit', { knobs: { HG_FAKE_ACCOUNT_CODE: path.join(tmp, 'code-digit') } });
  assert.equal((await post(`/v1/sessions/${name}/keys`, { text: '2' })).body.blockedBy, 'modal');
  await message(name, HARM);
  await answer(name, 2);
  await until('both are given back', async () => (await typingOf(name)).queued === 0);
  assert.match((await typingOf(name)).lastError, GIVEN_BACK);
});

test('that time is the message\'s own: one sent long after the answer goes out, and a later dialog holds it as any does', async () => {
  await withDaemon(SOON);
  const dialog = path.join(tmp, 'later-dialog');
  const by = (suffix, more = {}) => asking(suffix, { knobs: { HG_FAKE_DIALOG_FILE: `${dialog}-${suffix}`, HG_FAKE_DIALOG_OUT: `${dialog}-${suffix}.out`, ...more } });
  const [plain, held, ended] = await Promise.all([by('long-after'), by('later-dialog'), by('its-name')]);
  // An app has looked at the question, and it is answered at a terminal; nobody looks again.
  for (const name of [plain, held, ended]) await api(`/v1/sessions/${name}/screen`);
  for (const name of [plain, held]) { sh(['send-keys', '-t', `=${name}:`, 'Up']); await wait(150); sh(['send-keys', '-t', `=${name}:`, 'Enter']); }
  // A session of the same name, made at a terminal, was asked nothing.
  sh(['kill-session', '-t', `=${ended}`]);
  await wait(1_100);                                   // tmux tells their ages apart by the second
  sh(['new-session', '-d', '-s', ended, '-c', tmp, '-x', '80', '-y', '24',
    `env HG_FAKE_CLAUDE_OUT=${path.join(tmp, `${ended}.submitted`)} ${process.execPath} ${path.join(__dirname, 'fixtures', 'fake-claude-bp.js')}`]);
  fs.writeFileSync(`${dialog}-later-dialog`, '');
  await until('the dialog', () => paneOf(held).includes('Do you want to proceed'));
  await wait(5_500);
  await message(plain, 'one');
  assert.equal((await message(held, 'two')).body.blockedBy, 'modal');
  assert.equal((await message(ended, 'three')).body.delivered, true, 'at once');
  assert.equal((await post(`/v1/sessions/${held}/keys`, { text: '2' })).body.blockedBy, 'modal', 'nor is a key of the Screen tab typed into it');
  await wait(6_000);
  assert.equal((await typingOf(held)).queued, 2, 'both wait for as long as it is up');
  sh(['send-keys', '-t', `=${held}:`, 'Enter']);
  await until('all three', () => [plain, held, ended].every((n) => submittedIn(n).length));
  await until('the key, after them', () => /^❯ 2$/m.test(paneOf(held)));
  assert.deepEqual([plain, held, ended].map(submittedIn), [['one'], ['two'], ['three']]);
});

test('an arrow that has arrived is owed no more, wherever the caret stands by then', async () => {
  await withDaemon(SOON);
  // An answer waits 0.7 s for its arrow, and a look of tmux's more. This one takes effect after 3 s.
  const name = await asking('arrived', { knobs: { HG_FAKE_ACCOUNT_LAG_MS: '3000', HG_FAKE_ACCOUNT_LAG_KEYS: '1' } });
  const caret = () => paneOf(name).split('\n').find((l) => /^ +❯ /.test(l)).trim();
  assert.equal((await answer(name, 2)).status, 409, 'it gives up too early');
  await until('the arrow', () => caret() === '❯ Change login');
  await wait(600);
  await api(`/v1/sessions/${name}/screen`);              // an app looks, and its person moves the caret back
  sh(['send-keys', '-t', `=${name}:`, 'Up']);
  await until('the way back', () => caret() === '❯ Exit Claude Code');
  const look = await took(() => api(`/v1/sessions/${name}/screen`));      // an answer is five of these and a key
  const all = await took(async () => { await answer(name, 1); await until('the row', () => takenIn(name).length); });
  assert.deepEqual([takenIn(name), all < relativeBound(look, { floorMs: 5_000, factor: 8 })], [['Exit Claude Code'], true]);
});

test('an arrow that comes after its answer was given up is not taken for the next answer\'s', async () => {
  await withDaemon(SOON);
  // Every key takes effect 3 s late; an answer waits 0.7 s for its own, and a look of tmux's more.
  await Promise.all([['Change login', 2], ['Copy to sam.placeho@example.org and continue', 3], ['Exit Claude Code', 1]].map(async ([label, option]) => {
    const name = await asking(`twice-${option}`, { knobs: { HG_FAKE_ACCOUNT_LAG_MS: '3000' } });
    assert.equal((await answer(name, option === 1 ? 2 : option)).status, 409, 'the first one gives up');
    let last;
    for (let i = 0; i < 40 && (!last || last.status !== 200); i++) last = await answer(name, option);
    assert.equal(last.status, 200, JSON.stringify(last.body));
    await until(label, () => takenIn(name).length);
    assert.deepEqual(takenIn(name), [label]);
  }));
});

test('the journal of all that says what was answered, and neither of the two addresses', () => {
  const journal = readOr(path.join(tmp, 'daemon.log'));
  for (const row of ['1 by arrows (Exit Claude Code)', '2 by arrows (Change login)', '3 by arrows (Copy to … and continue)', "4 by arrows (Continue, and don't ask again for … → …)"]) {
    assert.ok(journal.includes(` <- ${row}\n`), row);
  }
  assert.doesNotMatch(journal, /placeho/);
});
