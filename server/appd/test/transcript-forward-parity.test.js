'use strict';
// The person's index and the reader agree on every shape a person's message can take
// (text then a tool_result, only an image, an image then text, a tool_result then text),
// and a forward read (`offset` + `until`) ends where appd says: at its byte cap, and at the
// last whole record when `until` falls inside one, with nextOffset saying where. The apps
// read pages below a window that way and take a page's end from nextOffset, never `until`.
//
// SAFETY: scratch files only; no daemon is started.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readTranscript } = require('../lib/transcript');
const { personIndex } = require('../lib/personindex');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-d3r1-'));
process.on('exit', () => { try { fs.rmSync(tmp, { recursive: true, force: true }); } catch { /* gone */ } });

let clock = Date.parse('2026-11-20T10:00:00Z');
const ts = (gap = 1000) => new Date(clock += gap).toISOString();
const rec = (o) => `${JSON.stringify({ parentUuid: 'p', isSidechain: false, ...o })}\n`;
const human = (content) => rec({ type: 'user', timestamp: ts(), message: { role: 'user', content }, origin: { kind: 'human' } });
const reply = (text) => rec({ type: 'assistant', timestamp: ts(), message: { role: 'assistant', content: [{ type: 'text', text }] } });
const toolUse = (id) => rec({ type: 'assistant', timestamp: ts(), message: { role: 'assistant', content: [{ type: 'tool_use', id, name: 'Bash', input: { command: 'ls' } }] } });
const image = { type: 'image', source: { type: 'base64', media_type: 'image/png', data: 'AAAA' } };

let n = 0;
function write(body) {
  const f = path.join(tmp, `t${n++}.jsonl`);
  fs.writeFileSync(f, body);
  return f;
}

function readerPeople(file) {
  const size = fs.statSync(file).size;
  const t = readTranscript(file, { until: size, limit: 100000 });
  return t.events.filter((e) => e.kind === 'user' && !e.sidechain).map((e) => ({ at: e.at, text: e.text }));
}

async function parity(label, body) {
  const f = write(body);
  const idx = await personIndex(f);
  const want = readerPeople(f);
  assert.deepStrictEqual(
    idx.messages.map((m) => m.at), want.map((w) => w.at),
    `${label}: the index marks the bubbles the reader draws (index ${JSON.stringify(idx.messages.map((m) => m.text))}, reader ${JSON.stringify(want.map((w) => w.text))})`,
  );
}

test('parity: a person message with text then a tool_result block', async () => {
  let s = human('opening question');
  s += reply('ok');
  s += toolUse('t1');
  s += human([{ type: 'text', text: 'also check the lexer' }, { type: 'tool_result', tool_use_id: 't1', content: 'done' }]);
  s += reply('next');
  await parity('text, tool_result', s);
});

test('parity: a person message that is only an image', async () => {
  let s = human('opening question');
  s += reply('ok');
  s += human([image]);
  s += reply('I see a picture');
  await parity('image only', s);
});

test('parity: a person message with an image then text', async () => {
  let s = human('opening question');
  s += reply('ok');
  s += human([image, { type: 'text', text: 'what is in this picture' }]);
  s += reply('a cat');
  await parity('image, text', s);
});

test('parity: a tool_result then the person\'s text in one record (not seen in 369 real transcripts)', async () => {
  let s = human('opening question');
  s += toolUse('t2');
  s += human([{ type: 'tool_result', tool_use_id: 't2', content: 'done' }, { type: 'text', text: 'and now the parser' }]);
  s += reply('next');
  await parity('tool_result, text', s);
});

test('premise: an offset + until read longer than the window cap ends short of until (nextOffset < until)', () => {
  // 70 records of about 1 MiB each (screenshots, large tool output): 70 MiB from offset 0.
  const f = path.join(tmp, 'big.jsonl');
  const fd = fs.openSync(f, 'w');
  try {
    const big = 'x'.repeat(1024 * 1024);
    for (let i = 0; i < 70; i++) fs.writeSync(fd, reply(`${i} ${big}`));
  } finally { fs.closeSync(fd); }
  const size = fs.statSync(f).size;
  const t = readTranscript(f, { offset: 0, until: size, limit: 400 });
  assert.strictEqual(t.windowStart, 0, 'fewer than a page of events: the page starts at the offset asked for');
  // The contract the apps rely on: the page starts at `from` and stops short of `until`,
  // and the window's end is nextOffset (HistoryWindowBoundsTest, the page cut short).
  assert.ok(t.nextOffset < size, `nextOffset (${t.nextOffset}) < until (${size}): ${size - t.nextOffset} bytes not in the page`);
});

test('a forward read whose until falls inside a record ends at the last whole record', () => {
  const f = path.join(tmp, 'cut.jsonl');
  let body = '';
  const starts = [];
  for (let i = 0; i < 6; i++) { starts.push(Buffer.byteLength(body)); body += reply(`answer ${i} ${'y'.repeat(200)}`); }
  fs.writeFileSync(f, body);
  const inside = starts[3] + 40;
  const t = readTranscript(f, { offset: starts[1], until: inside, limit: 400 });
  assert.strictEqual(t.windowStart, starts[1]);
  assert.strictEqual(t.nextOffset, starts[3], 'the page ends where the cut record begins');
  assert.deepStrictEqual(t.events.map((e) => e.text.split(' ').slice(0, 2).join(' ')), ['answer 1', 'answer 2']);
  const next = readTranscript(f, { offset: t.nextOffset, until: Buffer.byteLength(body), limit: 400 });
  assert.strictEqual(next.events[0].text.split(' ').slice(0, 2).join(' '), 'answer 3', 'the cut record opens the next page');
  // No whole record before until: an empty page at offset, no progress, nothing skipped.
  const none = readTranscript(f, { offset: starts[4], until: starts[4] + 10, limit: 400 });
  assert.strictEqual(none.events.length, 0);
  assert.strictEqual(none.nextOffset, starts[4]);
});
