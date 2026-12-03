'use strict';
// One name per session: every huginn launch passes `--name <tmux name>` (a
// project member `<slug>/<role>`), only to a Claude Code known to take it, with
// exactly one `--name` and nothing a hostile name can inject; Claude Code's own
// name is joined back by sessionId only; a /rename title is a description.
//
// SAFETY: pure. No daemon, no tmux server: `cc` runs against stub `tmux` and
// `claude` executables in a scratch directory, which only write down their
// arguments. Nothing reads the real ~/.claude.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const rt = require('../lib/runtime');
const sessreg = require('../lib/session-registry');
const archive = require('../lib/archive');
const names = require('../lib/session-names');
const { readTranscript, transcriptHead } = require('../lib/transcript');

const ID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';
const HOSTILE = ['say "hi"', '$(touch /tmp/x)', '`id`', 'two words', 'a;b', '-lead', '--help', '=x'];
// The only names no launch passes (D13 fix b): a control character, blanks, absurd length.
const REFUSED = ['a\nb', '', '   ', 'n'.repeat(201)];
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'huginn-names-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));

const count = (s, word) => String(s).split(/\s+/).filter((w) => w === word).length;

test('--name only for a Claude Code known to take it: 2.1.258 on; older or unknown gets none', () => {
  assert.equal(rt.NAME_MIN_CLI, '2.1.258');
  assert.equal(rt.takesName('2.1.257'), false);
  assert.equal(rt.takesName('2.1.258'), true);
  assert.equal(rt.takesName('2.1.322'), true);
  assert.equal(rt.takesName('3.0.0'), true);
  for (const v of [null, undefined, '', 'unknown', 'garbage']) assert.equal(rt.takesName(v), false, String(v));
});

test('the replay strips every spelling of --name and puts exactly one back, at the head', () => {
  const want = ['--resume', ID, '--name', 'main'];
  assert.deepStrictEqual(rt.replayArgs(['--name', 'old', '--effort', 'high'], ID, { name: 'main' }), [...want, '--effort', 'high']);
  assert.deepStrictEqual(rt.replayArgs(['--name=old', '--model', 'opus'], ID, { name: 'main' }), [...want, '--model', 'opus']);
  assert.deepStrictEqual(rt.replayArgs(['-n', 'old', '--model', 'opus'], ID, { name: 'main' }), [...want, '--model', 'opus']);
  assert.deepStrictEqual(rt.replayArgs(['-nold'], ID, { name: 'main' }), want, 'an attached short value');
  assert.deepStrictEqual(rt.replayArgs(['-cn', 'old'], ID, { name: 'main' }), want, 'n inside a cluster of switches');
  assert.deepStrictEqual(rt.replayArgs(['-pnold', '--effort', 'low'], ID, { name: 'main' }), [...want, '-p', '--effort', 'low']);
  assert.deepStrictEqual(rt.replayArgs(['--name', '-x', '--name=b', '-n', 'c', '--resume', 'old'], ID, { name: 'main' }), want);
  // -d takes an optional value, so in `-dn` the n is its value, not --name.
  assert.deepStrictEqual(rt.replayArgs(['-dn'], ID, { name: 'main' }), [...want, '-dn']);
  // After `--` everything is a prompt, not a flag.
  assert.deepStrictEqual(rt.replayArgs(['--name', 'old', '--', '-n', 'x'], ID, { name: 'main' }), [...want, '--', '-n', 'x']);
  assert.deepStrictEqual(rt.replayArgs([], null, { name: 'web/lead' }), ['--name', 'web/lead']);
  for (const argv of [['--name', 'a'], ['--name=a'], ['-n', 'a'], ['-na'], ['-cna']]) {
    const cmd = rt.relaunchCommand(rt.replayArgs([...argv, '--name', 'b'], ID, { name: 'main' }));
    assert.equal(count(cmd, '--name'), 1, cmd);
    assert.ok(cmd.includes('--name main'), cmd);
  }
});

test('no usable name (old/unknown CLI, or a refused one): the replay is what it always was', () => {
  assert.deepStrictEqual(rt.replayArgs(['--name', 'old', '--effort', 'high'], ID), ['--resume', ID, '--name', 'old', '--effort', 'high']);
  for (const bad of REFUSED) {
    assert.deepStrictEqual(rt.replayArgs(['-n', 'old'], ID, { name: bad }), ['--resume', ID, '-n', 'old'], JSON.stringify(bad));
  }
});

test('the restore command carries one --name; a hostile name rides as one quoted word (names-quoted-launch runs them)', () => {
  const entry = { claudeSessionId: ID };
  assert.equal(sessreg.resumeCommand(entry, true, { name: 'main' }).command, `claude --resume ${ID} --name main; exec "$SHELL" -l`);
  assert.equal(sessreg.resumeCommand(entry, false, { name: 'main' }).command, 'claude --name main; exec "$SHELL" -l');
  assert.equal(sessreg.resumeCommand(entry, true, { name: 'api-refactor', autocompact: 200000 }).command,
    `claude --resume ${ID} --autocompact 200000 --name api-refactor; exec "$SHELL" -l`);
  assert.equal(sessreg.resumeCommand(entry, true, { name: 'a.b' }).command, `claude --resume ${ID} --name a.b; exec "$SHELL" -l`);
  for (const bad of REFUSED) {
    assert.equal(sessreg.resumeCommand(entry, true, { name: bad }).command, `claude --resume ${ID}; exec "$SHELL" -l`, JSON.stringify(bad));
  }
  // The quoting rule (D13 fix c): a quote, a backslash or a ! holds the name out of the launch.
  for (const held of ["it's", 'x\\y', 'hi!']) {
    assert.equal(sessreg.resumeCommand(entry, true, { name: held }).command, `claude --resume ${ID}; exec "$SHELL" -l`, held);
  }
  assert.equal(sessreg.resumeCommand(entry, true, { name: 'say "hi"' }).command, `claude --resume ${ID} --name 'say "hi"'; exec "$SHELL" -l`);
  assert.equal(sessreg.resumeCommand(entry, true, { name: '-lead' }).command, `claude --resume ${ID} --name=-lead; exec "$SHELL" -l`);
  for (const bad of HOSTILE) {
    assert.ok(sessreg.resumeCommand(entry, true, { name: bad }).command.endsWith(`${names.nameFlag(bad)}; exec "$SHELL" -l`), JSON.stringify(bad));
    assert.notEqual(names.nameFlag(bad), '', JSON.stringify(bad));
  }
  assert.equal(sessreg.resumeCommand(entry, true).command, `claude --resume ${ID}; exec "$SHELL" -l`, 'no name asked: as before');
});

test('the archive card names the session it was; a hostile name is quoted, a refused one left off', () => {
  assert.equal(archive.resumeCommand(ID, '/srv/app', 'api-refactor'), `cd '/srv/app' && claude --resume ${ID} --name api-refactor`);
  assert.equal(archive.resumeCommand(ID, null, 'main'), `claude --resume ${ID} --name main`);
  for (const bad of REFUSED) assert.equal(archive.resumeCommand(ID, null, bad), `claude --resume ${ID}`, JSON.stringify(bad));
  assert.equal(archive.resumeCommand(ID, null, 'two words'), `claude --resume ${ID} --name 'two words'`);
  const rec = archive.buildRecord({ claudeSessionId: ID, tmuxName: 'main', cwd: '/srv/app', launchName: 'main' });
  assert.equal(rec.resumeCommand, `cd '/srv/app' && claude --resume ${ID} --name main`);
  assert.equal(archive.buildRecord({ claudeSessionId: ID, tmuxName: 'main', cwd: '/srv/app' }).resumeCommand,
    `cd '/srv/app' && claude --resume ${ID}`, 'no launch name (old CLI): as before');
});

test('the transcript reader returns the last custom-title as its own field, beside the ai-title', () => {
  const file = path.join(tmp, `${ID}.jsonl`);
  const lines = [
    { type: 'ai-title', aiTitle: 'Fix the login page', sessionId: ID },
    { type: 'custom-title', customTitle: 'login work', sessionId: ID },
    { type: 'agent-name', agentName: 'login work', sessionId: ID },
    { type: 'custom-title', customTitle: 'main', sessionId: ID },
  ];
  fs.writeFileSync(file, `${lines.map((l) => JSON.stringify(l)).join('\n')}\n`);
  const t = readTranscript(file, { limit: 1 });
  assert.equal(t.title, 'Fix the login page');
  assert.equal(t.customTitle, 'main');
  assert.equal(transcriptHead(file).customTitle, 'main');
});

test('peerName: joined by sessionId only, live cli rows only, null when it is the tmux name', () => {
  const rows = [
    { sessionId: 'other', tmux: '/tmp/tmux-0/default,1,0', name: 'impostor', entrypoint: 'cli', alive: true },
    { sessionId: ID, name: 'project-8e', nameSource: 'derived', entrypoint: 'cli', alive: true },
  ];
  assert.equal(names.peerNameFor(rows, ID, 'main'), 'project-8e');
  // A row whose tmux field names the session but whose sessionId does not is never used.
  assert.equal(names.peerNameFor([rows[0]], ID, 'main'), null);
  assert.equal(names.peerNameFor(rows, 'other', 'main'), 'impostor', 'that row answers for ITS own session id');
  assert.equal(names.peerNameFor([{ ...rows[1], name: 'main' }], ID, 'main'), null, 'equal: null');
  assert.equal(names.peerNameFor([{ ...rows[1], entrypoint: 'sdk-cli' }], ID, 'main'), null, 'a -p run');
  assert.equal(names.peerNameFor([{ ...rows[1], entrypoint: undefined }], ID, 'main'), null, 'no entrypoint');
  assert.equal(names.peerNameFor([{ ...rows[1], alive: false }], ID, 'main'), null, 'dead');
  assert.equal(names.peerNameFor(rows, null, 'main'), null, 'no session id');
});

test('the description keeps a /rename title across a --name relaunch and ignores the session\'s own names', () => {
  // /rename T, then `--resume --name main`: custom-title.json still says T, the transcript's last says main.
  assert.equal(names.describeSession({ selfNames: ['main'], renamed: 'login work', customTitle: 'main', aiTitle: 'Fix login' }), 'login work');
  assert.equal(names.describeSession({ selfNames: ['main'], customTitle: 'main', aiTitle: 'Fix login' }), 'Fix login');
  assert.equal(names.describeSession({ selfNames: ['main'], renamed: 'main', customTitle: 'main', aiTitle: 'Fix login' }), 'Fix login');
  assert.equal(names.describeSession({ selfNames: ['web-core', 'web/core'], renamed: 'web/core', aiTitle: 'x' }), 'x', 'a project name');
  assert.equal(names.describeSession({ selfNames: ['main'], customTitle: 'login work', aiTitle: 'Fix login' }), 'login work', 'no file: the record');
  assert.equal(names.describeSession({ selfNames: ['main'] }), null);
});

test('the rename queues `/rename <new>` on the automated lane (held by a turn, a dialog and a draft); never a name with a control character', () => {
  const r = names.renameSend('api-refactor');
  assert.equal(r.text, '/rename api-refactor');
  assert.equal(r.opts.automated, true, 'the lane that waits for a turn boundary');
  assert.equal(r.opts.bareCaret, true, 'never pasted onto somebody\'s draft');
  assert.equal(r.opts.submit, true);
  for (const bad of REFUSED) assert.equal(names.renameSend(bad), null, JSON.stringify(bad));
});

// --- cc, against stub tmux and claude ---------------------------------------------
const CC = path.join(__dirname, '..', '..', 'bin', 'cc');

function ccWorld(layout) {
  const dir = fs.mkdtempSync(path.join(tmp, 'cc-'));
  const bin = path.join(dir, 'bin');
  fs.mkdirSync(bin);
  const log = path.join(dir, 'tmux.args');
  fs.writeFileSync(path.join(bin, 'tmux'), `#!/bin/sh\nfor a in "$@"; do printf '%s\\n' "$a"; done > '${log}'\n`, { mode: 0o755 });
  let real = null;
  if (layout.npm) {
    const pkg = path.join(dir, 'lib', 'node_modules', '@anthropic-ai', 'claude-code');
    fs.mkdirSync(path.join(pkg, 'bin'), { recursive: true });
    fs.writeFileSync(path.join(pkg, 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: layout.npm }));
    real = path.join(pkg, 'bin', 'claude.exe');
  } else if (layout.nativeDir) {
    fs.mkdirSync(path.join(dir, 'versions', layout.nativeDir), { recursive: true });
    real = path.join(dir, 'versions', layout.nativeDir, 'claude');
  } else if (layout.native) {
    fs.mkdirSync(path.join(dir, 'versions'), { recursive: true });
    real = path.join(dir, 'versions', layout.native);
  } else {
    real = path.join(dir, 'wrapper', 'claude');
    fs.mkdirSync(path.dirname(real), { recursive: true });
  }
  fs.writeFileSync(real, '#!/bin/sh\nexit 0\n', { mode: 0o755 });
  fs.symlinkSync(real, path.join(bin, 'claude'));
  return { dir, bin, log };
}

function runCc(world, args) {
  const env = { PATH: `${world.bin}:/usr/bin:/bin`, HOME: world.dir, HUGINN_WORKDIR: world.dir, TERM: 'dumb' };
  const r = spawnSync('bash', [CC, ...args], { env, encoding: 'utf8', timeout: 10000 });
  const argv = fs.existsSync(world.log) ? fs.readFileSync(world.log, 'utf8').split('\n').slice(0, -1) : null;
  return { status: r.status, argv, command: argv ? argv[argv.length - 1] : null };
}

test('cc: a new session runs `claude --name <session>` on a CLI that takes it, plain `claude` otherwise', () => {
  assert.equal(runCc(ccWorld({ npm: '2.1.322' }), ['main']).command, `claude --name 'main'; exec "$SHELL" -l`);
  assert.equal(runCc(ccWorld({ npm: '2.1.322' }), ['API-Refactor']).command, `claude --name 'api-refactor'; exec "$SHELL" -l`);
  assert.equal(runCc(ccWorld({ native: '2.1.300' }), ['main']).command, `claude --name 'main'; exec "$SHELL" -l`);
  // The same native shapes appd reads (runtime claudeVersionFromPath): a directory per version, a suffix.
  assert.equal(runCc(ccWorld({ nativeDir: '2.1.300' }), ['main']).command, `claude --name 'main'; exec "$SHELL" -l`, 'versions/<v>/claude');
  assert.equal(runCc(ccWorld({ native: '2.1.323-rc.1' }), ['main']).command, `claude --name 'main'; exec "$SHELL" -l`, 'a suffixed version');
  assert.equal(runCc(ccWorld({ native: '2.1.257' }), ['main']).command, 'claude; exec "$SHELL" -l', 'native, too old');
  assert.equal(runCc(ccWorld({ npm: '2.1.200' }), ['main']).command, 'claude; exec "$SHELL" -l', 'too old');
  assert.equal(runCc(ccWorld({}), ['main']).command, 'claude; exec "$SHELL" -l', 'version unknown');
});

test('cc: a hostile name never reaches tmux or a command line', () => {
  for (const bad of ["it's", 'x\\y', 'a!', '$(touch x)', '`id`', 'two words', 'a;b', 'a.b', '-lead']) {
    const r = runCc(ccWorld({ npm: '2.1.322' }), [bad]);
    assert.equal(r.status, 2, JSON.stringify(bad));
    assert.equal(r.argv, null, `${JSON.stringify(bad)}: tmux was called`);
  }
});
