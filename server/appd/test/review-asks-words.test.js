'use strict';
// Attacks on what is said and shown, with no daemon: "Always allow" in words, one look at the waiting messages, a kept message
// that is looked for in its conversation.
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { alwaysAllow } = require('../lib/alwaysallow');
const { heldList } = require('../lib/queueedit');
const { arrived } = require('../lib/heldsends');

const rule = (toolName, ruleContent) => alwaysAllow([{ type: 'addRules', behavior: 'allow', destination: 'localSettings', rules: [{ toolName, ruleContent }] }]).lines[0];

test('accept edits: that files are deleted without asking is said', () => {
  // https://code.claude.com/docs/en/permission-modes: `mkdir`, `touch`, `rm`, `rmdir`, `mv`, `cp`, and `sed`.
  const hook = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'bash-permission.hook.json'), 'utf8'));
  assert.match(alwaysAllow(hook.permission_suggestions).lines.join('\n'), /\brm\b|delet|remov/i);
});

test('files: a bare name is that name in every folder below, and a pattern that names a folder is all that is in it', () => {
  // https://code.claude.com/docs/en/permissions: "match at any depth"; "a pattern that matches a directory also matches the files under it".
  assert.match(rule('Read', '.env'), /any folder|every folder|below|at any depth/, rule('Read', '.env'));
  assert.match(rule('Edit', 'src/*'), /below|in it|at any depth/, rule('Edit', 'src/*'));
});

test('one look at a message that waits costs the loop no more than its length', () => {
  const text = '[Attached image at '.repeat(5_263);              // 100,000 characters, what a message may have
  const from = process.hrtime.bigint();
  heldList({ entries: [{ id: 'a'.repeat(12), text, at: 1 }] });
  const ms = Number(process.hrtime.bigint() - from) / 1e6;
  assert.ok(ms < 100, `${Math.round(ms)} ms for one message at every look`);
});

test('the same words sent before are not taken for this one', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'review-same-'));
  const transcript = path.join(dir, 't.jsonl');
  const line = (o) => fs.appendFileSync(transcript, `${JSON.stringify(o)}\n`);
  line({ type: 'queue-operation', operation: 'enqueue', content: 'go on' });      // the first of two, sent into a turn that runs
  const from = fs.statSync(transcript).size;                                      // here the second is begun, and the daemon killed before its paste
  line({ type: 'queue-operation', operation: 'dequeue' });
  line({ type: 'user', message: { content: 'go on' } });                          // the turn is over: the first one's own record
  assert.equal(await arrived({ id: 'b'.repeat(12), text: 'go on', at: 1, transcript, typing: { from } }), false, 'the second never went, and is dropped without a word');
  fs.rmSync(dir, { recursive: true });
});
