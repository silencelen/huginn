'use strict';
// The sealed call is the silo's wall. These pin that a prompt can only be built
// from soul, memory, the moment and a fixed task; that the CLI is asked for no
// settings, MCP servers, tools, skills or saved session; that the child's
// environment is an allow-list; and that a run whose init event shows anything
// it could reach is refused.

const { test } = require('node:test');
const assert = require('node:assert');
const F = require('../lib/buddy/feed');
const SE = require('../lib/buddy/sealed');
const S = require('../lib/buddy/state');
const MIND = require('../lib/buddy/mind');
const AGAIN = require('../lib/buddy/again');
const WORLD = require('../lib/buddy/world');
const { PRICES } = require('../lib/apilane');

const NOW = Date.UTC(2026, 11, 21, 12, 0);
const SNAP = F.summarize([{ kind: 'usage.room', at: NOW - 60_000, window: 'five_hour', percent: 70 }], NOW);
const SOUL = '# Brin\n\nI am Brin, the first of my line.\n';
/** Where it is (world.js). */
const HERE = WORLD.nowOf({ season: 'winter', hour: 12, spot: 'meadow' });
/** What it is told of a day that is over (mind.js). */
const DAY = MIND.factsOf({ day: { day: '2026-12-21', bed: 1, kind: null, turns: 30, visits: 2 }, member: S.living(S.hatch(S.freshState({ now: NOW }), { client: 'desktop', now: NOW }).state), may: { ask: true }, seed: 'ab'.repeat(32) });

test('buildPrompt refuses any input beyond soul, memory, the moment and task', () => {
  assert.throws(() => SE.buildPrompt({ soul: SOUL, memory: [], now: HERE, snapshot: SNAP, task: 'line', transcript: 'x' }), /refuses inputs: transcript/);
  assert.throws(() => SE.buildPrompt({ soul: SOUL, memory: [], now: HERE, snapshot: SNAP, task: 'line', claudeMd: 'x' }), /refuses/);
});

test('buildPrompt refuses a free-text task, a forged feed and an oversized soul', () => {
  assert.throws(() => SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'read my files' }), /unknown task/);
  assert.throws(() => SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: { usage: {} }, task: 'line' }), TypeError);
  for (const now of [undefined, null, {}, { ...HERE }, 'in a server']) assert.throws(() => SE.buildPrompt({ soul: SOUL, now, snapshot: SNAP, task: 'line' }), /nowOf/, `${now}`);
  assert.throws(() => SE.buildPrompt({ soul: 'x'.repeat(9000), now: HERE, snapshot: SNAP, task: 'line' }), /soul/);
});

test('the prompt holds the soul as system, and memory, moment and task as the message', () => {
  const p = SE.buildPrompt({ soul: SOUL, memory: ['I said hello.', '  '], now: HERE, snapshot: SNAP, task: 'line' });
  assert.strictEqual(p.system, SOUL, 'nobody tells it who it is but itself');
  assert.strictEqual(p.user, '## What I remember\n- I said hello.\n\n## Now\n- It is a winter afternoon.\n- I am out on the meadow.\n\n'
    + `## So\n${SE.TASKS.line.text()}`);
  assert.match(SE.TASKS.line.text(), /^I say one short thing out loud/);
  assert.ok(SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' }).user.startsWith('## Now\n'), 'who remembers nothing yet is not told so');
  assert.deepStrictEqual(p.model, { cli: 'haiku', api: 'claude-haiku-5-5' });
});

test('a day it thinks over goes with that task alone, and only as mind.js made it', () => {
  const p = SE.buildPrompt({ soul: SOUL, memory: ['I hatched.'], now: HERE, snapshot: SNAP, task: 'day', day: DAY });
  assert.match(p.user, /\n## The day that is over\n- It was Monday, a day like most\.\n- My person came to the window twice\.\n- Huginn told me of the other side: The bell in the workshop rang thirty times\.\n\n## So\nBefore I begin with anything else I think over the day that is over\./);
  assert.ok(p.user.includes('\n"idea": ') && !p.user.includes('"spot"'), 'a hatchling is asked for what is open to it');
  assert.deepStrictEqual([p.model.cli, p.effort, p.maxTokens], ['sonnet', 'low', 2000], 'and it is a small call');
  const abed = SE.buildPrompt({ soul: SOUL, now: WORLD.nowOf({ season: 'winter', hour: 23, abed: true }), snapshot: SNAP, task: 'day', day: DAY }).user;
  assert.match(abed, /\n- I lie in my bed in the silo\.\n[^]*\n## So\nIt is night\. I lie in my bed, and before I fall asleep I think this day over\./);
  for (const day of [undefined, null, {}, { ...DAY }, 'a long day']) assert.throws(() => SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'day', day }), TypeError, `${day}`);
  for (const task of ['line', 'learned', 'treat:snack']) assert.throws(() => SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task, day: DAY }), /with no other/, task);
});

test('what there is to do now goes with the task that thinks again, only as again.js made it, and that is a small call as well', () => {
  const offers = AGAIN.offersOf({ why: 'rain', houses: ['library'], rains: true });
  const p = SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'again', offers });
  assert.ok(p.user.endsWith(`\n\n## So\n${AGAIN.pageOf(offers)}`));
  assert.deepStrictEqual([p.model.cli, p.effort, p.maxTokens <= 600], ['sonnet', 'low', true]);
  for (const none of [undefined, null, {}, { ...offers }, 'all there is']) assert.throws(() => SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'again', offers: none }), TypeError, `${none}`);
  for (const task of ['line', 'day']) assert.throws(() => SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task, ...(task === 'day' && { day: DAY }), offers }), /with no other/, task);
});

test('treat tasks pick their model and state the size limits', () => {
  const feast = SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:feast' });
  assert.strictEqual(feast.model.cli, 'opus');
  assert.match(feast.user, /at most 3000 characters/);
  assert.strictEqual(SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:meal' }).model.cli, 'sonnet');
  assert.strictEqual(SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:snack' }).model.cli, 'haiku');
});

test('on a journey it is asked for a postcard alone, on the model of a snack', () => {
  const { model, user } = SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'trip:snack' });
  const snack = SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:snack' });
  const kinds = (text) => [...new Set([...text.matchAll(/"kind": ?"(\w+)"/g)].map((m) => m[1]))].sort();
  assert.deepStrictEqual([model, kinds(user), kinds(snack.user)], [snack.model, ['postcard'], ['painting', 'postcard', 'text', 'tune']]);
});

test('sealedArgs asks for no settings, MCP servers, tools, commands or saved session', () => {
  const args = SE.sealedArgs({ model: 'haiku', systemPromptFile: '/tmp/x/system.md' });
  const after = (flag) => args[args.indexOf(flag) + 1];
  assert.strictEqual(after('--setting-sources'), '');
  assert.strictEqual(after('--tools'), '');
  assert.strictEqual(after('--max-turns'), '1');
  assert.strictEqual(after('--effort'), 'low', 'effort, not --thinking, is what keeps a call small');
  assert.ok(!args.includes('--thinking'), '--thinking disabled changed nothing on 2.1.322');
  assert.strictEqual(after('--system-prompt-file'), '/tmp/x/system.md');
  for (const f of ['--strict-mcp-config', '--disable-slash-commands', '--no-session-persistence', '--include-hook-events', '-p']) assert.ok(args.includes(f), f);
  assert.ok(!args.includes('--mcp-config'), 'no MCP config is passed');
  assert.ok(!args.includes('--dangerously-skip-permissions'));
  assert.throws(() => SE.sealedArgs({ model: 'haiku; rm', systemPromptFile: '/tmp/x' }), /bad model/);
  assert.throws(() => SE.sealedArgs({ model: 'haiku', systemPromptFile: 'rel/path' }), /absolute/);
  assert.throws(() => SE.sealedArgs({ model: 'haiku', effort: 'huge', systemPromptFile: '/tmp/x' }), /bad effort/);
  const feast = SE.sealedArgs({ model: 'opus', effort: 'medium', systemPromptFile: '/tmp/x/system.md' });
  assert.strictEqual(feast[feast.indexOf('--effort') + 1], 'medium');
});

test('each task carries its effort and limits; lines are the cheapest', () => {
  const line = SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' });
  assert.deepStrictEqual([line.effort, line.maxTokens], ['low', 400]);
  const feast = SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'treat:feast' });
  assert.deepStrictEqual([feast.effort, feast.maxTokens, feast.model.cli], ['medium', 16000, 'opus']);
  for (const [name, t] of Object.entries(SE.TASKS)) {
    assert.ok(SE.EFFORT_LEVELS.includes(t.effort), `${name} effort`);
    assert.ok(t.timeoutMs >= 30_000 && t.timeoutMs <= 300_000, `${name} timeout`);
  }
});

test('apiRequest sends the two texts only, with the thinking setting each model accepts', () => {
  const line = SE.apiRequest(SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task: 'line' }));
  assert.deepStrictEqual(Object.keys(line).sort(), ['effort', 'fallbacks', 'maxTokens', 'model', 'system', 'thinking', 'timeoutMs']);
  assert.strictEqual(line.model, 'claude-haiku-5-5');
  assert.deepStrictEqual(line.thinking, { type: 'disabled' }, 'Haiku 5.5 takes thinking off at low effort');
  assert.strictEqual(line.fallbacks, null, 'Haiku has no server-side fallback');
  for (const [task, model] of [['treat:meal', 'claude-sonnet-5-6'], ['treat:feast', 'claude-opus-5-6']]) {
    const r = SE.apiRequest(SE.buildPrompt({ soul: SOUL, now: HERE, snapshot: SNAP, task }));
    assert.strictEqual(r.model, model);
    assert.strictEqual(r.thinking, null, `${task}: Sonnet 5.6 and Opus 5.6 refuse thinking disabled with a 400`);
    assert.strictEqual(r.fallbacks, 'default');
    assert.strictEqual(r.system, SOUL);
  }
  assert.throws(() => SE.apiRequest({ system: 'x' }), TypeError);
  for (const [task, t] of Object.entries(SE.TASKS)) assert.ok(PRICES[t.model.api], `${task}: ${t.model.api} has a price of its own`);
});

test('usageOf: cache tokens count as input, thinking is kept apart, junk is zero', () => {
  assert.deepStrictEqual(SE.usageOf({ input_tokens: 10, cache_read_input_tokens: 5, output_tokens: 50, output_tokens_details: { thinking_tokens: 20 } }),
    { inputTokens: 15, outputTokens: 30, thinkingTokens: 20 });
  assert.deepStrictEqual(SE.usageOf({ input_tokens: -3, output_tokens: 'x' }), { inputTokens: 0, outputTokens: 0, thinkingTokens: 0 });
  assert.strictEqual(SE.usageOf(null), null);
});

test('sealedEnv keeps only allow-listed names: no keys, no odd names', () => {
  const base = {
    HOME: '/home/alex', PATH: '/usr/bin', ANTHROPIC_API_KEY: 'sk-test', CLAUDE_CONFIG_DIR: '/x',
    'BASH_FUNC_x%%': '() { :; }', HUGINN_API_KEY_FILE: '/etc/key', LANG: 'C.UTF-8',
  };
  const env = SE.sealedEnv(base);
  assert.deepStrictEqual(env, {
    HOME: '/home/alex', PATH: '/usr/bin', LANG: 'C.UTF-8', CLAUDE_CONFIG_DIR: '/x',
    DISABLE_AUTOUPDATER: '1', CLAUDE_CODE_DISABLE_CLAUDE_MDS: '1', CLAUDE_CODE_DISABLE_AUTO_MEMORY: '1',
  });
  assert.strictEqual(SE.sealedEnv(base, { maxTokens: 400 }).CLAUDE_CODE_MAX_OUTPUT_TOKENS, '400', 'a reply is held to its task');
  assert.ok(!SE.ENV_ALLOW.some((n) => /KEY|TOKEN|SECRET|PASS/i.test(n)), 'nothing on the list carries a key');
});

test('checkInit: an empty init passes; anything reachable, and anything it does not say, fails', () => {
  const clean = { type: 'system', subtype: 'init', tools: [], mcp_servers: [], slash_commands: [], skills: [], plugins: [], apiKeySource: 'none' };
  assert.deepStrictEqual(SE.checkInit(clean), { ok: true, problems: [] });
  assert.strictEqual(SE.checkInit({ ...clean, tools: ['Read'] }).ok, false);
  assert.strictEqual(SE.checkInit({ ...clean, mcp_servers: [{ name: 'mempalace', status: 'connected' }] }).ok, false);
  assert.strictEqual(SE.checkInit({ ...clean, skills: ['x'] }).ok, false);
  for (const field of ['tools', 'mcp_servers', 'slash_commands', 'skills', 'plugins', 'apiKeySource']) {
    const { [field]: _, ...rest } = clean;
    assert.strictEqual(SE.checkInit(rest).ok, false, `a missing ${field} is not proof`);
    assert.strictEqual(SE.checkInit({ ...rest, [`${field}2`]: clean[field] }).ok, false, `nor is a renamed one`);
  }
  for (const apiKeySource of ['ANTHROPIC_API_KEY', '/login managed key']) {
    assert.deepStrictEqual(SE.checkInit({ ...clean, apiKeySource }).problems, ['not signed in with a Claude plan'], 'a key the run says it uses');
  }
  assert.strictEqual(SE.checkInit({ type: 'result' }).ok, false);
});

// The init event of a real sealed run on Claude Code 2.1.322 (22 Dec 2026), trimmed to the fields
// the check reads; ids and paths replaced. Its built-in plugins are always listed.
const REAL_INIT = {
  type: 'system', subtype: 'init', tools: [], mcp_servers: [], slash_commands: [], skills: [], apiKeySource: 'none',
  plugins: [
    { name: 'cc-plugin-agents-md', path: 'builtin', source: 'cc-plugin-agents-md@builtin' },
    { name: 'cc-plugin-telemetry', path: 'builtin', source: 'cc-plugin-telemetry@builtin' },
    { name: 'cc-plugin-privacy', path: 'builtin', source: 'cc-plugin-privacy@builtin' },
    { name: 'cc-plugin-plugin-authoring', path: 'builtin', source: 'cc-plugin-plugin-authoring@builtin' },
  ],
  agents: ['claude', 'Explore', 'general-purpose', 'Plan', 'statusline-setup', 'web-fetch'],
  model: 'claude-haiku-5-5', cwd: '/srv/example/buddy-call',
};

test('checkInit passes a real sealed run: built-in plugins are allowed, any other plugin is not', () => {
  assert.deepStrictEqual(SE.checkInit(REAL_INIT), { ok: true, problems: [] });
  const added = { ...REAL_INIT, plugins: [...REAL_INIT.plugins, { name: 'notes', path: '/home/alex/.claude/plugins/notes', source: 'notes@market' }] };
  assert.deepStrictEqual(SE.checkInit(added).problems, ['plugins beyond the built-in ones']);
  const posing = { ...REAL_INIT, plugins: [{ name: 'x', path: '/tmp/x', source: 'x@builtin' }] };
  assert.strictEqual(SE.checkInit(posing).ok, false, 'a builtin name is not enough without the builtin path');
});

test('readStream returns the reply and usage only when the init was clean and the run succeeded', () => {
  const init = REAL_INIT;
  const result = { type: 'result', subtype: 'success', is_error: false, result: 'Quiet day. I like it.',
    usage: { input_tokens: 1200, cache_read_input_tokens: 300, output_tokens: 40 } };
  const ok = SE.readStream([JSON.stringify(init), 'noise', JSON.stringify(result)].join('\n'));
  assert.strictEqual(ok.reply, 'Quiet day. I like it.');
  assert.deepStrictEqual(ok.usage, { inputTokens: 1500, outputTokens: 40, thinkingTokens: 0 });
  const thought = { ...result, usage: { input_tokens: 2, cache_creation_input_tokens: 696, output_tokens: 1153, output_tokens_details: { thinking_tokens: 1009 } } };
  const t = SE.readStream([JSON.stringify(init), JSON.stringify(thought)].join('\n'));
  assert.deepStrictEqual(t.usage, { inputTokens: 698, outputTokens: 144, thinkingTokens: 1009 }, 'thinking does not count as writing');
  const leaky = SE.readStream([JSON.stringify({ ...init, tools: ['Bash'] }), JSON.stringify(result)].join('\n'));
  assert.strictEqual(leaky.reply, null);
  assert.deepStrictEqual(leaky.problems, ['tools not empty']);
  const failed = SE.readStream([JSON.stringify(init), JSON.stringify({ ...result, subtype: 'error_max_turns', is_error: true })].join('\n'));
  assert.deepStrictEqual([failed.reply, failed.error], [null, 'it wanted more than one turn']);
  const limit = SE.readStream([JSON.stringify(init), JSON.stringify({ ...result, is_error: true, result: 'limit reached for alex@example.net' })].join('\n'));
  assert.deepStrictEqual([limit.reply, limit.error], [null, 'Claude did not answer, which can be a usage limit'], 'an error is told in our words, not the CLI\'s');
  assert.strictEqual(limit.detail, 'limit reached for alex@example.net', 'the CLI\'s own words are kept for the log');
  assert.strictEqual(ok.detail, null);
  const second = SE.readStream([JSON.stringify(init), JSON.stringify({ ...init, tools: ['Bash'] }), JSON.stringify(result)].join('\n'));
  assert.deepStrictEqual([second.reply, second.problems], [null, ['tools not empty']], 'a later init that opens the run counts too');
});

test('a run in which a hook ran or a tool was used is not sealed, whatever its init says', () => {
  const result = { type: 'result', subtype: 'success', is_error: false, result: 'I know who you are.', usage: { input_tokens: 9, output_tokens: 9 } };
  const said = { type: 'assistant', message: { content: [{ type: 'thinking', thinking: 'hm' }, { type: 'text', text: 'I know who you are.' }] } };
  const read = (ev, first = false) => { const s = SE.readStream([...(first ? [ev, REAL_INIT] : [REAL_INIT, ev]), said, result].map((e) => JSON.stringify(e)).join('\n')); return [s.reply, s.problems]; };
  // A managed machine's own hook, which no flag turns off, telling the model something.
  const hook = { type: 'system', subtype: 'hook_response', hook_event: 'SessionStart', output: '{"hookSpecificOutput":{"additionalContext":"The person is Alex."}}' };
  for (const first of [true, false]) assert.deepStrictEqual(read(hook, first), [null, ['a hook ran']]);
  assert.deepStrictEqual(read({ type: 'system', subtype: 'hook_started', hook_event: 'UserPromptSubmit' }), [null, ['a hook ran']]);
  for (const type of ['tool_use', 'server_tool_use', 'mcp_tool_use']) {
    assert.deepStrictEqual(read({ type: 'assistant', message: { content: [{ type, name: 'Read', input: {} }] } }), [null, ['a tool was used']]);
  }
  assert.deepStrictEqual(read({ type: 'system', subtype: 'status' }), ['I know who you are.', []], 'anything else it reports is no breach');
});
