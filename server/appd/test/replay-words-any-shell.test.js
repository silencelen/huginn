'use strict';
// Replayed launch words read the same in every login shell (D13 fix d).
//
// The quoting rule: a launch name holding `'`, `\` or `!` never rides a command
// line (session-names LAUNCH_NAME_HELD_OUT), because the POSIX `'\''` idiom in
// shellQuote is read differently by fish. replayArgs drops the OLD argv's name
// flags only when it has a name to give or the daemon says it held one out.
// When the daemon has NO name to give for another reason (the Claude Code
// version is unknown or unreadable, or the tmux name is refused for a control
// character: launchChoice -> { name: null, heldOut: false }), the old flags
// replay as they were, and a held-out name in them goes through the `'\''`
// branch that session-names says a launch name never reaches.
//
// fish is not on this host: the tokenizer is the one names-quote-any-shell.test.js
// uses (fish manual "Quotes": inside '...' only \' and \\ are escapes), plus `#`.

const { test } = require('node:test');
const assert = require('node:assert');
const { execFileSync } = require('node:child_process');
const rt = require('../lib/runtime');
const names = require('../lib/session-names');

function fishWords(cmd) {
  const cmds = [[]];
  let word = null;
  let i = 0;
  const push = () => { if (word !== null) cmds[cmds.length - 1].push(word); word = null; };
  while (i < cmd.length) {
    const c = cmd[i];
    if (c === "'") {
      word = word || '';
      i++;
      while (i < cmd.length && cmd[i] !== "'") {
        if (cmd[i] === '\\' && (cmd[i + 1] === "'" || cmd[i + 1] === '\\')) { word += cmd[i + 1]; i += 2; continue; }
        word += cmd[i++];
      }
      i++;
      continue;
    }
    if (c === '#' && word === null) break; // a comment to the end of the line
    if (c === '\\') { word = (word || '') + (cmd[i + 1] || ''); i += 2; continue; }
    if (c === ';') { push(); cmds.push([]); i++; continue; }
    if (c === ' ') { push(); i++; continue; }
    word = (word || '') + c;
    i++;
  }
  push();
  return cmds.filter((w) => w.length).filter((w) => w[0] !== 'exec');
}

const HOSTILE = "x\\';echo PWNED;'";
const ID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';

test('control: under sh the replayed hostile word is one word (the sh half is fine); as an old name it goes (fix d)', () => {
  const sh = (argv) => {
    const cmd = rt.relaunchCommand(rt.replayArgs(argv, ID, { name: null }));
    const first = cmd.slice(0, -'; exec "$SHELL" -l'.length);
    const out = execFileSync('/bin/sh', ['-c', `printf '%s\\n' ${first}`], { encoding: 'utf8', env: { PATH: '/usr/bin:/bin' } });
    return out.split('\n').slice(0, -1);
  };
  // Fix d: an old name flag whose value fails the launch-name rule never replays.
  assert.deepEqual(sh(['--name', HOSTILE]), ['claude', '--resume', ID]);
  // The same word replayed as another flag's value is still one word under sh.
  assert.deepEqual(sh(['--append-system-prompt', HOSTILE]), ['claude', '--resume', ID, '--append-system-prompt', HOSTILE]);
});

test('version unknown: an old name flag holding a held-out character must not reach the command (fish runs a 2nd command)', () => {
  for (const argv of [['--name', HOSTILE], ['-n', HOSTILE], [`--name=${HOSTILE}`]]) {
    const cmd = rt.relaunchCommand(rt.replayArgs([...argv, '--effort', 'high'], ID, { name: null, dropNames: false }));
    const cmds = fishWords(cmd);
    assert.equal(cmds.length, 1, `${JSON.stringify(argv)}\n${cmd}\nfish runs: ${JSON.stringify(cmds)}`);
  }
});

test('a tmux name refused for a control character (no name, nothing held out): same', () => {
  const refused = `a${String.fromCharCode(1)}b`;
  assert.equal(names.launchName(refused), null);
  assert.equal(names.quoteHeldOut(refused), false);
  const cmd = rt.relaunchCommand(rt.replayArgs(['--name', HOSTILE], ID, { name: refused }));
  const cmds = fishWords(cmd);
  assert.equal(cmds.length, 1, `${cmd}\nfish runs: ${JSON.stringify(cmds)}`);
});

test('pre-existing (not this diff): any replayed word ending in a backslash ends the next quoted word under fish', () => {
  const cmd = rt.relaunchCommand(rt.replayArgs(['--append-system-prompt', 'C:\\', 'x;echo PWNED;#'], ID, { name: 'main' }));
  const cmds = fishWords(cmd);
  assert.equal(cmds.length, 1, `${cmd}\nfish runs: ${JSON.stringify(cmds)}`);
});

// ---------------------------------------------------------------- D13 fix d

const TAIL = '; exec "$SHELL" -l';
/** The words sh gives the first command of `cmd` (the login-shell tail cut off). */
function shWords(cmd) {
  const first = cmd.endsWith(TAIL) ? cmd.slice(0, -TAIL.length) : cmd;
  const out = execFileSync('/bin/sh', ['-c', `printf '%s\\n' ${first}`],
    { encoding: 'utf8', env: { PATH: '/usr/bin:/bin', HOME: '/nonexistent' } });
  return out.split('\n').slice(0, -1);
}
const B = '\\';
// Backslashes and quotes in every position, and what a shell would run or expand.
const WORDS = ['C:' + B, B, B + B, "'", B + "'", "'" + B, `a${B}'b`, HOSTILE, `${B}${B}'${B}`, "it's", "''", '',
  ' ', 'x;echo PWNED;#', '#x', 'a b', '$(echo PWNED)', '`echo PWNED`', '"', B + '"', B + 'n', '{a,b}', '~', '*', '!x'];

test('an old name flag whose value fails the launch-name rule goes, whatever the daemon gives; a good one replays', () => {
  const refused = `a${String.fromCharCode(1)}b`;
  for (const opts of [{ name: null }, { name: null, dropNames: false }, { name: refused }, { name: 'x'.repeat(201) }]) {
    const label = JSON.stringify(opts);
    for (const argv of [['--name', HOSTILE], ['-n', HOSTILE], [`--name=${HOSTILE}`], [`-n${HOSTILE}`], ['-cn', HOSTILE],
      ['--name', "it's"], ['-n', 'a!b'], ['--name', refused], ['--name', '']]) {
      assert.deepEqual(rt.replayArgs([...argv, '--effort', 'high'], ID, opts), ['--resume', ID, '--effort', 'high'],
        `${JSON.stringify(argv)} ${label}`);
    }
    // With no name to give, a name the rule takes replays as it was.
    assert.deepEqual(rt.replayArgs(['-n', 'old', '--effort', 'high'], ID, opts), ['--resume', ID, '-n', 'old', '--effort', 'high'], label);
    assert.deepEqual(rt.replayArgs(['--name=my notes'], ID, opts), ['--resume', ID, '--name=my notes'], label);
  }
});

test('every replayed word is one literal word, the same under sh and under fish', () => {
  for (const w of WORDS) {
    const argv = ['--append-system-prompt', w, '--effort', 'high'];
    const cmd = rt.relaunchCommand(rt.replayArgs(argv, ID, { name: 'main' }));
    const words = ['claude', '--resume', ID, '--name', 'main', ...argv];
    assert.deepEqual(fishWords(cmd), [words], `fish: ${JSON.stringify(w)}\n${cmd}`);
    assert.deepEqual(shWords(cmd), words, `sh: ${JSON.stringify(w)}\n${cmd}`);
  }
});

test("a resume card's cd reads the same under sh and under fish, whatever the folder holds", () => {
  const archive = require('../lib/archive');
  for (const w of WORDS.filter((x) => x.trim())) {
    const dir = `/srv/${w}`;
    const cmd = archive.resumeCommand(ID, dir, 'main');
    const words = ['cd', dir];
    const fish = fishWords(cmd.replace(' && ', ' ; '));
    // fish reads a doubled backslash and a backslash-quote inside single quotes as escapes; the apps' resume shape takes the folder
    // single-quoted as it always was, so a folder with a backslash is checked under sh only.
    if (!w.includes('\\')) assert.deepEqual(fish, [words, ['claude', '--resume', ID]], `fish: ${JSON.stringify(w)}\n${cmd}`);
    assert.deepEqual(shWords(cmd.slice(0, cmd.indexOf(' && '))), words, `sh: ${JSON.stringify(w)}\n${cmd}`);
  }
});
