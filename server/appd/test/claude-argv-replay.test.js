'use strict';
// The relaunch replays a session's argv with every name flag stripped and one
// `--name` put back, and that must never change what Claude Code reads: a
// value is never taken for a flag, a flag is never left without its value, and
// a word is never handed to a different option or turned from a prompt into a
// value. Claude Code's parser is commander: a REQUIRED value is the next word
// whatever it looks like, an OPTIONAL one only a word that does not start with
// `-`, and a VARIADIC option takes words until the next one that does.
//
// `reference()` below re-reads an argv the way the commander bundled in Claude
// Code 2.1.322 does (its parseOptions loop, read off the installed CLI), so a
// replay is checked by what it MEANS, not by how it looks.
//
// SAFETY: pure. No daemon, no tmux, no claude.

const { test } = require('node:test');
const assert = require('node:assert');

const rt = require('../lib/runtime');

const ID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';

// Every option line of `claude --help`, Claude Code 2.1.322 (options section).
const HELP_2_1_322 = [
  '--add-dir <directories...>', '--agent <agent>', '--agents <json-or-file>', '--allow-dangerously-skip-permissions',
  '--allowedTools, --allowed-tools <tools...>', '--append-system-prompt <prompt>', '--autocompact <auto|tokens>',
  '--ax-screen-reader', '--bare', '--betas <betas...>', '--bg, --background', '--brief', '-c, --continue', '--chrome',
  '--cloud [description|session_id|url]', '--dangerously-skip-permissions', '-d, --debug [filter]', '--debug-file <path>',
  '--desktop', '--disable-slash-commands', '--disallowedTools, --disallowed-tools <tools...>', '--effort <level>',
  '--environment <environment_id>', '--exclude-dynamic-system-prompt-sections', '--fallback-model <model>',
  '--file <specs...>', '--fork-session', '--forward-subagent-text', '--from-pr [value]', '-h, --help', '--ide',
  '--include-hook-events', '--include-partial-messages', '--input-format <format>', '--json-schema <schema>',
  '--max-budget-usd <amount>', '--mcp-config <configs...>', '--model <model>', '-n, --name <name>', '--no-chrome',
  '--no-session-persistence', '--output-format <format>', '--permission-mode <mode>', '--permission-prompts <target>',
  '--plugin-dir <path>', '--plugin-url <url>', '-p, --print', '--prompt-suggestions [value]', '--remote-control [name]',
  '--remote-control-session-name-prefix <prefix>', '--replay-user-messages', '--restricted', '-r, --resume [value]',
  '--safe-mode', '--session-id <uuid>', '--settings <file-or-json>', '--setting-sources <sources>', '--strict-mcp-config',
  '--system-prompt <prompt>', '--system-prompt-snapshot <on|off>', '--teleport [session]', '--tmux', '--tools <tools...>',
  '--verbose', '-v, --version', '-w, --worktree [name]',
];
// Hidden options of the same main command that take a value (defined beside
// the ones above with .hideHelp(); the ones a person or a tool may pass).
const HIDDEN_2_1_322 = [
  '--append-system-prompt-file <file>', '--system-prompt-file <file>', '--max-turns <turns>',
  '--max-thinking-tokens <tokens>', '--permission-prompt-tool <tool>', '--resume-session-at <message id>',
  '--sdk-url <url>', '--teammate-mode <mode>', '--agent-id <id>', '--agent-name <name>', '--team-name <name>',
  '--parent-session-id <id>', '--channels <servers...>', '--rc [name]', '--remote [description|session_id|url]',
];

function arityOf(spec) {
  if (/\.\.\.[>\]]$/.test(spec)) return 'variadic';
  if (/<[^>]+>$/.test(spec)) return 'required';
  if (/\[[^\]]+\]$/.test(spec)) return 'optional';
  return 'boolean';
}

test('the value table holds every value-taking option of 2.1.322 with its arity, and no switch', () => {
  for (const spec of [...HELP_2_1_322, ...HIDDEN_2_1_322]) {
    const want = arityOf(spec);
    for (const flag of spec.replace(/ [<[].*$/, '').split(', ')) {
      const long = flag.startsWith('--') ? flag : null;
      const got = long ? rt.cliOptionArity(long) : rt.cliShortArity(flag.slice(1));
      assert.equal(got, want, `${flag} (${spec})`);
    }
  }
  // An option the table does not know is read as a switch (commander would refuse it).
  assert.equal(rt.cliOptionArity('--not-an-option'), 'boolean');
});

// ---------------------------------------------------------------- the reference
// commander's parseOptions as bundled in 2.1.322: what each word MEANS.
function reference(argv) {
  const opts = [];
  const operands = [];
  const optionLike = (w) => w.length > 1 && w[0] === '-';
  const arity = (flag) => (flag.startsWith('--') ? rt.cliOptionArity(flag) : rt.cliShortArity(flag.slice(1)));
  const longOf = (flag) => (flag.startsWith('--') ? flag : rt.cliShortLong(flag.slice(1)) || flag);
  const s = [...argv];
  let variadic = null;
  while (s.length) {
    const o = s.shift();
    if (o === '--') { operands.push(...s); break; }
    if (variadic && !optionLike(o)) { opts.push([variadic, o]); continue; }
    variadic = null;
    if (optionLike(o) && (o.startsWith('--') || o.length === 2) && !o.includes('=')) {
      const a = arity(o);
      const name = longOf(o);
      if (a === 'required' || a === 'variadic') opts.push([name, s.shift()]);
      else if (a === 'optional') opts.push([name, s.length && !optionLike(s[0]) ? s.shift() : null]);
      else opts.push([name, true]);
      variadic = a === 'variadic' ? name : null;
      continue;
    }
    if (o.length > 2 && o[0] === '-' && o[1] !== '-') {
      const a = rt.cliShortArity(o[1]);
      const name = longOf(`-${o[1]}`);
      if (a === 'required' || a === 'optional') opts.push([name, o.slice(2)]);
      else { opts.push([name, true]); s.unshift(`-${o.slice(2)}`); }
      continue;
    }
    if (/^--[^=]+=/.test(o)) { const i = o.indexOf('='); opts.push([o.slice(0, i), o.slice(i + 1)]); continue; }
    operands.push(o);
  }
  return { opts, operands };
}
const NAME_OR_RESUME = new Set(['--name', '--resume', '--continue']);
/** What an argv means, without its name and resume flags. */
function meaning(argv) {
  const r = reference(argv);
  return { opts: r.opts.filter(([k]) => !NAME_OR_RESUME.has(k)), operands: r.operands };
}
function names(argv) { return reference(argv).opts.filter(([k]) => k === '--name').map(([, v]) => v); }
function resumes(argv) { return reference(argv).opts.filter(([k]) => k === '--resume' || k === '--continue'); }

function replayed(argv, name = 'main') {
  const out = rt.replayArgs(argv, ID, { name });
  assert.deepStrictEqual(meaning(out), meaning(argv), `meaning changed: ${JSON.stringify(argv)} -> ${JSON.stringify(out)}`);
  assert.deepStrictEqual(names(out), [name], `one --name: ${JSON.stringify(out)}`);
  assert.deepStrictEqual(resumes(out), [['--resume', ID]], `one --resume: ${JSON.stringify(out)}`);
  return out;
}

test('a value that looks like a flag is never taken for one', () => {
  replayed(['--append-system-prompt', '-no emojis in commit messages', '--effort', 'high']);
  replayed(['--model', '-n', 'x']);
  replayed(['--append-system-prompt-file', '-n']);
  replayed(['--system-prompt', '--name', '--effort', 'low']);
  replayed(['--settings', '--name=x']);
  replayed(['--add-dir', '-n', '/srv']);           // a variadic option's first value is required
  replayed(['--append-system-prompt', '--resume']);
  replayed(['--model', '-c']);
  replayed(['--agent', '-r', '--name', 'old']);
  // With no name to put back, the same argv replays intact.
  const argv = ['--append-system-prompt', '-no emojis', '--effort', 'high'];
  assert.deepStrictEqual(rt.replayArgs(argv, ID), ['--resume', ID, ...argv]);
});

test('name flags are stripped in every spelling, in flag position only', () => {
  for (const argv of [
    ['--name', 'old'], ['--name=old'], ['--name='], ['-n', 'old'], ['-nold'], ['-cn', 'old'], ['-pnold', '--effort', 'low'],
    ['--name', 'a', '--name=b', '-n', 'c'], ['--effort', 'high', '--name', 'old'], ['--allowed-tools', 'Bash', '-n', 'old'],
    ['--debug', '-n', 'old'], ['--resume', '--name', 'old'], ['--resume', 'x', '--resume', 'y', '-n', 'old'],
  ]) replayed(argv);
  // `--name` at the very end (claude refuses it): goes, nothing else does.
  assert.deepStrictEqual(rt.replayArgs(['--effort', 'low', '--name'], ID, { name: 'main' }), ['--resume', ID, '--name', 'main', '--effort', 'low']);
  // The n of -d, -r, -w is their value, not a name.
  replayed(['-dn']);
  replayed(['-wn']);
  // After `--` nothing is a flag.
  replayed(['--name', 'old', '--', '-n', 'x', '--name']);
});

test('dropping a flag never hands the next word to the option before it', () => {
  // A variadic run the name flag used to close: the prompt must stay a prompt.
  const a = replayed(['--add-dir', '/a', '/b', '--name', 'old', 'fix the tests']);
  assert.ok(a.includes('fix the tests'), JSON.stringify(a));
  // An optional value the name flag used to refuse.
  replayed(['--debug', '--name', 'old', 'fix the tests']);
  replayed(['--worktree', '-n', 'old', 'fix the tests']);
  // The same with the resume flags that always go.
  replayed(['--add-dir', '/a', '--resume', 'x', 'fix the tests']);
  replayed(['--debug', '-c', 'fix the tests']);
  // And nothing moves when nothing is at risk.
  assert.deepStrictEqual(rt.replayArgs(['--add-dir', '/a', '--name', 'old', '--effort', 'low'], ID, { name: 'main' }),
    ['--resume', ID, '--name', 'main', '--add-dir', '/a', '--effort', 'low']);
});

test('withoutName strips only the name flags', () => {
  assert.deepStrictEqual(rt.withoutName(['--model', '-n', 'x', '-n', 'y']), ['--model', '-n', 'x']);
  assert.deepStrictEqual(rt.withoutName(['-cpn', 'x', '--effort', 'low']), ['-c', '-p', '--effort', 'low']);
  assert.deepStrictEqual(rt.withoutName(['-cp', '--effort', 'low']), ['-cp', '--effort', 'low'], 'a cluster with no name stays as written');
});
