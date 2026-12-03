'use strict';
// A launch name is ONE literal word to every login shell (D13 fix c; first
// written by the re-check of the fix round). tmux runs a pane's command with its
// `default-shell -c`, which is the account's login shell, and lib/runtime.js
// SHELLS counts fish among the shells a pane may run. fish reads single quotes
// differently from sh: inside them `\'` is a quote and `\\` a backslash (fish
// manual, "Quotes"), so the POSIX `'\''` idiom after a backslash ends the quoted
// word. The rule (session-names LAUNCH_NAME_HELD_OUT): a name goes inside single
// quotes only when it holds no `'`, no `\` and no `!`; a name holding any of
// them launches WITHOUT `--name`, on every path.
//
// The sh half is run for real (dash, the host's /bin/sh). fish is not on this
// host, so its half is a tokenizer of exactly the rules quoted above.

const { test } = require('node:test');
const assert = require('node:assert');
const { execFileSync } = require('node:child_process');
const names = require('../lib/session-names');
const sessreg = require('../lib/session-registry');
const archive = require('../lib/archive');
const rt = require('../lib/runtime');

/** fish's word splitting for the parts a quoted name can hold: '…', \x, ;, blanks. */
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
      i++; // the closing quote
      continue;
    }
    if (c === '\\') { word = (word || '') + (cmd[i + 1] || ''); i += 2; continue; }
    if (c === ';') { push(); cmds.push([]); i++; continue; }
    if (c === ' ') { push(); i++; continue; }
    word = (word || '') + c;
    i++;
  }
  push();
  return cmds.filter((w) => w.length);
}

const HOSTILE = "x\\';echo PWNED;'";
const ID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';
const TAIL = '; exec "$SHELL" -l';
/** Names the rule holds out: each holds a quote, a backslash or a `!`. */
const HELD_OUT = [HOSTILE, "it's mine", "'", 'x\\y', 'a\\', '\\', 'x\\\\y', '!x', 'hi!', "'; echo PWNED; '", "x\\'", '\\!'];
/** Names that ride: shell syntax without any of the three, and words zsh or fish would expand bare. */
const RIDE = ['main', 'my notes', 'say "hi"', '$(echo PWNED)', '`echo PWNED`', 'a;echo PWNED', 'a|echo PWNED', '$HOME',
  '-x', '--help', '%self', '=x', '~root', '{a,b}', '*', '?', 'café ünï', 'a=b', '%s', 'rst/api'];
const want = (n) => (n.startsWith('-') ? [`--name=${n}`] : ['--name', n]);

/** The command each launch path builds for `n`, and the words claude must get from it. */
function paths(n) {
  const nm = names.launchName(n) ? want(n) : [];
  return [
    ['create', `claude${names.nameFlag(n)}${TAIL}`, ['claude', ...nm]],
    ['restore', sessreg.resumeCommand({ claudeSessionId: ID }, true, { name: n }).command, ['claude', '--resume', ID, ...nm]],
    ['restore, fresh', sessreg.resumeCommand({ claudeSessionId: ID }, false, { name: n, autocompact: 200000 }).command,
      ['claude', '--autocompact', '200000', ...nm]],
    // The old argv had a hostile name of its own: it goes, whatever comes back.
    ['relaunch', rt.relaunchCommand(rt.replayArgs(['--name', HOSTILE, '--effort', 'high', '-n', 'old'], ID, { name: n })),
      ['claude', '--resume', ID, ...nm, '--effort', 'high']],
    // The card carries no name: the apps copy only the bare command (docs/design/session-names.md).
    ['card', archive.resumeCommand(ID, null, n), ['claude', '--resume', ID]],
  ];
}

/** What sh runs: the first command's words, and anything a second command printed. */
function shWords(cmd) {
  const out = execFileSync('/bin/sh', ['-c', `printf '%s\\n' ${cmd}`],
    { encoding: 'utf8', env: { PATH: '/usr/bin:/bin', SHELL: '/bin/true', HOME: '/nonexistent' } });
  return out.split('\n').slice(0, -1);
}

test('control: under sh a quoted name is one word, and the hostile name runs nothing', () => {
  assert.deepEqual(shWords(`claude${names.nameFlag('say "hi" $(x)')}`), ['claude', '--name', 'say "hi" $(x)']);
  assert.deepEqual(shWords(`claude${names.nameFlag(HOSTILE)}`), ['claude']);
});

test('control: the tokenizer reads an ordinary quoted name as fish does', () => {
  // The POSIX idiom for a quote, `'it'\''s mine'`, written out: fish reads it the same.
  assert.deepEqual(fishWords("claude --name 'it'\\''s mine'"), [['claude', '--name', "it's mine"]]);
  assert.deepEqual(fishWords(`claude${names.nameFlag('my notes')}`), [['claude', '--name', 'my notes']]);
});

test('under fish a name with a backslash before a quote runs no second command: it launches without --name', () => {
  const cmd = `claude${names.nameFlag(HOSTILE)}`;
  assert.deepEqual(fishWords(cmd), [['claude']], `fish reads ${cmd} as ${JSON.stringify(fishWords(cmd))}`);
});

test('control: after a backslash, fish ends the POSIX-quoted word where sh does not (the defect itself)', () => {
  assert.deepEqual(fishWords("claude --name 'x\\'\\'';echo PWNED;'\\'''"), [['claude', '--name', "x''"], ['echo', 'PWNED'], ["'"]]);
  assert.deepEqual(shWords("claude --name 'x\\'\\'';echo PWNED;'\\'''"), ['claude', '--name', HOSTILE]);
});

test('every name the rule holds out launches without --name on every path, under sh and under fish', () => {
  for (const n of HELD_OUT) {
    assert.equal(names.launchName(n), null, JSON.stringify(n));
    assert.equal(names.quoteHeldOut(n), true, JSON.stringify(n));
    assert.deepEqual(names.nameArgv(n), [], JSON.stringify(n));
    for (const [where, cmd, words] of paths(n)) {
      const label = `${where}: ${JSON.stringify(n)}\n${cmd}`;
      assert.ok(!words.some((w) => w === '--name' || w.startsWith('--name=')), label);
      assert.deepEqual(fishWords(cmd).filter((c) => c[0] !== 'exec'), [words], `fish: ${label}`);
      assert.deepEqual(shWords(cmd.endsWith(TAIL) ? cmd.slice(0, -TAIL.length) : cmd), words, `sh: ${label}`);
    }
  }
});

test('every name that rides is one literal word on every path, the same under sh and under fish', () => {
  for (const n of RIDE) {
    assert.equal(names.launchName(n), n, JSON.stringify(n));
    for (const [where, cmd, words] of paths(n)) {
      const label = `${where}: ${JSON.stringify(n)}\n${cmd}`;
      assert.deepEqual(fishWords(cmd).filter((c) => c[0] !== 'exec'), [words], `fish: ${label}`);
      assert.deepEqual(shWords(cmd.endsWith(TAIL) ? cmd.slice(0, -TAIL.length) : cmd), words, `sh: ${label}`);
    }
  }
});

test('a bare word never starts with = or % (zsh and fish expand those)', () => {
  for (const w of ['=x', '%self', '=', '%']) assert.equal(names.shellQuote(w), `'${w}'`, w);
  for (const w of ['main', 'a=b', 'x%s', '--name=-x', 'rst/api']) assert.equal(names.shellQuote(w), w, w);
});

test('the daemon held it out: the relaunch drops every old name flag and adds none', () => {
  assert.deepEqual(rt.replayArgs(['-n', 'old', '--name=older', '--effort', 'low'], ID, { name: null, dropNames: true }),
    ['--resume', ID, '--effort', 'low']);
  // With no usable name and nothing held out, the name flags replay as they were.
  assert.deepEqual(rt.replayArgs(['-n', 'old'], ID, { name: null }), ['--resume', ID, '-n', 'old']);
});

test('a held-out name still becomes the address by the queued /rename: no shell reads it', () => {
  assert.equal(names.renameSend("it's mine").text, "/rename it's mine");
  assert.equal(names.renameSend('x\\y').text, '/rename x\\y');
  assert.equal(names.renameSend('a\nb'), null, 'a control character never');
});
