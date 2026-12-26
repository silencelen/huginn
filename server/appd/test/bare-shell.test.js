'use strict';
// When a pane has nothing left in it but a shell, which runs what it is given (onlyShell). That is told by the processes
// and not by the prompt. In memory: the daemon's own function over a stand-in for /proc. What becomes of a message then is
// in paste-echo.test.js, and in routes-paste-echo.test.js with real shells.

const { test } = require('node:test');
const assert = require('node:assert');
const os = require('node:os');
const path = require('node:path');
const { lift } = require('./appd-lift');
const runtimeLib = require('../lib/runtime');

/**
 * What /proc says of the signals of a shell, [ignored, caught]: as measured in tmux on bash 5.2, dash 0.5, zsh 5.9, fish 3.7,
 * ksh93u+m, mksh 59 and busybox 1.36, each at its prompt; and as one runs a script, a subshell, or `sh -c`.
 */
const AT_PROMPT = {
  bash: ['0000000000384004', '000000004b813efb'], dash: ['0000000000284004', '0000000000010002'], sh: ['0000000000284004', '0000000000010002'],
  zsh: ['0000000000384004', '0000000008013003'], fish: ['0000000000281004', '0000000108116013'], ksh: ['0000000000300000', '000000007fcbfaff'],
  ash: ['0000000000284004', '0000000008010002'],
};
const MKSH = ['0000000000380000', '0000000008016007'];
const JOBS_OFF = ['0000000000204004', '0000000000010002'];                    // dash after `set +m`
const SCRIPT = ['0000000000300004', '0000000000010000'];
const MKSH_SCRIPT = ['0000000000300000', '0000000008016007'];
const KSH_SUBSHELL = ['0000000000000000', '000000007fc3faff'];

/**
 * What onlyShell says of a pane: pid -> [argv, parent, group, signals, where its output goes, where its input comes from].
 * The pane is 100's, and the group that has the terminal is [front]'s. [known] are those that a list has that was read before.
 */
function onlyShell(front, procs, { unread = null, known = null } = {}) {
  const of = (pid) => {
    if (!procs[pid]) throw Object.assign(new Error('ENOENT'), { code: 'ENOENT' });
    const [argv, parent, group, signals = ['0000000000000000', '0000000000000000'], out = '/dev/pts/7', from = '/dev/pts/7'] = procs[pid];
    return { argv: argv.split(' '), parent, group, signals, out, from, comm: path.basename(argv.split(' ')[0]).replace(/^-/, '').slice(0, 15) };
  };
  const parents = (pids) => new Map(pids.map((pid) => [Number(pid), { ppid: of(pid).parent, start: '5000' }]));
  const { fns } = lift(['onlyShell', 'paneReader', 'processNow', 'readsTerminal', 'onTerminal', 'isLoginShell'], {
    os, path, runtimeLib,
    procParents: () => parents(Object.keys(procs)),
    fs: {
      readdirSync: () => ['0', '1', '2'],
      readlinkSync: (file) => { const [, , pid, , fd] = file.split('/'); return fd === '0' ? of(pid).from : fd === '1' ? of(pid).out : '/dev/pts/7'; },
      readFileSync: (file) => {
        const [, , pid, what] = file.split('/');
        const p = of(pid);
        if (what === unread) throw Object.assign(new Error('EACCES'), { code: 'EACCES' });
        if (what === 'stat') return `${pid} (${p.comm}) S ${p.parent} ${p.group} 100 7 ${front} ${Array(13).fill(0).join(' ')} 5000 0`;
        if (what === 'comm') return `${p.comm}\n`;
        if (what === 'status') return `Name:\t${p.comm}\nState:\tS (sleeping)\nSigBlk:\t0000000000000000\nSigIgn:\t${p.signals[0]}\nSigCgt:\t${p.signals[1]}\nCapInh:\t0000000000000000\n`;
        return what === 'cmdline' ? `${p.argv.join('\0')}\0` : 'SHELL=/usr/bin/nu\0';
      },
    },
  });
  return fns.onlyShell(100, known && parents(known));
}
const LOGIN = ['-bash', 1, 100, AT_PROMPT.bash];

test('a shell that takes its commands from the pane is one, whichever it is, and whatever ran there before', () => {
  for (const [shell, signals] of [...Object.entries(AT_PROMPT), ['ksh', MKSH], ['sh', JOBS_OFF]]) {
    for (const argv of [shell, `-${shell}`, `/usr/bin/${shell} -l`]) assert.equal(onlyShell(100, { 100: [argv, 1, 100, signals] }), true, argv);
  }
  for (const [what, [front, procs]] of Object.entries({
    'one that was started in another': [101, { 100: LOGIN, 101: ['zsh', 100, 101, AT_PROMPT.zsh] }],
    'one that su has opened': [102, { 100: LOGIN, 101: ['su -', 100, 101], 102: ['-bash', 101, 102, AT_PROMPT.bash] }],
    'one whose Claude Code was stopped with Ctrl+Z, or runs in the background': [100, { 100: LOGIN, 101: ['claude', 100, 101] }],
    // Until it has read its settings, fish is there as one that runs a script.
    'the one that comes after the pane\'s own command, which has just begun': [100, { 100: ['fish -l', 1, 100, SCRIPT] }],
    'the same, without its settings': [100, { 100: ['bash --noprofile --norc', 1, 100, SCRIPT] }],
    'one that draws its prompt: what helps with that writes to no terminal': [100, { 100: LOGIN, 101: ['bash', 100, 100, SCRIPT, 'pipe:[4711]'], 102: ['git status', 101, 100, undefined, 'pipe:[4711]'] }],
  })) assert.equal(onlyShell(front, procs), true, what);
});

test('it is none while a Claude Code is there, however that was started, nor while anything else has the pane', () => {
  const sh = (args, parent = 100, group = 101) => [`/bin/sh ${args}`, parent, group, SCRIPT];
  for (const [what, [front, procs]] of Object.entries({
    'the pane\'s own command, with the login shell to come after it': [100, { 100: ['sh -c claude; exec "$SHELL" -l', 1, 100, SCRIPT], 101: ['claude', 100, 100] }],
    'typed at a prompt': [101, { 100: LOGIN, 101: ['claude', 100, 101] }],
    'typed where the shell has no job control (`set +m`)': [100, { 100: LOGIN, 101: ['claude', 100, 100] }],
    'in a subshell': [101, { 100: LOGIN, 101: ['-bash', 100, 101, SCRIPT], 102: ['claude', 101, 101] }],
    'in a subshell, before it begins': [101, { 100: LOGIN, 101: ['-bash', 100, 101, SCRIPT] }],
    'in a subshell of ksh\'s, before it begins': [101, { 100: ['ksh', 1, 100, AT_PROMPT.ksh], 101: ['ksh', 100, 101, KSH_SUBSHELL] }],
    'in a wrapper': [101, { 100: LOGIN, 101: sh('/srv/bin/cc'), 102: ['claude', 101, 101] }],
    'in a wrapper of mksh\'s, which has just begun, or tidies up after it': [101, { 100: LOGIN, 101: ['ksh /srv/bin/cc', 100, 101, MKSH_SCRIPT] }],
    'with npx': [101, { 100: LOGIN, 101: ['node /usr/bin/npx claude', 100, 101], 102: sh('-c claude', 101), 103: ['claude', 102, 101] }],
    'with npx, which still looks for it': [101, { 100: LOGIN, 101: ['node /usr/bin/npx claude', 100, 101] }],
    'on another machine': [101, { 100: LOGIN, 101: ['ssh there', 100, 101] }],
    'on another machine, without job control': [100, { 100: LOGIN, 101: ['ssh there', 100, 100] }],
    'with an editor open': [101, { 100: LOGIN, 101: ['claude', 100, 101], 102: ['vi notes', 101, 101] }],
    'with a shell command under way': [101, { 100: LOGIN, 101: ['claude', 100, 101], 102: ['bash -c make', 101, 102, SCRIPT, 'pipe:[4711]'] }],
    'with a hook that opens a shell, which has the terminal for a moment': [102, { 100: LOGIN, 101: ['claude', 100, 101], 102: ['zsh -ic ring', 101, 102, AT_PROMPT.zsh] }],
    'the same, by way of a script, in a pane of its own': [103, { 100: ['claude', 1, 100], 102: sh('./hook.sh', 100, 100), 103: ['bash -i', 102, 103, AT_PROMPT.bash] }],
    'no Claude Code, but a program': [101, { 100: LOGIN, 101: ['cat', 100, 101] }],
    'no Claude Code, but a script that asks something': [100, { 100: sh('./setup.sh', 1, 100) }],
    'no Claude Code, but a script that is read from a file': [100, { 100: ['bash', 1, 100, SCRIPT, '/dev/pts/7', '/srv/setup.sh'] }],
    'no Claude Code, but a few commands': [100, { 100: ['bash -lc make', 1, 100, SCRIPT] }],
    'a shell that is on no list': [100, { 100: ['nu', 1, 100, AT_PROMPT.bash] }],
    'a pane that has just closed': [100, {}],
  })) assert.equal(onlyShell(front, procs), false, what);
  for (const unread of ['stat', 'comm', 'cmdline', 'status']) assert.equal(onlyShell(100, { 100: LOGIN }, { unread }), false, `${unread} may not be read`);
});

test('a list of processes from just before will do, but not for a shell that has begun since', () => {
  assert.equal(onlyShell(100, { 100: LOGIN }, { known: [100] }), true);
  const hook = { 100: LOGIN, 101: ['claude', 100, 101], 102: ['zsh -ic ring', 101, 102, AT_PROMPT.zsh] };
  for (const known of [[100, 101], [100, 101, 102], [100]]) assert.equal(onlyShell(102, hook, { known }), false, `known: ${known}`);
});
