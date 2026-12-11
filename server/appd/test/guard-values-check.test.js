'use strict';
// Checks of test-isolation-guard's value rules: env shapes that look scratch but are not.
//
// The guard's reader (test-isolation-guard.test.js, from `function masks(` up to its first
// tree test) is lifted as-is into a vm context and run on samples; nothing is started.
//
// FINDING (red until the guard reads them): a Claude folder taken from the home through
// process.env held in a variable or destructured, or through os.userInfo().homedir, passes;
// a Claude folder deleted or blanked through another name of the same env object, or by
// Object.assign, passes. appd falls back to the real Claude folder when it is unset or empty.
// GUARD (green): the home shapes the guard already names stay named, and scratch starts pass.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const GUARD = path.join(__dirname, 'test-isolation-guard.test.js');

function guardReader() {
  const src = fs.readFileSync(GUARD, 'utf8');
  const a = src.indexOf('function masks(');
  const b = src.indexOf("test('every test that starts a daemon");
  assert.ok(a >= 0 && b > a, 'the guard reader is no longer where this check lifts it from');
  const ctx = vm.createContext({});
  vm.runInContext(src.slice(a, b) + '\nglobalThis.startProblems = startProblems;', ctx);
  return ctx.startProblems;
}

const D = 'spawn(process.execPath, [DAEMON], ';
const CC = "HUGINN_USAGE_CCUSAGE: '0'";
const ISO = '{ ...process.env, HUGINN_APPD_CLAUDE_DIR: c, ' + CC + ' }';
const withDir = (v) => D + '{ env: { ...process.env, HUGINN_APPD_CLAUDE_DIR: ' + v + ', ' + CC + ' } });';

/** Each case's one start is named on its line with a HUGINN_APPD_CLAUDE_DIR problem. */
function assertNamed(startProblems, cases) {
  const missed = [];
  for (const [what, src, line] of cases) {
    const got = startProblems(src);
    const ok = got.length === 1 && got[0].line === line
      && got[0].problems.some((p) => p.includes('HUGINN_APPD_CLAUDE_DIR'));
    if (!ok) missed.push(what + ': ' + JSON.stringify(got));
  }
  assert.deepEqual(missed, [], 'starts the guard passes although their Claude folder is not a scratch one');
}

test('FINDING: a Claude folder from the home through process.env in a variable, destructured, or os.userInfo() is named', () => {
  assertNamed(guardReader(), [
    ['HOME destructured from process.env', 'const { HOME } = process.env;\n' + withDir("path.join(HOME, '.claude')"), 2],
    ['process.env held in a variable', 'const penv = process.env;\n' + withDir("path.join(penv.HOME, '.claude')"), 2],
    ['env destructured from process', 'const { env } = process;\n' + withDir("path.join(env.HOME, '.claude')"), 2],
    ['os.userInfo().homedir', withDir("path.join(os.userInfo().homedir, '.claude')"), 1],
  ]);
});

test('FINDING: a Claude folder deleted or blanked through another name of the env, or by Object.assign, is named', () => {
  assertNamed(guardReader(), [
    ['deleted through the inner name of const env = daemonEnv = {...}',
      'let daemonEnv;\nconst env = daemonEnv = ' + ISO + ';\ndelete daemonEnv.HUGINN_APPD_CLAUDE_DIR;\n' + D + '{ env });', 4],
    ['deleted through an alias', 'const env = ' + ISO + ';\nconst e2 = env;\ndelete e2.HUGINN_APPD_CLAUDE_DIR;\n' + D + '{ env });', 4],
    ['blanked by Object.assign', 'const env = ' + ISO + ";\nObject.assign(env, { HUGINN_APPD_CLAUDE_DIR: '' });\n" + D + '{ env });', 3],
  ]);
});

test('GUARD: the home shapes already named stay named, and scratch starts pass', () => {
  const startProblems = guardReader();
  assertNamed(startProblems, [
    ['os.homedir() through a variable', "const home = os.homedir();\nconst cd = path.join(home, '.claude');\n" + withDir('cd'), 3],
    ['process.env.HOME', withDir("path.join(process.env.HOME, '.claude')"), 1],
    ['a template string with ~', withDir('`~/.claude`'), 1],
    ['a template string with HOME', withDir('`${process.env.HOME}/.claude`'), 1],
    ['blanked through the chain', "let daemonEnv;\nconst env = daemonEnv = { ...process.env, HUGINN_APPD_CLAUDE_DIR: '', " + CC + ' };\n' + D + '{ env });', 3],
    ['deleted by a bracket', 'const env = ' + ISO + ";\ndelete env['HUGINN_APPD_CLAUDE_DIR'];\n" + D + '{ env });', 3],
  ]);
  for (const src of [
    D + '{ env: ' + ISO + ' });',
    'let daemonEnv;\nconst env = daemonEnv = ' + ISO + ';\n' + D + '{ env: daemonEnv });',
    "const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'x-'));\n" + withDir("path.join(tmp, 'claude')"),
    "let cd;\nbefore(() => { cd = path.join(tmp, 'claude'); });\ntest('x', () => { " + withDir('cd') + ' });',
  ]) assert.deepEqual(startProblems(src), [], src);
});
