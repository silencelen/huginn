'use strict';
// a `remove` on Claude Code's DISCARD path is not a delivery.
//
// lib/transcript.js now reads a `remove` whose reason is cleared_on_cancel,
// rewound, agent_stopped, not_carried_to_background or dropped_by_hook as the
// message leaving UNSENT (leftUndelivered): its copy leaves the conversation.
// lib/ccqueue.js still files the same record as 'delivered' (QueueTracker.read,
// `kind`), and that is what queue Edit/Delete asks (io.departed ->
// checkTarget): a person who presses Edit on a message an interrupt cleared is
// told "Claude already took this message" while the conversation shows it was
// never sent.
//
// SAFETY: scratch files only; no daemon, no tmux.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');
const { readTranscript } = require('../lib/transcript');

const SID = '00000000-0000-4000-8000-000000000002';
let seq = 0;
const op = (operation, content, extra = {}) => ({
  type: 'queue-operation', operation, sessionId: SID,
  timestamp: new Date(Date.UTC(2026, 10, 29, 3, 0, 0, seq++)).toISOString(),
  ...(content === undefined ? {} : { content }), ...extra,
});
const STATE = { state: 'running', stateSinceMs: null };

test('a remove with a discard reason departs the queue the way the transcript reads it: not delivered', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ccqueue-discard-'));
  const file = path.join(dir, 't.jsonl');
  fs.writeFileSync(file, `${JSON.stringify(op('enqueue', 'fix it'))}\n`);
  const tr = new cq.QueueTracker({ now: () => Date.parse('2026-11-29T03:00:01Z') });
  const [item] = tr.poll('s', { transcript: file, sessionId: SID, ...STATE }).items;
  fs.appendFileSync(file, `${JSON.stringify(op('remove', 'fix it', { reason: 'cleared_on_cancel' }))}\n`);
  tr.poll('s', { transcript: file, sessionId: SID, ...STATE });

  const shown = readTranscript(file).events.filter((e) => e.kind === 'user' && e.text === 'fix it');
  assert.strictEqual(shown.length, 0, 'the transcript reader draws the cleared message (precondition)');
  assert.notStrictEqual(tr.departed('s', item.id), 'delivered',
    'ccqueue says the cleared message was DELIVERED; queue Edit/Delete answers "already_delivered"');
});
