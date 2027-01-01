'use strict';
// Where the link to the model goes away in the middle of an answer, Claude Code writes a line into the conversation that asks the model to go on: "Your response above was cut
// off mid-stream. Resume directly from where it stops — no apology, no recap. …". It is a record of the person's kind, marked `isMeta`, and stood in the apps as something the
// person had written. The first conversation here is 2.1.355's own, from a model whose stream ends in the middle of a call.
//
// SAFETY: files of its own only: no daemon, no `claude`, no session.

require('./no-owner-contact');
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { readTranscript } = require('../lib/transcript');
const { personIndex } = require('../lib/personindex');

const TMP = fs.mkdtempSync(path.join(os.tmpdir(), 'hg-cutoff-'));
after(() => fs.rmSync(TMP, { recursive: true, force: true }));

let files = 0; let second = 0;
const at = () => new Date(Date.UTC(2026, 11, 30, 9, 0, second++)).toISOString();
const person = (content, more = {}) => ({ type: 'user', message: { role: 'user', content }, timestamp: at(), uuid: `u${second}`, ...more });
const claude = (text, more = {}) => ({ type: 'assistant', message: { role: 'assistant', model: 'claude-test', content: [{ type: 'text', text }] }, timestamp: at(), uuid: `a${second}`, ...more });
const file = (...records) => { const p = path.join(TMP, `${++files}.jsonl`); fs.writeFileSync(p, records.map((r) => `${JSON.stringify(r)}\n`).join('')); return p; };
const words = (p) => readTranscript(p, { limit: 50 }).events.map((e) => `${e.kind}: ${e.text}`);
const said = async (p) => (await personIndex(p)).messages.map((e) => e.text);

const STREAM = 'Your response above was cut off mid-stream. Resume directly from where it stops — no apology, no recap. If none of it survived, answer the request from the start.';
const NOTE = 'system: The answer was cut off here, and Claude goes on with it.';
const asked = () => person('When are my plums ripe?', { promptSource: 'sdk' });

test('the line that asks the model to go on is a note, and nothing that the person said', async () => {
  const p = file(asked(), claude('Plums ripen from July to'), person(STREAM, { isMeta: true }), claude('September, by their kind.'));
  assert.deepStrictEqual(words(p), ['user: When are my plums ripe?', 'assistant: Plums ripen from July to', NOTE, 'assistant: September, by their kind.']);
  assert.deepStrictEqual(await said(p), ['When are my plums ripe?'], 'nor is it one of the messages to go to');
});

test('so is the one for an answer that came to the longest it may be, in each of its words', () => {
  for (const line of [
    'Output token limit hit. Resume directly — no apology, no recap of what you were doing.',
    'Output token limit hit while you were still reasoning, before this response produced any text or tool call.',
    'Your response was cut off because it exceeded the output token limit. The cut fell inside a tool call, so that call did not run and nothing of it was kept.',
    [{ type: 'text', text: STREAM }],
  ]) assert.deepStrictEqual(words(file(asked(), person(line, { isMeta: true }), claude('In August.'))), ['user: When are my plums ripe?', NOTE, 'assistant: In August.']);
});

test('the same words from a person are the person\'s', async () => {
  for (const more of [{}, { promptSource: 'sdk' }, { origin: { kind: 'human' }, promptSource: 'typed' }, { isMeta: true, origin: { kind: 'human' } }]) {
    const p = file(person(STREAM, more), claude('In August.'));
    assert.deepStrictEqual(words(p), [`user: ${STREAM}`, 'assistant: In August.'], JSON.stringify(more));
    assert.strictEqual((await said(p)).length, 1, JSON.stringify(more));
  }
  const other = file(asked(), person('Your response was good. What about the figs?'), claude('In September.'));
  assert.deepStrictEqual(words(other).slice(1), ['user: Your response was good. What about the figs?', 'assistant: In September.']);
});

test('what else Claude Code writes of its own in such a record stands as before', () => {
  const p = file(asked(), person('Continue from where you left off.', { isMeta: true }), claude('In August.'));
  assert.deepStrictEqual(words(p).slice(1), ['user: Continue from where you left off.', 'assistant: In August.']);
});
