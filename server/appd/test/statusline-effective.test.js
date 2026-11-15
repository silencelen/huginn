'use strict';
// The context window the meter is drawn against: the session's AUTO-COMPACT
// window, not the model's (lib/statusline.js effectiveContext, lib/compactwindow.js).
//
// Claude Code's status-line JSON always reports `context_window_size` = the
// model window (1m) and `used_percentage` against it. With an auto-compact
// window configured, Claude Code itself counts against THAT: `/context` prints
// `30.5k/500k tokens (6%)` and `Auto-compact window: 500k tokens` (2.1.322,
// fixtures/transcripts/context-500k-2.1.322.jsonl). Filesystem-only, in scratch
// directories.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const sl = require('../lib/statusline');
const cw = require('../lib/compactwindow');
const cu = require('../lib/contextusage');

const STATUS = require('./fixtures/statusline-2.1.306.json');
const FIX500 = path.join(__dirname, 'fixtures', 'transcripts', 'context-500k-2.1.322.jsonl');
const TABLE500 = JSON.parse(fs.readFileSync(FIX500, 'utf8').trim().split('\n')[1]);
const BREAKDOWN500 = cu.breakdownFromRecord(TABLE500);

/** A status-line reading at `used` tokens of a 1m model window. */
function raw(used, { window = 1000000 } = {}) {
  return { used, window, percent: Math.round(used * 100 / window), exceeds200k: used > 200000 };
}
function scratch() { return fs.mkdtempSync(path.join(os.tmpdir(), `sle-${process.pid}-`)); }
function writeJson(file, o) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, typeof o === 'string' ? o : JSON.stringify(o));
}

// ---- effectiveContext ----------------------------------------------------------

test('status line 1m + a /context reading of 500k: the window is 500k, the percent is of 500k', () => {
  const c = sl.effectiveContext(raw(30500), { breakdown: BREAKDOWN500, breakdownTranscript: '/t/a.jsonl', transcript: '/t/a.jsonl' });
  assert.deepEqual(c, {
    used: 30500, window: 500000, modelWindow: 1000000, windowSource: 'context', percent: 6, exceeds200k: false,
  });
  // 300k of 500k is 60%, not the status line's 30%.
  assert.equal(sl.effectiveContext(raw(300000), { breakdown: BREAKDOWN500 }).percent, 60);
  // The reading's maxTokens stands in when it has no Auto-compact line (an older table).
  const noLine = { ...BREAKDOWN500, autocompactWindow: null, maxTokens: 400000 };
  assert.equal(sl.effectiveContext(raw(100000), { breakdown: noLine }).window, 400000);
  // A /context reading beats the settings: the running session said what it runs under.
  assert.equal(sl.effectiveContext(raw(100000), { breakdown: BREAKDOWN500, settingsWindow: 200000 }).windowSource, 'context');
});

test('no /context reading: settings 500k apply at 120k used, and not to a session already at 882k', () => {
  const at120 = sl.effectiveContext(raw(120000), { settingsWindow: 500000 });
  assert.equal(at120.window, 500000);
  assert.equal(at120.windowSource, 'settings');
  assert.equal(at120.percent, 24);
  assert.equal(at120.modelWindow, 1000000);
  // A session past the setting cannot be running under it (it started before the setting was added).
  const at882 = sl.effectiveContext(raw(882000), { settingsWindow: 500000 });
  assert.equal(at882.window, 1000000);
  assert.equal(at882.windowSource, 'model');
  assert.equal(at882.percent, 88);
  // Exactly at the window still counts as under it.
  assert.equal(sl.effectiveContext(raw(500000), { settingsWindow: 500000 }).windowSource, 'settings');
  // Lazy: a thunk is only called when there is no /context reading.
  let calls = 0;
  const thunk = () => { calls += 1; return 500000; };
  assert.equal(sl.effectiveContext(raw(1000), { breakdown: BREAKDOWN500, settingsWindow: thunk }).windowSource, 'context');
  assert.equal(calls, 0);
  assert.equal(sl.effectiveContext(raw(1000), { settingsWindow: thunk }).windowSource, 'settings');
  assert.equal(calls, 1);
});

test('a /context reading from a PREVIOUS transcript of the same tmux name is ignored', () => {
  const c = sl.effectiveContext(raw(120000), {
    breakdown: BREAKDOWN500, breakdownTranscript: '/t/old.jsonl', transcript: '/t/new.jsonl',
  });
  assert.equal(c.windowSource, 'model');
  assert.equal(c.window, 1000000);
  // ... and falls through to the settings, which still apply.
  const s = sl.effectiveContext(raw(120000), {
    breakdown: BREAKDOWN500, breakdownTranscript: '/t/old.jsonl', transcript: '/t/new.jsonl', settingsWindow: 300000,
  });
  assert.equal(s.windowSource, 'settings');
  assert.equal(s.window, 300000);
});

test('an auto-compact window larger than the model window is still used, and the percent stays sane', () => {
  const big = { ...BREAKDOWN500, autocompactWindow: 2000000, maxTokens: 2000000 };
  const c = sl.effectiveContext(raw(900000), { breakdown: big });
  assert.equal(c.window, 2000000);
  assert.equal(c.modelWindow, 1000000);
  assert.equal(c.percent, 45);
  // Past the window (a reading that lags): clamped, never over 100.
  const small = { ...BREAKDOWN500, autocompactWindow: 100000, maxTokens: 100000 };
  assert.equal(sl.effectiveContext(raw(400000), { breakdown: small }).percent, 100);
});

test('never a window <= 0, never a divide by zero, never a "0 of 1m" claim', () => {
  // Before the first response the raw reading is null: it stays null whatever the window sources say.
  assert.equal(sl.effectiveContext(null, { breakdown: BREAKDOWN500, settingsWindow: 500000 }), null);
  const before = { ...STATUS, context_window: { ...STATUS.context_window, current_usage: null, used_percentage: null } };
  assert.equal(sl.parseStatusRecord(before).context, null, 'the existing null rule in contextOf');
  // Zero, negative, NaN and string windows from any source are not windows.
  for (const bad of [0, -5, NaN, '500000', null]) {
    const b = { ...BREAKDOWN500, autocompactWindow: bad, maxTokens: bad };
    const c = sl.effectiveContext(raw(1000), { breakdown: b, settingsWindow: bad });
    assert.equal(c.window, 1000000, `bad window ${String(bad)}`);
    assert.equal(c.windowSource, 'model');
  }
  // The status line without a window size and no other source: no window, the harness's own percent kept.
  const noWin = { used: 1000, window: null, percent: 3, exceeds200k: false };
  const c = sl.effectiveContext(noWin, {});
  assert.equal(c.window, null);
  assert.equal(c.modelWindow, 0);
  assert.equal(c.windowSource, null);
  assert.equal(c.percent, 3);
  // ... but a /context reading gives it one.
  const d = sl.effectiveContext(noWin, { breakdown: BREAKDOWN500 });
  assert.equal(d.window, 500000);
  assert.equal(d.modelWindow, 0);
  assert.equal(d.percent, 0);
  // used = 0 with a window is a real reading of 0%.
  assert.equal(sl.effectiveContext(raw(0), { settingsWindow: 500000 }).percent, 0);
});

test('model source keeps Claude Code\'s own percentage', () => {
  const c = sl.effectiveContext({ used: 35334, window: 1000000, percent: 4, exceeds200k: false }, {});
  assert.deepEqual(c, { used: 35334, window: 1000000, modelWindow: 1000000, windowSource: 'model', percent: 4, exceeds200k: false });
});

// ---- settings resolution (pure) --------------------------------------------------

const ID = 'claude-fable-5-2';

test('env beats modelSettings beats top level', () => {
  const user = { autoCompactWindow: 300000, modelSettings: { [ID]: { autoCompactWindow: 400000 } } };
  assert.equal(cw.resolveWindow({ env: { CLAUDE_CODE_AUTO_COMPACT_WINDOW: '500000' }, user, modelId: ID }), 500000);
  assert.equal(cw.resolveWindow({ env: {}, user, modelId: ID }), 400000);
  assert.equal(cw.resolveWindow({ env: {}, user: { autoCompactWindow: 300000 }, modelId: ID }), 300000);
  assert.equal(cw.resolveWindow({ env: {}, modelId: ID }), null, 'nothing configured');
  // A modelSettings entry in the USER file still beats a top-level value in the project file.
  assert.equal(cw.resolveWindow({ env: {}, user: { modelSettings: { [ID]: { autoCompactWindow: 400000 } } }, local: { autoCompactWindow: 200000 }, modelId: ID }), 400000);
  // The env a settings file sets for the session counts as env, under the real one.
  assert.equal(cw.resolveWindow({ env: {}, user, project: { env: { CLAUDE_CODE_AUTO_COMPACT_WINDOW: '250000' } }, modelId: ID }), 250000);
  assert.equal(cw.resolveWindow({ env: { CLAUDE_CODE_AUTO_COMPACT_WINDOW: '500000' }, project: { env: { CLAUDE_CODE_AUTO_COMPACT_WINDOW: '250000' } }, modelId: ID }), 500000);
});

test('project local beats project beats user', () => {
  const user = { autoCompactWindow: 100000 };
  const project = { autoCompactWindow: 200000 };
  const local = { autoCompactWindow: 300000 };
  assert.equal(cw.resolveWindow({ env: {}, user, project, local, modelId: ID }), 300000);
  assert.equal(cw.resolveWindow({ env: {}, user, project, modelId: ID }), 200000);
  assert.equal(cw.resolveWindow({ env: {}, user, modelId: ID }), 100000);
  // A bad value in a later file does not hide a good one in an earlier file.
  assert.equal(cw.resolveWindow({ env: {}, user, project, local: { autoCompactWindow: 'big' }, modelId: ID }), 200000);
  const m = (v) => ({ modelSettings: { [ID]: { autoCompactWindow: v } } });
  assert.equal(cw.resolveWindow({ env: {}, user: m(1000), project: m(2000), local: m(3000), modelId: ID }), 3000);
  assert.equal(cw.resolveWindow({ env: {}, user: m(1000), project: m(2000), modelId: ID }), 2000);
});

test('modelSettings keyed by a different model id than the session\'s is not applied', () => {
  const user = { modelSettings: { 'claude-opus-5-5': { autoCompactWindow: 400000 } } };
  assert.equal(cw.resolveWindow({ env: {}, user, modelId: ID }), null);
  assert.equal(cw.resolveWindow({ env: {}, user: { ...user, autoCompactWindow: 300000 }, modelId: ID }), 300000);
  // No model id from the status line: no modelSettings entry can be chosen.
  assert.equal(cw.resolveWindow({ env: {}, user, modelId: null }), null);
  // The window-suffixed id the harness reports still finds its base model's entry.
  assert.equal(cw.resolveWindow({ env: {}, user, modelId: 'claude-opus-5-5[1m]' }), 400000);
  // A prototype key is not a model.
  assert.equal(cw.resolveWindow({ env: {}, user: { modelSettings: {} }, modelId: '__proto__' }), null);
});

test('values that are not a positive whole count are ignored, never thrown on', () => {
  for (const bad of [0, -1, -500000, '500000', '500k', 1.5, NaN, Infinity, null, true, {}, []]) {
    assert.equal(cw.resolveWindow({ env: {}, user: { autoCompactWindow: bad }, modelId: ID }), null, `top level ${JSON.stringify(bad)}`);
    assert.equal(cw.resolveWindow({ env: {}, user: { modelSettings: { [ID]: { autoCompactWindow: bad } } }, modelId: ID }), null, `model ${JSON.stringify(bad)}`);
  }
  for (const bad of ['', '0', '-5', 'abc', '500k', '1e6', ' ']) {
    assert.equal(cw.resolveWindow({ env: { CLAUDE_CODE_AUTO_COMPACT_WINDOW: bad }, user: { autoCompactWindow: 300000 }, modelId: ID }), 300000, `env ${JSON.stringify(bad)}`);
  }
  // Shapes that are not settings at all.
  for (const junk of [null, 'x', 42, [], { modelSettings: 'x' }, { modelSettings: { [ID]: 'x' } }, { env: 'x' }]) {
    assert.equal(cw.resolveWindow({ env: {}, user: junk, project: junk, local: junk, modelId: ID }), null);
  }
  assert.equal(cw.resolveWindow({}), null);
  assert.equal(cw.resolveWindow(), null);
});

// ---- settings files --------------------------------------------------------------

test('settings files: read, cached by mtime, missing or invalid JSON ignored without a throw', () => {
  const dir = scratch();
  const userFile = path.join(dir, 'home', '.claude', 'settings.json');
  const cwd = path.join(dir, 'project');
  fs.mkdirSync(cwd, { recursive: true });
  const env = {};
  // Nothing anywhere.
  assert.equal(cw.settingsWindowFor({ userFile, cwd, modelId: ID, env }), null);
  writeJson(userFile, { autoCompactWindow: 100000 });
  assert.equal(cw.settingsWindowFor({ userFile, cwd, modelId: ID, env }), 100000);
  writeJson(path.join(cwd, '.claude', 'settings.json'), { autoCompactWindow: 200000 });
  assert.equal(cw.settingsWindowFor({ userFile, cwd, modelId: ID, env }), 200000);
  writeJson(path.join(cwd, '.claude', 'settings.local.json'), { modelSettings: { [ID]: { autoCompactWindow: 300000 } } });
  assert.equal(cw.settingsWindowFor({ userFile, cwd, modelId: ID, env }), 300000);
  // Invalid JSON in the local file: ignored, the project file's value stands.
  writeJson(path.join(cwd, '.claude', 'settings.local.json'), '{"modelSettings": {');
  assert.doesNotThrow(() => cw.settingsWindowFor({ userFile, cwd, modelId: ID, env }));
  assert.equal(cw.settingsWindowFor({ userFile, cwd, modelId: ID, env }), 200000);
  // No cwd (a session the state hook has not described): the user file alone.
  assert.equal(cw.settingsWindowFor({ userFile, cwd: null, modelId: ID, env }), 100000);
  // A directory where the file should be, and a missing user file: no throw.
  assert.equal(cw.settingsWindowFor({ userFile: dir, cwd: path.join(dir, 'nowhere'), modelId: ID, env }), null);
  fs.rmSync(dir, { recursive: true, force: true });
});

test('a changed settings file is read again; an unchanged one is not', () => {
  const dir = scratch();
  const file = path.join(dir, 'settings.json');
  writeJson(file, { autoCompactWindow: 100000 });
  const t1 = (Date.now() - 60_000) / 1000;
  fs.utimesSync(file, t1, t1);
  assert.deepEqual(cw.readJsonCached(file), { autoCompactWindow: 100000 });
  const reads = cw.cacheStats().reads;
  assert.deepEqual(cw.readJsonCached(file), { autoCompactWindow: 100000 });
  assert.equal(cw.cacheStats().reads, reads, 'unchanged: served from the cache, a stat only');
  writeJson(file, { autoCompactWindow: 250000 });
  const t2 = (Date.now() - 30_000) / 1000;
  fs.utimesSync(file, t2, t2);
  assert.deepEqual(cw.readJsonCached(file), { autoCompactWindow: 250000 });
  fs.rmSync(file);
  assert.equal(cw.readJsonCached(file), null, 'deleted: nothing, not the cached copy');
  fs.rmSync(dir, { recursive: true, force: true });
});

// ---- statusFor, wired ------------------------------------------------------------

test('statusFor applies the window the caller resolves, with the model id and transcript from the record', () => {
  const dir = scratch();
  fs.mkdirSync(path.join(dir, sl.DIRNAME));
  const json = {
    ...STATUS,
    model: { id: ID, display_name: 'Fable 5.2' },
    transcript_path: '/t/a.jsonl',
    context_window: {
      ...STATUS.context_window,
      current_usage: { input_tokens: 500, cache_creation_input_tokens: 0, cache_read_input_tokens: 30000 },
      used_percentage: 3,
    },
  };
  fs.writeFileSync(path.join(dir, sl.DIRNAME, 'a'), JSON.stringify(json));
  let seen = null;
  const r = sl.statusFor(dir, 'a', {
    windowFor: (info) => { seen = info; return { breakdown: BREAKDOWN500, breakdownTranscript: '/t/a.jsonl' }; },
  });
  assert.deepEqual(seen, { modelId: ID, transcript: '/t/a.jsonl', used: 30500 });
  assert.deepEqual(r.context, { used: 30500, window: 500000, modelWindow: 1000000, windowSource: 'context', percent: 6, exceeds200k: false });
  // The breakdown was read from another transcript than the one this record is on: ignored.
  const r2 = sl.statusFor(dir, 'a', { windowFor: () => ({ breakdown: BREAKDOWN500, breakdownTranscript: '/t/older.jsonl' }) });
  assert.equal(r2.context.windowSource, 'model');
  assert.equal(r2.context.percent, 3);
  // No resolver: the model window, labelled.
  assert.equal(sl.statusFor(dir, 'a').context.windowSource, 'model');
  // A resolver that throws costs the correction, not the row.
  const r3 = sl.statusFor(dir, 'a', { windowFor: () => { throw new Error('boom'); } });
  assert.equal(r3.context.window, 1000000);
  assert.equal(r3.model, 'Fable 5.2');
  fs.rmSync(dir, { recursive: true, force: true });
});

// ---- a /context table taken under another model (after a /model switch) ------

test('a /context table from another model is not applied after a /model switch', () => {
  const ctx = { used: 120000, window: 1000000, percent: 12 };
  const breakdown = { autocompactWindow: 500000, maxTokens: 500000, model: { display: 'Fable 5.2', id: 'claude-fable-5-2' } };
  const out = sl.effectiveContext(ctx, { breakdown, modelId: 'claude-opus-5-5' });
  assert.strictEqual(out.window, 1000000);
  assert.strictEqual(out.windowSource, 'model');
});

test('a /context table from the same model applies, a [1m] suffix on either side ignored', () => {
  const ctx = { used: 120000, window: 1000000, percent: 12 };
  const breakdown = { autocompactWindow: 500000, model: { display: 'Fable 5.2', id: 'claude-fable-5-2' } };
  assert.strictEqual(sl.effectiveContext(ctx, { breakdown, modelId: 'claude-fable-5-2[1m]' }).window, 500000);
  assert.strictEqual(sl.effectiveContext(ctx, { breakdown, modelId: 'claude-fable-5-2' }).windowSource, 'context');
});

test('a table or a reading with no model id is not judged on the model', () => {
  const ctx = { used: 120000, window: 1000000, percent: 12 };
  const noId = { autocompactWindow: 500000, model: { display: 'Fable 5.2', id: null } };
  assert.strictEqual(sl.effectiveContext(ctx, { breakdown: noId, modelId: 'claude-opus-5-5' }).window, 500000);
  const withId = { autocompactWindow: 500000, model: { display: 'Fable 5.2', id: 'claude-fable-5-2' } };
  assert.strictEqual(sl.effectiveContext(ctx, { breakdown: withId, modelId: null }).window, 500000);
});

test('a switched-away table falls through to the settings of the NEW model', () => {
  const ctx = { used: 120000, window: 1000000, percent: 12 };
  const breakdown = { autocompactWindow: 500000, model: { id: 'claude-fable-5-2' } };
  const out = sl.effectiveContext(ctx, { breakdown, modelId: 'claude-opus-5-5', settingsWindow: 400000 });
  assert.strictEqual(out.window, 400000);
  assert.strictEqual(out.windowSource, 'settings');
});

test('statusFor passes the record model id through to the table check', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'sl-model-'));
  fs.mkdirSync(path.join(dir, sl.DIRNAME));
  const rec = {
    session_id: 's1', transcript_path: '/tmp/t.jsonl', model: { id: 'claude-opus-5-5', display_name: 'Opus 5.5' },
    context_window: { context_window_size: 1000000, used_percentage: 12, current_usage: { input_tokens: 0, cache_creation_input_tokens: 0, cache_read_input_tokens: 120000 } },
  };
  fs.writeFileSync(path.join(dir, sl.DIRNAME, 'n1'), JSON.stringify(rec));
  const out = sl.statusFor(dir, 'n1', {
    sessionId: 's1',
    windowFor: () => ({ breakdown: { autocompactWindow: 500000, model: { id: 'claude-fable-5-2' } }, breakdownTranscript: '/tmp/t.jsonl' }),
  });
  assert.strictEqual(out.context.window, 1000000);
  assert.strictEqual(out.context.windowSource, 'model');
});

// ---- the context ceiling of a project session -----------------------------------

test('a project session\'s launch CEILING comes first: a /context table or a setting from an earlier run does not move it', () => {
  // A resume keeps the transcript, so the 500k table a session wrote before it was
  // relaunched under a 200k ceiling is still its newest table; the ceiling the
  // daemon passed is what the running process compacts at.
  const c = sl.effectiveContext(raw(120000), { ceiling: 200000, breakdown: BREAKDOWN500, settingsWindow: 300000 });
  assert.deepEqual(c, { used: 120000, window: 200000, modelWindow: 1000000, windowSource: 'ceiling', percent: 60, exceeds200k: false });
  // Without a ceiling, everything as before: the table, then the setting.
  assert.equal(sl.effectiveContext(raw(120000), { breakdown: BREAKDOWN500, settingsWindow: 300000 }).windowSource, 'context');
  assert.equal(sl.effectiveContext(raw(120000), { ceiling: null, settingsWindow: 300000 }).windowSource, 'settings');
  // A ceiling at or over the model window binds nothing: the chain decides, as before.
  const small = sl.effectiveContext(raw(150000, { window: 200000 }), { ceiling: 400000, settingsWindow: 180000 });
  assert.equal(small.windowSource, 'settings');
  assert.equal(small.modelWindow, 200000);
  // statusFor passes the resolver's ceiling through (windowOpts), and a resolver that throws costs only the correction.
  const dir = scratch();
  writeJson(path.join(dir, '.status', 'p-api'), {
    ...STATUS, context_window: { ...STATUS.context_window, context_window_size: 1000000, used_percentage: 9,
      current_usage: { input_tokens: 0, output_tokens: 1, cache_creation_input_tokens: 0, cache_read_input_tokens: 90000 } },
  });
  const viaRecord = sl.statusFor(dir, 'p-api', { windowFor: () => ({ ceiling: 200000 }) });
  assert.equal(viaRecord.context.window, 200000);
  assert.equal(viaRecord.context.percent, 45);
  assert.equal(viaRecord.context.modelWindow, 1000000);
  assert.equal(sl.statusFor(dir, 'p-api', { windowFor: () => { throw new Error('x'); } }).context.windowSource, 'model');
  fs.rmSync(dir, { recursive: true, force: true });
});
