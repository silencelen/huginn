'use strict';
// When is a question over? lib/requestend.js reads it off the transcript of whoever asked: the tool call has its result. The
// record shapes are Claude Code 2.1.355's, as a real one wrote them for a question that ran out, was refused and was answered.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { fileOf, follow, endOf, howOf } = require('../lib/requestend');

const T0 = Date.parse('2026-12-28T17:00:00.000Z');
const iso = (ms) => new Date(T0 + ms).toISOString();
const use = (at, id, command, { msg = `m-${id}`, name = 'Bash' } = {}) => ({
  type: 'assistant', timestamp: iso(at), message: { id: msg, role: 'assistant', content: [{ type: 'tool_use', id, name, input: name === 'Bash' ? { command } : command }] },
});
const result = (at, id, extra = {}) => ({
  type: 'user', timestamp: iso(at), message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, is_error: !!Object.keys(extra).length, content: 'x' }] }, ...extra,
});
const ranOut = { permissionDecision: { decision: 'reject', source: 'config', reasonType: 'safetyCheck', reasonCode: 'safetyCheck', circuitBreaker: 'dangerousRemoval' } };
const refused = { toolDenialKind: 'user-rejected' };
const interrupted = (at) => ({ type: 'user', timestamp: iso(at), message: { role: 'user', content: [{ type: 'text', text: '[Request interrupted by user for tool use]' }] } });
const says = (at, id, text = 'going on') => ({ type: 'assistant', timestamp: iso(at), message: { id, role: 'assistant', content: [{ type: 'text', text }] } });
const asked = (at, command, more = {}) => ({ id: `${T0 + at}-1`, tool: 'Bash', input: { command }, ts: T0 + at, agentId: null, ...more });

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'reqend-'));
test.after(() => fs.rmSync(dir, { recursive: true, force: true }));
let n = 0;
const write = (records) => {
  const f = path.join(dir, `t${n++}.jsonl`);
  fs.writeFileSync(f, records.map((r) => `${JSON.stringify(r)}\n`).join(''));
  return f;
};
const over = async (records, req, now = T0 + 600_000) => endOf(await follow(null, write(records)), req, now);

test('a question that ran out is over, at the time of its result', async () => {
  assert.deepEqual(await over([use(0, 'a', 'rm x'), result(120_050, 'a', ranOut)], asked(50, 'rm x')), { at: T0 + 120_050, denied: false, stopped: false });
});

test('how it ended is said only where the result says so', async () => {
  const how = async (records, req) => howOf(await follow(null, write(records)), req);
  const q = asked(50, 'rm x');
  assert.equal(await how([use(0, 'a', 'rm x'), result(120_050, 'a', ranOut)], q), 'blocked');
  assert.equal(await how([use(0, 'a', 'rm x'), result(900, 'a', refused)], q), 'refused');
  assert.equal(await how([use(0, 'a', 'rm x'), result(900, 'a')], q), 'answered');
  assert.equal(await how([use(0, 'a', 'rm x'), result(900, 'a', { toolUseResult: 'Error: Exit code 1' })], q), 'answered', 'it ran, and failed');
  assert.equal(await how([use(0, 'a', 'rm x'), result(900, 'a', { permissionDecision: { decision: 'reject', source: 'hook' } })], q), null, 'refused, and not by whom one would think');
  assert.equal(await how([use(0, 'a', 'rm x'), result(900, 'a', { toolDenialKind: 'something-new' })], q), null);
  assert.equal(await how([use(0, 'a', 'rm x')], q), null);
  assert.equal(await how([use(0, 'a', 'rm changed'), result(900, 'a', ranOut), says(3000, 'm2')], q), null, 'its call is not found');
  // The same command an hour ago was another question's.
  assert.equal(await how([use(-3_600_000, 'z', 'rm x'), result(-3_590_000, 'z'), use(0, 'a', 'rm x'), result(120_050, 'a', ranOut)], q), 'blocked');
  // Two alike at once: which of them it was nobody can say. One that came after it is not it.
  assert.equal(await how([use(0, 'a', 'rm x'), use(1, 'b', 'rm x'), result(900, 'a'), result(120_000, 'b', ranOut)], q), null);
  assert.equal(await how([use(0, 'a', 'rm x'), result(900, 'a', ranOut), use(1000, 'b', 'rm x'), result(1200, 'b')], q), 'blocked');
});

test('one without a result stands, whatever else the session writes', async () => {
  const q = asked(50, 'rm x');
  assert.equal(await over([use(0, 'a', 'rm x')], q), null);
  assert.equal(await over([use(0, 'a', 'rm x', { msg: 'm' }), use(5, 'b', 'ls', { msg: 'm' }), result(900, 'b')], q), null, 'a call made beside it has ended');
  assert.equal(await over([use(0, 'a', 'rm x'), { type: 'queue-operation', operation: 'enqueue', timestamp: iso(9000) }], q), null);
});

test('refused at the keyboard: over, and the turn with it; refused with words: the turn goes on', async () => {
  const q = asked(50, 'rm x');
  assert.deepEqual(await over([use(0, 'a', 'rm x'), result(900, 'a', refused), interrupted(901)], q), { at: T0 + 900, denied: true, stopped: true });
  assert.deepEqual(await over([use(0, 'a', 'rm x'), result(900, 'a', refused), says(2000, 'm2')], q), { at: T0 + 900, denied: true, stopped: false });
  // The note that the turn is interrupted is a record of its own: a look between the two waits for it, not for ever.
  const half = [use(0, 'a', 'rm x'), result(900, 'a', refused)];
  assert.equal(await over(half, q, T0 + 1000), null);
  assert.deepEqual(await over(half, q, T0 + 9000), { at: T0 + 900, denied: true, stopped: false });
  // A new prompt after it: not stopped any more.
  assert.equal((await over([...half, interrupted(901), { type: 'user', timestamp: iso(5000), message: { role: 'user', content: 'go on' } }], q)).stopped, false);
});

test('the same command asked again at once: the first is over, the second stands', async () => {
  const records = [use(0, 'a', 'rm x'), result(120_000, 'a', ranOut), use(120_400, 'b', 'rm x')];
  assert.ok(await over(records, asked(50, 'rm x')));
  assert.equal(await over(records, asked(120_430, 'rm x')), null);
  // However soon it was asked again.
  const soon = [use(0, 'a', 'rm x'), result(60, 'a', ranOut), use(61, 'b', 'rm x')];
  assert.ok(await over(soon, asked(20, 'rm x')));
  assert.equal(await over(soon, asked(80, 'rm x')), null);
  // And before its own call has reached the file: the result of the first says nothing of the second.
  assert.equal(await over(records.slice(0, 2), asked(120_430, 'rm x')), null);
});

test('two alike at once: neither goes before both have ended', async () => {
  const two = [use(0, 'a', 'rm x', { msg: 'm' }), use(2, 'b', 'rm x', { msg: 'm' })];
  for (const at of [50, 60]) {
    assert.equal(await over([...two, result(900, 'b', ranOut)], asked(at, 'rm x')), null);
    assert.ok(await over([...two, result(900, 'b', ranOut), result(950, 'a', ranOut)], asked(at, 'rm x')));
  }
});

test('another call of the same agent is told apart by its input, and keys in another order are the same input', async () => {
  const records = [use(0, 'a', 'rm x', { msg: 'm' }), use(1, 'b', 'rm y', { msg: 'm' }), result(900, 'b', ranOut)];
  assert.equal(await over(records, asked(50, 'rm x')), null);
  assert.ok(await over(records, asked(50, 'rm y')));
  const e = use(0, 'a', { file_path: '/srv/a', old_string: 'x', new_string: 'y' }, { name: 'Edit' });
  assert.ok(await over([e, result(900, 'a', refused), says(2000, 'm2')], asked(50, '', { tool: 'Edit', input: { new_string: 'y', old_string: 'x', file_path: '/srv/a' } })));
});

test('an input that a hook changed is not found; a later answer of the same agent is the proof then', async () => {
  const q = asked(50, 'rm x --changed');
  assert.equal(await over([use(0, 'a', 'rm x'), result(900, 'a', ranOut)], q), null, 'no answer yet');
  assert.deepEqual(await over([use(0, 'a', 'rm x'), result(900, 'a', ranOut), says(3000, 'm2')], q), { at: T0 + 3000, denied: false, stopped: false });
  assert.equal(await over([use(0, 'a', 'rm x', { msg: 'm' }), says(3000, 'm')], q), null, 'more of the same answer is no proof');
  assert.equal(await over([says(-900, 'm0'), says(3000, 'm2')], q), null, 'nor is an answer when no call of the time was seen');
});

test('a helper has its own transcript, and a file name that is none is refused', () => {
  const main = '/srv/p/abc.jsonl';
  assert.equal(fileOf(main, { sessionId: 'abc' }), main);
  assert.equal(fileOf(main, { sessionId: 'abc', agentId: 'a1b2' }), '/srv/p/abc/subagents/agent-a1b2.jsonl');
  assert.equal(fileOf(main, { sessionId: 'def' }), '/srv/p/def.jsonl', 'the conversation that asked, not the one that runs now');
  for (const agentId of ['../../x', 'a/b', '.']) assert.equal(fileOf(main, { sessionId: 'abc', agentId }), null);
  for (const sessionId of ['../x', 'a/b']) assert.equal(fileOf(main, { sessionId }), null);
  assert.equal(fileOf(null, { sessionId: 'abc' }), null);
});

test('a file that is missing, empty, torn or replaced says nothing and breaks nothing', async () => {
  const q = asked(50, 'rm x');
  assert.equal(await follow(null, path.join(dir, 'none.jsonl')), null);
  assert.equal(endOf(null, q), null);
  assert.equal(endOf(await follow(null, write([])), q), null);
  const f = write([use(0, 'a', 'rm x')]);
  const line = JSON.stringify(result(900, 'a', ranOut));
  fs.appendFileSync(f, line.slice(0, 40));
  let t = await follow(null, f);
  assert.equal(endOf(t, q), null, 'half a line');
  fs.appendFileSync(f, `${line.slice(40)}\n`);
  t = await follow(t, f);
  assert.ok(endOf(t, q), 'and the rest of it');
  // Shorter than it was: read from the start again.
  fs.writeFileSync(f, '');
  assert.equal(endOf(await follow(t, f), q), null);
});

test('a transcript of gigabytes: its end is read, then only what is new', async () => {
  const f = path.join(dir, 'huge.jsonl');
  const fd = fs.openSync(f, 'w');
  fs.ftruncateSync(fd, 3 * 1024 ** 3);            // a hole: 3 GB that take no disk
  fs.writeSync(fd, `\n${JSON.stringify(use(0, 'a', 'rm x'))}\n`, 3 * 1024 ** 3);
  fs.closeSync(fd);
  const reads = [];
  let t = await follow(null, f, { onRead: (b) => reads.push(b) });
  assert.equal(endOf(t, asked(50, 'rm x')), null);
  assert.ok(reads.reduce((a, b) => a + b, 0) <= 1024 ** 2 + 1, `${reads}`);
  reads.length = 0;
  t = await follow(t, f, { onRead: (b) => reads.push(b) });
  assert.deepEqual(reads, [], 'nothing new, nothing read');
  fs.appendFileSync(f, `${JSON.stringify(result(120_000, 'a', ranOut))}\n`);
  t = await follow(t, f, { onRead: (b) => reads.push(b) });
  assert.ok(endOf(t, asked(50, 'rm x')));
  assert.ok(reads.length === 1 && reads[0] < 2000, `${reads}`);
});

test('a call that is further back than the first look is found by a longer one', async () => {
  const pad = Array.from({ length: 30 }, (_, k) => ({ type: 'api-request-blob', timestamp: iso(60 + k), blob: 'x'.repeat(100_000) }));
  const f = write([use(0, 'a', 'rm x'), ...pad, result(900, 'a', ranOut)]);
  assert.ok(endOf(await follow(null, f, { since: T0 }), asked(50, 'rm x')));
});
