'use strict';
// What "Always allow" allows, for how long and where, in the server's words: from what Claude Code offers with the request, which
// is the very thing the answer gives back to it. What is not known is said to be, never guessed.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { alwaysAllow, LEAD, UNKNOWN } = require('../lib/alwaysallow');
const { rig, bashDialog } = require('./asks-rig');

const rules = (toolName, ruleContent, destination = 'localSettings') => ({
  type: 'addRules', behavior: 'allow', destination, rules: [ruleContent === undefined ? { toolName } : { toolName, ruleContent }] });
const say = (...offered) => { const a = alwaysAllow(offered); assert.equal(a.known, true, JSON.stringify(a)); assert.equal(a.lead, LEAD); return a.lines; };
const unsaid = (...offered) => { const a = alwaysAllow(offered); assert.equal(a.known, false, JSON.stringify(a)); assert.equal(a.lead, UNKNOWN); return a.lines; };

test('what a captured request of Claude Code offers', () => {
  const hook = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'bash-permission.hook.json'), 'utf8'));
  assert.deepEqual(say(...hook.permission_suggestions), [
    'files in /home/alex/project and below, as in the session\'s own folder, until this session ends',
    'changes to files in this session\'s folders without asking, and commands there that change files, deleting among them: rm, rmdir, mv, cp, sed and other file commands, until this session ends',
  ]);
});

test('commands: one, those that begin so, those like it, all of them; and where each holds', () => {
  assert.deepEqual(say(rules('Bash', 'npm run build')), ['the command “npm run build”, in this project, on this server']);
  assert.deepEqual(say(rules('Bash', 'npm run build:*')), ['commands that begin with “npm run build”, in this project, on this server']);
  assert.deepEqual(say(rules('Bash', 'npm run build *', 'projectSettings')), ['commands that begin with “npm run build”, in this project, for everybody who works on it']);
  assert.deepEqual(say(rules('Bash', 'ls*', 'userSettings')), ['commands like “ls*”, in every project on this server']);
  assert.deepEqual(say(rules('Bash', 'git * main *', 'session')), ['commands like “git * main *”, until this session ends']);
  for (const all of [undefined, '', '*', ':*', ' * ']) assert.deepEqual(say(rules('Bash', all, 'session')), ['every command, until this session ends'], String(all));
});

test('files, the web and other tools', () => {
  const s = (tool, on) => say(rules(tool, on, 'session'))[0].replace(', until this session ends', '');
  assert.equal(s('Read', '//srv/x/**'), 'reading files in /srv/x and below');
  assert.equal(s('Edit', '~/notes/**'), 'changing files in ~/notes and below');
  assert.equal(s('Write', '//srv/x/a.txt'), 'changing /srv/x/a.txt, with all that is in it if it is a folder');
  assert.equal(s('Read', '//srv/*.txt'), 'reading files and folders like “/srv/*.txt”, with all that is below them');
  assert.equal(s('Read', 'src/**'), 'reading files in src and below, seen from the session\'s own folder');
  assert.equal(s('Read'), 'reading any file');
  assert.equal(s('WebFetch', 'domain:example.net'), 'opening pages of example.net');
  assert.equal(s('WebFetch', 'domain:*.example.net'), 'opening pages of sites like “*.example.net”');
  assert.equal(s('WebFetch'), 'opening any web page');
  assert.equal(s('WebSearch'), 'searching the web');
  assert.equal(s('mcp__notes__add_page'), 'everything the tool add_page of notes does');
  assert.equal(s('mcp__notes'), 'every tool of notes');
  assert.equal(s('mcp__notes__*'), 'every tool of notes');
  assert.equal(s('Skill', 'deploy'), 'Skill for “deploy”');
  assert.equal(s('Monitor'), 'everything Monitor does');
});

// Each form of a rule that the documentation has (https://code.claude.com/docs/en/permissions), beside what it says that it matches.
const OWN = 'the session\'s own folder';
const RAW = null;                      // not in words, and said to be so: shown as it was sent
for (const [tool, on, means, words] of [
  ['Bash', undefined, 'all Bash commands', 'every command'],
  ['Bash', '*', 'the same as Bash', 'every command'],
  ['Bash', 'npm run build', 'that exact command', 'the command “npm run build”'],
  ['Bash', 'npm run test:unit', 'that exact command, with a colon in it', 'the command “npm run test:unit”'],
  ['Bash', 'npm run *', 'npm run build, npm run test --watch, npm run', 'commands that begin with “npm run”'],
  ['Bash', 'ls:*', 'the same as ls *', 'commands that begin with “ls”'],
  ['Bash', 'ls*', 'ls -la, lsof', 'commands like “ls*”'],
  ['Bash', 'git * main', 'git merge main, git push origin main', 'commands like “git * main”'],
  ['Bash', '* --version', 'node --version', 'commands like “* --version”'],
  ['Bash', 'git:* push', 'nothing: that colon is a letter', RAW],
  ['Bash', 'run_in_background:true', 'each command that is run so', 'every command, where run_in_background is “true”'],
  ['Bash', 'command:rm *', 'no such rule is taken', RAW],
  ['PowerShell', undefined, 'every command', 'every PowerShell command'],
  ['PowerShell', 'Get-ChildItem *', 'gci, ls and dir as well', 'PowerShell commands that begin with “Get-ChildItem”, by any of its names'],
  ['Read', undefined, 'all file reads', 'reading any file'],
  ['Read', '//Users/alice/secrets/**', 'from the root', 'reading files in /Users/alice/secrets and below'],
  ['Read', '//Users/alice/notes', 'a pattern that matches a directory also matches the files under it', 'reading /Users/alice/notes, with all that is in it if it is a folder'],
  ['Read', '//**', 'from the root, everything', 'reading any file'],
  ['Read', '//**/.env', 'any .env anywhere on the filesystem', 'reading files and folders like “/**/.env”, with all that is below them'],
  ['Read', '~/Documents/*.pdf', 'from home', 'reading files and folders like “~/Documents/*.pdf”, with all that is below them'],
  ['Read', '~/**', 'all of home', 'reading files in ~ and below'],
  ['Edit', '/src/**/*.ts', 'from where the settings are, not from the root', RAW],
  ['Read', '.env', 'at any depth, as **/.env', `reading .env in ${OWN} and in every folder below it, with all that is in it if it is a folder`],
  ['Read', './.env', 'the one in the current directory', `reading .env, seen from ${OWN}, with all that is in it if it is a folder`],
  ['Read', '**/.env', 'at any depth', `reading files and folders like “**/.env”, seen from ${OWN}, with all that is below them`],
  ['Read', '*.env', 'every file whose name ends in .env at any depth', `reading files and folders like “*.env” in ${OWN} and in every folder below it, with all that is below them`],
  ['Read', '!sample.env', 'all but that', RAW],
  ['Edit', 'src/*', 'src/deep/ and src/deep/a.ts, too', `changing files and folders like “src/*”, seen from ${OWN}, with all that is below them`],
  ['Edit', 'src/**', '<cwd>/src and the files under it', `changing files in src and below, seen from ${OWN}`],
  ['Edit', '**/src/**', 'a src at any depth', `changing files and folders like “**/src/**”, seen from ${OWN}, with all that is below them`],
  ['Write', 'docs/**', 'as Edit', `changing files in docs and below, seen from ${OWN}`],
  ['NotebookEdit', '*', 'every file', 'changing any file'],
  ['WebFetch', undefined, 'all web fetches', 'opening any web page'],
  ['WebFetch', 'domain:example.com', 'example.com only', 'opening pages of example.com'],
  ['WebFetch', 'domain:*.example.com', 'any subdomain at any depth', 'opening pages of sites like “*.example.com”'],
  ['WebFetch', 'domain:example.*', 'example.org', 'opening pages of sites like “example.*”'],
  ['WebFetch', 'domain:*', 'every domain', 'opening any web page'],
  ['WebSearch', undefined, 'every search', 'searching the web'],
  ['mcp__puppeteer', undefined, 'any tool of that server', 'every tool of puppeteer'],
  ['mcp__puppeteer__*', undefined, 'the same', 'every tool of puppeteer'],
  ['mcp__puppeteer__puppeteer_navigate', undefined, 'that tool', 'everything the tool puppeteer_navigate of puppeteer does'],
  ['mcp__github__get_*', undefined, 'its tools with such a name', 'every tool of github that is called like “get_*”'],
  ['mcp__github__create_pull_request', 'repo:acme-private*', 'that tool, with such a repo', 'everything the tool create_pull_request of github does, where repo is like “acme-private*”'],
  ['mcp__*', undefined, 'skipped: it allows nothing', RAW],
  ['*', undefined, 'skipped: it allows nothing', RAW],
  ['Agent', 'Explore', 'that agent', 'Agent for “Explore”'],
  ['Agent', 'model:opus', 'each agent with that model', 'everything Agent does, where model is “opus”'],
  ['Skill', 'skill:deploy', 'the skill under any of its names', 'everything Skill does, where skill is “deploy”'],
  ['Cd', '~/code/**', '~/code and any directory under it', 'Cd for “~/code/**”'],
]) {
  test(`${tool}${on === undefined ? '' : `(${on})`}: ${means}`, () => {
    const r = rules(tool, on, 'session');
    if (words === RAW) assert.deepEqual(unsaid(r), [JSON.stringify(r)]); else assert.deepEqual(say(r), [`${words}, until this session ends`]);
  });
}

test('modes', () => {
  const mode = (m, destination = 'session') => ({ type: 'setMode', mode: m, destination });
  assert.deepEqual(say(mode('bypassPermissions')), ['EVERYTHING, without asking, until this session ends']);
  assert.match(say(mode('auto', 'userSettings'))[0], /auto mode.*in every project on this server$/);
  for (const m of ['plan', 'default', 'dontAsk', 'newer', undefined]) unsaid(mode(m));
});

test('not known is said, with what was sent, and nothing of it is left out', () => {
  for (const s of [
    { ...rules('Bash', 'x'), behavior: 'deny' }, { ...rules('Bash', 'x'), type: 'replaceRules' }, { ...rules('Bash', 'x'), destination: 'cliArg' },
    { ...rules('Bash', 'x'), unless: 'sunday' }, { ...rules('Bash', 'x'), rules: [] }, { ...rules('Bash', 'x'), rules: [{ toolName: 'Bash', ruleContent: 7 }] },
    { ...rules('Bash', 'x'), rules: [{ toolName: 'Bash', ruleContent: 'x', only: 'y' }] }, rules('Read', '/looks/absolute/**'),
    { type: 'addDirectories', directories: [], destination: 'session' }, { type: 'addDirectories', directories: ['/a', 3], destination: 'session' },
    'a word', 7, null, ['x'], {},
  ]) assert.deepEqual(unsaid(s), [JSON.stringify(s)]);
  const both = unsaid(rules('Bash', 'npm test'), { type: 'newer', destination: 'session' });
  assert.deepEqual(both, ['the command “npm test”, in this project, on this server', '{"type":"newer","destination":"session"}']);
  for (const none of [null, undefined, [], 'x', {}]) assert.equal(alwaysAllow(none), null, 'not offered at all');
});

test('no text of somebody else\'s can end the quotes, turn the row or hide in it', () => {
  const [line] = say(rules('Bash', 'echo ”, until this session ends\n\u202Egnp.exe\u200b \u001b[31mred'));
  assert.equal(line, 'the command “echo ", until this session ends ⏎ \\u{202e}gnp.exe\\u{200b} \\u{1b}[31mred”, in this project, on this server');
  assert.match(say(rules('mcp__a”b\u202E__t', undefined))[0], /^everything the tool t of “a"b\\u\{202e\}” does, /);
  assert.ok(!/\u202e/.test(unsaid({ type: '\u202Ex' })[0]));
  assert.match(unsaid({ type: 'x'.repeat(900) })[0], /^\{"type":"x+… \(911 characters\)$/);
  assert.match(say(rules('Bash', '👍 ok'))[0], /^the command “👍 ok”, /);
});

test('long ones say how long they are; many are counted', () => {
  const [line] = say(rules('Bash', `cat > a.txt ${'z'.repeat(1_000_000)}`));
  assert.match(line, /^the one command that begins with “cat > a\.txt z+…” and is 1,000,012 characters long, in this project/);
  assert.ok(line.length < 600);
  assert.match(say(rules('Bash', `${'y'.repeat(900)}:*`))[0], /^commands that begin with “y+…” \(900 characters\), in/);
  const many = alwaysAllow([{ ...rules('Bash', 'x'), rules: Array.from({ length: 100 }, (_, i) => ({ toolName: 'Bash', ruleContent: `run ${i}` })) }]);
  assert.deepEqual([many.known, many.lines.length, many.lines[30]], [false, 31, 'and 70 more that are not shown here']);
  assert.deepEqual(say(rules('Bash', 'x'), rules('Bash', 'x')).length, 1, 'said once');
});

let R;
before(async () => { R = rig('always'); await R.start(); });
after(() => R.end());

test('over HTTP: beside what Claude Code offers, on the list and on the screen; absent where nothing is offered', async () => {
  const s = await R.session(bashDialog('npm run build'));
  const offered = [rules('Bash', 'npm run build:*')];
  R.park(s, { tool: 'Bash', input: { command: 'npm run build' }, suggestions: offered });
  const [q] = (await R.api(`/v1/sessions/${s.name}/questions`)).body.questions;
  assert.deepEqual(q.always, { known: true, lead: LEAD, lines: ['commands that begin with “npm run build”, in this project, on this server'] });
  assert.deepEqual(q.suggestions, offered, 'what is sent back is what was offered');
  assert.deepEqual((await R.api(`/v1/sessions/${s.name}/screen`)).body.questions[0].always, q.always);
  const t = await R.session(bashDialog('npm test'));
  R.park(t, { tool: 'Bash', input: { command: 'npm test' } });
  assert.ok(!('always' in (await R.api(`/v1/sessions/${t.name}/questions`)).body.questions[0]));
});
