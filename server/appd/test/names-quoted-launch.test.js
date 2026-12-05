'use strict';
// D13 fix b: every name the daemon can hold rides a launch as ONE quoted shell
// word (a name that starts with a dash as `--name=<name>`); only a control
// character, nothing but blanks or an absurd length is refused. Each launch
// command is RUN by `sh -c` with a stand-in `claude` that writes down its
// argv, so the proof is what a shell does with the string, not how it looks:
// the argv holds exactly one name, the one asked for, and no canary file that
// an injected command would make exists afterwards.
//
// SAFETY: pure, plus `sh -c` of the commands under test in a scratch dir, with
// a stand-in `claude` first on PATH that only records its argv; $SHELL is
// /bin/true, so the `exec "$SHELL" -l` tail ends at once. Nothing reads ~/.claude.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { budget } = require('./load-budget');

const names = require('../lib/session-names');
const rt = require('../lib/runtime');
const sessreg = require('../lib/session-registry');
const archive = require('../lib/archive');
const projects = require('../lib/projects');

const ID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';
const ch = (n) => String.fromCharCode(n);
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'huginn-names-q-'));
after(() => fs.rmSync(tmp, { recursive: true, force: true }));
const CANARY = path.join(tmp, 'canary');
const bin = path.join(tmp, 'bin');
fs.mkdirSync(bin);
const ARGV = path.join(tmp, 'argv.json');
fs.writeFileSync(path.join(bin, 'claude'),
  `#!${process.execPath}\nrequire('fs').writeFileSync(${JSON.stringify(ARGV)}, JSON.stringify(process.argv.slice(2)));\n`,
  { mode: 0o755 });

/** Every class of name the daemon can hold, by where it comes from. */
const PASSES = {
  'route names': ['main', 'api-refactor', '_x', 'a.b'],
  'project addresses': ['web/lead', 'rst/api'],
  'hand-made tmux names the registry restores': ['my notes', 'café ünï', '日本語', 'a+b@c', '~root', '*', '{a,b}', 'a=b', '%s', ' pad ', '=x', '%self'],
  'double quotes': ['say "hi"', '"', '"$(x)"'],
  'shell syntax': [`$(touch ${CANARY}-1)`, `\`touch ${CANARY}-2\``, `a;touch ${CANARY}-3`, `a|touch ${CANARY}-4`,
    `a&&touch ${CANARY}-5`, `a>${CANARY}-6`, '$HOME', '${HOME}', `"; touch ${CANARY}-7; "`],
  'a leading dash': ['-x', '--help', '-lead', '- x', '-', '--name=evil'],
  "the revive's suffixed names (54)": [`${'r'.repeat(50)}k3x9`],
  "adopted members' native names": ['Release notes for the new parser', 'Fix the login page (v2)'],
  'at the length cap': ['n'.repeat(200)],
};
const ALL = Object.values(PASSES).flat();
const REFUSED = ['', '   ', `a${ch(10)}b`, `a${ch(9)}b`, `a${ch(13)}`, `a${ch(0)}b`, `a${ch(0x1b)}[31m`, `a${ch(0x7f)}`,
  `a${ch(0x85)}b`, `a${ch(0xd800)}`, 'n'.repeat(201), null, undefined, 42];

/** What claude must receive for a name: `--name <n>`, or `--name=<n>` when it starts with a dash. */
const want = (n) => (n.startsWith('-') ? [`--name=${n}`] : ['--name', n]);

function runSh(command) {
  try { fs.unlinkSync(ARGV); } catch { /* none yet */ }
  // The spawn returns as soon as sh exits; the timeout is only the outer bound for a hung one, sized for a loaded
  // host (the full suite on 12-04 killed a healthy run at a flat 10 s while the box's cpu pressure was ~39).
  const r = spawnSync('/bin/sh', ['-c', command], {
    cwd: tmp, env: { PATH: `${bin}:/usr/bin:/bin`, SHELL: '/bin/true', HOME: tmp }, encoding: 'utf8', timeout: budget(10_000),
  });
  const why = r.error ? `${r.error.code || r.error.message}` : r.signal ? `killed by ${r.signal}` : '';
  return { status: r.status, argv: fs.existsSync(ARGV) ? JSON.parse(fs.readFileSync(ARGV, 'utf8')) : null, stderr: `${r.stderr || ''}${why ? ` [${why}]` : ''}` };
}
const canaries = () => fs.readdirSync(tmp).filter((f) => f.startsWith('canary'));
const nameWords = (argv) => argv.filter((a) => a === '--name' || a.startsWith('--name=') || a === '-n');

function proves(label, command, expected) {
  const r = runSh(command);
  assert.equal(r.status, 0, `${label}: sh failed: ${r.stderr}\n${command}`);
  assert.deepStrictEqual(r.argv, expected, `${label}\n${command}`);
  assert.deepStrictEqual(canaries(), [], `${label}: a command ran\n${command}`);
}

test('every class of name rides the reboot restore as one word, exactly once (resume, fresh, with a ceiling)', () => {
  for (const [cls, list] of Object.entries(PASSES)) {
    for (const n of list) {
      const label = `${cls}: ${JSON.stringify(n)}`;
      proves(label, sessreg.resumeCommand({ claudeSessionId: ID }, true, { name: n }).command, ['--resume', ID, ...want(n)]);
      proves(label, sessreg.resumeCommand({ claudeSessionId: ID }, false, { name: n }).command, want(n));
      proves(label, sessreg.resumeCommand({ claudeSessionId: ID }, true, { name: n, autocompact: 200000 }).command,
        ['--resume', ID, '--autocompact', '200000', ...want(n)]);
    }
  }
});

test('every class of name rides the restart relaunch: the old name flags go, one comes back, the rest replays as it was', () => {
  for (const n of ALL) {
    const args = rt.replayArgs(['--name', 'old', '--effort', 'high', '-n', 'older', '--append-system-prompt', '-no emojis'], ID, { name: n });
    const r = runSh(rt.relaunchCommand(args));
    assert.deepStrictEqual(r.argv, ['--resume', ID, ...want(n), '--effort', 'high', '--append-system-prompt', '-no emojis'], JSON.stringify(n));
    assert.equal(nameWords(r.argv).length, 1, JSON.stringify(n));
  }
  assert.deepStrictEqual(canaries(), []);
});

test('no class of name rides the archive card (the apps accept only the bare command), pasted into a shell from a directory with a quote and a space in it', () => {
  const dir = path.join(tmp, "it's here");
  fs.mkdirSync(dir);
  for (const n of ALL) proves(JSON.stringify(n), archive.resumeCommand(ID, dir, n), ['--resume', ID]);
  const rec = archive.buildRecord({ claudeSessionId: ID, tmuxName: 'my notes', cwd: dir, launchName: 'my notes' });
  proves('a built card', rec.resumeCommand, ['--resume', ID]);
});

test('only a control character, blanks or an absurd length is refused, and then no --name rides at all', () => {
  for (const n of REFUSED) {
    const label = JSON.stringify(n);
    assert.equal(names.launchName(n), null, label);
    assert.equal(names.nameFlag(n), '', label);
    proves(label, sessreg.resumeCommand({ claudeSessionId: ID }, true, { name: n }).command, ['--resume', ID]);
    proves(label, archive.resumeCommand(ID, null, n), ['--resume', ID]);
    // A relaunch with no usable name replays the name flags it had, as before.
    proves(label, rt.relaunchCommand(rt.replayArgs(['-n', 'old'], ID, { name: n })), ['--resume', ID, '-n', 'old']);
  }
  for (const n of ALL) assert.equal(names.launchName(n), n, `${JSON.stringify(n)} is passed as it is`);
});

test('the quoting rule (D13 fix c): a name holding a single quote, a backslash or a ! launches without --name, and nothing in it runs', () => {
  const held = ["it's", "'", "'$(x)'", 'x\\y', '!x', `'; touch ${CANARY}-7; '`, `x\\';touch ${CANARY}-8;'`];
  for (const n of held) {
    const label = JSON.stringify(n);
    assert.equal(names.launchName(n), null, label);
    assert.equal(names.nameFlag(n), '', label);
    proves(label, sessreg.resumeCommand({ claudeSessionId: ID }, true, { name: n }).command, ['--resume', ID]);
    proves(label, archive.resumeCommand(ID, null, n), ['--resume', ID]);
    // Held out, the old name flags go too: none comes back.
    proves(label, rt.relaunchCommand(rt.replayArgs(['-n', 'old', '--effort', 'high'], ID, { name: n })), ['--resume', ID, '--effort', 'high']);
  }
});

test('a name that starts with a dash is never a flag: `--name=<name>`, which the replay strips again next time', () => {
  for (const n of PASSES['a leading dash']) {
    assert.deepStrictEqual(names.nameArgv(n), [`--name=${n}`], n);
    // The next relaunch reads this argv back from the process and must strip it again.
    const again = rt.replayArgs(['--resume', ID, ...names.nameArgv(n), '--effort', 'low'], ID, { name: 'main' });
    assert.deepStrictEqual(again, ['--resume', ID, '--name', 'main', '--effort', 'low'], n);
  }
});

test('a project member launches as its address; an adopted member holding only the label gets its tmux name', () => {
  const p = { slug: 'rst' };
  const A = (m) => projects.launchAddress(p, m);
  assert.equal(A({ role: 'lead', claudeName: 'rst/lead', firstPrompt: null }), 'rst/lead', 'the lead');
  assert.equal(A({ role: 'api', claudeName: 'rst/api', firstPrompt: 'the api part' }), 'rst/api', 'a spawned member');
  assert.equal(A({ role: 'notes', claudeName: 'notes by hand', claudeNameNative: true, firstPrompt: null }), 'notes by hand', 'adopted, registered');
  assert.equal(A({ role: 'api', claudeName: 'rst/api', claudeNameNative: true, firstPrompt: null }), 'rst/api', 'adopted, its own registered address');
  assert.equal(A({ role: 'ops', claudeName: 'rst/ops', claudeNameNative: false, firstPrompt: null }), null, 'adopted, label only');
  assert.equal(A({ role: 'ops', claudeName: 'rst/ops', claudeNameNative: false, firstPrompt: 're-roled' }), null, 'label only, re-roled');
  assert.equal(A({ role: 'qa', claudeName: 'rst/qa', firstPrompt: null }), null, 'from before the flag, holding the label');
  assert.equal(A({ role: 'qa', claudeName: 'qa-by-hand', firstPrompt: null }), 'qa-by-hand', 'from before the flag, a registered name');
  assert.equal(A({ role: 'qa', claudeName: '', firstPrompt: null }), null, 'no name at all');
  assert.equal(A(null), null);
});

test('appd reads a native install the way cc does: versions/<v> is the binary itself, or a directory holding it', () => {
  const nothing = () => { throw new Error('no package.json here'); };
  assert.equal(rt.claudeVersionFromPath('/home/u/.local/share/claude/versions/2.1.322', nothing), '2.1.322', 'the binary is the version file');
  assert.equal(rt.claudeVersionFromPath('/home/u/.local/share/claude/versions/2.1.320/claude', nothing), '2.1.320');
  assert.equal(rt.claudeVersionFromPath('/home/u/.local/share/claude/versions/2.1.323-rc.1', nothing), '2.1.323-rc.1');
  assert.equal(rt.takesName(rt.claudeVersionFromPath('/x/versions/2.1.322', nothing)), true, 'and the name gate takes it');
  for (const p of ['/x/versions/latest', '/x/myversions/2.1.322', '/x/versions/', '/usr/bin/claude', '']) {
    assert.equal(rt.claudeVersionFromPath(p, nothing), null, p);
  }
});
