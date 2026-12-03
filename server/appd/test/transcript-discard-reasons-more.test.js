'use strict';
// Claude Code 2.1.322 has more discard reasons than the list.
//
// QUEUE_DISCARD_REASONS (lib/transcript.js) names five reasons for a `remove`
// that takes a message out WITHOUT delivering it. In 2.1.322 the queue's
// discard path (`remove` / `removeByFilter`, which emit commandsDiscarded, not
// `consume`) is also taken with `cancelled_by_sender` (a message sent into the
// session over the remote-control bridge, then cancelled by its sender) and
// `resume_failed` (a woken agent that could not resume). Read as deliveries,
// those messages are drawn as SENT though Claude never got them. The safe
// direction (nothing hidden) and the behaviour before this change, but the
// rule the change states ("a remove on the discard path is not a delivery")
// does not hold for them.
//
// SAFETY: scratch files only; no daemon, no tmux.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readTranscript } = require('../lib/transcript');

const SID = '00000000-0000-4000-8000-000000000001';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const at = (s) => new Date(T0 + s * 1000).toISOString();
const q = (operation, s, content, extra = {}) => ({ type: 'queue-operation', operation, timestamp: at(s), sessionId: SID, content, ...extra });
const user = (s, text) => ({ type: 'user', timestamp: at(s), sessionId: SID, message: { role: 'user', content: text } });
const asst = (s, text) => ({ type: 'assistant', timestamp: at(s), sessionId: SID, message: { role: 'assistant', model: 'm', content: [{ type: 'text', text }] } });

for (const reason of ['cancelled_by_sender', 'resume_failed']) {
  test(`a remove discarded with reason ${reason} is not drawn as a sent message`, () => {
    const file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'transcript-discard-')), 't.jsonl');
    const recs = [user(0, 'start'), asst(1, 'working'), q('enqueue', 2, 'x'), q('remove', 10, 'x', { reason }), asst(12, 'done')];
    fs.writeFileSync(file, recs.map((r) => `${JSON.stringify(r)}\n`).join(''));
    const sent = readTranscript(file).events.filter((e) => e.kind === 'user' && e.text === 'x' && !e.queued);
    assert.strictEqual(sent.length, 0, `a message the queue discarded (${reason}) is drawn as sent`);
  });
}
