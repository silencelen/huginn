'use strict';
// The picture of a session's day, attacked: transcripts that were cut, clocks that
// were wrong, and what is drawn as work though nobody worked.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { sessionGraph, resetCache } = require('../lib/sessiongraph');

const Q = 900;
const NOW = Math.floor(Date.now() / 1000 / Q) * Q + 600;
const at = (ago) => Math.floor(NOW / Q) * Q - ago * Q;
const iso = (ts) => new Date(ts * 1000).toISOString();
let n = 0;
const claude = (ts, ...content) => ({
  type: 'assistant', uuid: `a${n += 1}`, requestId: `r${n}`, timestamp: iso(ts),
  message: { role: 'assistant', id: `m${n}`, model: 'claude-opus-5-5', content, usage: { input_tokens: 1, output_tokens: 10 } },
});
const uses = (id, name) => ({ type: 'tool_use', id, name, input: {} });
const says = (text) => ({ type: 'text', text });
const person = (ts, content, more = {}) => ({ type: 'user', uuid: `u${n += 1}`, timestamp: iso(ts), message: { role: 'user', content }, ...more });
const result = (ts, id) => person(ts, [{ type: 'tool_result', tool_use_id: id, content: 'ok' }]);
const over = (ts) => ({ type: 'system', subtype: 'turn_duration', durationMs: 5, timestamp: iso(ts) });
const hours = (steps) => steps.reduce((a, b) => a + b, 0) / 400;

function pictureOf(t, records) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'picture-'));
  t.after(() => { resetCache(); fs.rmSync(dir, { recursive: true, force: true }); });
  const file = path.join(dir, 's-alex.jsonl');
  fs.writeFileSync(file, records.map((r) => `${JSON.stringify(r)}\n`).join(''));
  const g = sessionGraph(file, 's-alex', { now: NOW * 1000 });
  return g && g.picture;
}

test('a question nobody could answer any more (the server went down over it) is closed by the next message, also after another question', (t) => {
  const p = pictureOf(t, [
    person(at(40), 'go on'), claude(at(40) + 5, uses('q1', 'AskUserQuestion')),
    person(at(38), 'Continue from where you left off.', { isMeta: true }), claude(at(38) + 5, uses('q2', 'AskUserQuestion')), result(at(37), 'q2'),
    claude(at(36), says('Good.')), over(at(36)),
    person(at(30), 'and now the long one'), claude(at(30) + 5, uses('b1', 'Bash')), result(at(10), 'b1'), claude(at(10) + 60, says('Done.')), over(at(10) + 60),
  ]);
  assert.ok(hours(p.day.work) > 4.9, `five hours of work, drawn as ${hours(p.day.work)} h of work and ${hours(p.day.wait)} h of waiting`);
});

test('a server that was off for twenty hours in the middle of a turn did not work for twenty hours', (t) => {
  const p = pictureOf(t, [
    person(at(90), 'go on'), claude(at(90) + 60, uses('b1', 'Bash')),
    person(at(10), 'Continue from where you left off.', { isMeta: true }), claude(at(10) + 60, says('Done.')), over(at(10) + 60),
  ]);
  assert.ok(hours(p.day.work) < 1, `two minutes of work, drawn as ${hours(p.day.work)} h`);
});

test('one message from a clock that ran ahead does not hide all that comes after it', (t) => {
  const ahead = 40 * 86_400;
  const p = pictureOf(t, [
    person(at(90) + ahead, 'hello'), claude(at(90) + ahead + 5, says('Hello.')), over(at(90) + ahead + 5),
    person(at(9), 'go on'), claude(at(5), says('Done.')), over(at(5)),
  ]);
  assert.ok(p.until <= NOW, `the picture ends ${Math.round((p.until - NOW) / 86_400)} days from now`);
  assert.ok(hours(p.day.work) >= 1);
});
